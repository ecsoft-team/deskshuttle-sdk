package com.ecsoft.deskshuttle.sdk

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

/**
 * PC 로 넘길 편집 하나.
 *
 * ```
 * val task = deskShuttle.create(EditRequest(
 *     title = "Episode 3 lines",
 *     form = form { textarea("line", t("Line", "대사"), required = true) },
 *     value = buildJsonObject { put("line", "Hello") },
 *     target = "episode:3",
 * ))
 * share(task.openUrl)          // 사용자가 PC 로 보낼 1회용 링크
 * ```
 */
public data class EditRequest(
    /** 편집 화면·메일·목록에 보이는 제목 (1~80자) */
    val title: String,
    /** 편집 화면 정의 ([form] 으로 만들기) */
    val form: Form,
    /** 처음 값 (양식과 같은 모양) */
    val value: JsonObject? = null,
    /** 같은 대상엔 열린 요청 하나 — 같은 target 으로 다시 만들면 이전 요청은 닫힌다. 앱이 결과를 맞춰 볼 때도 씀 */
    val target: String? = null,
    /** 앱이 붙여 두는 값 (그대로 돌려받음, 4KB) */
    val metadata: JsonObject? = null,
    /** 편집 화면·메일 언어. 기본 = 이 기기 언어 (ko 만 한국어, 나머지는 영어) */
    val lang: String = deviceLanguage(),
    /** 사용자 메일 주소가 등록돼 있으면 편집 링크 메일도 보냄 */
    val email: Boolean = true,
    /** 열린 채로 둘 시간 (1~168, 기본 24) */
    val ttlHours: Int = 24,
)

/** 요청의 지금 모습 */
@Serializable
public data class EditTask(
    val id: String,
    val title: String,
    @SerialName("status") val statusName: String,
    val target: String? = null,
    val lang: String = "en",
    val createdAt: String,
    val expiresAt: String,
    val openedAt: String? = null,
    /** 먼저 연 경로: app(공유 링크) · email · extension · mac */
    val openedVia: String? = null,
    val completedAt: String? = null,
    /** PC 에서 낸 값 (양식 검사를 통과한 것). [status] 가 COMPLETED·DELIVERED 일 때 */
    val result: JsonObject? = null,
    val metadata: JsonObject? = null,
    /** 만들 때·[DeskShuttle.link] 때만: PC 에서 여는 1회용 주소. 지켜보는 동안은 SDK 가 지켜 둔다 */
    val openUrl: String? = null,
    /** 만들 때만: 편집 링크 메일을 보낸 주소 (가운데를 가림) */
    val emailTo: String? = null,
    val emailSent: Boolean = false,
) {
    val status: TaskStatus get() = TaskStatus.of(statusName)
}

public enum class TaskStatus(public val wire: String) {
    /** 만들었고 아직 아무도 안 염 */
    PENDING("pending"),
    /** 편집 링크 메일을 보냄 */
    NOTIFIED("notified"),
    /** PC 에서 고치는 중 */
    OPENED("opened"),
    /** PC 에서 냈음 — [EditTask.result] 를 쓰고 [DeskShuttle.ack] */
    COMPLETED("completed"),
    /** 앱이 받음 (ack) */
    DELIVERED("delivered"),
    CANCELLED("cancelled"),
    EXPIRED("expired"),
    /** 이 SDK 판이 모르는 새 상태 */
    UNKNOWN("");

    /** 아직 PC 에서 고칠 수 있는 동안 */
    public val isOpen: Boolean get() = this == PENDING || this == NOTIFIED || this == OPENED
    /** 더 바뀌지 않음 (결과가 있으면 COMPLETED·DELIVERED) */
    public val isFinal: Boolean get() = this == COMPLETED || this == DELIVERED || this == CANCELLED || this == EXPIRED

    public companion object {
        public fun of(wire: String): TaskStatus = entries.firstOrNull { it.wire == wire && it != UNKNOWN } ?: UNKNOWN
    }
}

/**
 * 서버가 거절함. [code] 로 갈래를 나눈다 (글은 영어 — 사용자에게 보일 문구는 앱이 code 로 고른다).
 * status 0 = 연결 실패.
 */
public class DeskShuttleException(
    public val status: Int,
    public val code: String,
    message: String,
    cause: Throwable? = null,
) : Exception(message, cause) {
    public companion object {
        public const val NETWORK: String = "NETWORK"
        /** 토큰이 없거나 틀림·만료 */
        public const val AUTH_REQUIRED: String = "AUTH_REQUIRED"
        /** 한 달 요청 한도를 다 씀 (요금제) */
        public const val PLAN_LIMIT: String = "PLAN_LIMIT"
        /** 양식 정의가 틀림 — message 에 자리와 까닭 ("fields[2].max: 1-2000") */
        public const val FORM_INVALID: String = "FORM_INVALID"
        /** 끝난 요청 — message 에 상태 */
        public const val TASK_CLOSED: String = "TASK_CLOSED"
        /** 아직 PC 에서 내지 않았는데 ack */
        public const val TASK_NOT_COMPLETED: String = "TASK_NOT_COMPLETED"
        /** 이미 낸 요청을 취소 */
        public const val TASK_DONE: String = "TASK_DONE"
        /** 이 앱은 기기 등록을 막아 둠 (개발사 서버가 사용자 토큰을 만들어야 함) */
        public const val DEVICES_OFF: String = "DEVICES_OFF"
        public const val NOT_FOUND: String = "NOT_FOUND"
    }

    override fun toString(): String = "DeskShuttleException($status $code: $message)"
}

@Serializable
internal data class CreateBody(
    val title: String,
    val form: JsonObject,
    val value: JsonObject? = null,
    val target: String? = null,
    val metadata: JsonObject? = null,
    val lang: String? = null,
    val email: Boolean = true,
    val ttlHours: Int = 24,
)

@Serializable internal data class ErrorBody(val code: String = "ERROR", val message: String = "")
@Serializable internal data class DeviceBody(val platform: String)
@Serializable internal data class TokenBody(val token: String, val expiresAt: String? = null)
