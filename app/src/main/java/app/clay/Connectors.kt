package app.clay

import android.net.Uri
import android.util.Base64
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.runtime.mutableStateListOf
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import okhttp3.FormBody
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom

@Serializable
data class MCPTool(val name: String, val description: String = "", val params: List<String> = emptyList(), val readOnly: Boolean = false)

@Serializable
data class Connector(
    val id: String = newId(),
    val name: String,
    val icon: String = "extension",
    val url: String,
    val auth: String = "none",            // none | token | oauth
    val enabled: Boolean = true,
    val askBeforeChanges: Boolean = true,
    val tools: List<MCPTool> = emptyList(),
    val lastError: String? = null,
    val presetId: String? = null,
) {
    val isConnected: Boolean get() = tools.isNotEmpty()
    val secretKey: String get() = "connector.$id"
}

data class ConnectorPreset(
    val id: String, val name: String, val icon: String, val url: String, val auth: String,
    val blurb: String, val howTo: String, val urlEditable: Boolean = false,
) {
    companion object {
        val all: List<ConnectorPreset> get() = listOf(
            ConnectorPreset("notion", "Notion", "notion", "https://mcp.notion.com/mcp", "oauth",
                tr("ค้นหา อ่าน และสร้างหน้าใน Notion"), tr("กด \"เชื่อมต่อ\" แล้วล็อกอิน Notion ในหน้าที่เปิดขึ้น")),
            ConnectorPreset("linear", "Linear", "linear", "https://mcp.linear.app/mcp", "oauth",
                tr("ดูและสร้าง issue / โปรเจกต์ใน Linear"), tr("กด \"เชื่อมต่อ\" แล้วล็อกอิน Linear ในหน้าที่เปิดขึ้น")),
            ConnectorPreset("github", "GitHub", "github", "https://api.githubcopilot.com/mcp/", "token",
                tr("ดู repo, issue, pull request และโค้ดใน GitHub"),
                "github.com → Settings → Developer settings → Personal access tokens → Generate new token → " + tr("วาง token ที่นี่")),
            ConnectorPreset("homeassistant", "Home Assistant", "home", "http://homeassistant.local:8123/api/mcp", "token",
                tr("สั่งไฟ แอร์ และอุปกรณ์ในบ้าน"),
                "Home Assistant → Settings → Integrations → Model Context Protocol Server; Profile → Security → Long-lived access token", urlEditable = true),
            ConnectorPreset("zapier", "Zapier", "bolt", "", "none",
                tr("เชื่อมแอปอื่นอีกหลายพันแอปผ่าน Zapier"), "mcp.zapier.com → New MCP server → copy the Server URL", urlEditable = true),
        )
    }
}

@Serializable
data class OAuthTokens(
    val accessToken: String,
    val refreshToken: String? = null,
    val expiresAt: Long,
    val clientId: String? = null,
    val clientSecret: String? = null,
    val tokenEndpoint: String? = null,
    val resource: String? = null,
) {
    val isExpired: Boolean get() = System.currentTimeMillis() >= expiresAt
    fun save(key: String) = Secrets.set(key, ClayJson.encodeToString(serializer(), this))
    companion object {
        fun load(key: String): OAuthTokens? = Secrets.get(key).takeIf { it.isNotEmpty() }?.let {
            try { ClayJson.decodeFromString(serializer(), it) } catch (e: Exception) { null }
        }
    }
}

class MCPException(message: String, val needsSignIn: Boolean = false) : Exception(message)

object ConnectorManager {
    const val PROTOCOL_VERSION = "2025-06-18"
    private const val PREF_KEY = "connectors.v1"
    val connectors = mutableStateListOf<Connector>()
    val busy = mutableStateListOf<String>()

    private data class Session(val id: String?, val version: String)
    private val sessions = HashMap<String, Session>()
    private var nextId = 1
    private var pendingRedirect: CompletableDeferred<Uri>? = null
    private val json = "application/json".toMediaType()

    fun init() {
        val raw = AppSettings.prefs.getString(PREF_KEY, null) ?: return
        try { connectors.addAll(ClayJson.decodeFromString(ListSerializer(Connector.serializer()), raw)) } catch (e: Exception) { }
    }

    private fun save() {
        AppSettings.prefs.edit().putString(PREF_KEY, ClayJson.encodeToString(ListSerializer(Connector.serializer()), connectors.toList())).apply()
    }

    val active: List<Connector> get() = connectors.filter { it.enabled && it.isConnected }

    fun connector(name: String): Connector? {
        val n = name.lowercase().trim()
        return active.firstOrNull { it.name.lowercase() == n } ?: active.firstOrNull { it.name.lowercase().contains(n) || n.contains(it.name.lowercase()) }
    }

    fun byId(id: String) = connectors.firstOrNull { it.id == id }

    fun update(c: Connector) {
        val i = connectors.indexOfFirst { it.id == c.id }
        if (i >= 0) connectors[i] = c else connectors.add(c)
        save()
    }

    fun remove(c: Connector) {
        connectors.removeAll { it.id == c.id }
        sessions.remove(c.id)
        Secrets.set(c.secretKey, "")
        save()
    }

    /** The browser came back to clay://oauth?… */
    fun handleRedirect(uri: Uri) {
        pendingRedirect?.complete(uri)
        pendingRedirect = null
    }

    suspend fun connect(connector: Connector, token: String? = null) {
        var c = connector
        busy.add(c.id)
        try {
            if (token != null) Secrets.set(c.secretKey, token.trim())
            sessions.remove(c.id)
            if (c.auth == "oauth" && OAuthTokens.load(c.secretKey) == null) signIn(c)
            c = c.copy(tools = listTools(c), lastError = null)
        } catch (e: Exception) {
            c = c.copy(lastError = e.message)
        } finally {
            busy.remove(c.id)
        }
        update(c)
    }

    fun disconnect(c: Connector) {
        sessions.remove(c.id)
        Secrets.set(c.secretKey, "")
        update(c.copy(tools = emptyList(), lastError = null))
    }

    // MARK: JSON-RPC over Streamable HTTP

    private suspend fun authorization(c: Connector): String? = when (c.auth) {
        "token" -> Secrets.get(c.secretKey).takeIf { it.isNotEmpty() }?.let { "Bearer $it" }
        "oauth" -> {
            var t = OAuthTokens.load(c.secretKey) ?: throw MCPException(tr("ต้องเชื่อมต่อ (ล็อกอิน) ใหม่"), true)
            if (t.isExpired) { t = refresh(t); t.save(c.secretKey) }
            "Bearer ${t.accessToken}"
        }
        else -> null
    }

    private suspend fun post(c: Connector, body: JSONObject, session: Session?): Triple<Int, String, Response> {
        val auth = authorization(c)
        return withContext(Dispatchers.IO) {
            val b = Request.Builder().url(c.url)
                .header("Accept", "application/json, text/event-stream")
                .post(body.toString().toRequestBody(json))
            session?.let { s -> b.header("MCP-Protocol-Version", s.version); s.id?.let { b.header("Mcp-Session-Id", it) } }
            auth?.let { b.header("Authorization", it) }
            val r = AIService.http.newCall(b.build()).execute()
            val text = r.body?.string() ?: ""
            r.close()
            Triple(r.code, text, r)
        }
    }

    private fun decode(text: String, contentType: String, id: Int): JSONObject {
        val candidates = ArrayList<JSONObject>()
        if (contentType.contains("event-stream")) {
            val buf = StringBuilder()
            for (line in text.split("\n")) {
                if (line.startsWith("data:")) buf.append(line.removePrefix("data:").trim())
                else if (line.isBlank() && buf.isNotEmpty()) {
                    try { candidates.add(JSONObject(buf.toString())) } catch (e: Exception) { }
                    buf.clear()
                }
            }
            if (buf.isNotEmpty()) try { candidates.add(JSONObject(buf.toString())) } catch (e: Exception) { }
        } else {
            try { candidates.add(JSONObject(text)) } catch (e: Exception) {
                try { val a = JSONArray(text); for (i in 0 until a.length()) candidates.add(a.getJSONObject(i)) } catch (e2: Exception) { }
            }
        }
        val reply = candidates.firstOrNull { it.optInt("id", -1) == id } ?: candidates.lastOrNull()
            ?: throw MCPException(tr("เซิร์ฟเวอร์ตอบกลับในรูปแบบที่อ่านไม่ได้"))
        reply.optJSONObject("error")?.let { throw MCPException(it.optString("message", "error")) }
        return reply.optJSONObject("result") ?: JSONObject()
    }

    private suspend fun ensureSession(c: Connector): Session {
        sessions[c.id]?.let { return it }
        val id = nextId++
        val body = JSONObject().put("jsonrpc", "2.0").put("id", id).put("method", "initialize").put("params", JSONObject()
            .put("protocolVersion", PROTOCOL_VERSION).put("capabilities", JSONObject())
            .put("clientInfo", JSONObject().put("name", "Clay").put("version", "9.2")))
        val (code, text, r) = post(c, body, null)
        if (code == 401) throw MCPException(tr("ต้องเชื่อมต่อ (ล็อกอิน) ใหม่"), true)
        if (code !in 200..299) throw MCPException("HTTP $code: ${text.take(200)}")
        val result = decode(text, r.header("Content-Type")?.lowercase() ?: "", id)
        val s = Session(r.header("Mcp-Session-Id"), result.optString("protocolVersion", PROTOCOL_VERSION))
        sessions[c.id] = s
        try { post(c, JSONObject().put("jsonrpc", "2.0").put("method", "notifications/initialized"), s) } catch (e: Exception) { }
        return s
    }

    private suspend fun rpc(c: Connector, method: String, params: JSONObject, retry: Boolean = true): JSONObject {
        val s = ensureSession(c)
        val id = nextId++
        val (code, text, r) = post(c, JSONObject().put("jsonrpc", "2.0").put("id", id).put("method", method).put("params", params), s)
        if (code == 404 && retry && s.id != null) { sessions.remove(c.id); return rpc(c, method, params, false) }
        if (code == 401) {
            val t = OAuthTokens.load(c.secretKey)
            if (retry && c.auth == "oauth" && t?.refreshToken != null) {
                t.copy(expiresAt = 0).save(c.secretKey)
                sessions.remove(c.id)
                return rpc(c, method, params, false)
            }
            throw MCPException(tr("ต้องเชื่อมต่อ (ล็อกอิน) ใหม่"), true)
        }
        if (code !in 200..299) throw MCPException("HTTP $code: ${text.take(200)}")
        return decode(text, r.header("Content-Type")?.lowercase() ?: "", id)
    }

    suspend fun listTools(c: Connector): List<MCPTool> {
        val tools = ArrayList<MCPTool>()
        var cursor: String? = null
        do {
            val params = JSONObject()
            cursor?.let { params.put("cursor", it) }
            val result = rpc(c, "tools/list", params)
            val arr = result.optJSONArray("tools") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val t = arr.getJSONObject(i)
                val name = t.optString("name")
                if (name.isEmpty()) continue
                val schema = t.optJSONObject("inputSchema") ?: JSONObject()
                val props = schema.optJSONObject("properties")?.keys()?.asSequence()?.toList()?.sorted() ?: emptyList()
                val req = schema.optJSONArray("required")?.let { a -> (0 until a.length()).map { a.getString(it) }.toSet() } ?: emptySet()
                tools.add(MCPTool(name, t.optString("description").replace("\n", " "),
                    props.map { if (it in req) "$it*" else it },
                    t.optJSONObject("annotations")?.optBoolean("readOnlyHint", false) ?: false))
            }
            cursor = result.optString("nextCursor").ifEmpty { null }
        } while (cursor != null && tools.size < 300)
        return tools
    }

    suspend fun callTool(c: Connector, tool: String, arguments: JSONObject): Pair<String, Boolean> {
        val result = rpc(c, "tools/call", JSONObject().put("name", tool).put("arguments", arguments))
        val parts = ArrayList<String>()
        val content = result.optJSONArray("content") ?: JSONArray()
        for (i in 0 until content.length()) {
            val item = content.getJSONObject(i)
            when (item.optString("type")) {
                "text" -> parts.add(item.optString("text"))
                "resource" -> item.optJSONObject("resource")?.let { parts.add(it.optString("text").ifEmpty { it.optString("uri") }) }
                "resource_link" -> parts.add("Link: ${item.optString("uri")}")
                "image" -> parts.add("[image]")
            }
        }
        if (parts.isEmpty()) result.opt("structuredContent")?.let { parts.add(it.toString()) }
        return parts.joinToString("\n") to result.optBoolean("isError", false)
    }

    // MARK: OAuth (discovery, dynamic client registration, PKCE)

    private suspend fun getJSON(url: String): JSONObject? = withContext(Dispatchers.IO) {
        try {
            AIService.http.newCall(Request.Builder().url(url).header("Accept", "application/json")
                .header("MCP-Protocol-Version", PROTOCOL_VERSION).build()).execute().use { r ->
                if (r.code != 200) null else JSONObject(r.body?.string() ?: "")
            }
        } catch (e: Exception) { null }
    }

    private fun wellKnown(base: String, name: String): List<String> {
        val u = Uri.parse(base)
        val origin = "${u.scheme}://${u.encodedAuthority}"
        val path = (u.encodedPath ?: "").let { if (it == "/") "" else it }
        return listOf("$origin/.well-known/$name$path", "$origin/.well-known/$name").distinct()
    }

    private fun random(n: Int): String {
        val chars = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-._~"
        val r = SecureRandom()
        return (1..n).map { chars[r.nextInt(chars.length)] }.joinToString("")
    }

    private fun b64url(bytes: ByteArray) = Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)

    private suspend fun signIn(c: Connector) {
        // 1. Find the authorization server.
        val resourceMeta: String? = withContext(Dispatchers.IO) {
            var found: String? = null
            try {
                AIService.http.newCall(Request.Builder().url(c.url).header("Accept", "application/json, text/event-stream")
                    .post("""{"jsonrpc":"2.0","id":0,"method":"ping"}""".toRequestBody(json)).build()).execute().use { r ->
                    r.header("WWW-Authenticate")?.let { h -> found = Regex("resource_metadata=\"([^\"]+)\"").find(h)?.groupValues?.get(1) }
                }
            } catch (e: Exception) { }
            found
        }
        var found: JSONObject? = null
        for (u in listOfNotNull(resourceMeta) + wellKnown(c.url, "oauth-protected-resource")) {
            found = getJSON(u)
            if (found != null) break
        }
        val resource = found
        val issuer = resource?.optJSONArray("authorization_servers")?.optString(0)?.ifEmpty { null }
            ?: Uri.parse(c.url).let { "${it.scheme}://${it.encodedAuthority}" }
        var meta: JSONObject? = null
        for (u in wellKnown(issuer, "oauth-authorization-server") + wellKnown(issuer, "openid-configuration")) {
            meta = getJSON(u)
            if (meta != null) break
        }
        val m = meta ?: throw MCPException(tr("หาวิธีล็อกอินของบริการนี้ไม่เจอ ลองใช้แบบ token แทน"))
        val authEndpoint = m.optString("authorization_endpoint").ifEmpty { throw MCPException(tr("หาวิธีล็อกอินของบริการนี้ไม่เจอ ลองใช้แบบ token แทน")) }
        val tokenEndpoint = m.optString("token_endpoint").ifEmpty { throw MCPException(tr("หาวิธีล็อกอินของบริการนี้ไม่เจอ ลองใช้แบบ token แทน")) }
        val registration = m.optString("registration_endpoint").ifEmpty { throw MCPException(tr("บริการนี้ไม่รองรับการลงทะเบียนแอปอัตโนมัติ ลองใช้แบบ token แทน")) }

        // 2. Register Clay as a client.
        val redirect = "clay://oauth"
        val client = withContext(Dispatchers.IO) {
            val body = JSONObject().put("client_name", "Clay").put("redirect_uris", JSONArray().put(redirect))
                .put("grant_types", JSONArray().put("authorization_code").put("refresh_token"))
                .put("response_types", JSONArray().put("code")).put("token_endpoint_auth_method", "none")
            try {
                AIService.http.newCall(Request.Builder().url(registration).post(body.toString().toRequestBody(json)).build()).execute().use {
                    JSONObject(it.body?.string() ?: "")
                }
            } catch (e: Exception) { null }
        }
        if (client == null) throw MCPException(tr("ลงทะเบียนแอปกับบริการนี้ไม่สำเร็จ"))
        val clientId = client.optString("client_id").ifEmpty { throw MCPException(tr("ลงทะเบียนแอปกับบริการนี้ไม่สำเร็จ")) }
        val clientSecret = client.optString("client_secret").ifEmpty { null }

        // 3. Sign in in a Custom Tab (PKCE), wait for clay://oauth.
        val verifier = random(64)
        val challenge = b64url(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))
        val state = random(24)
        val ub = Uri.parse(authEndpoint).buildUpon()
            .appendQueryParameter("response_type", "code").appendQueryParameter("client_id", clientId)
            .appendQueryParameter("redirect_uri", redirect).appendQueryParameter("code_challenge", challenge)
            .appendQueryParameter("code_challenge_method", "S256").appendQueryParameter("state", state)
            .appendQueryParameter("resource", c.url)
        resource?.optJSONArray("scopes_supported")?.let { a ->
            if (a.length() > 0) ub.appendQueryParameter("scope", (0 until a.length()).joinToString(" ") { a.getString(it) })
        }
        val deferred = CompletableDeferred<Uri>()
        pendingRedirect?.cancel()
        pendingRedirect = deferred
        val activity = MainActivity.current ?: throw MCPException(tr("เปิดแอปก่อนแล้วลองใหม่"))
        withContext(Dispatchers.Main) { CustomTabsIntent.Builder().build().launchUrl(activity, ub.build()) }
        val callback = deferred.await()
        if (callback.getQueryParameter("state") != state) throw MCPException(tr("ล็อกอินไม่สำเร็จ"))
        val code = callback.getQueryParameter("code")
            ?: throw MCPException(callback.getQueryParameter("error_description") ?: tr("ล็อกอินไม่สำเร็จ"))

        // 4. Code → tokens.
        val form = linkedMapOf("grant_type" to "authorization_code", "code" to code, "redirect_uri" to redirect,
            "client_id" to clientId, "code_verifier" to verifier, "resource" to c.url)
        clientSecret?.let { form["client_secret"] = it }
        val t = tokenRequest(tokenEndpoint, form)
        t.copy(clientId = clientId, clientSecret = clientSecret, tokenEndpoint = tokenEndpoint, resource = c.url).save(c.secretKey)
    }

    private suspend fun refresh(old: OAuthTokens): OAuthTokens {
        val rt = old.refreshToken ?: throw MCPException(tr("ต้องเชื่อมต่อ (ล็อกอิน) ใหม่"), true)
        val ep = old.tokenEndpoint ?: throw MCPException(tr("ต้องเชื่อมต่อ (ล็อกอิน) ใหม่"), true)
        val cid = old.clientId ?: throw MCPException(tr("ต้องเชื่อมต่อ (ล็อกอิน) ใหม่"), true)
        val form = linkedMapOf("grant_type" to "refresh_token", "refresh_token" to rt, "client_id" to cid)
        old.resource?.let { form["resource"] = it }
        old.clientSecret?.let { form["client_secret"] = it }
        val fresh = tokenRequest(ep, form)
        return fresh.copy(refreshToken = fresh.refreshToken ?: rt, clientId = cid, clientSecret = old.clientSecret, tokenEndpoint = ep, resource = old.resource)
    }

    private suspend fun tokenRequest(endpoint: String, form: Map<String, String>): OAuthTokens = withContext(Dispatchers.IO) {
        val fb = FormBody.Builder()
        form.forEach { (k, v) -> fb.add(k, v) }
        AIService.http.newCall(Request.Builder().url(endpoint).header("Accept", "application/json").post(fb.build()).build()).execute().use { r ->
            val text = r.body?.string() ?: ""
            val obj = try { JSONObject(text) } catch (e: Exception) { JSONObject() }
            val access = obj.optString("access_token")
            if (access.isEmpty()) {
                if (r.code == 400) throw MCPException(tr("ต้องเชื่อมต่อ (ล็อกอิน) ใหม่"), true)
                throw MCPException("HTTP ${r.code}: ${text.take(200)}")
            }
            OAuthTokens(access, obj.optString("refresh_token").ifEmpty { null },
                System.currentTimeMillis() + (obj.optLong("expires_in", 3600) - 60) * 1000)
        }
    }
}

object ConnectorPrompt {
    fun instructions(): String? {
        val list = ConnectorManager.active
        if (list.isEmpty()) return null
        val sb = StringBuilder("""
Connectors: the user connected these services. Use a tool with
<action type="mcp" server="SERVICE NAME" tool="tool_name">{"arg": "value"}</action>
The body is the tool's arguments as JSON (parameters marked * are required). The app runs it and sends you the result in a follow-up message; then answer the user. Tools that change data may need the user to tap Allow first. Prefer a connector over the browser when one fits.""".trim())
        for (c in list) {
            sb.append("\n\n${c.name}:")
            for (t in c.tools.take(80)) {
                val d = if (t.description.length > 140) t.description.take(140) + "…" else t.description
                sb.append("\n- ${t.name}(${t.params.joinToString(", ")})" + if (d.isEmpty()) "" else ": $d")
            }
            if (c.tools.size > 80) sb.append("\n- …and ${c.tools.size - 80} more tools")
        }
        return sb.toString()
    }

    fun mentioned(text: String): Boolean {
        val t = text.lowercase()
        return ConnectorManager.active.any { t.contains(it.name.lowercase()) }
    }
}
