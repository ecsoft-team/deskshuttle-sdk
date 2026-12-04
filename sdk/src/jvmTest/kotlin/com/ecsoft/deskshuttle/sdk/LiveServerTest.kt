package com.ecsoft.deskshuttle.sdk

import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

/**
 * 실제 서버와 맞춰 보기 (server/e2e 의 시험 서버). 환경 변수가 없으면 건너뜀:
 *   DS_IT_BASE=http://127.0.0.1:18090  DS_IT_PK=ds_pk_…  DS_IT_SK=ds_sk_…   ./gradlew :sdk:jvmTest --tests '*LiveServer*'
 * 비밀 키는 '개발사 서버' 역할(사용자 토큰 만들기)에만 쓴다. PC 편집 화면이 하는 일(열기·내기)은 /v1/edit 를 직접 부른다.
 */
class LiveServerTest {
    private val base = System.getenv("DS_IT_BASE")
    private val pk = System.getenv("DS_IT_PK")
    private val sk = System.getenv("DS_IT_SK")
    private val raw = HttpClient(CIO)

    private val f = form(note = t("Edit each line.", "칸마다 대사를 고쳐 주세요.")) {
        text("title", t("Title", "제목"), required = true, max = 40)
        list("panels", fixed = true, itemLabel = t("Panel", "칸")) {
            hidden("pid")
            display("scene", t("Scene", "장면"))
            textarea("line", t("Line", "대사"), required = true, max = 80)
        }
        toggle("publish", t("Publish", "바로 올리기"))
    }
    private val value = buildJsonObject {
        put("title", "SDK 시험")
        put("panels", buildJsonArray {
            add(buildJsonObject { put("pid", "p1"); put("scene", "비 오는 골목"); put("line", "안녕하세요") })
            add(buildJsonObject { put("pid", "p2"); put("scene", "빵집 안"); put("line", "어서 오세요") })
        })
        put("publish", false)
    }

    /** PC 편집 화면처럼: 링크 열기 → 내기 */
    private suspend fun pcSubmits(openUrl: String, change: (JsonObject) -> JsonObject) {
        val taskId = Regex("/e/([0-9a-f-]{36})#k=").find(openUrl)!!.groupValues[1]
        val key = openUrl.substringAfter("#k=")
        val opened = Json.parseToJsonElement(raw.post("$base/v1/edit/$taskId/open") {
            contentType(ContentType.Application.Json); setBody("""{"key":"$key"}""")
        }.bodyAsText()).jsonObject
        val session = opened["sessionKey"]!!.jsonPrimitive.content
        val shown = opened["task"]!!.jsonObject["value"]!!.jsonObject
        val res = raw.post("$base/v1/edit/$taskId/submit") {
            bearerAuth(session); contentType(ContentType.Application.Json)
            setBody(buildJsonObject { put("result", change(shown)) }.toString())
        }
        assertEquals(200, res.status.value, res.bodyAsText())
    }

    private fun edited(v: JsonObject) = buildJsonObject {
        put("title", "고친 제목")
        put("panels", buildJsonArray {
            v["panels"]!!.jsonArray.forEachIndexed { i, p ->
                add(buildJsonObject { p.jsonObject.forEach { (k, x) -> put(k, x) }; if (i == 1) put("line", "잠깐만요, 문 열어 드릴게요!") })
            }
        })
        put("publish", true)
    }

    @Test fun deviceModeFullFlow() = runBlocking {
        if (base == null || pk == null) return@runBlocking println("skip: DS_IT_BASE·DS_IT_PK 없음")
        val store = InMemoryTokenStore()
        DeskShuttle(DeskShuttleConfig(device = DeviceAuth(pk, store), baseUrl = base)).use { ds ->
            val t = ds.create(EditRequest("SDK 기기 시험", f, value, target = "it:device", lang = "ko"))
            assertEquals(TaskStatus.PENDING, t.status)
            assertNotNull(store.load())
            assertTrue(t.shareText()!!.contains(t.openUrl!!))
            assertEquals(t.id, ds.activeFor("it:device")?.id)

            val watching = async { ds.watch(t.id, 200.milliseconds, initial = t).toListUntilFinal() }
            delay(500)
            pcSubmits(t.openUrl!!, ::edited)
            val seen = watching.await()
            assertEquals(TaskStatus.COMPLETED, seen.last().status)
            assertTrue(seen.all { it.openUrl == t.openUrl }, "watch keeps the link")
            val r = seen.last().result!!
            assertEquals("고친 제목", r["title"]!!.jsonPrimitive.content)
            assertEquals("p2", r["panels"]!!.jsonArray[1].jsonObject["pid"]!!.jsonPrimitive.content)
            assertEquals("잠깐만요, 문 열어 드릴게요!", r["panels"]!!.jsonArray[1].jsonObject["line"]!!.jsonPrimitive.content)
            assertTrue("scene" !in r["panels"]!!.jsonArray[0].jsonObject)

            assertEquals(TaskStatus.DELIVERED, ds.ack(t.id).status)
            assertEquals(TaskStatus.DELIVERED, ds.ack(t.id).status)   // 두 번 불러도 됨
            assertEquals(null, ds.activeFor("it:device"))
            println("device flow: ${seen.map { it.status }}")
        }
    }

    @Test fun userTokenModeLinkCancelAndErrors() = runBlocking {
        if (base == null || sk == null) return@runBlocking println("skip: DS_IT_BASE·DS_IT_SK 없음")
        // 개발사 서버 역할: 비밀 키로 사용자 토큰 (SDK 는 TokenProvider 로 받아 쓴다)
        var minted = 0
        val provider = TokenProvider { _ ->
            minted++
            val body = raw.post("$base/v1/user-tokens") {
                bearerAuth(sk); contentType(ContentType.Application.Json); setBody("""{"userId":"it-user-1"}""")
            }.bodyAsText()
            Json.parseToJsonElement(body).jsonObject["token"]!!.jsonPrimitive.content
        }
        DeskShuttle(DeskShuttleConfig(tokens = provider, baseUrl = base)).use { ds ->
            val a = ds.create(EditRequest("SDK 사용자 시험", f, value, target = "it:user", lang = "en", email = false))
            val linked = ds.link(a.id)
            assertTrue(linked.openUrl != null && linked.openUrl != a.openUrl)
            val b = ds.create(EditRequest("SDK 사용자 시험 2", f, value, target = "it:user", lang = "en", email = false))
            assertEquals(TaskStatus.CANCELLED, ds.get(a.id).status, "same target closes the old one")
            assertEquals(TaskStatus.CANCELLED, ds.cancel(b.id).status)
            assertEquals(TaskStatus.CANCELLED, ds.awaitResult(b.id, 100.milliseconds).status)

            val bad = runCatching { ds.create(EditRequest("x", Form.fromJson(buildJsonObject { put("fields", buildJsonArray {}) }), lang = "en")) }
            val e = bad.exceptionOrNull() as DeskShuttleException
            assertEquals(DeskShuttleException.FORM_INVALID, e.code)
            val nf = runCatching { ds.get("00000000-0000-0000-0000-000000000000") }.exceptionOrNull() as DeskShuttleException
            assertEquals(404, nf.status)
            assertEquals(1, minted, "SDK keeps the provided token")
            println("user flow ok, tokens minted: $minted")
        }
    }

    private suspend fun kotlinx.coroutines.flow.Flow<EditTask>.toListUntilFinal(): List<EditTask> {
        val out = mutableListOf<EditTask>()
        collect { out += it }
        return out
    }
}
