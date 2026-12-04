package com.ecsoft.deskshuttle.sdk

import io.ktor.client.HttpClient
import io.ktor.client.call.body
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

public const val SDK_VERSION: String = "0.1.0"

/**
 * SDK 설정.
 * [tokens] 와 [device] 가운데 하나만 준다 ([Auth] 참고).
 */
public class DeskShuttleConfig(
    /** 개발사 서버가 만들어 준 사용자 토큰 */
    public val tokens: TokenProvider? = null,
    /** 공개 키로 기기 등록 (로그인 없는 앱) */
    public val device: DeviceAuth? = null,
    /** 서비스 주소 (끝에 / 없이) */
    public val baseUrl: String = DEFAULT_BASE_URL,
) {
    init {
        require((tokens == null) != (device == null)) { "Give exactly one of tokens or device" }
        require(baseUrl.startsWith("https://") || baseUrl.startsWith("http://")) { "baseUrl must be http(s)" }
    }

    public companion object {
        public const val DEFAULT_BASE_URL: String = "https://app.transkeyboard.com/deskshuttle"
    }
}

/**
 * 앱 쪽 DeskShuttle. 하나 만들어 두고 같이 쓴다 (안의 HTTP 클라이언트를 [close] 로 닫는다).
 *
 * 흐름:
 * 1. [create] — 요청을 만들고 [EditTask.openUrl] 을 사용자에게 보여 주거나 공유한다 (메일 주소가 있으면 메일도 간다).
 * 2. [watch] / [awaitResult] — PC 에서 낼 때까지 상태를 따라간다 (앱을 다시 열면 [active] 로 이어서).
 * 3. [EditTask.result] 를 앱에 반영하고 [ack] — 다른 기기에서 다시 받지 않게.
 *
 * 개발사 서버가 웹훅(task.completed)을 받는다면 지켜보기 대신 푸시로 앱을 깨우고 [get] 해도 된다.
 */
public class DeskShuttle internal constructor(
    private val config: DeskShuttleConfig,
    private val http: HttpClient,
    private val ownsClient: Boolean,
) : AutoCloseable {

    public constructor(config: DeskShuttleConfig) : this(config, defaultHttpClient(), ownsClient = true)

    /** 시험·특별한 엔진용: 받은 클라이언트에 JSON·주소 설정을 덧붙인다 (닫지 않음) */
    public constructor(config: DeskShuttleConfig, httpClient: HttpClient) : this(config, httpClient, ownsClient = false)

    private val api = http.config {
        install(ContentNegotiation) { json(JSON) }
        defaultRequest { url(config.baseUrl.trimEnd('/') + "/") }
        expectSuccess = false
    }

    // ---------- 요청 ----------

    /** 새 요청. 같은 [EditRequest.target] 으로 열린 요청이 있으면 그건 닫힌다 */
    public suspend fun create(request: EditRequest): EditTask = call(HttpMethod.Post, "v1/me/tasks") {
        setBody(CreateBody(request.title, request.form.json, request.value, request.target, request.metadata,
            request.lang, request.email, request.ttlHours))
    }

    public suspend fun get(id: String): EditTask = call(HttpMethod.Get, "v1/me/tasks/${path(id)}")

    /** 아직 받지 않은 요청들 (열려 있거나 PC 에서 냈는데 ack 전), 새것부터 */
    public suspend fun active(): List<EditTask> = call(HttpMethod.Get, "v1/me/tasks/active")

    /** 앱을 다시 열었을 때 이 대상의 받지 않은 요청 */
    public suspend fun activeFor(target: String): EditTask? = active().firstOrNull { it.target == target }

    /** 새 공유 링크 (아직 안 연 이전 공유 링크는 닫힘). 메일로 보낸 링크·이미 연 화면은 그대로 */
    public suspend fun link(id: String): EditTask = call(HttpMethod.Post, "v1/me/tasks/${path(id)}/link")

    /** 결과를 앱에 반영했음 → DELIVERED. 같은 요청에 여러 번 불러도 된다 */
    public suspend fun ack(id: String): EditTask = call(HttpMethod.Post, "v1/me/tasks/${path(id)}/ack")

    /** 열린 요청 닫기 (이미 닫혔으면 그대로). 이미 PC 에서 냈으면 TASK_DONE */
    public suspend fun cancel(id: String): EditTask = call(HttpMethod.Delete, "v1/me/tasks/${path(id)}")

    // ---------- 지켜보기 ----------

    /**
     * 요청 상태를 바뀔 때마다 내보내다 끝나면(COMPLETED·DELIVERED·CANCELLED·EXPIRED) 멈춘다.
     * 처음 한 번은 바로 내보낸다. 연결이 끊기면 [interval] 의 2배씩 늘려(최대 1분) 다시 묻는다.
     * [EditTask.openUrl]·emailTo 는 만들 때만 오므로 [initial] 에서 이어 둔다.
     */
    public fun watch(id: String, interval: Duration = 4.seconds, initial: EditTask? = null): Flow<EditTask> = flow {
        var last: EditTask? = null
        var wait = interval
        while (true) {
            val now = try {
                get(id).also { wait = interval }
            } catch (e: DeskShuttleException) {
                if (e.code != DeskShuttleException.NETWORK && e.status !in 500..599) throw e
                delay(wait); wait = (wait * 2).coerceAtMost(1.minutes); continue
            }
            val prev = last ?: initial
            val kept = now.copy(openUrl = now.openUrl ?: prev?.openUrl, emailTo = now.emailTo ?: prev?.emailTo)
            if (kept != last) emit(kept)   // 처음 한 번은 늘, 그 뒤엔 바뀔 때만
            last = kept
            if (kept.status.isFinal) return@flow
            delay(interval)
        }
    }

    /** 끝날 때까지 기다린 마지막 모습 (결과는 COMPLETED·DELIVERED 일 때 [EditTask.result]) */
    public suspend fun awaitResult(id: String, interval: Duration = 4.seconds): EditTask =
        watch(id, interval).first { it.status.isFinal }

    override fun close() {
        if (ownsClient) http.close()
    }

    // ---------- 안쪽 ----------

    private suspend inline fun <reified T> call(method: HttpMethod, path: String, crossinline extra: HttpRequestBuilder.() -> Unit = {}): T {
        var refresh = false
        while (true) {
            val token = token(refresh)
            val res: HttpResponse = try {
                api.request(path) {
                    this.method = method
                    bearerAuth(token)
                    headers.append("X-DeskShuttle-SDK", "kmp/$SDK_VERSION ${platformName()}")
                    contentType(ContentType.Application.Json)
                    extra()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                throw DeskShuttleException(0, DeskShuttleException.NETWORK, e.message ?: "network error", e)
            }
            if (res.status.isSuccess()) return res.body()
            val err = runCatching { JSON.decodeFromString(ErrorBody.serializer(), res.bodyAsText()) }.getOrNull()
            if (res.status.value == 401 && !refresh) { refresh = true; continue }   // 토큰을 새로 받아 한 번 더
            throw DeskShuttleException(res.status.value, err?.code ?: "HTTP_${res.status.value}", err?.message ?: res.status.description)
        }
    }

    /** TokenProvider 가 준 토큰을 지켜 두고, 서버가 거절했을 때만 다시 묻는다 */
    private val tokenLock = Mutex()
    private var providedToken: String? = null

    private suspend fun token(refresh: Boolean): String {
        config.tokens?.let { p ->
            return tokenLock.withLock {
                if (!refresh) providedToken?.let { return@withLock it }
                p.token(refresh).also { providedToken = it }
            }
        }
        return config.device!!.token(refresh) { pk -> register(pk) }
    }

    private suspend fun register(publishableKey: String): String {
        val res = try {
            api.request("v1/devices") {
                method = HttpMethod.Post
                bearerAuth(publishableKey)
                contentType(ContentType.Application.Json)
                setBody(DeviceBody(platformName()))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw DeskShuttleException(0, DeskShuttleException.NETWORK, e.message ?: "network error", e)
        }
        if (!res.status.isSuccess()) {
            val err = runCatching { JSON.decodeFromString(ErrorBody.serializer(), res.bodyAsText()) }.getOrNull()
            throw DeskShuttleException(res.status.value, err?.code ?: "HTTP_${res.status.value}", err?.message ?: "device registration failed")
        }
        return res.body<TokenBody>().token
    }

    private fun path(id: String): String {
        require(ID.matches(id)) { "not a task id: $id" }
        return id
    }

    internal companion object {
        val JSON = Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = true }
        val ID = Regex("^[0-9a-fA-F-]{36}$")
    }
}

/**
 * 사용자에게 보여 주거나 공유할 글: "PC 에서 이 링크를 열어 고쳐 주세요" + 링크.
 * 공유 시트(Android Intent.ACTION_SEND · iOS UIActivityViewController)에 넣는다.
 */
public fun EditTask.shareText(lang: String = this.lang): String? {
    val url = openUrl ?: return null
    return if (lang.startsWith("ko")) "PC 에서 이 링크를 열어 \"$title\" 을(를) 고쳐 주세요. (한 번만 열려요)\n$url"
    else "Open this link on your computer to edit \"$title\". (It opens once.)\n$url"
}

internal expect fun defaultHttpClient(): HttpClient

/** "android" · "ios" · "jvm" */
internal expect fun platformName(): String

/** 이 기기 언어 (ISO 639, 예: "ko", "en") */
public expect fun deviceLanguage(): String
