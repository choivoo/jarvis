package com.itachi.mobile.nexus

import com.itachi.mobile.core.Command
import com.itachi.mobile.core.PlanJson
import com.itachi.mobile.core.StepResult
import com.itachi.mobile.core.Capability
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

interface AiProvider {
    suspend fun ask(question: String): StepResult
    /** Steps the model suggested with its last answer. Reading them clears them. */
    fun takeProposal(): List<Command>
}

/**
 * Google AI Studio over REST with the owner's own key. Sends the question and this session's earlier
 * questions and answers. Memory, screen text and task history are never attached.
 */
class GeminiProvider(
    private val key: () -> String?,
    private val model: suspend () -> String,
    private val takeQuota: suspend () -> Boolean,
    private val baseUrl: String = "https://generativelanguage.googleapis.com/v1beta",
) : AiProvider {
    private val history = ArrayDeque<Pair<String, String>>()
    @Volatile private var proposal: List<Command> = emptyList()

    override fun takeProposal(): List<Command> = proposal.also { proposal = emptyList() }
    fun clearHistory() = history.clear()

    class ApiException(val code: Int, message: String) : IOException(message)

    /** Models this key may use for text generation, straight from the API. */
    suspend fun listModels(): List<String> = withContext(Dispatchers.IO) {
        val root = PlanJson.parseToJsonElement(request("$baseUrl/models?pageSize=200", null)).jsonObject
        root["models"]?.jsonArray.orEmpty().map { it.jsonObject }
            .filter { m -> m["supportedGenerationMethods"]?.jsonArray.orEmpty().any { it.jsonPrimitive.contentOrNull == "generateContent" } }
            .mapNotNull { it["name"]?.jsonPrimitive?.contentOrNull?.removePrefix("models/") }
    }

    override suspend fun ask(question: String): StepResult {
        proposal = emptyList()
        val m = model()
        if (key() == null || m.isBlank()) return StepResult.Blocked("AI 연결이 설정되지 않았습니다.", Capability.CLOUD)
        if (!takeQuota()) return StepResult.Blocked("오늘 정한 AI 요청 횟수를 모두 썼습니다. 제어 탭에서 한도를 바꿀 수 있습니다.")
        return try {
            val raw = withContext(Dispatchers.IO) { request("$baseUrl/models/$m:generateContent", body(question).toString()) }
            val text = PlanJson.parseToJsonElement(raw).jsonObject["candidates"]?.jsonArray?.firstOrNull()?.jsonObject
                ?.get("content")?.jsonObject?.get("parts")?.jsonArray.orEmpty()
                .mapNotNull { it.jsonObject["text"]?.jsonPrimitive?.contentOrNull }.joinToString("")
            if (text.isBlank()) return StepResult.Failed("AI가 빈 응답을 보냈습니다. 안전 필터에 걸렸을 수 있습니다.")
            val (reply, steps) = parseAnswer(text)
            history.addLast(question to reply); while (history.size > 6) history.removeFirst()
            proposal = steps
            StepResult.Verified(reply, "모델 $m 응답 수신 (${raw.length}바이트). 내용의 사실 여부는 확인하지 않음")
        } catch (e: ApiException) {
            StepResult.Failed(
                when (e.code) {
                    400, 401, 403 -> "API 키 또는 모델 권한이 거부되었습니다 (${e.code})."
                    404 -> "모델 '$m'을(를) 사용할 수 없습니다. 제어 탭에서 다시 골라 주세요."
                    429 -> "AI 사용량 한도에 도달했습니다. 자동으로 유료 사용으로 넘어가지 않습니다."
                    else -> "AI 서비스 오류입니다 (${e.code})."
                }
            )
        } catch (_: IOException) {
            StepResult.Failed("네트워크에 연결할 수 없습니다. 앱 열기, 기억, 할 일, 알림은 오프라인에서도 됩니다.")
        }
    }

    private fun body(question: String): JsonObject = buildJsonObject {
        putJsonObject("systemInstruction") { putJsonArray("parts") { addJsonObject { put("text", SYSTEM) } } }
        putJsonArray("contents") {
            history.forEach { (q, a) -> add(turn("user", q)); add(turn("model", a)) }
            add(turn("user", question))
        }
        putJsonObject("generationConfig") { put("responseMimeType", "application/json") }
    }

    private fun turn(role: String, text: String) = buildJsonObject {
        put("role", role); putJsonArray("parts") { addJsonObject { put("text", text) } }
    }

    private fun request(url: String, body: String?): String {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 10_000; c.readTimeout = 35_000; c.instanceFollowRedirects = false
            // In a header, so the key never appears in a URL or an error message.
            c.setRequestProperty("x-goog-api-key", key().orEmpty())
            if (body != null) {
                c.requestMethod = "POST"; c.doOutput = true
                c.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                c.outputStream.use { it.write(body.toByteArray()) }
            }
            if (c.responseCode != 200) throw ApiException(c.responseCode, "HTTP ${c.responseCode}")
            return c.inputStream.use { it.readBytes().decodeToString() }
        } finally { c.disconnect() }
    }

    companion object {
        /** Unknown or malformed steps are dropped one by one; they can never become a different step. */
        fun parseAnswer(text: String): Pair<String, List<Command>> {
            val clean = text.trim().removePrefix("```json").removePrefix("```").removeSuffix("```").trim()
            val o = runCatching { PlanJson.parseToJsonElement(clean).jsonObject }.getOrNull() ?: return text.trim() to emptyList()
            val reply = runCatching { o["reply"]?.jsonPrimitive?.contentOrNull }.getOrNull() ?: return text.trim() to emptyList()
            val steps = (o["actions"] as? JsonArray).orEmpty().mapNotNull { runCatching { PlanJson.decodeFromJsonElement<Command>(it) }.getOrNull() }
            return reply to steps.filter { it !is Command.Ask }.take(8)
        }

        private val SYSTEM = """
            You are ITACHI, a calm, brief assistant on the owner's Android phone. Answer in the owner's language, Korean by default.
            Reply with one JSON object: {"reply": string, "actions": array}. "reply" is spoken aloud: plain sentences, no markdown.
            Use "actions" only when the owner asked for something to be done on the phone; otherwise []. The owner must approve every action, so never say it is already done.
            Allowed actions: {"tool":"launch_app","name":string} {"tool":"open_url","url":string} {"tool":"web_search","query":string}
            {"tool":"add_todo","title":string,"dueAt":epochMillis|null} {"tool":"remind","text":string,"at":epochMillis}
            {"tool":"remember","text":string,"kind":"FACT"|"PREFERENCE"|"NOTE"|"COMMITMENT"} {"tool":"share_draft","text":string}
            {"tool":"copy","text":string} {"tool":"focus","minutes":int} {"tool":"scroll","down":bool} {"tool":"tap","label":string} {"tool":"type_text","text":string}
            If you do not know something or cannot see it, say so.
        """.trimIndent()
    }
}
