package com.ecsoft.deskshuttle.sdk

import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.engine.mock.toByteArray
import io.ktor.client.request.HttpRequestData
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

class SdkTest {
    private val id = "00000000-0000-0000-0000-0000000000aa"

    private fun task(status: String, openUrl: String? = null, result: String? = null) = """
        {"id":"$id","title":"Ep 3","status":"$status","target":"ep:3","lang":"ko","createdAt":"2026-12-04T00:00:00Z",
         "expiresAt":"2026-12-05T00:00:00Z"${openUrl?.let { ",\"openUrl\":\"$it\"" } ?: ""}${result?.let { ",\"result\":$it" } ?: ""},"newField":1}
    """.trimIndent()

    private fun MockRequestHandleScope.json(body: String, status: HttpStatusCode = HttpStatusCode.OK) =
        respond(body, status, headersOf(HttpHeaders.ContentType, "application/json"))

    private class Recorder {
        val calls = mutableListOf<HttpRequestData>()
        val bodies = mutableListOf<String>()
    }

    private fun sdk(config: DeskShuttleConfig, rec: Recorder, handler: suspend MockRequestHandleScope.(HttpRequestData, Int) -> io.ktor.client.request.HttpResponseData): DeskShuttle {
        val engine = MockEngine { req ->
            rec.calls += req
            rec.bodies += req.body.toByteArray().decodeToString()
            handler(req, rec.calls.size)
        }
        return DeskShuttle(config, HttpClient(engine))
    }

    private val storyboard = form(note = t("Edit lines", "대사를 고쳐 주세요")) {
        text("title", t("Title", "제목"), required = true, max = 40)
        list("panels", fixed = true, itemLabel = t("Panel", "칸")) {
            hidden("pid")
            display("scene", t("Scene", "장면"))
            textarea("line", Text.of("Line"), max = 80, lines = 2)
        }
        select("mood", t("Mood", "분위기"), listOf(option("warm"), option("sad", t("Sad", "슬픔"))), multiple = true)
        toggle("publish")
    }

    @Test fun formDslBuildsServerShape() {
        val f = storyboard.json
        assertEquals("대사를 고쳐 주세요", f["note"]!!.jsonObject["ko"]!!.jsonPrimitive.content)
        val fields = f["fields"]!!.jsonArray.map { it.jsonObject }
        assertEquals(listOf("title", "panels", "mood", "publish"), fields.map { it["id"]!!.jsonPrimitive.content })
        assertEquals("40", fields[0]["max"]!!.jsonPrimitive.content)
        assertEquals("true", fields[1]["fixed"]!!.jsonPrimitive.content)
        assertEquals(listOf("hidden", "display", "textarea"), fields[1]["item"]!!.jsonArray.map { it.jsonObject["type"]!!.jsonPrimitive.content })
        assertEquals("Line", fields[1]["item"]!!.jsonArray[2].jsonObject["label"]!!.jsonPrimitive.content)
        val opts = fields[2]["options"]!!.jsonArray
        assertEquals("warm", opts[0].jsonPrimitive.content)
        assertEquals("슬픔", opts[1].jsonObject["label"]!!.jsonObject["ko"]!!.jsonPrimitive.content)
    }

    @Test fun formDslRejectsMistakes() {
        assertFailsWith<IllegalArgumentException> { form { text("a"); text("a") } }
        assertFailsWith<IllegalArgumentException> { form { text("1bad") } }
        assertFailsWith<IllegalArgumentException> { form { display("img", image = "http://x/a.png") } }
        assertFailsWith<IllegalArgumentException> { form { list("xs") {} } }
        assertFailsWith<IllegalArgumentException> { form {} }
        assertFailsWith<IllegalArgumentException> { DeviceAuth("ds_sk_secret", InMemoryTokenStore()) }
        assertFailsWith<IllegalArgumentException> { DeskShuttleConfig() }
    }

    @Test fun createSendsBodyAndToken() = runTest {
        val rec = Recorder()
        val ds = sdk(DeskShuttleConfig(tokens = { "ds_ut_A" }, baseUrl = "https://ds.example/deskshuttle"), rec) { _, _ ->
            json(task("pending", openUrl = "https://ds.example/deskshuttle/e/$id#k=abc"), HttpStatusCode.Created)
        }
        val t = ds.create(EditRequest("Ep 3", storyboard, buildJsonObject { put("title", "x") }, target = "ep:3", lang = "ko", ttlHours = 2))
        assertEquals(TaskStatus.PENDING, t.status)
        assertTrue(t.status.isOpen)
        val req = rec.calls.single()
        assertEquals(HttpMethod.Post, req.method)
        assertEquals("https://ds.example/deskshuttle/v1/me/tasks", req.url.toString())
        assertEquals("Bearer ds_ut_A", req.headers[HttpHeaders.Authorization])
        assertTrue(req.headers["X-DeskShuttle-SDK"]!!.startsWith("kmp/"))
        val body = Json.parseToJsonElement(rec.bodies.single()).jsonObject
        assertEquals("ep:3", body["target"]!!.jsonPrimitive.content)
        assertEquals("ko", body["lang"]!!.jsonPrimitive.content)
        assertEquals("2", body["ttlHours"]!!.jsonPrimitive.content)
        assertEquals(storyboard.json, body["form"])
        assertTrue(t.shareText()!!.contains("#k=abc"))
        assertTrue(t.shareText("en")!!.startsWith("Open this link"))
    }

    @Test fun refreshesTokenOnceOn401() = runTest {
        val rec = Recorder()
        val asked = mutableListOf<Boolean>()
        val ds = sdk(DeskShuttleConfig(tokens = { r -> asked += r; if (r) "ds_ut_NEW" else "ds_ut_OLD" }), rec) { req, _ ->
            if (req.headers[HttpHeaders.Authorization] == "Bearer ds_ut_OLD") json("""{"code":"AUTH_REQUIRED","message":"x"}""", HttpStatusCode.Unauthorized)
            else json(task("opened"))
        }
        assertEquals(TaskStatus.OPENED, ds.get(id).status)
        assertEquals(TaskStatus.OPENED, ds.get(id).status)
        assertEquals(listOf(false, true), asked)   // 두 번째 get 은 지켜 둔 새 토큰

        val ds2 = sdk(DeskShuttleConfig(tokens = { "ds_ut_BAD" }), Recorder()) { _, _ -> json("""{"code":"AUTH_REQUIRED","message":"x"}""", HttpStatusCode.Unauthorized) }
        val e = assertFailsWith<DeskShuttleException> { ds2.get(id) }
        assertEquals(401, e.status); assertEquals(DeskShuttleException.AUTH_REQUIRED, e.code)
    }

    @Test fun deviceAuthRegistersOnceAndAgainWhenRejected() = runTest {
        val rec = Recorder()
        val store = InMemoryTokenStore()
        var issued = 0
        var revoked = false
        val ds = sdk(DeskShuttleConfig(device = DeviceAuth("ds_pk_PUB", store)), rec) { req, _ ->
            when {
                req.url.encodedPath.endsWith("/v1/devices") -> {
                    assertEquals("Bearer ds_pk_PUB", req.headers[HttpHeaders.Authorization])
                    json("""{"token":"ds_ut_DEV${++issued}"}""", HttpStatusCode.Created)
                }
                revoked && req.headers[HttpHeaders.Authorization] == "Bearer ds_ut_DEV1" -> json("{}", HttpStatusCode.Unauthorized)
                else -> json("[]")
            }
        }
        assertEquals(emptyList(), ds.active())
        assertEquals(emptyList(), ds.active())
        assertEquals("ds_ut_DEV1", store.load())
        assertEquals(1, issued)
        assertTrue(rec.bodies.first().contains("\"platform\""))
        revoked = true
        ds.active()
        assertEquals("ds_ut_DEV2", store.load())
        assertEquals(2, issued)
    }

    @Test fun errorsCarryServerCode() = runTest {
        val ds = sdk(DeskShuttleConfig(tokens = { "t" }), Recorder()) { _, _ ->
            json("""{"code":"PLAN_LIMIT","message":"Monthly task limit reached (100)"}""", HttpStatusCode.TooManyRequests)
        }
        val e = assertFailsWith<DeskShuttleException> { ds.create(EditRequest("x", storyboard)) }
        assertEquals(429, e.status); assertEquals(DeskShuttleException.PLAN_LIMIT, e.code)
        assertFailsWith<IllegalArgumentException> { ds.get("../admin") }
    }

    @Test fun watchFollowsUntilDoneAndKeepsLink() = runTest {
        val states = listOf("pending", "pending", "!500", "opened", "opened", "completed")
        val ds = sdk(DeskShuttleConfig(tokens = { "t" }), Recorder()) { _, n ->
            val s = states[(n - 1).coerceAtMost(states.lastIndex)]
            if (s == "!500") json("""{"code":"SERVER","message":"x"}""", HttpStatusCode.BadGateway)
            else json(task(s, result = if (s == "completed") """{"title":"done"}""" else null))
        }
        val initial = DeskShuttle.JSON.decodeFromString(EditTask.serializer(), task("pending", openUrl = "https://x/e/$id#k=1"))
        val seen = ds.watch(id, 1.milliseconds, initial).toList()
        assertEquals(listOf(TaskStatus.PENDING, TaskStatus.OPENED, TaskStatus.COMPLETED), seen.map { it.status })
        assertTrue(seen.all { it.openUrl == "https://x/e/$id#k=1" })
        assertEquals("done", seen.last().result!!["title"]!!.jsonPrimitive.content)
    }

    @Test fun watchStopsOnClientError() = runTest {
        val ds = sdk(DeskShuttleConfig(tokens = { "t" }), Recorder()) { _, _ -> json("""{"code":"NOT_FOUND","message":"Not found"}""", HttpStatusCode.NotFound) }
        val e = assertFailsWith<DeskShuttleException> { ds.awaitResult(id, 1.milliseconds) }
        assertEquals("NOT_FOUND", e.code)
    }

    @Test fun unknownStatusIsTolerated() {
        assertEquals(TaskStatus.UNKNOWN, TaskStatus.of("archived"))
        assertEquals(TaskStatus.EXPIRED, TaskStatus.of("expired"))
        assertTrue(TaskStatus.DELIVERED.isFinal)
        assertNull(DeskShuttle.JSON.decodeFromString(EditTask.serializer(), task("opened")).shareText())
        assertTrue(deviceLanguage().isNotEmpty())
        @Suppress("UNUSED_VARIABLE") val unused: JsonObject? = null
    }
}
