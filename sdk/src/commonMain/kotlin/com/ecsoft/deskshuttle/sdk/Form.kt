package com.ecsoft.deskshuttle.sdk

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * 화면 글: 한 언어 글, 또는 언어별 글 (편집 화면이 요청 언어로 고른다, 없으면 en).
 * ```
 * t("Line", "대사")                 // en, ko
 * Text.of("Line")                   // 모든 언어에 같은 글
 * Text.of("en" to "Line", "ja" to "台詞")
 * ```
 */
public class Text private constructor(internal val json: JsonElement) {
    public companion object {
        public fun of(text: String): Text = Text(JsonPrimitive(text))
        public fun of(vararg byLang: Pair<String, String>): Text {
            require(byLang.isNotEmpty()) { "Text needs at least one language" }
            return Text(buildJsonObject { byLang.forEach { (l, s) -> put(l, s) } })
        }
    }
}

/** 영어·한국어 글 */
public fun t(en: String, ko: String): Text = Text.of("en" to en, "ko" to ko)

/** 고르기 보기 하나 */
public class Option(public val value: String, internal val label: Text? = null)

public fun option(value: String, label: Text? = null): Option = Option(value, label)

/**
 * 편집 화면 정의. 서버(DeskShuttle forms) 가 같은 규칙으로 다시 검사하고, PC 에서 낸 값은 이 모양의 JsonObject 로 돌아온다.
 * ```
 * val f = form(note = t("Edit each panel's line.", "칸마다 대사를 고쳐 주세요.")) {
 *     text("title", t("Title", "제목"), required = true, max = 40)
 *     list("panels", fixed = true, itemLabel = t("Panel", "칸")) {
 *         hidden("pid")
 *         display("scene", t("Scene", "장면"))
 *         textarea("line", t("Line", "대사"), max = 80, lines = 2)
 *     }
 *     select("mood", t("Mood", "분위기"), listOf(option("warm"), option("sad")), multiple = true)
 *     toggle("publish", t("Publish", "바로 올리기"))
 * }
 * ```
 */
public class Form internal constructor(public val json: JsonObject) {
    override fun toString(): String = json.toString()

    public companion object {
        /** 이미 JSON 으로 가진 양식 (서버에서 받은 것 등). 모양 검사는 서버가 한다 */
        public fun fromJson(json: JsonObject): Form = Form(json)
    }
}

public fun form(note: Text? = null, submitLabel: Text? = null, build: FieldsBuilder.() -> Unit): Form {
    val fields = FieldsBuilder().apply(build).build()
    require(fields.isNotEmpty()) { "form needs at least one field" }
    return Form(buildJsonObject {
        note?.let { put("note", it.json) }
        submitLabel?.let { put("submitLabel", it.json) }
        put("fields", JsonArray(fields))
    })
}

@DslMarker internal annotation class FormDsl

@FormDsl
public class FieldsBuilder internal constructor() {
    private val fields = mutableListOf<JsonObject>()
    private val ids = mutableSetOf<String>()

    private fun add(id: String, type: String, label: Text?, help: Text?, extra: MutableMap<String, JsonElement>.() -> Unit) {
        require(ID.matches(id)) { "field id '$id': letters, digits and _ (start with a letter, up to 40)" }
        require(ids.add(id)) { "duplicate field id '$id'" }
        val m = linkedMapOf<String, JsonElement>("id" to JsonPrimitive(id), "type" to JsonPrimitive(type))
        label?.let { m["label"] = it.json }
        help?.let { m["help"] = it.json }
        m.extra()
        fields += JsonObject(m)
    }

    /** 한 줄 글 → 문자열. max 기본 200 (최대 2000) */
    public fun text(id: String, label: Text? = null, required: Boolean = false, max: Int? = null, min: Int? = null,
                    placeholder: Text? = null, help: Text? = null): Unit = add(id, "text", label, help) {
        if (required) put("required", JsonPrimitive(true))
        max?.let { put("max", JsonPrimitive(it)) }
        min?.let { put("min", JsonPrimitive(it)) }
        placeholder?.let { put("placeholder", it.json) }
    }

    /** 여러 줄 글 → 문자열. max 기본 5000 (최대 20000), lines = 처음 보이는 줄 수 */
    public fun textarea(id: String, label: Text? = null, required: Boolean = false, max: Int? = null, min: Int? = null,
                        lines: Int? = null, placeholder: Text? = null, help: Text? = null): Unit = add(id, "textarea", label, help) {
        if (required) put("required", JsonPrimitive(true))
        max?.let { put("max", JsonPrimitive(it)) }
        min?.let { put("min", JsonPrimitive(it)) }
        lines?.let { put("lines", JsonPrimitive(it)) }
        placeholder?.let { put("placeholder", it.json) }
    }

    /** 고르기 → 문자열 (multiple 이면 문자열 배열). 보기 4개까지는 단추, 넘으면 펼침 목록 */
    public fun select(id: String, label: Text? = null, options: List<Option>, multiple: Boolean = false,
                      required: Boolean = false, help: Text? = null): Unit = add(id, "select", label, help) {
        require(options.isNotEmpty()) { "select '$id' needs options" }
        put("options", buildJsonArray {
            options.forEach { o -> add(if (o.label == null) JsonPrimitive(o.value) else buildJsonObject { put("value", o.value); put("label", o.label.json) }) }
        })
        if (multiple) put("multiple", JsonPrimitive(true))
        if (required) put("required", JsonPrimitive(true))
    }

    /** 켜고 끄기 → true·false */
    public fun toggle(id: String, label: Text? = null, help: Text? = null): Unit = add(id, "toggle", label, help) {}

    /** 읽기 전용: [text] 고정 글, 또는 처음 값의 같은 자리 글. [image] 는 https 주소. 결과에는 없다 */
    public fun display(id: String, label: Text? = null, text: Text? = null, image: String? = null): Unit = add(id, "display", label, null) {
        text?.let { put("text", it.json) }
        image?.let { require(it.startsWith("https://")) { "display '$id' image must be https://" }; put("image", JsonPrimitive(it)) }
    }

    /** 숨은 값: 처음 값 그대로 결과에 돌아온다 (목록 항목 id 처럼, PC 에서 못 바꿈) */
    public fun hidden(id: String): Unit = add(id, "hidden", null, null) {}

    /** 묶음 → 객체 */
    public fun group(id: String, label: Text? = null, help: Text? = null, build: FieldsBuilder.() -> Unit): Unit =
        add(id, "group", label, help) { put("fields", JsonArray(nested(id, build))) }

    /**
     * 반복 목록 → 객체 배열. [fixed] = 개수·순서를 PC 에서 못 바꿈 (콘티 칸처럼).
     * maxItems 기본 50 (최대 500)
     */
    public fun list(id: String, label: Text? = null, fixed: Boolean = false, itemLabel: Text? = null,
                    minItems: Int? = null, maxItems: Int? = null, required: Boolean = false, help: Text? = null,
                    item: FieldsBuilder.() -> Unit): Unit = add(id, "list", label, help) {
        put("item", JsonArray(nested(id, item)))
        if (fixed) put("fixed", JsonPrimitive(true))
        itemLabel?.let { put("itemLabel", it.json) }
        minItems?.let { put("minItems", JsonPrimitive(it)) }
        maxItems?.let { put("maxItems", JsonPrimitive(it)) }
        if (required) put("required", JsonPrimitive(true))
    }

    private fun nested(id: String, build: FieldsBuilder.() -> Unit): List<JsonObject> =
        FieldsBuilder().apply(build).build().also { require(it.isNotEmpty()) { "'$id' needs at least one field" } }

    internal fun build(): List<JsonObject> = fields.toList()

    private companion object {
        val ID = Regex("^[A-Za-z][A-Za-z0-9_]{0,39}$")
    }
}
