package app.clay

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.UUID

val ClayJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
    isLenient = true
    coerceInputValues = true
}

fun newId(): String = UUID.randomUUID().toString()
fun now(): Long = System.currentTimeMillis()

@Serializable
data class ImageAttachment(val id: String = newId(), val fileName: String, val mediaType: String = "image/jpeg")

@Serializable
data class FileAttachment(
    val id: String = newId(),
    val storedName: String,
    val displayName: String,
    val mediaType: String,
    val isText: Boolean,
) {
    val isPdf: Boolean get() = mediaType == "application/pdf"
}

@Serializable
data class SourceLink(val title: String, val url: String)

enum class Role { USER, ASSISTANT }

@Serializable
data class BrowserStep(val icon: String, val text: String)

@Serializable
data class AgentResult(
    val status: String = "done",          // done | failed | ready
    val detail: String = "",
    val undoId: String? = null,
    val undone: Boolean = false,
    val needsSettings: Boolean = false,
    val steps: List<BrowserStep> = emptyList(),
    val images: List<ImageAttachment> = emptyList(),
)

@Serializable
data class ChatMessage(
    val id: String = newId(),
    val role: Role,
    val text: String = "",
    val thinking: String = "",
    val images: List<ImageAttachment> = emptyList(),
    val files: List<FileAttachment> = emptyList(),
    val sources: List<SourceLink> = emptyList(),
    val searchQueries: List<String> = emptyList(),
    val isError: Boolean = false,
    val modelName: String? = null,
    val createdAt: Long = now(),
    val reaction: String? = null,
    val skillId: String? = null,
    val variants: List<String> = emptyList(),
    val variantIndex: Int = 0,
    val actionResults: Map<String, AgentResult> = emptyMap(),
    val isHidden: Boolean = false,
)

@Serializable
data class Conversation(
    val id: String = newId(),
    val title: String = tr("แชตใหม่"),
    val messages: List<ChatMessage> = emptyList(),
    val updatedAt: Long = now(),
    val isStarred: Boolean = false,
    val projectId: String? = null,
    val theme: String = "clay",
    @kotlinx.serialization.Transient val isIncognito: Boolean = false,
) {
    fun markdown(): String = buildString {
        append("# $title\n\n")
        for (m in messages) {
            if (m.isError || m.isHidden) continue
            append(if (m.role == Role.USER) "**You:**\n\n" else "**Clay:**\n\n")
            append(m.text).append("\n\n")
        }
    }
}

@Serializable
data class Project(
    val id: String = newId(),
    val name: String,
    val summary: String = "",
    val instructions: String = "",
    val files: List<FileAttachment> = emptyList(),
    val createdAt: Long = now(),
)

@Serializable
data class MemoryItem(val id: String = newId(), val text: String, val createdAt: Long = now())

@Serializable
data class Skill(
    val id: String = newId(),
    val name: String,
    val command: String,
    val emoji: String = "🧩",
    val summary: String = "",
    val instructions: String,
    val isEnabled: Boolean = true,
    val isBuiltIn: Boolean = false,
) {
    companion object {
        fun cleanCommand(name: String): String =
            name.lowercase().replace(Regex("[^a-z0-9ก-๙]+"), "-").trim('-').ifEmpty { "skill" }
    }
}

enum class Provider(val company: String, val supportsAttachments: Boolean, val supportsWebSearch: Boolean) {
    ANTHROPIC("Anthropic", true, true),
    GEMINI("Google", true, true),
    GROQ("Groq", false, false),
}

data class ModelOption(val id: String, val name: String, val subtitle: String, val provider: Provider) {
    val isAuto: Boolean get() = id == AUTO_ID
    val isLocked: Boolean get() = provider == Provider.ANTHROPIC && CLAUDE_LOCKED

    companion object {
        const val AUTO_ID = "auto"
        const val CLAUDE_LOCKED = true

        val auto get() = ModelOption(AUTO_ID, "Auto", tr("เลือกโมเดลที่เหมาะให้อัตโนมัติ"), Provider.GEMINI)
        val flashLite get() = ModelOption("gemini-flash-lite-latest", "Gemini Flash-Lite", tr("เร็วมาก ประหยัด อ่านรูปและ PDF ได้"), Provider.GEMINI)
        val hydrogen get() = ModelOption("gemini-4-hydrogen", "Gemini 4 Hydrogen", tr("รุ่นใหม่ เก่งขึ้น เหมาะกับงานทั่วไปและโค้ด"), Provider.GEMINI)
        val gptOss120 get() = ModelOption("openai/gpt-oss-120b", "GPT-OSS 120B", tr("บน Groq · ฉลาด เก่งโค้ดและคณิต ตอบเร็วมาก"), Provider.GROQ)
        val gptOss20 get() = ModelOption("openai/gpt-oss-20b", "GPT-OSS 20B", "Groq", Provider.GROQ)
        val claudeSonnet get() = ModelOption("claude-sonnet-4-5", "Claude Sonnet", "Anthropic", Provider.ANTHROPIC)
        val claudeOpus get() = ModelOption("claude-opus-4-5", "Claude Opus", "Anthropic", Provider.ANTHROPIC)

        val presets get() = listOf(auto, flashLite, hydrogen, gptOss120, gptOss20, claudeSonnet, claudeOpus)
    }
}

enum class ResponseStyle(val key: String, val label: String, val instruction: String) {
    NORMAL("normal", "Normal", ""),
    CONCISE("concise", "Concise", "Be brief and to the point."),
    EXPLANATORY("explanatory", "Explanatory", "Explain thoroughly, step by step, with examples."),
    FORMAL("formal", "Formal", "Use a clear, polished, professional tone."),
}

data class ModelRoute(val primary: ModelOption, val fallback: ModelOption?)
