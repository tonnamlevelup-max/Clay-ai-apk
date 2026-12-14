package app.clay

import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class ChatRequest(
    val model: String,
    val provider: Provider,
    val apiKey: String,
    val system: String,
    val messages: List<ChatMessage>,
    val maxTokens: Int,
    val showThinking: Boolean,
    val webSearch: Boolean = false,
)

sealed class StreamEvent {
    data class Text(val text: String) : StreamEvent()
    data class Thinking(val text: String) : StreamEvent()
    data class Searching(val query: String) : StreamEvent()
    data class Sources(val links: List<SourceLink>) : StreamEvent()
}

class AIError(message: String) : Exception(message) {
    companion object {
        fun missingKey(p: Provider) = AIError(trf("ยังไม่ได้ใส่ API key ของ %@ ไปที่ ตั้งค่า เพื่อใส่ key ก่อนนะครับ", p.company))
        fun http(code: Int, message: String) = AIError(
            when (code) {
                401, 403 -> trf("API key ไม่ถูกต้องหรือไม่มีสิทธิ์ (%@)\n%@", code, message)
                429 -> trf("ใช้งานเกินโควตาหรือส่งถี่เกินไป ลองใหม่อีกครั้งภายหลัง (429)\n%@", message)
                503, 529 -> trf("เซิร์ฟเวอร์ไม่ว่างชั่วคราว ลองใหม่อีกครั้ง (%@)\n%@", code, message)
                else -> trf("เกิดข้อผิดพลาด (%@)\n%@", code, message)
            }
        )
    }
}

object AIService {
    val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(10, TimeUnit.MINUTES)
        .writeTimeout(2, TimeUnit.MINUTES)
        .build()

    private val JSON_TYPE = "application/json".toMediaType()

    fun stream(req: ChatRequest): Flow<StreamEvent> = flow {
        if (req.apiKey.isEmpty()) throw AIError.missingKey(req.provider)
        val call = http.newCall(buildRequest(req))
        val response = call.execute()
        try {
            if (response.code != 200) {
                val body = response.body?.string()?.take(4000) ?: ""
                throw AIError.http(response.code, extractError(body))
            }
            val source = response.body?.source() ?: return@flow
            val seenQueries = HashSet<String>()
            val anthropic = AnthropicParser()
            while (true) {
                currentCoroutineContext().ensureActive()
                val line = source.readUtf8Line() ?: break
                if (!line.startsWith("data:")) continue
                val payload = line.substring(5).trim()
                if (payload.isEmpty() || payload == "[DONE]") continue
                val json = try { JSONObject(payload) } catch (e: Exception) { continue }
                val events = when (req.provider) {
                    Provider.ANTHROPIC -> anthropic.parse(json)
                    Provider.GROQ -> parseOpenAI(json)
                    Provider.GEMINI -> parseGemini(json).filter { e -> e !is StreamEvent.Searching || seenQueries.add(e.query) }
                }
                for (e in events) emit(e)
            }
        } finally {
            response.close()
            call.cancel()
        }
    }.flowOn(Dispatchers.IO)

    suspend fun complete(req: ChatRequest): String {
        val sb = StringBuilder()
        stream(req).collect { if (it is StreamEvent.Text) sb.append(it.text) }
        return sb.toString()
    }

    /** Checks a key by listing models (free). */
    suspend fun validateKey(provider: Provider, key: String) = withContext(Dispatchers.IO) {
        val b = Request.Builder()
        when (provider) {
            Provider.ANTHROPIC -> b.url("https://api.anthropic.com/v1/models?limit=1").header("x-api-key", key).header("anthropic-version", "2023-06-01")
            Provider.GEMINI -> b.url("https://generativelanguage.googleapis.com/v1beta/models?pageSize=1").header("x-goog-api-key", key)
            Provider.GROQ -> b.url("https://api.groq.com/openai/v1/models").header("Authorization", "Bearer $key")
        }
        val response = try { http.newCall(b.build()).execute() } catch (e: Exception) {
            throw AIError(tr("เชื่อมต่ออินเทอร์เน็ตไม่ได้ ลองตรวจสอบสัญญาณแล้วลองใหม่"))
        }
        response.use {
            if (it.code != 200) {
                val body = it.body?.string() ?: ""
                if (it.code in listOf(400, 401, 403)) throw AIError(trf("key นี้ใช้ไม่ได้ ลองคัดลอกใหม่อีกครั้ง\n(%@)", extractError(body)))
                throw AIError.http(it.code, extractError(body))
            }
        }
    }

    suspend fun listGroqModels(key: String): List<String> = withContext(Dispatchers.IO) {
        val r = Request.Builder().url("https://api.groq.com/openai/v1/models").header("Authorization", "Bearer $key").build()
        http.newCall(r).execute().use { resp ->
            if (resp.code != 200) throw AIError.http(resp.code, extractError(resp.body?.string() ?: ""))
            val data = JSONObject(resp.body?.string() ?: "{}").optJSONArray("data") ?: JSONArray()
            val skip = listOf("whisper", "tts", "guard", "embed", "orpheus", "playai")
            (0 until data.length()).mapNotNull { data.optJSONObject(it)?.optString("id") }
                .filter { id -> skip.none { id.lowercase().contains(it) } }.sorted()
        }
    }

    // MARK: Requests

    private fun buildRequest(req: ChatRequest): Request {
        val system = req.system.trim()
        return when (req.provider) {
            Provider.ANTHROPIC -> {
                val body = JSONObject()
                    .put("model", req.model)
                    .put("max_tokens", req.maxTokens)
                    .put("stream", true)
                    .put("messages", anthropicMessages(req.messages))
                if (system.isNotEmpty()) body.put("system", system)
                if (req.showThinking) body.put("thinking", JSONObject().put("type", "adaptive").put("display", "summarized"))
                if (req.webSearch) body.put("tools", JSONArray().put(JSONObject().put("type", "web_search_20250305").put("name", "web_search").put("max_uses", 5)))
                Request.Builder().url("https://api.anthropic.com/v1/messages")
                    .header("x-api-key", req.apiKey).header("anthropic-version", "2023-06-01")
                    .post(body.toString().toRequestBody(JSON_TYPE)).build()
            }
            Provider.GROQ -> {
                val messages = JSONArray()
                if (system.isNotEmpty()) messages.put(JSONObject().put("role", "system").put("content", system))
                for (m in openAIMessages(req.messages)) messages.put(m)
                val body = JSONObject().put("model", req.model).put("messages", messages).put("stream", true)
                    .put("max_completion_tokens", minOf(req.maxTokens, 32000))
                Request.Builder().url("https://api.groq.com/openai/v1/chat/completions")
                    .header("Authorization", "Bearer ${req.apiKey}")
                    .post(body.toString().toRequestBody(JSON_TYPE)).build()
            }
            Provider.GEMINI -> {
                val gen = JSONObject().put("maxOutputTokens", req.maxTokens)
                if (req.showThinking) gen.put("thinkingConfig", JSONObject().put("includeThoughts", true))
                val body = JSONObject().put("contents", geminiContents(req.messages)).put("generationConfig", gen)
                if (system.isNotEmpty()) body.put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
                if (req.webSearch) body.put("tools", JSONArray().put(JSONObject().put("google_search", JSONObject())))
                Request.Builder()
                    .url("https://generativelanguage.googleapis.com/v1beta/models/${req.model}:streamGenerateContent?alt=sse")
                    .header("x-goog-api-key", req.apiKey)
                    .post(body.toString().toRequestBody(JSON_TYPE)).build()
            }
        }
    }

    private fun b64(bytes: ByteArray) = Base64.encodeToString(bytes, Base64.NO_WRAP)

    private fun fileText(f: FileAttachment): String? {
        val text = FileStore.text(f) ?: return null
        if (CsvAnalyzer.isTable(f.displayName)) {
            CsvAnalyzer.summary(text, f.displayName)?.let { return it + "\n--- Raw file content ---\n" + text }
        }
        return text
    }

    private fun geminiContents(messages: List<ChatMessage>): JSONArray {
        val out = JSONArray()
        var lastRole = ""
        var lastParts: JSONArray? = null
        for (m in messages) {
            val parts = JSONArray()
            for (img in m.images) ImageStore.data(img)?.let {
                parts.put(JSONObject().put("inlineData", JSONObject().put("mimeType", img.mediaType).put("data", b64(it))))
            }
            for (f in m.files) {
                if (f.isPdf) FileStore.data(f)?.let { parts.put(JSONObject().put("inlineData", JSONObject().put("mimeType", "application/pdf").put("data", b64(it)))) }
                else if (f.isText) fileText(f)?.takeIf { it.isNotEmpty() }?.let { parts.put(JSONObject().put("text", "File: ${f.displayName}\n```\n$it\n```")) }
            }
            val text = m.text.trim()
            if (text.isNotEmpty()) parts.put(JSONObject().put("text", text))
            if (parts.length() == 0) continue
            val role = if (m.role == Role.USER) "user" else "model"
            if (role == lastRole && lastParts != null) {
                for (i in 0 until parts.length()) lastParts.put(parts.get(i))
            } else {
                out.put(JSONObject().put("role", role).put("parts", parts))
                lastRole = role
                lastParts = parts
            }
        }
        return out
    }

    private fun anthropicMessages(messages: List<ChatMessage>): JSONArray {
        val out = JSONArray()
        var lastRole = ""
        var lastContent: JSONArray? = null
        for (m in messages) {
            val content = JSONArray()
            for (img in m.images) ImageStore.data(img)?.let {
                content.put(JSONObject().put("type", "image").put("source", JSONObject().put("type", "base64").put("media_type", img.mediaType).put("data", b64(it))))
            }
            for (f in m.files) {
                if (f.isPdf) FileStore.data(f)?.let {
                    content.put(JSONObject().put("type", "document").put("title", f.displayName)
                        .put("source", JSONObject().put("type", "base64").put("media_type", "application/pdf").put("data", b64(it))))
                } else if (f.isText) fileText(f)?.takeIf { it.isNotEmpty() }?.let {
                    content.put(JSONObject().put("type", "document").put("title", f.displayName)
                        .put("source", JSONObject().put("type", "text").put("media_type", "text/plain").put("data", it)))
                }
            }
            val text = m.text.trim()
            if (text.isNotEmpty()) content.put(JSONObject().put("type", "text").put("text", text))
            if (content.length() == 0) continue
            val role = if (m.role == Role.USER) "user" else "assistant"
            if (role == lastRole && lastContent != null) {
                for (i in 0 until content.length()) lastContent.put(content.get(i))
            } else {
                out.put(JSONObject().put("role", role).put("content", content))
                lastRole = role
                lastContent = content
            }
        }
        return out
    }

    private fun openAIMessages(messages: List<ChatMessage>): List<JSONObject> {
        val out = ArrayList<JSONObject>()
        for (m in messages) {
            var text = m.text.trim()
            for (f in m.files) {
                if (f.isText) fileText(f)?.takeIf { it.isNotEmpty() }?.let { text = "File: ${f.displayName}\n```\n$it\n```\n\n$text" }
                else if (f.isPdf) text = "[Attached PDF \"${f.displayName}\" — not readable by this model]\n$text"
            }
            if (m.images.isNotEmpty()) text = "[${m.images.size} image(s) attached — not visible to this model]\n$text"
            if (text.isEmpty()) continue
            val role = if (m.role == Role.USER) "user" else "assistant"
            val last = out.lastOrNull()
            if (last != null && last.optString("role") == role) {
                last.put("content", last.optString("content") + "\n\n" + text)
            } else {
                out.add(JSONObject().put("role", role).put("content", text))
            }
        }
        return out
    }

    // MARK: Parsing

    private fun parseOpenAI(json: JSONObject): List<StreamEvent> {
        json.optJSONObject("error")?.let { throw AIError(it.optString("message", tr("เกิดข้อผิดพลาดจากเซิร์ฟเวอร์"))) }
        val delta = json.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("delta") ?: return emptyList()
        val events = ArrayList<StreamEvent>()
        val reasoning = delta.optString("reasoning", "").ifEmpty { delta.optString("reasoning_content", "") }
        if (reasoning.isNotEmpty() && reasoning != "null") events.add(StreamEvent.Thinking(reasoning))
        if (!delta.isNull("content")) {
            val t = delta.optString("content", "")
            if (t.isNotEmpty()) events.add(StreamEvent.Text(t))
        }
        return events
    }

    private fun parseGemini(json: JSONObject): List<StreamEvent> {
        json.optJSONObject("error")?.let { throw AIError(it.optString("message", tr("เกิดข้อผิดพลาดจากเซิร์ฟเวอร์"))) }
        val first = json.optJSONArray("candidates")?.optJSONObject(0) ?: return emptyList()
        val events = ArrayList<StreamEvent>()
        first.optJSONObject("groundingMetadata")?.let { g ->
            g.optJSONArray("webSearchQueries")?.let { q -> for (i in 0 until q.length()) q.optString(i).takeIf { it.isNotEmpty() }?.let { events.add(StreamEvent.Searching(it)) } }
            g.optJSONArray("groundingChunks")?.let { chunks ->
                val links = (0 until chunks.length()).mapNotNull { i ->
                    val web = chunks.optJSONObject(i)?.optJSONObject("web") ?: return@mapNotNull null
                    val uri = web.optString("uri").takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                    SourceLink(web.optString("title", uri), uri)
                }
                if (links.isNotEmpty()) events.add(StreamEvent.Sources(links))
            }
        }
        val parts = first.optJSONObject("content")?.optJSONArray("parts")
        if (parts != null) {
            for (i in 0 until parts.length()) {
                val p = parts.optJSONObject(i) ?: continue
                if (!p.has("text")) continue
                val t = p.optString("text")
                if (p.optBoolean("thought", false)) events.add(StreamEvent.Thinking(t)) else events.add(StreamEvent.Text(t))
            }
        }
        return events
    }

    private class AnthropicParser {
        fun parse(json: JSONObject): List<StreamEvent> {
            when (json.optString("type")) {
                "error" -> throw AIError(json.optJSONObject("error")?.optString("message") ?: "error")
                "content_block_delta" -> {
                    val d = json.optJSONObject("delta") ?: return emptyList()
                    return when (d.optString("type")) {
                        "text_delta" -> listOf(StreamEvent.Text(d.optString("text")))
                        "thinking_delta" -> listOf(StreamEvent.Thinking(d.optString("thinking")))
                        else -> emptyList()
                    }
                }
            }
            return emptyList()
        }
    }

    fun extractError(body: String): String = try {
        JSONObject(body).optJSONObject("error")?.optString("message") ?: body.take(300)
    } catch (e: Exception) { body.take(300) }
}
