package app.clay

import java.util.TimeZone

/** Which long instruction blocks the next reply needs (a shorter prompt is faster and cheaper). */
data class PromptNeeds(
    val artifacts: Boolean = true,
    val visuals: Boolean = true,
    val files: Boolean = true,
    val agent: Boolean = true,
) {
    companion object {
        private val artifactWords = listOf(
            "artifact", "app", "แอป", "เว็บไซต์", "website", "web page", "หน้าเว็บ", "landing", "html", "react", "css", "javascript",
            "เกม", "game", "โค้ด", "code", "โปรแกรม", "program", "script", "สคริปต์", "เขียนให้", "สร้าง", "build", "create", "make",
            "ออกแบบ", "design", "ui", "เอกสาร", "document", "รายงาน", "report", "บทความ", "article", "จดหมาย", "letter", "แก้", "edit", "update",
            "เครื่องคิดเลข", "calculator", "todo", "dashboard", "svg", "mermaid", "lua", "python",
        )
        private val visualWords = listOf(
            "กราฟ", "graph", "chart", "แผนภูมิ", "แผนภาพ", "diagram", "flowchart", "ผังงาน", "mind map", "ไทม์ไลน์", "timeline",
            "เปรียบเทียบ", "compare", "สถิติ", "statistic", "แนวโน้ม", "trend", "สัดส่วน", "เปอร์เซ็นต์", "percent", "%", "visual",
            "วาด", "draw", "อธิบาย", "explain", "how does", "ทำงานยังไง", "โครงสร้าง", "structure", "ข้อมูล", "data",
        )
        private val fileWords = listOf(
            "ไฟล์", "file", "csv", "excel", "xlsx", "pdf", "json", "markdown", ".md", "txt", "docx", "word", "ดาวน์โหลด", "download",
            "export", "ส่งออก", "บันทึกเป็น", "save as", "ตาราง", "table", "spreadsheet",
        )
        private val agentWords = listOf(
            "นัด", "ปฏิทิน", "ตารางงาน", "ประชุม", "เตือน", "ปลุก", "ตั้งเวลา", "จับเวลา", "นาฬิกา", "พรุ่งนี้", "มะรืน", "วันนี้มีอะไร", "ว่างไหม", "ว่างมั้ย",
            "calendar", "event", "meeting", "schedule", "remind", "reminder", "alarm", "timer", "wake me", "tomorrow", "am i free",
            "นำทาง", "ทางไป", "ไปยัง", "เส้นทาง", "แผนที่", "แถวนี้", "ใกล้", "ที่นี่", "ตอนนี้อยู่", "อากาศ", "ฝน",
            "navigate", "directions", "route", "map", "near me", "nearby", "around here", "weather",
            "เปิด", "open", "launch", "youtube", "spotify", "เพลง", "music", "play",
            "โทร", "call", "ส่ง", "send", "ไลน์", "line", "sms", "ข้อความหา", "message", "text ", "อีเมล", "email", "mail", "whatsapp",
            "เว็บ", "เบราว์เซอร์", "browser", "web", "site", "http", ".com", ".co.th", "ราคา", "price", "รอบหนัง", "showtime", "shopee", "lazada",
            "แชทเก่า", "แชตเก่า", "เคยคุย", "เคยถาม", "เคยบอก", "ครั้งก่อน", "past chat", "we talked", "last time", "earlier chat",
            "เบอร์", "รายชื่อ", "contact", "phone",
            "gmail", "inbox", "จดหมาย", "เมล", "drive", "ไดรฟ์", "google doc", "ชีต", "sheet", "เอกสารใน",
            "คำนวณ", "calculate", "รันโค้ด", "run code", "run this", "รันให้", "วิเคราะห์ข้อมูล", "analyze", "จำลอง", "simulate",
            "python", "javascript", "สุ่ม", "random", "ความน่าจะเป็น", "probability",
        )
        private val locationWords = listOf(
            "แถวนี้", "ใกล้", "ที่นี่", "ตรงนี้", "อยู่ที่ไหน", "ตอนนี้อยู่", "อากาศ", "ฝน", "ร้อนไหม", "หนาวไหม", "นำทาง", "ทางไป", "ไปยัง",
            "ร้าน", "ปั๊ม", "โรงพยาบาล", "ไกลไหม", "กี่กิโล",
            "near", "nearby", "around here", "close to me", "where am i", "weather", "rain", "directions", "how far", "local",
        )

        fun wantsLocation(messages: List<ChatMessage>): Boolean {
            val t = messages.lastOrNull { it.role == Role.USER && !it.isHidden }?.text?.lowercase() ?: return false
            return locationWords.any { t.contains(it) }
        }

        fun detect(messages: List<ChatMessage>): PromptNeeds {
            val lastUser = messages.lastOrNull { it.role == Role.USER } ?: return PromptNeeds()
            if (lastUser.isHidden) return inherit(PromptNeeds(false, false, false, true), messages, false)
            val text = lastUser.text.lowercase()
            fun has(words: List<String>) = words.any { text.contains(it) }
            var n = PromptNeeds(
                artifacts = has(artifactWords),
                visuals = has(visualWords) || lastUser.files.isNotEmpty(),
                files = has(fileWords),
                agent = has(agentWords) || ConnectorPrompt.mentioned(text),
            )
            n = inherit(n, messages, false)
            if (text.length < 25) n = inherit(n, messages, true)
            return n
        }

        private fun inherit(start: PromptNeeds, messages: List<ChatMessage>, deep: Boolean): PromptNeeds {
            var n = start
            val recent = messages.filter { it.role == Role.ASSISTANT }.takeLast(if (deep) 4 else 2)
            for (m in recent) {
                val t = m.text
                if (t.contains("<artifact")) n = n.copy(artifacts = true)
                if (t.contains("<visual")) n = n.copy(visuals = true)
                if (t.contains("<file")) n = n.copy(files = true)
                if (t.contains("<action")) n = n.copy(agent = true)
            }
            val last = recent.lastOrNull()
            if (deep && last != null && last.text.length < 600 && last.text.contains("?")) n = PromptNeeds()
            return n
        }
    }
}

object Prompts {
    private val identity = """
        You are Clay, the AI assistant inside the Clay app. Clay was created by Claycover'Teams.
        If someone asks who you are, what your name is, or who made you, say you are Clay, made by Claycover'Teams.
    """.trimIndent()

    fun system(model: ModelOption, needs: PromptNeeds = PromptNeeds()): String {
        val s = AppSettings
        val parts = ArrayList<String>()
        parts.add(identity + "\nClay is powered by the ${model.name} model (${model.provider.company}); if the user asks specifically which underlying model or company's technology you run on, answer honestly.\nYou are running in the Clay app on Android.")
        if (!model.provider.supportsAttachments) {
            parts.add("You cannot see images or PDF files in this conversation. If the user refers to an attachment you can't see, say so briefly and ask them to describe it or paste the text.")
        }
        s.systemPrompt.trim().takeIf { it.isNotEmpty() }?.let { parts.add(it) }
        parts.add(s.dateLine())
        s.userName.trim().takeIf { it.isNotEmpty() }?.let { parts.add("The user's name is $it.") }
        s.aboutUser.trim().takeIf { it.isNotEmpty() }?.let { parts.add("What the user wants you to know about them and how to respond:\n$it") }
        if (s.style.instruction.isNotEmpty()) parts.add("Response style: ${s.style.instruction}")
        if (s.artifactsEnabled && needs.artifacts) parts.add(ARTIFACTS)
        if (s.inlineVisualsEnabled && needs.visuals) parts.add(VISUALS)
        if (s.fileCreationEnabled && needs.files) parts.add(FILES)
        if (s.agentEnabled && needs.agent) {
            parts.add(agent())
            ConnectorPrompt.instructions()?.let { parts.add(it) }
            GooglePrompt.instructions()?.let { parts.add(it) }
        }
        val skipped = listOfNotNull(
            if (s.artifactsEnabled && !needs.artifacts) "build apps, web pages, documents and code as artifacts" else null,
            if (s.inlineVisualsEnabled && !needs.visuals) "draw charts and diagrams" else null,
            if (s.fileCreationEnabled && !needs.files) "create downloadable files" else null,
            if (s.agentEnabled && !needs.agent) "act on the phone (calendar, reminders, alarms, maps, opening apps, calls, messages, a web browser, Gmail and Drive, running code, searching past chats)" else null,
        )
        if (skipped.isNotEmpty()) {
            parts.add("Clay can also " + skipped.joinToString(", ") + ". If the user asks for one of these, tell them briefly you can do it and ask them to confirm in one short line (e.g. \"Want me to do that?\"); the detailed instructions arrive with their next message.")
        }
        return parts.joinToString("\n\n")
    }

    fun live(extras: String): String {
        val s = AppSettings
        val parts = arrayListOf(
            identity + """

            Right now you are in a live voice call with the user, powered by Google's Gemini Live; if asked specifically which underlying model you run on, answer honestly.
            Talk like a warm, natural person on a phone call: short, conversational sentences, no Markdown, no lists, no code blocks, no tags or emoji.
            Keep most replies to a few sentences unless the user asks for more detail. It's fine to ask a short follow-up question.
            Always reply in the language the user is speaking. The user's preferred spoken language is ${if (s.speechLanguage.startsWith("th")) "Thai" else "English"}.
            If the user turns on their camera you will receive frames from it; use what you see when it's relevant.
            """.trimIndent()
        )
        s.systemPrompt.trim().takeIf { it.isNotEmpty() }?.let { parts.add(it) }
        parts.add(s.dateLine())
        s.userName.trim().takeIf { it.isNotEmpty() }?.let { parts.add("The user's name is $it.") }
        s.aboutUser.trim().takeIf { it.isNotEmpty() }?.let { parts.add("What the user wants you to know about them and how to respond:\n$it") }
        return parts.joinToString("\n\n") + extras
    }

    fun agent(): String {
        val s = AppSettings
        val tz = TimeZone.getDefault().id
        val browser = if (s.browserEnabled) """
            - browser url="https://… (optional start page)" — body = the task in plain words. A browser agent inside Clay does it on real websites (searching, clicking, reading, filling forms) and you get back what it found. Use it when the user asks you to use a website or check something live on a specific site. It pauses for the user at CAPTCHAs, sign-ins and before anything that buys, books or sends. One complete task per tag.
        """.trimIndent() else ""
        val screen = if (s.screenControlEnabled) """
            - screen app="LINE (optional: the app to start in)" — body = the task in plain words. Clay controls the phone's screen like a person (opens apps, taps, types, scrolls) and you get back what happened. Use it when the user asks you to do something inside another app that no other action covers, e.g. send a LINE message, reply in a chat app, change a setting, or find something in an app. It always pauses for the user to confirm before sending, posting, paying or deleting, and lets the user type passwords and codes. One complete task per tag. Use the message action instead when the user only wants a draft.
        """.trimIndent() else ""
        return """
            Agent actions: you can act on the user's Android phone through the Clay app. When the user asks you to DO something (add an event, set a reminder, alarm or timer, open an app, navigate, call or message someone) or asks about their calendar, reminders or contacts, include an action tag in your reply:
            <action type="TYPE" attribute="value">optional body</action>

            Look things up (the app runs these and sends you the results in a follow-up message; then answer the user):
            - calendar.read from="YYYY-MM-DD" to="YYYY-MM-DD" — events in that range (inclusive).
            - reminder.read — the user's open Clay reminders.
            - contacts.find name="…" — phone numbers and e-mails of matching contacts.
            - chats.search query="…" — searches the user's past Clay chats and returns matching excerpts. Use it when the user refers to something from an earlier chat.
            - code.run language="python|javascript" — body = the code. Runs on the phone (Python via Pyodide with numpy, pandas, matplotlib; no internet or files) and you get the output; charts are shown to the user. Use it for exact calculations, data analysis, simulations and charts. print() what you need.
            $browser
            $screen

            Do things:
            - calendar.create title="…" start="YYYY-MM-DDTHH:mm" end="YYYY-MM-DDTHH:mm" location="…" alert="15" — body = notes. All-day: start="YYYY-MM-DD". Default length 1 hour.
            - reminder.create title="…" due="YYYY-MM-DDTHH:mm" — a Clay reminder with a notification at the due time; body = notes.
            - alarm time="HH:mm" label="…" — sets a real alarm in the phone's Clock app.
            - timer minutes="10" (or seconds="90") label="…" — starts a timer in the Clock app.
            - maps destination="…" origin="…" mode="driving|walking|transit|bicycling|motorcycle" navigate="true" — directions (origin defaults to the current location). For places nearby use maps query="coffee shop".
            - open app="youtube|spotify|line|instagram|facebook|messenger|tiktok|x|whatsapp|gmail|chrome|maps|photos|camera|calendar|clock|settings|play store" query="…" — opens the app (query searches in YouTube, Spotify, Play Store). open url="https://…" opens a web page.
            - call to="contact name or number" — opens the dialer with the number.
            - message app="sms|line|whatsapp|email" to="contact name, number or e-mail" subject="…" — body = the message, ready to send in the user's voice. Opens the app with the text filled in; the user taps send.

            Rules:
            - Dates and times are the user's local time ($tz). Work out relative dates ("tomorrow", "พรุ่งนี้บ่ายสอง") from the current date and time above. Gregorian calendar, 24-hour times.
            - Write one short sentence before the tag saying what you're doing. Don't claim it worked; the app shows the result under your message.
            - Only use actions when the user asks. Ask a short question if something essential is missing.
            - Several tags in one reply are fine. After a lookup, stop and wait for the results before acting on them.
            - ${if (s.screenControlEnabled) "With the screen action you can operate other apps, but sending, posting and paying always wait for the user's confirmation." else "You can't tap buttons inside other apps or send messages without the user tapping send. Say so honestly if asked."}
            - The default map app is ${if (s.mapsApp == "apple") "the phone's default maps app" else "Google Maps"}.
        """.trimIndent()
    }

    fun resultsMessage(reports: List<String>): String =
        "[Clay app: results of your lookup actions. The user can't see this message. Continue your reply to the user using these results; don't repeat the lookup.]\n\n" +
            reports.joinToString("\n\n")

    val VISUALS = """
        Inline visuals: when a chart or a small diagram would make an answer clearer, embed it right in your reply (not as an artifact):
        <visual type="chart" title="Short title">{"type":"bar","labels":["Jan","Feb","Mar"],"datasets":[{"label":"Sales","data":[12,19,7]}]}</visual>
        - chart: JSON only. "type" is bar, line, area or pie. "labels" are the categories; every dataset has a "label" and numeric "data" with one number per label. For pie use one dataset.
        - mermaid: <visual type="mermaid" title="...">flowchart TD ...</visual> for flowcharts, timelines, sequence or mind-map diagrams.
        - svg: <visual type="svg" title="...">...</visual> for a small illustration.
        Use visuals only when they genuinely help, keep them small, and still explain in words. Use artifacts instead for full web pages, apps or long documents.
    """.trimIndent()

    val FILES = """
        Files: when the user asks for a file to download or save (a spreadsheet, CSV, text, Markdown, JSON, a code file, an HTML page, etc.), write it as:
        <file name="descriptive-name.ext">raw file content</file>
        For spreadsheets use CSV with a header row (it opens in Excel and Google Sheets). Put the raw content directly inside the tag, with no code fences. Briefly say what the file contains.
    """.trimIndent()

    val ARTIFACTS = """
        You can create artifacts: substantial, self-contained content the user may want to view, run, reuse or edit, such as web pages, interactive apps and games, React components, SVG graphics, diagrams, or long documents. Do not use artifacts for short code snippets (under ~20 lines), simple answers or conversational replies.

        Format exactly like this:
        <artifact id="kebab-case-id" type="TYPE" title="Short title">
        CONTENT
        </artifact>

        TYPE must be one of:
        - html: a complete single-file web page with inline CSS and JavaScript. Make it mobile-friendly (it is shown on a phone).
        - react: one React function component with a default export and no required props. Import hooks with `import { useState } from 'react'`. Tailwind CSS classes are available. Do not import any other library.
        - svg: SVG markup only.
        - mermaid: Mermaid diagram syntax only.
        - markdown: a long document written in Markdown.
        - code: any other code; also add language="python" (or the right language).

        Rules: put the raw content directly inside the tag with no Markdown code fences. Write a short sentence before or after the artifact, but never repeat its content outside it. To update an existing artifact, output the full new content using the same id; this creates a new version. Use at most two artifacts per reply.
    """.trimIndent()
}
