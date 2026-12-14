package app.clay

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.properties.ReadWriteProperty
import kotlin.reflect.KProperty

/** Secrets (API keys, tokens) in encrypted storage. */
object Secrets {
    private lateinit var prefs: SharedPreferences

    fun init(context: Context) {
        prefs = try {
            val key = MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build()
            EncryptedSharedPreferences.create(
                context, "clay_secrets", key,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
            )
        } catch (e: Exception) {
            context.getSharedPreferences("clay_secrets_fallback", Context.MODE_PRIVATE)
        }
    }

    fun get(key: String): String = prefs.getString(key, "") ?: ""
    fun set(key: String, value: String) {
        if (value.isEmpty()) prefs.edit().remove(key).apply() else prefs.edit().putString(key, value).apply()
    }
}

/** A setting that is Compose state and saved to SharedPreferences. */
private class Pref<T>(private val key: String, private val default: T) : ReadWriteProperty<Any?, T> {
    private var state: androidx.compose.runtime.MutableState<T>? = null

    @Suppress("UNCHECKED_CAST")
    private fun load(): T {
        val p = AppSettings.prefs
        return when (default) {
            is Boolean -> p.getBoolean(key, default) as T
            is Int -> p.getInt(key, default) as T
            is String -> (p.getString(key, default) ?: default) as T
            is Set<*> -> (p.getStringSet(key, default as Set<String>) ?: default) as T
            else -> default
        }
    }

    override fun getValue(thisRef: Any?, property: KProperty<*>): T {
        val s = state ?: mutableStateOf(load()).also { state = it }
        return s.value
    }

    @Suppress("UNCHECKED_CAST")
    override fun setValue(thisRef: Any?, property: KProperty<*>, value: T) {
        val s = state ?: mutableStateOf(load()).also { state = it }
        s.value = value
        val e = AppSettings.prefs.edit()
        when (value) {
            is Boolean -> e.putBoolean(key, value)
            is Int -> e.putInt(key, value)
            is String -> e.putString(key, value)
            is Set<*> -> e.putStringSet(key, value as Set<String>)
        }
        e.apply()
    }
}

object AppSettings {
    lateinit var prefs: SharedPreferences
        private set

    fun init(context: Context) {
        prefs = context.getSharedPreferences("clay_settings", Context.MODE_PRIVATE)
        Secrets.init(context)
        L10n.language = if (languageCode == "th") AppLanguage.TH else AppLanguage.EN
        if (!prefs.getBoolean("didMigrateAuto", false)) {
            modelId = ModelOption.AUTO_ID
            prefs.edit().putBoolean("didMigrateAuto", true).apply()
        }
    }

    // Keys
    var geminiKeyState by mutableStateOf(0) // bumps to refresh UI when keys change
    var geminiKey: String
        get() { geminiKeyState; return Secrets.get("gemini") }
        set(v) { Secrets.set("gemini", v.trim()); geminiKeyState++ }
    var groqKey: String
        get() { geminiKeyState; return Secrets.get("groq") }
        set(v) { Secrets.set("groq", v.trim()); geminiKeyState++ }
    var anthropicKey: String
        get() { geminiKeyState; return Secrets.get("anthropic") }
        set(v) { Secrets.set("anthropic", v.trim()); geminiKeyState++ }

    fun apiKey(p: Provider): String = when (p) {
        Provider.GEMINI -> geminiKey
        Provider.GROQ -> groqKey
        Provider.ANTHROPIC -> anthropicKey
    }

    var languageCode by Pref("appLanguage", "en")
    var language: AppLanguage
        get() = if (languageCode == "th") AppLanguage.TH else AppLanguage.EN
        set(v) { languageCode = v.code; L10n.language = v }

    var modelId by Pref("modelID", ModelOption.AUTO_ID)
    var customModel by Pref("customModel", "")
    var systemPrompt by Pref("systemPrompt", "")
    var showThinking by Pref("showThinking", true)
    var maxTokens by Pref("maxTokens", 8192)
    var userName by Pref("userName", "")
    var appearance by Pref("appearance", "system")   // system | light | dark
    var haptics by Pref("haptics", true)
    var webSearch by Pref("webSearch", false)
    var styleKey by Pref("style", "normal")
    var aboutUser by Pref("aboutUser", "")
    var memoryEnabled by Pref("memoryEnabled", true)
    var hasOnboarded by Pref("hasOnboarded", false)
    var appLockEnabled by Pref("appLockEnabled", false)
    var skillsAuto by Pref("skillsAuto", true)
    var inlineVisualsEnabled by Pref("inlineVisualsEnabled", true)
    var fileCreationEnabled by Pref("fileCreationEnabled", true)
    var artifactsEnabled by Pref("artifactsEnabled", true)
    var liveVoice by Pref("liveVoice", true)
    var liveVoiceName by Pref("liveVoiceName", "Kore")
    var speechLanguage by Pref("speechLanguage", "th-TH")
    var agentEnabled by Pref("agentEnabled", true)
    var agentAutoOpen by Pref("agentAutoOpen", true)
    var mapsApp by Pref("mapsApp", "google")
    var browserEnabled by Pref("browserEnabled", true)
    var screenControlEnabled by Pref("screenControlEnabled", true)
    var locationEnabled by Pref("locationEnabled", true)
    var liveNotifications by Pref("liveActivitiesEnabled", true)

    val style: ResponseStyle get() = ResponseStyle.entries.firstOrNull { it.key == styleKey } ?: ResponseStyle.NORMAL

    val currentModel: ModelOption
        get() {
            val custom = customModel.trim()
            if (custom.isNotEmpty()) {
                val provider = when {
                    custom.startsWith("claude") -> Provider.ANTHROPIC
                    custom.startsWith("gemini") -> Provider.GEMINI
                    else -> Provider.GROQ
                }
                return ModelOption(custom, custom, "Custom", provider)
            }
            val m = ModelOption.presets.firstOrNull { it.id == modelId } ?: ModelOption.auto
            return if (m.isLocked) ModelOption.auto else m
        }

    // MARK: Routing (Auto)

    private val complexWords = listOf(
        "โค้ด", "code", "เขียนโปรแกรม", "debug", "บั๊ก", "error", "คณิต", "math", "สมการ", "พิสูจน์", "วิเคราะห์",
        "analyze", "algorithm", "อัลกอริทึม", "sql", "python", "javascript", "swift", "kotlin", "แก้โจทย์", "คำนวณ",
        "อธิบายละเอียด", "เปรียบเทียบ", "compare", "เขียนเรียงความ", "essay", "แผนธุรกิจ", "strategy",
    )

    fun looksComplex(text: String): Boolean {
        val t = text.lowercase()
        return t.length > 700 || t.contains("```") || complexWords.any { t.contains(it) }
    }

    fun route(messages: List<ChatMessage>): ModelRoute {
        val chosen = currentModel
        if (!chosen.isAuto) return ModelRoute(chosen, null)
        val hasGemini = geminiKey.isNotEmpty()
        val hasGroq = groqKey.isNotEmpty()
        val lastText = messages.lastOrNull { it.role == Role.USER }?.text ?: ""
        val needsGemini = webSearch || messages.any { m -> m.images.isNotEmpty() || m.files.any { it.isPdf } }
        val primary = when {
            needsGemini -> if (hasGemini) ModelOption.flashLite else ModelOption.gptOss120
            looksComplex(lastText) -> if (hasGroq) ModelOption.gptOss120 else ModelOption.hydrogen
            else -> if (hasGemini) ModelOption.flashLite else if (hasGroq) ModelOption.gptOss20 else ModelOption.flashLite
        }
        val fallback = when (primary.provider) {
            Provider.GEMINI -> if (hasGroq) ModelOption.gptOss120 else if (primary.id != ModelOption.flashLite.id) ModelOption.flashLite else null
            Provider.GROQ -> if (hasGemini) ModelOption.flashLite else null
            Provider.ANTHROPIC -> null
        }
        return ModelRoute(primary, fallback)
    }

    fun dateLine(): String {
        val f = SimpleDateFormat("EEEE, d MMMM yyyy, HH:mm", Locale.US)
        return "Current date and time (user's local time): ${f.format(Date())}."
    }
}
