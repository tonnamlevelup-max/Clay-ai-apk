package app.clay.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.clay.CodeLanguage
import app.clay.tr
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private sealed class Block {
    data class Heading(val level: Int, val text: String) : Block()
    data class Paragraph(val text: String) : Block()
    data class Code(val lang: String, val code: String) : Block()
    data class Bullets(val items: List<Pair<Int, String>>, val ordered: Boolean) : Block()
    data class Quote(val text: String) : Block()
    data class Table(val header: List<String>, val rows: List<List<String>>) : Block()
    data object Rule : Block()
}

private fun parseBlocks(md: String): List<Block> {
    val lines = md.replace("\r\n", "\n").split("\n")
    val out = ArrayList<Block>()
    var i = 0
    val para = StringBuilder()
    fun flush() { if (para.isNotBlank()) out.add(Block.Paragraph(para.toString().trim())); para.clear() }
    while (i < lines.size) {
        val line = lines[i]
        val t = line.trim()
        when {
            t.startsWith("```") -> {
                flush()
                val lang = t.removePrefix("```").trim()
                val code = StringBuilder()
                i++
                while (i < lines.size && !lines[i].trim().startsWith("```")) { code.append(lines[i]).append('\n'); i++ }
                out.add(Block.Code(lang, code.toString().trimEnd('\n')))
            }
            t.startsWith("#") && t.takeWhile { it == '#' }.length in 1..6 && t.getOrNull(t.takeWhile { it == '#' }.length) == ' ' -> {
                flush()
                val level = t.takeWhile { it == '#' }.length
                out.add(Block.Heading(level, t.drop(level).trim()))
            }
            t == "---" || t == "***" || t == "___" -> { flush(); out.add(Block.Rule) }
            t.startsWith(">") -> {
                flush()
                val q = StringBuilder()
                while (i < lines.size && lines[i].trim().startsWith(">")) { q.append(lines[i].trim().removePrefix(">").trim()).append('\n'); i++ }
                out.add(Block.Quote(q.toString().trim()))
                continue
            }
            t.startsWith("|") && i + 1 < lines.size && lines[i + 1].trim().matches(Regex("^\\|?\\s*:?-{2,}.*")) -> {
                flush()
                fun cells(s: String) = s.trim().trim('|').split("|").map { it.trim() }
                val header = cells(t)
                i += 2
                val rows = ArrayList<List<String>>()
                while (i < lines.size && lines[i].trim().startsWith("|")) { rows.add(cells(lines[i])); i++ }
                out.add(Block.Table(header, rows))
                continue
            }
            Regex("^(\\s*)([-*+]|\\d+[.)])\\s+.*").matches(line) -> {
                flush()
                val ordered = Regex("^\\s*\\d+[.)]\\s+.*").matches(line)
                val items = ArrayList<Pair<Int, String>>()
                while (i < lines.size) {
                    val m = Regex("^(\\s*)([-*+]|\\d+[.)])\\s+(.*)").find(lines[i]) ?: break
                    val indent = m.groupValues[1].length / 2
                    val marker = if (ordered) m.groupValues[2] else ""
                    items.add(indent to (if (marker.isNotEmpty()) "$marker " else "") + m.groupValues[3])
                    i++
                }
                out.add(Block.Bullets(items, ordered))
                continue
            }
            t.isEmpty() -> flush()
            else -> para.append(line).append('\n')
        }
        i++
    }
    flush()
    return out
}

/** **bold**, *italic*, `code`, ~~strike~~ and [links](url). */
fun inlineMd(text: String, codeBg: Color, accent: Color): AnnotatedString = buildAnnotatedString {
    var i = 0
    val s = text
    while (i < s.length) {
        when {
            s.startsWith("**", i) && s.indexOf("**", i + 2) > i + 2 -> {
                val end = s.indexOf("**", i + 2)
                withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(inlineMd(s.substring(i + 2, end), codeBg, accent)) }
                i = end + 2
            }
            s.startsWith("~~", i) && s.indexOf("~~", i + 2) > i + 2 -> {
                val end = s.indexOf("~~", i + 2)
                withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough)) { append(s.substring(i + 2, end)) }
                i = end + 2
            }
            (s[i] == '*' || s[i] == '_') && i + 1 < s.length && s[i + 1] != ' ' && s.indexOf(s[i], i + 1) > i + 1 &&
                (i == 0 || !s[i - 1].isLetterOrDigit()) -> {
                val end = s.indexOf(s[i], i + 1)
                withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(s.substring(i + 1, end)) }
                i = end + 1
            }
            s[i] == '`' && s.indexOf('`', i + 1) > i -> {
                val end = s.indexOf('`', i + 1)
                withStyle(SpanStyle(fontFamily = FontFamily.Monospace, background = codeBg, fontSize = 14.sp)) { append(s.substring(i + 1, end)) }
                i = end + 1
            }
            s[i] == '[' -> {
                val close = s.indexOf("](", i)
                val end = if (close > i) s.indexOf(')', close) else -1
                if (close > i && end > close) {
                    val label = s.substring(i + 1, close)
                    val url = s.substring(close + 2, end)
                    withLink(LinkAnnotation.Url(url, TextLinkStyles(SpanStyle(color = accent, textDecoration = TextDecoration.Underline)))) { append(label) }
                    i = end + 1
                } else { append(s[i]); i++ }
            }
            else -> { append(s[i]); i++ }
        }
    }
}

@Composable
fun MarkdownView(text: String, modifier: Modifier = Modifier, color: Color = C.text) {
    val blocks = remember(text) { parseBlocks(text) }
    val p = C
    SelectionContainer(modifier) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            for (b in blocks) {
                when (b) {
                    is Block.Heading -> Text(
                        inlineMd(b.text, p.code, p.accent),
                        fontSize = when (b.level) { 1 -> 22.sp; 2 -> 19.sp; else -> 17.sp },
                        fontWeight = FontWeight.SemiBold, color = color,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                    is Block.Paragraph -> Text(inlineMd(b.text, p.code, p.accent), fontSize = 16.sp, lineHeight = 25.sp, color = color)
                    is Block.Code -> CodeBlock(b.lang, b.code)
                    is Block.Bullets -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        for ((indent, item) in b.items) {
                            Row(Modifier.padding(start = (indent * 16).dp)) {
                                if (!b.ordered) Text("•", color = p.text2, fontSize = 16.sp, modifier = Modifier.width(18.dp))
                                Text(inlineMd(item, p.code, p.accent), fontSize = 16.sp, lineHeight = 24.sp, color = color)
                            }
                        }
                    }
                    is Block.Quote -> Row {
                        Box(Modifier.width(3.dp).padding(vertical = 2.dp).background(p.border).size(3.dp, 24.dp))
                        Spacer(Modifier.width(10.dp))
                        Text(inlineMd(b.text, p.code, p.accent), fontSize = 16.sp, color = p.text2, fontStyle = FontStyle.Italic)
                    }
                    is Block.Table -> TableBlock(b.header, b.rows)
                    Block.Rule -> HorizontalDivider(color = p.divider)
                }
            }
        }
    }
}

@Composable
private fun TableBlock(header: List<String>, rows: List<List<String>>) {
    val p = C
    Box(Modifier.horizontalScroll(rememberScrollState()).clip(RoundedCornerShape(10.dp)).border(0.5.dp, p.border, RoundedCornerShape(10.dp))) {
        Column {
            Row(Modifier.background(p.code)) {
                header.forEach { Text(inlineMd(it, p.code, p.accent), fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = p.text, modifier = Modifier.widthIn(min = 90.dp, max = 220.dp).padding(10.dp)) }
            }
            rows.forEach { r ->
                HorizontalDivider(color = p.divider)
                Row {
                    header.indices.forEach { ci ->
                        Text(inlineMd(r.getOrNull(ci) ?: "", p.code, p.accent), fontSize = 14.sp, color = p.text, modifier = Modifier.widthIn(min = 90.dp, max = 220.dp).padding(10.dp))
                    }
                }
            }
        }
    }
}

@Composable
fun CodeBlock(lang: String, code: String) {
    val p = C
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    var copied by remember { mutableStateOf(false) }
    var showRunner by remember { mutableStateOf(false) }
    var showPreview by remember { mutableStateOf(false) }
    val runnable = CodeLanguage.fromTag(lang)?.takeIf { it != CodeLanguage.HTML }
    val previewable = lang.lowercase() in setOf("html", "htm", "svg") || code.trimStart().lowercase().let { it.startsWith("<!doctype html") || it.startsWith("<html") || it.startsWith("<svg") }

    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(p.code)) {
        Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 8.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(lang.ifEmpty { "code" }.lowercase(), fontSize = 12.sp, fontFamily = FontFamily.Monospace, color = p.text3, modifier = Modifier.weight(1f))
            if (runnable != null) SmallAction(Icons.Filled.PlayArrow, tr("รัน"), p.accent) { showRunner = true }
            if (previewable) SmallAction(Icons.Filled.Visibility, tr("พรีวิว"), p.accent) { showPreview = true }
            SmallAction(if (copied) Icons.Filled.Check else Icons.Filled.ContentCopy, if (copied) tr("คัดลอกแล้ว") else tr("คัดลอก"), p.text2) {
                clipboard.setText(AnnotatedString(code))
                copied = true
                scope.launch { delay(1500); copied = false }
            }
        }
        Box(Modifier.horizontalScroll(rememberScrollState())) {
            Text(
                highlight(code, lang, p),
                fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 19.sp,
                modifier = Modifier.padding(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 14.dp),
            )
        }
    }
    if (showRunner && runnable != null) CodePlaygroundSheet(code, runnable) { showRunner = false }
    if (showPreview) HtmlPreviewSheet(code) { showPreview = false }
}

@Composable
private fun SmallAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, color: Color, onClick: () -> Unit) {
    Row(
        Modifier.clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, tint = color, modifier = Modifier.size(14.dp))
        Spacer(Modifier.width(4.dp))
        Text(label, fontSize = 12.sp, color = color)
    }
}

private val keywords = setOf(
    "func", "function", "def", "class", "struct", "enum", "let", "var", "val", "const", "if", "else", "elif", "for", "while",
    "return", "import", "from", "export", "default", "public", "private", "static", "new", "true", "false", "null", "nil",
    "None", "True", "False", "in", "of", "async", "await", "try", "catch", "throw", "switch", "case", "break", "continue",
    "local", "then", "end", "and", "or", "not", "fun", "when", "object", "interface", "extends", "implements", "self", "this",
)

/** Light syntax colouring: strings, comments, numbers and keywords. */
fun highlight(code: String, lang: String, p: Palette): AnnotatedString = buildAnnotatedString {
    val str = if (p.dark) Color(0xFFA5D6A7) else Color(0xFF2E7D32)
    val com = p.text3
    val num = if (p.dark) Color(0xFFFFB74D) else Color(0xFFB45309)
    val kw = if (p.dark) Color(0xFFCE93D8) else Color(0xFF7B1FA2)
    val hashComments = lang.lowercase() in setOf("python", "py", "bash", "sh", "shell", "ruby", "yaml", "yml", "r")
    val dashComments = lang.lowercase() in setOf("lua", "luau", "sql")
    var i = 0
    val n = code.length
    while (i < n) {
        val c = code[i]
        when {
            (c == '/' && i + 1 < n && code[i + 1] == '/') || (hashComments && c == '#') || (dashComments && c == '-' && i + 1 < n && code[i + 1] == '-') -> {
                val end = code.indexOf('\n', i).let { if (it < 0) n else it }
                withStyle(SpanStyle(color = com, fontStyle = FontStyle.Italic)) { append(code.substring(i, end)) }
                i = end
            }
            c == '"' || c == '\'' || c == '`' -> {
                var j = i + 1
                while (j < n && code[j] != c && code[j] != '\n') { if (code[j] == '\\') j++; j++ }
                val end = minOf(j + 1, n)
                withStyle(SpanStyle(color = str)) { append(code.substring(i, end)) }
                i = end
            }
            c.isDigit() && (i == 0 || !code[i - 1].isLetter()) -> {
                var j = i
                while (j < n && (code[j].isLetterOrDigit() || code[j] == '.')) j++
                withStyle(SpanStyle(color = num)) { append(code.substring(i, j)) }
                i = j
            }
            c.isLetter() || c == '_' -> {
                var j = i
                while (j < n && (code[j].isLetterOrDigit() || code[j] == '_')) j++
                val word = code.substring(i, j)
                if (word in keywords) withStyle(SpanStyle(color = kw, fontWeight = FontWeight.Medium)) { append(word) }
                else withStyle(SpanStyle(color = p.text)) { append(word) }
                i = j
            }
            else -> { withStyle(SpanStyle(color = p.text)) { append(c) }; i++ }
        }
    }
}
