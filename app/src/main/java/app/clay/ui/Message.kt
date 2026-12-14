package app.clay.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.Alarm
import androidx.compose.material.icons.filled.Call
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.Message
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PanTool
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.List
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.NoteAdd
import androidx.compose.material.icons.filled.Checklist
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.clay.AgentAction
import app.clay.AgentKind
import app.clay.AgentResult
import app.clay.AppSettings
import app.clay.BrowserAgent
import app.clay.ChatMessage
import app.clay.ChatStore
import app.clay.ClassicVoice
import app.clay.FileAttachment
import app.clay.Parser
import app.clay.Role
import app.clay.Segment
import app.clay.tr
import app.clay.trf
import kotlinx.coroutines.launch

fun kindIcon(k: AgentKind): ImageVector = when (k) {
    AgentKind.CALENDAR_READ, AgentKind.CALENDAR_CREATE -> Icons.Filled.DateRange
    AgentKind.REMINDER_READ, AgentKind.REMINDER_CREATE -> Icons.Filled.Checklist
    AgentKind.CONTACTS_FIND -> Icons.Filled.Person
    AgentKind.ALARM -> Icons.Filled.Alarm
    AgentKind.TIMER -> Icons.Filled.Timer
    AgentKind.MAPS -> Icons.Filled.Map
    AgentKind.OPEN -> Icons.Filled.Apps
    AgentKind.CALL -> Icons.Filled.Call
    AgentKind.MESSAGE -> Icons.Filled.Message
    AgentKind.BROWSER -> Icons.Filled.Language
    AgentKind.SCREEN -> Icons.Filled.TouchApp
    AgentKind.CHATS_SEARCH -> Icons.Filled.Search
    AgentKind.MCP -> Icons.Filled.Extension
    AgentKind.CODE_RUN -> Icons.Filled.Code
    AgentKind.GMAIL_SEARCH, AgentKind.GMAIL_READ, AgentKind.GMAIL_DRAFT -> Icons.Filled.Email
    AgentKind.GMAIL_SEND -> Icons.Filled.Send
    AgentKind.DRIVE_SEARCH, AgentKind.DRIVE_READ -> Icons.Filled.Folder
    AgentKind.DRIVE_CREATE -> Icons.Filled.NoteAdd
    AgentKind.UNKNOWN -> Icons.Filled.Extension
}

fun stepIcon(key: String): ImageVector = when (key) {
    "globe" -> Icons.Filled.Language
    "click" -> Icons.Filled.TouchApp
    "keyboard" -> Icons.Filled.Keyboard
    "list" -> Icons.Filled.List
    "down" -> Icons.Filled.KeyboardArrowDown
    "up" -> Icons.Filled.KeyboardArrowUp
    "back" -> Icons.AutoMirrored.Filled.ArrowBack
    "check" -> Icons.Filled.CheckCircle
    "x" -> Icons.Filled.Error
    "hand" -> Icons.Filled.PanTool
    "stop" -> Icons.Filled.Stop
    else -> Icons.Filled.ChevronRight
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun MessageRow(
    m: ChatMessage,
    themeKey: String,
    isLast: Boolean,
    onOpenArtifact: (String) -> Unit,
    onEdit: (ChatMessage) -> Unit,
) {
    if (m.isHidden) return
    if (m.role == Role.USER) UserMessage(m, themeKey, onEdit) else AssistantMessage(m, isLast, onOpenArtifact)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun UserMessage(m: ChatMessage, themeKey: String, onEdit: (ChatMessage) -> Unit) {
    val p = C
    val theme = chatTheme(themeKey)
    val clipboard = LocalClipboardManager.current
    var menu by remember { mutableStateOf(false) }
    var viewing by remember { mutableStateOf<app.clay.ImageAttachment?>(null) }
    Column(Modifier.fillMaxWidth().padding(start = 48.dp), horizontalAlignment = Alignment.End) {
        if (m.images.isNotEmpty()) {
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                m.images.forEach { img ->
                    ImageThumb(img, Modifier.size(120.dp).clip(RoundedCornerShape(14.dp)).clickable { viewing = img })
                }
            }
            Spacer(Modifier.height(6.dp))
        }
        m.files.forEach { f -> FileChip(f); Spacer(Modifier.height(6.dp)) }
        if (m.skillId != null) {
            ChatStore.skills.firstOrNull { it.id == m.skillId }?.let { s ->
                Text("${s.emoji} /${s.command}", fontSize = 12.sp, color = p.accent, modifier = Modifier.padding(bottom = 4.dp))
            }
        }
        if (m.text.isNotEmpty()) Box {
            Text(
                m.text, fontSize = 16.sp, lineHeight = 23.sp, color = p.text,
                modifier = Modifier.widthIn(max = 520.dp).clip(RoundedCornerShape(20.dp)).background(theme.bubble)
                    .combinedClickable(onClick = {}, onLongClick = { menu = true }).padding(horizontal = 16.dp, vertical = 11.dp),
            )
            DropdownMenu(menu, { menu = false }) {
                DropdownMenuItem(text = { Text(tr("คัดลอก")) }, leadingIcon = { Icon(Icons.Filled.ContentCopy, null) }, onClick = { clipboard.setText(AnnotatedString(m.text)); menu = false })
                if (!ChatStore.isStreaming) DropdownMenuItem(text = { Text(tr("แก้ไข")) }, leadingIcon = { Icon(Icons.Filled.Edit, null) }, onClick = { menu = false; onEdit(m) })
            }
        }
    }
    viewing?.let { ImageViewer(it) { viewing = null } }
}

@Composable
fun FileChip(f: FileAttachment, onRemove: (() -> Unit)? = null) {
    val p = C
    Row(
        Modifier.clip(RoundedCornerShape(12.dp)).background(p.composer).border(0.5.dp, p.border, RoundedCornerShape(12.dp)).padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.AutoMirrored.Filled.InsertDriveFile, null, tint = p.accent, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(6.dp))
        Text(f.displayName, fontSize = 13.sp, color = p.text, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 200.dp))
        if (onRemove != null) {
            Spacer(Modifier.width(6.dp))
            Icon(Icons.Filled.Close, null, tint = p.text2, modifier = Modifier.size(16.dp).clickable(onClick = onRemove))
        }
    }
}

@Composable
private fun AssistantMessage(m: ChatMessage, isLast: Boolean, onOpenArtifact: (String) -> Unit) {
    val p = C
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    val streaming = ChatStore.streamingMessageId == m.id
    var showThinking by remember { mutableStateOf(false) }
    var copied by remember { mutableStateOf(false) }
    val messages = ChatStore.current?.messages ?: emptyList()

    Column(Modifier.fillMaxWidth()) {
        if (m.thinking.isNotEmpty() && AppSettings.showThinking) {
            Row(Modifier.clip(RoundedCornerShape(8.dp)).clickable { showThinking = !showThinking }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Psychology, null, tint = p.text2, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(if (streaming && m.text.isEmpty()) tr("กำลังคิด…") else tr("กระบวนการคิด"), fontSize = 13.sp, color = p.text2)
                Icon(if (showThinking) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown, null, tint = p.text2, modifier = Modifier.size(16.dp))
            }
            AnimatedVisibility(showThinking) {
                Row(Modifier.padding(top = 4.dp, bottom = 8.dp)) {
                    Box(Modifier.width(2.dp).height(20.dp).background(p.border))
                    Spacer(Modifier.width(10.dp))
                    Text(m.thinking.trim(), fontSize = 14.sp, color = p.text2, lineHeight = 21.sp)
                }
            }
        }
        if (m.searchQueries.isNotEmpty()) {
            Row(Modifier.padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Search, null, tint = p.text2, modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(6.dp))
                Text(trf("ค้นหา: %@", m.searchQueries.joinToString(" · ")), fontSize = 13.sp, color = p.text2, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }

        if (m.text.isEmpty() && streaming && m.thinking.isEmpty()) ThinkingDots()

        val segments = remember(m.text) { Parser.segments(m.text) }
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            for (s in segments) {
                when (s) {
                    is Segment.Markdown -> if (s.text.isNotBlank()) {
                        if (m.isError) ErrorBox(s.text) else MarkdownView(s.text)
                    }
                    is Segment.ArtifactSeg -> {
                        val count = remember(messages.size, s.artifact.id) { Parser.versions(s.artifact.id, messages).size }
                        ArtifactCard(s.artifact, count) { onOpenArtifact(s.artifact.id) }
                    }
                    is Segment.Visual -> InlineVisualView(s.visual)
                    is Segment.FileSeg -> GeneratedFileCard(s.file)
                    is Segment.Action -> ActionCard(m, s.action)
                }
            }
        }

        if (m.sources.isNotEmpty()) {
            Spacer(Modifier.height(8.dp))
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                m.sources.take(10).forEachIndexed { i, src ->
                    Row(
                        Modifier.clip(CircleShape).background(p.composer).border(0.5.dp, p.border, CircleShape)
                            .clickable { try { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(src.url))) } catch (e: Exception) { } }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("${i + 1}", fontSize = 11.sp, color = p.accent, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.width(6.dp))
                        Text(src.title.ifEmpty { Uri.parse(src.url).host ?: src.url }, fontSize = 12.sp, color = p.text2, maxLines = 1, modifier = Modifier.widthIn(max = 180.dp), overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }

        if (!streaming && m.text.isNotEmpty()) {
            Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                ToolIcon(if (copied) Icons.Filled.Check else Icons.Filled.ContentCopy) {
                    clipboard.setText(AnnotatedString(Parser.strip(m.text).trim())); copied = true
                }
                ToolIcon(Icons.AutoMirrored.Filled.VolumeUp) { ClassicVoice.readAloud(m.text) }
                if (isLast && !ChatStore.isStreaming) ToolIcon(Icons.Filled.Refresh) { ChatStore.regenerate() }
                if (m.variants.size > 1) {
                    ToolIcon(Icons.Filled.ChevronLeft, enabled = m.variantIndex > 0) { ChatStore.selectVariant(m.id, m.variantIndex - 1) }
                    Text("${m.variantIndex + 1}/${m.variants.size}", fontSize = 12.sp, color = p.text2)
                    ToolIcon(Icons.Filled.ChevronRight, enabled = m.variantIndex < m.variants.size - 1) { ChatStore.selectVariant(m.id, m.variantIndex + 1) }
                }
                Spacer(Modifier.weight(1f))
                m.modelName?.let { Text(it, fontSize = 11.sp, color = p.text3) }
            }
        }
    }
}

@Composable
fun ToolIcon(icon: ImageVector, enabled: Boolean = true, tint: Color = C.text2, onClick: () -> Unit) {
    Box(Modifier.size(34.dp).clip(CircleShape).clickable(enabled = enabled, onClick = onClick).alpha(if (enabled) 1f else 0.35f), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(18.dp))
    }
}

@Composable
fun ThinkingDots() {
    val p = C
    val t = rememberInfiniteTransition(label = "dots")
    Row(Modifier.padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        repeat(3) { i ->
            val a by t.animateFloat(0.25f, 1f, infiniteRepeatable(tween(600, delayMillis = i * 180), RepeatMode.Reverse), label = "d$i")
            Box(Modifier.size(8.dp).alpha(a).clip(CircleShape).background(p.accent))
        }
    }
}

@Composable
private fun ErrorBox(text: String) {
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Color(0x22E5484D)).padding(12.dp)) {
        Icon(Icons.Filled.Error, null, tint = Color(0xFFE5484D), modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text(text, color = C.text, fontSize = 14.sp)
    }
}

// MARK: - Agent action card

@Composable
fun ActionCard(m: ChatMessage, a: AgentAction) {
    val p = C
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val result: AgentResult? = m.actionResults[a.index.toString()]
    val running = result == null && a.isComplete && (ChatStore.isRunningActions(m.id) || ChatStore.streamingMessageId == m.id)
    val screenLive = a.kind == AgentKind.SCREEN && app.clay.ScreenAgent.activeKey == "${m.id}#${a.index}"
    val browserLive = (a.kind == AgentKind.BROWSER && BrowserAgent.activeKey == "${m.id}#${a.index}") || screenLive
    var expanded by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val steps = if (screenLive) app.clay.ScreenAgent.steps.toList() else if (browserLive) BrowserAgent.steps.toList() else result?.steps ?: emptyList()

    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(p.composer).border(0.5.dp, p.border, RoundedCornerShape(14.dp))) {
        Row(Modifier.fillMaxWidth().clickable(enabled = steps.isNotEmpty()) { expanded = !expanded }.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(36.dp).clip(RoundedCornerShape(10.dp)).background(p.code), contentAlignment = Alignment.Center) {
                Icon(kindIcon(a.kind), null, tint = p.accent, modifier = Modifier.size(20.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                val title = if (a.kind == AgentKind.MCP) (a.attr("server") ?: "Connector") + " · " + (a.attr("tool") ?: "") else a.kind.title
                Text(title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = p.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val detail = when {
                    screenLive -> app.clay.ScreenAgent.status.ifEmpty { tr("กำลังทำงาน…") }
                    browserLive -> BrowserAgent.status.ifEmpty { tr("กำลังทำงาน…") }
                    result == null && !a.isComplete -> tr("กำลังเตรียม…")
                    result == null -> tr("กำลังทำงาน…")
                    result.undone -> tr("ยกเลิกแล้ว")
                    else -> result.detail
                }
                if (detail.isNotEmpty()) Text(detail, fontSize = 13.sp, color = if (result?.status == "failed") Color(0xFFE5484D) else p.text2, maxLines = 3, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.width(8.dp))
            when {
                running || busy || browserLive -> CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = p.accent)
                result?.undone == true -> Icon(Icons.Filled.Close, null, tint = p.text3)
                result?.status == "done" -> Icon(Icons.Filled.CheckCircle, null, tint = Color(0xFF30A46C))
                result?.status == "failed" -> Icon(Icons.Filled.Error, null, tint = Color(0xFFE5484D))
                else -> {}
            }
        }
        if (result?.images?.isNotEmpty() == true) {
            Column(Modifier.padding(horizontal = 12.dp).padding(bottom = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                result.images.forEach { ImageThumb(it, Modifier.fillMaxWidth().height(220.dp).clip(RoundedCornerShape(10.dp)).background(Color.White)) }
            }
        }
        AnimatedVisibility(expanded && steps.isNotEmpty()) {
            Column(Modifier.padding(start = 20.dp, end = 12.dp, bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                steps.forEach { s ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(stepIcon(s.icon), null, tint = p.text3, modifier = Modifier.size(14.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(s.text, fontSize = 13.sp, color = p.text2)
                    }
                }
            }
        }
        val buttons = ArrayList<Pair<String, () -> Unit>>()
        if (result?.status == "ready") {
            val label = when {
                a.kind == AgentKind.SCREEN -> tr("เปิดสิทธิ์ / ลองอีกครั้ง")
                a.kind == AgentKind.GMAIL_SEND || a.kind == AgentKind.MCP -> tr("อนุญาต")
                a.kind.opensApp -> tr("เปิด")
                else -> tr("ทำเลย")
            }
            buttons.add(label to { busy = true; scope.launch { ChatStore.performAction(m.id, a.index); busy = false }; Unit })
        }
        if (result?.status == "failed" && !result.needsSettings && a.kind != AgentKind.BROWSER) {
            buttons.add(tr("ลองใหม่") to { busy = true; scope.launch { ChatStore.performAction(m.id, a.index); busy = false }; Unit })
        }
        if (result?.needsSettings == true) {
            buttons.add(tr("เปิดการตั้งค่า") to {
                try {
                    context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + context.packageName)))
                } catch (e: Exception) { }
                Unit
            })
        }
        if (result?.status == "done" && !result.undone && result.undoId != null && a.kind.canUndo) {
            buttons.add(tr("เลิกทำ") to { ChatStore.undoAction(m.id, a.index); Unit })
        }
        if (screenLive) buttons.add(tr("หยุด") to { app.clay.ScreenAgent.stop(); Unit })
        else if (browserLive) buttons.add(tr("ดูเบราว์เซอร์") to { BrowserAgent.show(expanded = true); Unit })
        if (buttons.isNotEmpty()) {
            Row(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                buttons.forEachIndexed { i, (label, action) ->
                    Text(label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                        color = if (i == 0) p.background else p.text,
                        modifier = Modifier.clip(CircleShape).background(if (i == 0) p.text else p.code).clickable(enabled = !busy, onClick = action)
                            .padding(horizontal = 14.dp, vertical = 7.dp))
                }
            }
        }
    }
}

@Suppress("unused")
private val keepIcons = listOf(Icons.AutoMirrored.Filled.ArrowForward, Icons.AutoMirrored.Filled.OpenInNew, Icons.Filled.Settings)
