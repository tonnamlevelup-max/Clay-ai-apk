package app.clay

import android.app.Activity
import android.util.Base64
import androidx.activity.result.IntentSenderRequest
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.Scope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

/**
 * Sign in with Google using Google Identity Services (Android client: package app.mali.chat + the APK's SHA-1).
 * Step 1 (everyone): name, e-mail and photo. Step 2 (optional, in Settings): Gmail and Drive.
 */
object GoogleAccount {
    @Serializable
    data class Profile(val name: String, val email: String, val picture: String? = null)

    var profile by mutableStateOf<Profile?>(null); private set
    var grantedScopes by mutableStateOf<Set<String>>(emptySet()); private set
    var isWorking by mutableStateOf(false); private set
    var lastError by mutableStateOf<String?>(null)

    const val GMAIL_READ = "https://www.googleapis.com/auth/gmail.readonly"
    const val GMAIL_COMPOSE = "https://www.googleapis.com/auth/gmail.compose"
    const val DRIVE_READ = "https://www.googleapis.com/auth/drive.readonly"
    const val DRIVE_FILE = "https://www.googleapis.com/auth/drive.file"
    private val basic = listOf("openid", "email", "profile")

    private var token: Pair<String, Long>? = null

    val hasAccount: Boolean get() = profile != null
    val hasGmail: Boolean get() = profile != null && GMAIL_READ in grantedScopes
    val hasDrive: Boolean get() = profile != null && DRIVE_READ in grantedScopes

    fun init() {
        val p = AppSettings.prefs
        profile = p.getString("google.profile", null)?.let { try { ClayJson.decodeFromString(Profile.serializer(), it) } catch (e: Exception) { null } }
        grantedScopes = p.getStringSet("google.scopes", emptySet()) ?: emptySet()
    }

    private fun persist() {
        val e = AppSettings.prefs.edit()
        profile?.let { e.putString("google.profile", ClayJson.encodeToString(Profile.serializer(), it)) } ?: e.remove("google.profile")
        e.putStringSet("google.scopes", grantedScopes)
        e.apply()
    }

    private fun scopesFor(gmail: Boolean, drive: Boolean): List<String> =
        basic + (if (gmail) listOf(GMAIL_READ, GMAIL_COMPOSE) else emptyList()) + (if (drive) listOf(DRIVE_READ, DRIVE_FILE) else emptyList())

    /** Runs the authorization flow (shows Google's account picker/consent when needed). */
    private suspend fun authorize(scopes: List<String>, interactive: Boolean): AuthorizationResult? {
        val activity: Activity = MainActivity.current ?: throw AIError(tr("เปิดแอปก่อนแล้วลองใหม่"))
        val req = AuthorizationRequest.builder().setRequestedScopes(scopes.map { Scope(it) }).build()
        val client = Identity.getAuthorizationClient(activity)
        val result = client.authorize(req).await()
        if (!result.hasResolution()) return result
        if (!interactive) return null
        val pending = result.pendingIntent ?: return null
        val main = MainActivity.current ?: return null
        val activityResult = main.launchIntentSender(IntentSenderRequest.Builder(pending.intentSender).build())
        val data = activityResult.data
        // Even when cancelled, the intent usually carries Google's real error (e.g. 10 = app not registered).
        if (data != null) return client.getAuthorizationResultFromIntent(data)
        if (activityResult.resultCode != Activity.RESULT_OK) {
            throw AIError(trf("Google ไม่ตอบกลับ (รหัส %@) ตรวจสอบ Android OAuth client: package app.mali.chat + SHA-1", activityResult.resultCode.toString()))
        }
        return null
    }

    /** Step 1 = basic profile only; with gmail/drive = step 2. */
    suspend fun signIn(basicOnly: Boolean = true, gmail: Boolean = false, drive: Boolean = false): Boolean {
        lastError = null
        isWorking = true
        try {
            val wantGmail = !basicOnly && gmail || hasGmail
            val wantDrive = !basicOnly && drive || hasDrive
            val result = authorize(scopesFor(wantGmail, wantDrive), interactive = true)
                ?: throw AIError(tr("ล็อกอินไม่สำเร็จ"))
            val access = result.accessToken ?: throw AIError(tr("ล็อกอินไม่สำเร็จ"))
            token = access to System.currentTimeMillis() + 50 * 60_000
            grantedScopes = result.grantedScopes.toSet()
            loadProfile(access)
            persist()
            return true
        } catch (e: ApiException) {
            lastError = when (e.statusCode) {
                10 -> tr("ยังไม่ได้ลงทะเบียนแอป Android ใน Google Cloud (package app.mali.chat + SHA-1)")
                12501, 16 -> tr("ยกเลิกการล็อกอิน หรือแอปยังไม่ได้ลงทะเบียนใน Google Cloud (package app.mali.chat + SHA-1)")
                7 -> tr("ไม่มีอินเทอร์เน็ต")
                else -> "Google error ${e.statusCode}: ${e.message ?: ""}".trim()
            }
            return false
        } catch (e: Exception) {
            lastError = e.message ?: e.toString()
            return false
        } finally {
            isWorking = false
        }
    }

    suspend fun setGmail(on: Boolean): Boolean = if (on) signIn(false, gmail = true, drive = hasDrive) else dropScopes(GMAIL_READ, GMAIL_COMPOSE)
    suspend fun setDrive(on: Boolean): Boolean = if (on) signIn(false, gmail = hasGmail, drive = true) else dropScopes(DRIVE_READ, DRIVE_FILE)

    private fun dropScopes(vararg s: String): Boolean {
        grantedScopes = grantedScopes - s.toSet()
        token = null
        persist()
        return true
    }

    suspend fun signOut() {
        val t = token?.first
        token = null
        if (t != null) withContext(Dispatchers.IO) {
            try {
                AIService.http.newCall(Request.Builder().url("https://oauth2.googleapis.com/revoke?token=$t")
                    .post(ByteArray(0).toRequestBody(null)).build()).execute().close()
            } catch (e: Exception) { }
        }
        profile = null
        grantedScopes = emptySet()
        persist()
    }

    private suspend fun accessToken(): String {
        token?.let { (t, exp) -> if (System.currentTimeMillis() < exp) return t }
        val result = authorize(scopesFor(hasGmail, hasDrive), interactive = true)
            ?: throw AIError(tr("การล็อกอิน Google หมดอายุ กรุณาล็อกอินใหม่"))
        val t = result.accessToken ?: throw AIError(tr("ล็อกอินไม่สำเร็จ"))
        token = t to System.currentTimeMillis() + 50 * 60_000
        grantedScopes = grantedScopes + result.grantedScopes
        persist()
        return t
    }

    private suspend fun loadProfile(access: String) {
        val json = JSONObject(String(http("https://www.googleapis.com/oauth2/v3/userinfo", bearer = access)))
        profile = Profile(json.optString("name"), json.optString("email"), json.optString("picture").ifEmpty { null })
    }

    // MARK: HTTP

    private suspend fun http(url: String, method: String = "GET", body: ByteArray? = null, contentType: String? = null, bearer: String? = null): ByteArray {
        val auth = bearer ?: accessToken()
        return withContext(Dispatchers.IO) {
            val b = Request.Builder().url(url).header("Authorization", "Bearer $auth")
            if (method == "POST") b.post((body ?: ByteArray(0)).toRequestBody(contentType?.toMediaType()))
            AIService.http.newCall(b.build()).execute().use { r ->
                val bytes = r.body?.bytes() ?: ByteArray(0)
                if (!r.isSuccessful) {
                    if (r.code == 401) token = null
                    val msg = try { JSONObject(String(bytes)).optJSONObject("error")?.optString("message") } catch (e: Exception) { null } ?: String(bytes).take(300)
                    if (r.code == 403 && msg.lowercase().contains("has not been used")) throw AIError(tr("ยังไม่ได้เปิด API นี้ใน Google Cloud (Gmail API / Google Drive API)"))
                    throw AIError("HTTP ${r.code}: $msg")
                }
                bytes
            }
        }
    }

    private suspend fun getJSON(url: String) = JSONObject(String(http(url)))
    private fun q(s: String) = URLEncoder.encode(s, "UTF-8").replace("+", "%20")

    // MARK: Gmail

    suspend fun gmailSearch(query: String, max: Int): String {
        val list = getJSON("https://gmail.googleapis.com/gmail/v1/users/me/messages?maxResults=${max.coerceIn(1, 20)}&q=${q(query)}")
        val arr = list.optJSONArray("messages") ?: JSONArray()
        if (arr.length() == 0) return "No emails match \"$query\"."
        val lines = arrayListOf("Emails matching \"$query\" (newest first):")
        for (i in 0 until arr.length()) {
            val id = arr.getJSONObject(i).optString("id")
            val m = getJSON("https://gmail.googleapis.com/gmail/v1/users/me/messages/$id?format=metadata&metadataHeaders=From&metadataHeaders=Subject&metadataHeaders=Date")
            val h = headers(m.optJSONObject("payload"))
            val labels = m.optJSONArray("labelIds")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList()
            lines.add("- id=$id${if ("UNREAD" in labels) " [unread]" else ""} | ${h["date"] ?: ""} | From: ${h["from"] ?: ""} | Subject: ${h["subject"] ?: "(no subject)"}\n  ${m.optString("snippet")}")
        }
        return lines.joinToString("\n")
    }

    suspend fun gmailRead(id: String): String {
        val m = getJSON("https://gmail.googleapis.com/gmail/v1/users/me/messages/${q(id)}?format=full")
        val payload = m.optJSONObject("payload")
        val h = headers(payload)
        var body = bodyText(payload, "text/plain")
        if (body.isEmpty()) body = stripHTML(bodyText(payload, "text/html"))
        if (body.length > 12000) body = body.take(12000) + "\n…(truncated)"
        return "From: ${h["from"] ?: ""}\nTo: ${h["to"] ?: ""}\nDate: ${h["date"] ?: ""}\nSubject: ${h["subject"] ?: ""}\n\n$body"
    }

    suspend fun gmailCompose(to: String, subject: String, body: String, send: Boolean): String {
        val subj = "=?UTF-8?B?" + Base64.encodeToString(subject.toByteArray(), Base64.NO_WRAP) + "?="
        val mime = listOf(
            "To: $to", "Subject: $subj", "MIME-Version: 1.0", "Content-Type: text/plain; charset=\"UTF-8\"",
            "Content-Transfer-Encoding: base64", "", Base64.encodeToString(body.toByteArray(), Base64.DEFAULT),
        ).joinToString("\r\n")
        val raw = Base64.encodeToString(mime.toByteArray(), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
        val json = if (send) JSONObject().put("raw", raw) else JSONObject().put("message", JSONObject().put("raw", raw))
        val url = if (send) "https://gmail.googleapis.com/gmail/v1/users/me/messages/send" else "https://gmail.googleapis.com/gmail/v1/users/me/drafts"
        val r = JSONObject(String(http(url, "POST", json.toString().toByteArray(), "application/json")))
        return if (send) "Sent to $to (id ${r.optString("id")})." else "Draft saved in Gmail (id ${r.optString("id")}). The user can review and send it from Gmail."
    }

    private fun headers(payload: JSONObject?): Map<String, String> {
        val out = HashMap<String, String>()
        val arr = payload?.optJSONArray("headers") ?: return out
        for (i in 0 until arr.length()) arr.getJSONObject(i).let { out[it.optString("name").lowercase()] = it.optString("value") }
        return out
    }

    private fun bodyText(part: JSONObject?, mime: String): String {
        part ?: return ""
        if (part.optString("mimeType") == mime) {
            val data = part.optJSONObject("body")?.optString("data").orEmpty()
            if (data.isNotEmpty()) return try { String(Base64.decode(data, Base64.URL_SAFE)) } catch (e: Exception) { "" }
        }
        val parts = part.optJSONArray("parts") ?: return ""
        for (i in 0 until parts.length()) { val t = bodyText(parts.getJSONObject(i), mime); if (t.isNotEmpty()) return t }
        return ""
    }

    fun stripHTML(html: String): String {
        var s = html.replace(Regex("<(script|style)[^>]*>[\\s\\S]*?</\\1>", RegexOption.IGNORE_CASE), "")
        s = s.replace(Regex("<br\\s*/?>|</p>|</div>|</tr>", RegexOption.IGNORE_CASE), "\n")
        s = s.replace(Regex("<[^>]+>"), "")
        s = s.replace("&nbsp;", " ").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
        return s.replace(Regex("\n{3,}"), "\n\n").trim()
    }

    // MARK: Drive

    suspend fun driveSearch(query: String): String {
        val fields = "files(id,name,mimeType,modifiedTime,webViewLink)"
        var url = "https://www.googleapis.com/drive/v3/files?pageSize=15&fields=${q(fields)}"
        val text = query.trim()
        url += if (text.isEmpty()) "&orderBy=modifiedTime%20desc&q=${q("trashed = false")}"
        else {
            val safe = text.replace("\\", "\\\\").replace("'", "\\'")
            "&q=${q("(name contains '$safe' or fullText contains '$safe') and trashed = false")}"
        }
        val files = getJSON(url).optJSONArray("files") ?: JSONArray()
        if (files.length() == 0) return "No Drive files match \"$query\"."
        val lines = arrayListOf(if (text.isEmpty()) "Recent Drive files:" else "Drive files matching \"$query\":")
        for (i in 0 until files.length()) {
            val f = files.getJSONObject(i)
            val kind = f.optString("mimeType").replace("application/vnd.google-apps.", "google-")
            lines.add("- id=${f.optString("id")} | ${f.optString("name")} | $kind | modified ${f.optString("modifiedTime")} | ${f.optString("webViewLink")}")
        }
        return lines.joinToString("\n")
    }

    suspend fun driveRead(id: String): String {
        val meta = getJSON("https://www.googleapis.com/drive/v3/files/${q(id)}?fields=id,name,mimeType,webViewLink")
        val mime = meta.optString("mimeType")
        val name = meta.optString("name", id)
        val data = when (mime) {
            "application/vnd.google-apps.document", "application/vnd.google-apps.presentation" ->
                http("https://www.googleapis.com/drive/v3/files/${q(id)}/export?mimeType=text/plain")
            "application/vnd.google-apps.spreadsheet" -> http("https://www.googleapis.com/drive/v3/files/${q(id)}/export?mimeType=text/csv")
            else -> {
                if (!(mime.startsWith("text/") || mime.contains("json") || mime.contains("csv") || mime.contains("xml"))) {
                    return "\"$name\" is a $mime file; Clay can only read Google Docs, Sheets, Slides and text files. Link: ${meta.optString("webViewLink")}"
                }
                http("https://www.googleapis.com/drive/v3/files/${q(id)}?alt=media")
            }
        }
        var text = String(data)
        if (text.length > 15000) text = text.take(15000) + "\n…(truncated)"
        return "File: $name ($mime)\nLink: ${meta.optString("webViewLink")}\n\n$text"
    }

    suspend fun driveCreateDoc(title: String, text: String): String {
        val boundary = "clay-" + System.nanoTime()
        val meta = JSONObject().put("name", title).put("mimeType", "application/vnd.google-apps.document").toString()
        val body = "--$boundary\r\nContent-Type: application/json; charset=UTF-8\r\n\r\n$meta\r\n--$boundary\r\nContent-Type: text/plain; charset=UTF-8\r\n\r\n$text\r\n--$boundary--\r\n"
        val r = JSONObject(String(http("https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart&fields=id,name,webViewLink",
            "POST", body.toByteArray(), "multipart/related; boundary=$boundary")))
        return "Created Google Doc \"${r.optString("name", title)}\": ${r.optString("webViewLink")}"
    }
}

object GooglePrompt {
    fun instructions(): String? {
        val g = GoogleAccount
        val p = g.profile ?: return null
        if (!g.hasGmail && !g.hasDrive) return null
        var text = "Google: the user signed in to Clay with Google (${p.email}). Use these actions (results come back to you in a follow-up message):"
        if (g.hasGmail) text += """

- gmail.search query="…" max="10" — Gmail search syntax works (from:, subject:, is:unread, newer_than:2d, has:attachment). Returns ids, senders, subjects and snippets.
- gmail.read id="…" — the full text of one email.
- gmail.draft to="email" subject="…" — body = the email text; saves a draft in Gmail.
- gmail.send to="email" subject="…" — body = the email text; sends after the user taps Allow. Prefer gmail.draft unless the user clearly asked to send."""
        if (g.hasDrive) text += """

- drive.search query="…" — Drive files by name or content (empty query = recent files). Returns ids and links.
- drive.read id="…" — the text of a Google Doc, Sheet (as CSV), Slides or text file.
- drive.create title="…" — body = the text; creates a new Google Doc and returns its link."""
        return text
    }
}
