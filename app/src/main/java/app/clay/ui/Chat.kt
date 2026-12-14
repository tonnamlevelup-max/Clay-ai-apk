package app.clay.ui

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.clay.AppActions
import app.clay.AppSettings
import app.clay.BrowserAgent
import app.clay.ChatMessage
import app.clay.ChatStore
import app.clay.FileAttachment
import app.clay.FileStore
import app.clay.ImageAttachment
import app.clay.ImageStore
import app.clay.ModelOption
import app.clay.PendingAction
import app.clay.Skill
import app.clay.tr
import app.clay.trf
import kotlinx.coroutines.launch
import java.util.Calendar

@Composable
fun ChatScreen(openSidebar: () -> Unit, openSettings: () -> Unit) {
    val p = C
    val conv = ChatStore.current
    val messages = conv?.messages?.filter { !it.isHidden } ?: emptyList()
    val theme = chatTheme(conv?.theme ?: "clay")
    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    var artifactId by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<ChatMessage?>(null) }
    var showVoice by remember { mutableStateOf(false) }
    val composer = remember { ComposerState() }

    // Requests from the widget, share sheet and links.
    LaunchedEffect(AppActions.pending) {
        when (val a = AppActions.pending) {
            is PendingAction.NewChat -> ChatStore.newChat()
            is PendingAction.Voice -> { ChatStore.newChat(); showVoice = true }
            is PendingAction.Ask -> { ChatStore.newChat(); if (a.text.isNotBlank()) ChatStore.send(a.text) }
            is PendingAction.Share -> { ChatStore.newChat(); composer.text = a.text; composer.images.addAll(a.images) }
            null -> {}
        }
        AppActions.pending = null
    }

    val atBottom by remember { derivedStateOf { !listState.canScrollForward } }
    val lastText = messages.lastOrNull()?.text?.length ?: 0
    LaunchedEffect(messages.size, conv?.id) { if (messages.isNotEmpty()) listState.scrollToItem(messages.size) }
    LaunchedEffect(lastText) { if (ChatStore.isStreaming && atBottom && messages.isNotEmpty()) listState.scrollToItem(messages.size) }

    Box(Modifier.fillMaxSize().background(theme.gradient?.let { Brush.verticalGradient(it) } ?: SolidColor(p.background))) {
        Column(Modifier.fillMaxSize().imePadding()) {
            ChatTopBar(openSidebar, openSettings)
            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (messages.isEmpty()) {
                    EmptyState { composer.text = it }
                } else {
                    LazyColumn(state = listState, contentPadding = PaddingValues(horizontal = 18.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(18.dp)) {
                        items(messages, key = { it.id }) { m ->
                            MessageRow(m, conv?.theme ?: "clay", m.id == messages.last().id, onOpenArtifact = { artifactId = it }, onEdit = { editing = it })
                        }
                        item { Spacer(Modifier.size(4.dp)) }
                    }
                    androidx.compose.animation.AnimatedVisibility(!atBottom, Modifier.align(Alignment.BottomCenter).padding(bottom = 8.dp), enter = fadeIn(), exit = fadeOut()) {
                        Box(
                            Modifier.size(38.dp).clip(CircleShape).background(p.composer).border(0.5.dp, p.border, CircleShape)
                                .clickable { scope.launch { listState.animateScrollToItem(messages.size) } },
                            contentAlignment = Alignment.Center,
                        ) { Icon(Icons.Filled.ArrowDownward, null, tint = p.text, modifier = Modifier.size(18.dp)) }
                    }
                }
            }
            if (BrowserAgent.isPanelVisible) BrowserPanel()
            Composer(composer, onVoice = { showVoice = true })
            if (messages.isNotEmpty()) Text(tr("Clay เป็น AI และอาจผิดพลาดได้ ควรตรวจสอบข้อมูลสำคัญ"), fontSize = 11.sp, color = p.text3, textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 6.dp))
        }
    }
    artifactId?.let { id -> ArtifactViewer(id) { artifactId = null } }
    editing?.let { m ->
        var text by remember(m.id) { mutableStateOf(m.text) }
        AlertDialog(
            onDismissRequest = { editing = null },
            title = { Text(tr("แก้ไขข้อความ")) },
            text = { OutlinedTextField(text, { text = it }, modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp)) },
            confirmButton = { TextButton({ editing = null; if (text.isNotBlank()) ChatStore.edit(m.id, text) }) { Text(tr("ส่ง")) } },
            dismissButton = { TextButton({ editing = null }) { Text(tr("ยกเลิก")) } },
        )
    }
    if (showVoice) VoiceScreen { showVoice = false }
}

@Composable
private fun ChatTopBar(openSidebar: () -> Unit, openSettings: () -> Unit) {
    val p = C
    val context = LocalContext.current
    val conv = ChatStore.current
    var menu by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var modelMenu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(openSidebar) { Icon(Icons.Filled.Menu, tr("เมนู"), tint = p.text) }
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            if (conv != null && conv.messages.isNotEmpty()) {
                Row(Modifier.clip(RoundedCornerShape(10.dp)).clickable { menu = true }.padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (conv.isIncognito) { Icon(Icons.Filled.VisibilityOff, null, tint = p.text2, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(6.dp)) }
                    Text(conv.title, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, color = p.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Icon(Icons.Filled.KeyboardArrowDown, null, tint = p.text2, modifier = Modifier.size(18.dp))
                }
                DropdownMenu(menu, { menu = false }) {
                    if (!conv.isIncognito) {
                        DropdownMenuItem(text = { Text(if (conv.isStarred) tr("เลิกติดดาว") else tr("ติดดาว")) },
                            leadingIcon = { Icon(if (conv.isStarred) Icons.Filled.Star else Icons.Filled.StarBorder, null) },
                            onClick = { ChatStore.toggleStar(conv.id); menu = false })
                        DropdownMenuItem(text = { Text(tr("เปลี่ยนชื่อ")) }, leadingIcon = { Icon(Icons.Filled.Edit, null) }, onClick = { menu = false; renaming = true })
                    }
                    DropdownMenuItem(text = { Text(if (conv.theme == "love") tr("ธีม Clay") else tr("ธีม Love")) },
                        leadingIcon = { Icon(Icons.Filled.Favorite, null, tint = Color(0xFFF0457F)) },
                        onClick = { ChatStore.setTheme(conv.id, if (conv.theme == "love") "clay" else "love"); menu = false })
                    DropdownMenuItem(text = { Text(tr("ส่งออกแชต")) }, leadingIcon = { Icon(Icons.Filled.Share, null) },
                        onClick = { menu = false; shareText(context, conv.markdown(), conv.title.take(40) + ".md") })
                    if (ChatStore.projects.isNotEmpty() && !conv.isIncognito) {
                        HorizontalDivider()
                        ChatStore.projects.forEach { pr ->
                            DropdownMenuItem(text = { Text(trf("ย้ายไป %@", pr.name)) }, trailingIcon = { if (conv.projectId == pr.id) Icon(Icons.Filled.Check, null) },
                                onClick = { ChatStore.move(conv.id, if (conv.projectId == pr.id) null else pr.id); menu = false })
                        }
                    }
                    HorizontalDivider()
                    DropdownMenuItem(text = { Text(tr("ลบแชต"), color = Color(0xFFE5484D)) }, leadingIcon = { Icon(Icons.Filled.Delete, null, tint = Color(0xFFE5484D)) },
                        onClick = { ChatStore.delete(conv.id); menu = false })
                }
            } else {
                Row(Modifier.clip(RoundedCornerShape(10.dp)).clickable { modelMenu = true }.padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(AppSettings.currentModel.name, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, color = p.text)
                    Icon(Icons.Filled.KeyboardArrowDown, null, tint = p.text2, modifier = Modifier.size(18.dp))
                }
                ModelMenu(modelMenu) { modelMenu = false }
            }
        }
        if (conv == null || conv.messages.isEmpty()) {
            IconButton({ ChatStore.incognitoMode = !ChatStore.incognitoMode }) {
                Icon(Icons.Filled.VisibilityOff, tr("แชตไม่ระบุตัวตน"), tint = if (ChatStore.incognitoMode) p.accent else p.text2)
            }
        } else {
            IconButton({ ChatStore.newChat() }) { Icon(Icons.Outlined.Edit, tr("แชตใหม่"), tint = p.text) }
        }
    }
    if (renaming && conv != null) {
        var t by remember { mutableStateOf(conv.title) }
        AlertDialog(
            onDismissRequest = { renaming = false },
            title = { Text(tr("เปลี่ยนชื่อแชต")) },
            text = { OutlinedTextField(t, { t = it }, singleLine = true) },
            confirmButton = { TextButton({ ChatStore.rename(conv.id, t); renaming = false }) { Text(tr("บันทึก")) } },
            dismissButton = { TextButton({ renaming = false }) { Text(tr("ยกเลิก")) } },
        )
    }
}

@Composable
fun ModelMenu(expanded: Boolean, onDismiss: () -> Unit) {
    val p = C
    DropdownMenu(expanded, onDismiss) {
        ModelOption.presets.forEach { m ->
            val selected = AppSettings.customModel.isBlank() && AppSettings.modelId == m.id
            DropdownMenuItem(
                enabled = !m.isLocked,
                text = {
                    Column {
                        Text(m.name, fontWeight = FontWeight.Medium, color = if (m.isLocked) p.text3 else p.text)
                        Text(if (m.isLocked) tr("เร็วๆ นี้") else m.subtitle, fontSize = 12.sp, color = p.text2)
                    }
                },
                leadingIcon = { if (m.isAuto) Icon(Icons.Filled.AutoAwesome, null, tint = p.accent) },
                trailingIcon = { if (m.isLocked) Icon(Icons.Filled.Lock, null, tint = p.text3) else if (selected) Icon(Icons.Filled.Check, null, tint = p.accent) },
                onClick = { AppSettings.modelId = m.id; AppSettings.customModel = ""; onDismiss() },
            )
        }
    }
}

@Composable
private fun EmptyState(onSuggestion: (String) -> Unit) {
    val p = C
    val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
    val greeting = when (hour) { in 5..11 -> tr("อรุณสวัสดิ์"); in 12..16 -> tr("สวัสดีตอนบ่าย"); in 17..21 -> tr("สวัสดีตอนเย็น"); else -> tr("ดึกแล้วนะ") }
    val name = AppSettings.userName.trim()
    val project = ChatStore.project(ChatStore.pendingProjectId)
    Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
        if (ChatStore.incognitoMode) {
            Icon(Icons.Filled.VisibilityOff, null, tint = p.text2, modifier = Modifier.size(40.dp))
            Spacer(Modifier.size(14.dp))
            Text(tr("แชตไม่ระบุตัวตน"), fontFamily = Serif, fontSize = 28.sp, color = p.text)
            Spacer(Modifier.size(8.dp))
            Text(tr("แชตนี้จะไม่ถูกบันทึก และไม่ใช้ความจำ"), fontSize = 14.sp, color = p.text2, textAlign = TextAlign.Center)
            return@Column
        }
        ClayMark(46.dp, ring = p.accent, dot = p.accent)
        Spacer(Modifier.size(14.dp))
        Text(if (name.isEmpty()) greeting else "$greeting, $name", fontFamily = Serif, fontSize = 30.sp, color = p.text, textAlign = TextAlign.Center)
        if (project != null) {
            Spacer(Modifier.size(8.dp))
            Text(trf("ในโปรเจกต์ %@", project.name), fontSize = 14.sp, color = p.accent)
        }
        Spacer(Modifier.size(28.dp))
        val suggestions = listOf(
            tr("ช่วยวางแผนเที่ยว 3 วัน"), tr("อธิบายเรื่องยากให้เข้าใจง่าย"), tr("เขียนโค้ดให้หน่อย"), tr("สรุปข่าววันนี้"),
        )
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            suggestions.forEach { s ->
                Text(s, fontSize = 14.sp, color = p.text2, modifier = Modifier.clip(CircleShape).border(0.5.dp, p.border, CircleShape)
                    .clickable { onSuggestion(s) }.padding(horizontal = 14.dp, vertical = 9.dp))
            }
        }
    }
}

// MARK: - Composer

class ComposerState {
    var text by mutableStateOf("")
    val images = mutableStateListOf<ImageAttachment>()
    val files = mutableStateListOf<FileAttachment>()
    var skill by mutableStateOf<Skill?>(null)
}

@Composable
private fun Composer(state: ComposerState, onVoice: () -> Unit) {
    val p = C
    val context = LocalContext.current
    var plusMenu by remember { mutableStateOf(false) }
    var modelMenu by remember { mutableStateOf(false) }
    var notice by remember { mutableStateOf<String?>(null) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicturePreview()) { bmp: Bitmap? ->
        bmp?.let { ImageStore.save(it) }?.let { state.images.add(it) }
    }
    val photos = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(6)) { uris ->
        uris.forEach { u -> ImageStore.fromUri(context, u)?.let { state.images.add(it) } }
    }
    val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        uris.forEach { u ->
            val f = FileStore.import(context, u)
            if (f != null) state.files.add(f) else notice = tr("รองรับเฉพาะ PDF และไฟล์ข้อความ")
        }
    }

    val slash = state.text.startsWith("/") && !state.text.contains(" ")
    val matches = if (slash) ChatStore.skillMatches(state.text.drop(1)) else emptyList()
    val canSend = state.text.isNotBlank() || state.images.isNotEmpty() || state.files.isNotEmpty()

    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
        AnimatedVisibility(matches.isNotEmpty()) {
            Column(Modifier.fillMaxWidth().padding(bottom = 6.dp).clip(RoundedCornerShape(14.dp)).background(p.composer).border(0.5.dp, p.border, RoundedCornerShape(14.dp))) {
                matches.take(5).forEach { s ->
                    Row(Modifier.fillMaxWidth().clickable { state.skill = s; state.text = "" }.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(s.emoji, fontSize = 18.sp)
                        Spacer(Modifier.width(10.dp))
                        Column {
                            Text("/${s.command}", fontWeight = FontWeight.SemiBold, color = p.text, fontSize = 14.sp)
                            Text(s.summary.ifEmpty { s.name }, color = p.text2, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
        notice?.let {
            LaunchedEffect(it) { kotlinx.coroutines.delay(2500); notice = null }
            Text(it, color = Color(0xFFFF9800), fontSize = 12.sp, modifier = Modifier.padding(bottom = 4.dp))
        }
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(p.composer).border(0.5.dp, p.border, RoundedCornerShape(24.dp)).padding(10.dp)) {
            if (state.images.isNotEmpty() || state.files.isNotEmpty() || state.skill != null) {
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    state.skill?.let { s ->
                        Row(Modifier.clip(CircleShape).background(p.accent.copy(alpha = 0.15f)).padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("${s.emoji} /${s.command}", color = p.accent, fontSize = 13.sp)
                            Spacer(Modifier.width(4.dp))
                            Icon(Icons.Filled.Close, null, tint = p.accent, modifier = Modifier.size(14.dp).clickable { state.skill = null })
                        }
                    }
                    state.images.forEach { img ->
                        Box {
                            ImageThumb(img, Modifier.size(64.dp).clip(RoundedCornerShape(12.dp)))
                            Box(Modifier.align(Alignment.TopEnd).padding(3.dp).size(20.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.6f))
                                .clickable { state.images.remove(img) }, contentAlignment = Alignment.Center) {
                                Icon(Icons.Filled.Close, null, tint = Color.White, modifier = Modifier.size(12.dp))
                            }
                        }
                    }
                    state.files.forEach { f -> FileChip(f) { state.files.remove(f) } }
                }
            }
            Box(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp)) {
                if (state.text.isEmpty()) Text(if (ChatStore.current?.messages?.isNotEmpty() == true) tr("ตอบกลับ Clay…") else tr("คุยกับ Clay"), color = p.text3, fontSize = 16.sp)
                BasicTextField(
                    state.text, { state.text = it },
                    textStyle = TextStyle(fontSize = 16.sp, color = p.text, lineHeight = 22.sp),
                    cursorBrush = SolidColor(p.accent),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 24.dp, max = 180.dp),
                )
            }
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Box {
                    RoundIcon(Icons.Filled.Add, p.code, p.text) { plusMenu = true }
                    DropdownMenu(plusMenu, { plusMenu = false }) {
                        DropdownMenuItem(text = { Text(tr("ถ่ายรูป")) }, leadingIcon = { Icon(Icons.Filled.CameraAlt, null) }, onClick = { plusMenu = false; camera.launch(null) })
                        DropdownMenuItem(text = { Text(tr("รูปภาพ")) }, leadingIcon = { Icon(Icons.Filled.Image, null) }, onClick = {
                            plusMenu = false; photos.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                        })
                        DropdownMenuItem(text = { Text(tr("ไฟล์")) }, leadingIcon = { Icon(Icons.AutoMirrored.Filled.InsertDriveFile, null) }, onClick = {
                            plusMenu = false; files.launch(arrayOf("application/pdf", "text/*", "application/json", "text/csv"))
                        })
                        HorizontalDivider()
                        DropdownMenuItem(
                            text = { Text(tr("ค้นหาเว็บ")) }, leadingIcon = { Icon(Icons.Filled.Language, null) },
                            trailingIcon = { Switch(AppSettings.webSearch, { AppSettings.webSearch = it }) },
                            onClick = { AppSettings.webSearch = !AppSettings.webSearch },
                        )
                        if (ChatStore.skills.any { it.isEnabled }) {
                            HorizontalDivider()
                            ChatStore.skills.filter { it.isEnabled }.take(6).forEach { s ->
                                DropdownMenuItem(text = { Text("${s.emoji} ${s.name}") }, onClick = { state.skill = s; plusMenu = false })
                            }
                        }
                    }
                }
                if (AppSettings.webSearch) {
                    Spacer(Modifier.width(6.dp))
                    Icon(Icons.Filled.Language, null, tint = p.accent, modifier = Modifier.size(18.dp))
                }
                Spacer(Modifier.weight(1f))
                Box {
                    Row(Modifier.clip(CircleShape).clickable { modelMenu = true }.padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(AppSettings.currentModel.name, fontSize = 13.sp, color = p.text2, maxLines = 1)
                        Icon(Icons.Filled.KeyboardArrowDown, null, tint = p.text2, modifier = Modifier.size(16.dp))
                    }
                    ModelMenu(modelMenu) { modelMenu = false }
                }
                Spacer(Modifier.width(6.dp))
                when {
                    ChatStore.isStreaming -> RoundIcon(Icons.Filled.Stop, p.text, p.background) { ChatStore.stop() }
                    canSend -> RoundIcon(Icons.Filled.ArrowUpward, p.accent, Color.White) {
                        ChatStore.send(state.text, state.images.toList(), state.files.toList(), state.skill?.id)
                        state.text = ""; state.images.clear(); state.files.clear(); state.skill = null
                    }
                    else -> RoundIcon(Icons.Filled.GraphicEq, p.text, p.background, onClick = onVoice)
                }
            }
        }
    }
}

@Composable
fun RoundIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, bg: Color, fg: Color, size: androidx.compose.ui.unit.Dp = 36.dp, onClick: () -> Unit) {
    Box(Modifier.size(size).clip(CircleShape).background(bg).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = fg, modifier = Modifier.size(size * 0.55f))
    }
}

@Suppress("unused") private val keep = Icons.Filled.Mic
