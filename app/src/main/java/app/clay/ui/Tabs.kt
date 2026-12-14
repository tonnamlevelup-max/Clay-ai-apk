package app.clay.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ChatBubbleOutline
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Widgets
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.clay.AppSettings
import app.clay.ChatStore
import app.clay.CodeLanguage
import app.clay.FileStore
import app.clay.Parser
import app.clay.Project
import app.clay.tr
import app.clay.trf

@Composable
fun TabHeader(title: String, openSidebar: () -> Unit, action: (@Composable () -> Unit)? = null) {
    val p = C
    Row(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(openSidebar) { Icon(Icons.Filled.Menu, null, tint = p.text) }
        Text(title, fontFamily = Serif, fontSize = 24.sp, color = p.text, modifier = Modifier.weight(1f).padding(start = 4.dp))
        action?.invoke()
    }
}

@Composable
private fun EmptyHint(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, subtitle: String) {
    val p = C
    Column(Modifier.fillMaxSize().padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        Icon(icon, null, tint = p.text3, modifier = Modifier.size(44.dp))
        Spacer(Modifier.size(12.dp))
        Text(title, fontFamily = Serif, fontSize = 22.sp, color = p.text, textAlign = TextAlign.Center)
        Spacer(Modifier.size(6.dp))
        Text(subtitle, fontSize = 14.sp, color = p.text2, textAlign = TextAlign.Center)
    }
}

@Composable
fun Card(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable () -> Unit) {
    val p = C
    Box(
        modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(p.composer).border(0.5.dp, p.border, RoundedCornerShape(16.dp))
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(16.dp),
    ) { content() }
}

// MARK: - Projects

@Composable
fun ProjectsTab(openSidebar: () -> Unit, openChats: () -> Unit) {
    val p = C
    var creating by remember { mutableStateOf(false) }
    var openId by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxSize()) {
        TabHeader(tr("โปรเจกต์"), openSidebar) { IconButton({ creating = true }) { Icon(Icons.Filled.Add, null, tint = p.text) } }
        if (ChatStore.projects.isEmpty()) {
            EmptyHint(Icons.Filled.Folder, tr("ยังไม่มีโปรเจกต์"), tr("รวมแชต ไฟล์อ้างอิง และคำสั่งพิเศษไว้ในที่เดียว"))
        } else {
            LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(ChatStore.projects, key = { it.id }) { pr ->
                    val chats = ChatStore.conversations.count { it.projectId == pr.id }
                    Card(onClick = { openId = pr.id }) {
                        Column {
                            Text(pr.name, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, color = p.text)
                            if (pr.summary.isNotBlank()) Text(pr.summary, fontSize = 14.sp, color = p.text2, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Spacer(Modifier.size(6.dp))
                            Text(trf("%@ แชต · %@ ไฟล์", chats.toString(), pr.files.size.toString()), fontSize = 12.sp, color = p.text3)
                        }
                    }
                }
            }
        }
    }
    if (creating) {
        var name by remember { mutableStateOf("") }
        var summary by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { creating = false },
            title = { Text(tr("โปรเจกต์ใหม่")) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(name, { name = it }, label = { Text(tr("ชื่อโปรเจกต์")) }, singleLine = true)
                    OutlinedTextField(summary, { summary = it }, label = { Text(tr("คำอธิบาย (ไม่บังคับ)")) })
                }
            },
            confirmButton = { TextButton({ if (name.isNotBlank()) { val pr = Project(name = name.trim(), summary = summary.trim()); ChatStore.addProject(pr); openId = pr.id }; creating = false }) { Text(tr("สร้าง")) } },
            dismissButton = { TextButton({ creating = false }) { Text(tr("ยกเลิก")) } },
        )
    }
    openId?.let { id -> ProjectDetail(id, onClose = { openId = null }, openChats = { openId = null; openChats() }) }
}

@Composable
private fun ProjectDetail(id: String, onClose: () -> Unit, openChats: () -> Unit) {
    val p = C
    val context = LocalContext.current
    val pr = ChatStore.project(id) ?: run { onClose(); return }
    var instructions by remember(id) { mutableStateOf(pr.instructions) }
    var confirmDelete by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        val added = uris.mapNotNull { FileStore.import(context, it) }
        if (added.isNotEmpty()) ChatStore.updateProject(pr.copy(files = pr.files + added))
    }
    FullScreenDialog({ ChatStore.updateProject(pr.copy(instructions = instructions)); onClose() }) {
        Column(Modifier.fillMaxSize().navigationBarsPadding()) {
            SheetHeader(pr.name, pr.summary.ifBlank { null }, { ChatStore.updateProject(pr.copy(instructions = instructions)); onClose() }) {
                IconButton({ confirmDelete = true }) { Icon(Icons.Filled.Delete, null, tint = Color(0xFFE5484D)) }
            }
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                PrimaryButton(tr("เริ่มแชตในโปรเจกต์นี้")) {
                    ChatStore.updateProject(pr.copy(instructions = instructions))
                    ChatStore.newChat(pr.id); openChats()
                }
                Text(tr("คำสั่งสำหรับโปรเจกต์"), fontWeight = FontWeight.SemiBold, color = p.text)
                OutlinedTextField(instructions, { instructions = it }, modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp),
                    placeholder = { Text(tr("AI จะทำตามนี้ทุกแชตในโปรเจกต์ เช่น \"ช่วยเขียนสคริปต์ Lua สำหรับ Roblox Studio อธิบายเป็นภาษาไทย ใส่คอมเมนต์ในโค้ดเสมอ\""), fontSize = 13.sp) })
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(tr("ไฟล์อ้างอิง"), fontWeight = FontWeight.SemiBold, color = p.text, modifier = Modifier.weight(1f))
                    TextButton({ picker.launch(arrayOf("application/pdf", "text/*", "application/json")) }) { Text(tr("เพิ่มไฟล์")) }
                }
                if (pr.files.isEmpty()) Text(tr("ยังไม่มีไฟล์"), color = p.text3, fontSize = 13.sp)
                pr.files.forEach { f -> FileChip(f) { ChatStore.updateProject(pr.copy(files = pr.files.filter { it.id != f.id })) } }
                Text(tr("แชตในโปรเจกต์"), fontWeight = FontWeight.SemiBold, color = p.text)
                val chats = ChatStore.conversations.filter { it.projectId == pr.id }
                if (chats.isEmpty()) Text(tr("ยังไม่มีแชต"), color = p.text3, fontSize = 13.sp)
                chats.forEach { c ->
                    Card(onClick = { ChatStore.updateProject(pr.copy(instructions = instructions)); ChatStore.select(c.id); openChats() }) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Filled.ChatBubbleOutline, null, tint = p.text2, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(10.dp))
                            Text(c.title, color = p.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text(trf("ลบโปรเจกต์ %@?", pr.name)) },
        text = { Text(tr("แชตในโปรเจกต์จะยังอยู่ แต่จะไม่อยู่ในโปรเจกต์นี้แล้ว")) },
        confirmButton = { TextButton({ confirmDelete = false; ChatStore.deleteProject(pr.id); onClose() }) { Text(tr("ลบ"), color = Color(0xFFE5484D)) } },
        dismissButton = { TextButton({ confirmDelete = false }) { Text(tr("ยกเลิก")) } },
    )
}

// MARK: - Code

@Composable
fun CodeTab(openSidebar: () -> Unit) {
    val p = C
    val prefs = AppSettings.prefs
    val initial = remember { prefs.getString("code.draft", null) ?: "# Python runs right on your phone\nimport math\nprint([round(math.sqrt(n), 3) for n in range(1, 6)])\n" }
    val initialLang = remember { CodeLanguage.entries.firstOrNull { it.name == prefs.getString("code.lang", "PYTHON") } ?: CodeLanguage.PYTHON }
    var code by remember { mutableStateOf(initial) }
    var lang by remember { mutableStateOf(initialLang) }
    Column(Modifier.fillMaxSize()) {
        TabHeader(tr("โค้ด"), openSidebar) {
            TextButton({
                ChatStore.newChat()
                ChatStore.send(trf("ช่วยดูโค้ด %@ นี้หน่อย:\n\n```%@\n%@\n```", lang.label, lang.name.lowercase(), code))
            }) { Text(tr("ถาม Clay"), color = p.accent) }
        }
        CodeWorkspace(initial, initialLang, Modifier.weight(1f)) { c, l ->
            code = c; lang = l
            prefs.edit().putString("code.draft", c).putString("code.lang", l.name).apply()
        }
    }
}

// MARK: - Artifacts

@Composable
fun ArtifactsTab(openSidebar: () -> Unit) {
    val p = C
    var open by remember { mutableStateOf<String?>(null) }
    val all = ChatStore.conversations.flatMap { c -> Parser.latest(c.messages).map { c to it } }
    Column(Modifier.fillMaxSize()) {
        TabHeader("Artifacts", openSidebar)
        if (all.isEmpty()) {
            EmptyHint(Icons.Filled.Widgets, tr("ยังไม่มี Artifact"), tr("ขอให้ Clay สร้างเว็บ แอป เกม หรือเอกสาร แล้วจะมาอยู่ที่นี่"))
        } else {
            LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                items(all, key = { (c, s) -> c.id + s.artifact.id }) { (c, s) ->
                    Card(onClick = { ChatStore.select(c.id); open = s.artifact.id }) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)).background(p.code), contentAlignment = Alignment.Center) {
                                Icon(if (s.artifact.type == "code") Icons.Filled.Code else Icons.Filled.Widgets, null, tint = p.accent)
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(s.artifact.title.ifEmpty { s.artifact.typeLabel }, fontWeight = FontWeight.SemiBold, color = p.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(s.artifact.typeLabel + " · " + c.title, fontSize = 12.sp, color = p.text2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                            if (s.versions > 1) Text("v${s.versions}", fontSize = 12.sp, color = p.text3,
                                modifier = Modifier.clip(CircleShape).background(p.code).padding(horizontal = 8.dp, vertical = 3.dp))
                        }
                    }
                }
            }
        }
    }
    open?.let { ArtifactViewer(it) { open = null } }
}
