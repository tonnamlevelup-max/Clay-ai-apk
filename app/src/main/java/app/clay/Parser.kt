package app.clay

data class Artifact(
    val id: String,
    val type: String,
    val title: String,
    val language: String,
    val content: String,
    val isComplete: Boolean,
) {
    val typeLabel: String
        get() = when (type) {
            "html" -> tr("หน้าเว็บ")
            "react" -> "React"
            "svg" -> tr("ภาพ SVG")
            "mermaid" -> tr("แผนภาพ")
            "markdown" -> tr("เอกสาร")
            else -> if (language.isEmpty()) tr("โค้ด") else trf("โค้ด %@", language)
        }

    val canPreview: Boolean get() = type in setOf("html", "react", "svg", "mermaid", "markdown")

    val fileExtension: String
        get() = when (type) {
            "markdown" -> "md"
            "code" -> mapOf(
                "python" to "py", "javascript" to "js", "typescript" to "ts", "swift" to "swift", "java" to "java",
                "kotlin" to "kt", "c" to "c", "cpp" to "cpp", "csharp" to "cs", "go" to "go", "rust" to "rs",
                "ruby" to "rb", "php" to "php", "sql" to "sql", "bash" to "sh", "json" to "json", "css" to "css", "lua" to "lua",
            )[language.lowercase()] ?: "txt"
            else -> "html"
        }
}

data class InlineVisual(val type: String, val title: String, val content: String, val isComplete: Boolean)
data class GeneratedFile(val name: String, val content: String, val isComplete: Boolean)

data class AgentAction(
    val index: Int,
    val type: String,
    val attrs: Map<String, String>,
    val body: String,
    val isComplete: Boolean,
) {
    val kind: AgentKind get() = AgentKind.from(type)
    fun attr(key: String): String? = attrs[key]?.trim()?.takeIf { it.isNotEmpty() }
    val trimmedBody: String? get() = body.trim().takeIf { it.isNotEmpty() }
}

sealed class Segment {
    abstract val key: Int
    data class Markdown(override val key: Int, val text: String) : Segment()
    data class ArtifactSeg(override val key: Int, val artifact: Artifact) : Segment()
    data class Visual(override val key: Int, val visual: InlineVisual) : Segment()
    data class FileSeg(override val key: Int, val file: GeneratedFile) : Segment()
    data class Action(override val key: Int, val action: AgentAction) : Segment()
}

object Parser {
    private val openRegex = Regex("<(artifact|visual|file|action)\\b([^>]*)>", RegexOption.IGNORE_CASE)
    private val attrRegex = Regex("([A-Za-z_]+)\\s*=\\s*\"([^\"]*)\"")
    private val tagNames = listOf("<artifact", "<visual", "<file", "<action")

    private fun attributes(s: String): Map<String, String> =
        attrRegex.findAll(s).associate { it.groupValues[1].lowercase() to it.groupValues[2] }

    private fun cleanContent(raw: String): String {
        val lines = raw.split("\n").toMutableList()
        while (lines.isNotEmpty() && lines.first().isBlank()) lines.removeAt(0)
        while (lines.isNotEmpty() && lines.last().isBlank()) lines.removeAt(lines.size - 1)
        if (lines.isNotEmpty() && lines.first().trim().startsWith("```")) lines.removeAt(0)
        if (lines.isNotEmpty() && lines.last().trim() == "```") lines.removeAt(lines.size - 1)
        return lines.joinToString("\n")
    }

    private fun trimPartialTag(text: String): String {
        val lt = text.lastIndexOf('<')
        if (lt < 0) return text
        val tail = text.substring(lt).lowercase()
        for (name in tagNames) if (tail.length <= name.length && name.startsWith(tail)) return text.substring(0, lt)
        return text
    }

    fun segments(text: String): List<Segment> {
        if (tagNames.none { text.contains(it, ignoreCase = true) }) {
            val visible = trimPartialTag(text)
            return if (visible.isEmpty()) emptyList() else listOf(Segment.Markdown(0, visible))
        }
        val result = ArrayList<Segment>()
        var cursor = 0
        var counter = 0
        var actionCounter = 0
        while (cursor < text.length) {
            val open = openRegex.find(text, cursor) ?: break
            if (open.range.first > cursor) {
                val md = text.substring(cursor, open.range.first)
                if (md.isNotBlank()) result.add(Segment.Markdown(counter++, md))
            }
            val tag = open.groupValues[1].lowercase()
            val rawAttrs = open.groupValues[2]
            val attrs = attributes(rawAttrs)
            val contentStart = open.range.last + 1
            val close = text.indexOf("</$tag>", contentStart, ignoreCase = true)
            val complete = close >= 0
            val contentEnd = if (complete) close else text.length
            val raw = text.substring(contentStart, contentEnd)
            val after = if (complete) close + tag.length + 3 else text.length

            when (tag) {
                "visual" -> {
                    val t = (attrs["type"] ?: "chart").lowercase()
                    result.add(Segment.Visual(counter++, InlineVisual(if (t in setOf("chart", "mermaid", "svg", "html")) t else "html",
                        attrs["title"] ?: "", cleanContent(raw), complete)))
                    cursor = after
                }
                "action" -> {
                    val selfClosing = rawAttrs.trim().endsWith("/")
                    result.add(Segment.Action(counter++, AgentAction(actionCounter++, attrs["type"] ?: "", attrs,
                        if (selfClosing) "" else cleanContent(raw), selfClosing || complete)))
                    cursor = if (selfClosing) contentStart else after
                }
                "file" -> {
                    result.add(Segment.FileSeg(counter++, GeneratedFile(attrs["name"] ?: "file.txt", cleanContent(raw), complete)))
                    cursor = after
                }
                else -> {
                    val t = (attrs["type"] ?: "html").lowercase()
                    result.add(Segment.ArtifactSeg(counter++, Artifact(
                        id = attrs["id"] ?: "artifact",
                        type = if (t in setOf("html", "react", "svg", "mermaid", "markdown", "code")) t else "code",
                        title = attrs["title"] ?: "Artifact",
                        language = attrs["language"] ?: (if (t == "code") "" else t),
                        content = cleanContent(raw),
                        isComplete = complete,
                    )))
                    cursor = after
                }
            }
        }
        if (cursor < text.length) {
            var md = text.substring(cursor)
            for (name in tagNames) {
                val r = md.lastIndexOf(name, ignoreCase = true)
                if (r >= 0 && !md.substring(r).contains('>')) md = md.substring(0, r)
            }
            md = trimPartialTag(md)
            if (md.isNotBlank()) result.add(Segment.Markdown(counter, md))
        }
        return result
    }

    fun actions(text: String): List<AgentAction> = segments(text).filterIsInstance<Segment.Action>().map { it.action }
    fun artifacts(text: String): List<Artifact> = segments(text).filterIsInstance<Segment.ArtifactSeg>().map { it.artifact }

    fun versions(id: String, messages: List<ChatMessage>): List<Artifact> =
        messages.filter { it.role == Role.ASSISTANT && !it.isError }.flatMap { artifacts(it.text) }.filter { it.id == id && it.isComplete }

    data class Summary(val artifact: Artifact, val versions: Int)

    fun latest(messages: List<ChatMessage>): List<Summary> {
        val order = ArrayList<String>()
        val latest = HashMap<String, Artifact>()
        val counts = HashMap<String, Int>()
        for (m in messages) {
            if (m.role != Role.ASSISTANT || m.isError) continue
            for (a in artifacts(m.text)) {
                if (!a.isComplete) continue
                if (!latest.containsKey(a.id)) order.add(a.id)
                latest[a.id] = a
                counts[a.id] = (counts[a.id] ?: 0) + 1
            }
        }
        return order.reversed().mapNotNull { id -> latest[id]?.let { Summary(it, counts[id] ?: 1) } }
    }

    /** Plain text for read-aloud, previews and search. */
    fun strip(text: String): String = segments(text).joinToString("") { s ->
        when (s) {
            is Segment.Markdown -> s.text
            is Segment.ArtifactSeg -> "\n(${s.artifact.title})\n"
            is Segment.Visual -> if (s.visual.title.isEmpty()) "" else "\n(${s.visual.title})\n"
            is Segment.FileSeg -> "\n(${s.file.name})\n"
            is Segment.Action -> ""
        }
    }
}

/** HTML documents for previews (WebView). */
object Renderer {
    fun escape(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")

    private const val HEAD = "<meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width, initial-scale=1\">"
    private const val ERRORS = """<div id="__err" style="display:none;color:#b00020;background:#fff0f0;padding:12px;margin:8px;border-radius:8px;white-space:pre-wrap;font:13px monospace"></div>
<script>window.addEventListener('error',function(e){var d=document.getElementById('__err');d.style.display='block';d.textContent='Error: '+(e.message||e);});</script>"""

    fun html(a: Artifact): String = when (a.type) {
        "svg" -> "<!DOCTYPE html><html><head>$HEAD<style>html,body{margin:0;min-height:100%;display:flex;align-items:center;justify-content:center;background:#fff}svg{max-width:100%;height:auto}</style></head><body>${a.content}</body></html>"
        "mermaid" -> mermaid(a.content)
        "react" -> {
            val (code, name) = prepareReact(a.content)
            """<!DOCTYPE html><html><head>$HEAD
<script src="https://cdn.tailwindcss.com"></script>
<script crossorigin src="https://cdn.jsdelivr.net/npm/react@18/umd/react.production.min.js"></script>
<script crossorigin src="https://cdn.jsdelivr.net/npm/react-dom@18/umd/react-dom.production.min.js"></script>
<script src="https://cdn.jsdelivr.net/npm/@babel/standalone/babel.min.js"></script>
<style>body{margin:0;font-family:system-ui,sans-serif}</style></head><body>$ERRORS
<div id="root"></div>
<script type="text/babel" data-presets="react">
const { useState, useEffect, useRef, useMemo, useCallback, useReducer, useContext, createContext, Fragment, useLayoutEffect, useId } = React;
$code
ReactDOM.createRoot(document.getElementById('root')).render(React.createElement($name));
</script></body></html>"""
        }
        "markdown", "code" -> "<!DOCTYPE html><html><head>$HEAD</head><body><pre style=\"white-space:pre-wrap;font:14px monospace;padding:12px\">${escape(a.content)}</pre></body></html>"
        else -> {
            val lower = a.content.lowercase()
            if (lower.contains("<html") || lower.contains("<!doctype")) a.content
            else "<!DOCTYPE html><html><head>$HEAD</head><body>${a.content}</body></html>"
        }
    }

    fun mermaid(src: String, dark: Boolean = false): String = """<!DOCTYPE html><html><head>$HEAD
<style>body{margin:0;padding:12px;background:${if (dark) "#262624" else "#fff"};font-family:system-ui,sans-serif}.mermaid{display:flex;justify-content:center}</style>
</head><body>$ERRORS<pre class="mermaid">${escape(src)}</pre>
<script type="module">import mermaid from 'https://cdn.jsdelivr.net/npm/mermaid@11/dist/mermaid.esm.min.mjs';
mermaid.initialize({ startOnLoad: true, theme: '${if (dark) "dark" else "default"}' });</script></body></html>"""

    /** Charts drawn with Chart.js from the {"type","labels","datasets"} JSON the AI writes. */
    fun chart(json: String, dark: Boolean): String {
        val text = if (dark) "#E8E6E0" else "#3A3A37"
        return """<!DOCTYPE html><html><head>$HEAD
<script src="https://cdn.jsdelivr.net/npm/chart.js@4"></script>
<style>body{margin:0;padding:8px;background:transparent}</style></head><body>$ERRORS<canvas id="c" height="220"></canvas>
<script>
const spec = $json;
const palette = ['#C96442','#3B82F6','#10B981','#F59E0B','#8B5CF6','#EC4899','#14B8A6','#64748B'];
let type = (spec.type||'bar').toLowerCase(); let fill = false;
if (type==='area'){ type='line'; fill=true; }
const ds = (spec.datasets||[]).map((d,i)=>({label:d.label||'', data:d.data||[], fill:fill, tension:0.3,
  backgroundColor: type==='pie' ? palette : palette[i%palette.length]+(fill?'55':'CC'), borderColor: type==='pie' ? '#fff' : palette[i%palette.length], borderWidth:2}));
Chart.defaults.color='$text';
new Chart(document.getElementById('c'),{type:type,data:{labels:spec.labels||[],datasets:ds},options:{responsive:true,plugins:{legend:{display:ds.length>1||type==='pie'}}}});
</script></body></html>"""
    }

    private fun prepareReact(source: String): Pair<String, String> {
        var name = "App"
        val lines = ArrayList<String>()
        for (line in source.split("\n")) {
            val t = line.trim()
            if (t.startsWith("import ")) continue
            if (t.startsWith("export default ") && !t.contains("function") && !t.contains("class ")) {
                val rest = t.removePrefix("export default ").trim(';', ' ')
                if (rest.isNotEmpty() && rest.all { it.isLetterOrDigit() || it == '_' }) name = rest
                else { lines.add(line.replace("export default ", "const App = ")); name = "App" }
                continue
            }
            lines.add(line)
        }
        var code = lines.joinToString("\n")
        val r = Regex("export\\s+default\\s+(function|class)\\s+([A-Za-z_][A-Za-z0-9_]*)")
        r.find(code)?.let { name = it.groupValues[2] }
        code = r.replace(code, "$1 $2")
        if (code.contains("export default function")) { code = code.replace("export default function", "function App"); name = "App" }
        code = code.replace("export const ", "const ").replace("export function ", "function ")
        return code to name
    }
}
