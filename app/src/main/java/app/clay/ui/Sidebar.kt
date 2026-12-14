package app.clay.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.StarBorder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.clay.AppSettings
import app.clay.ChatStore
import app.clay.Conversation
import app.clay.GoogleAccount
import app.clay.tr

@Composable
fun Sidebar(close: () -> Unit, openSettings: () -> Unit, showChats: () -> Unit) {
    val p = C
    var query by remember { mutableStateOf("") }
    val all = ChatStore.conversations.toList()
    val filtered = if (query.isBlank()) all else all.filter { c ->
        c.title.contains(query, true) || c.messages.any { it.text.contains(query, true) }
    }
    val starred = filtered.filter { it.isStarred }
    val recents = filtered.filter { !it.isStarred }

    Column(Modifier.fillMaxSize().background(p.sidebar).statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.padding(start = 20.dp, top = 14.dp, end = 16.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Clay", fontFamily = Serif, fontSize = 26.sp, color = p.text, modifier = Modifier.weight(1f))
        }
        Row(
            Modifier.padding(horizontal = 14.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(p.composer).padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.Search, null, tint = p.text3, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Box(Modifier.weight(1f)) {
                if (query.isEmpty()) Text(tr("ค้นหาแชต"), color = p.text3, fontSize = 15.sp)
                BasicTextField(query, { query = it }, singleLine = true, textStyle = TextStyle(color = p.text, fontSize = 15.sp), cursorBrush = SolidColor(p.accent), modifier = Modifier.fillMaxWidth())
            }
        }
        Row(
            Modifier.padding(horizontal = 14.dp, vertical = 10.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp))
                .clickable { ChatStore.newChat(); showChats(); close() }.padding(horizontal = 10.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(28.dp).clip(CircleShape).background(p.accent), contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.Add, null, tint = Color.White, modifier = Modifier.size(18.dp))
            }
            Spacer(Modifier.width(12.dp))
            Text(tr("แชตใหม่"), color = p.accent, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
        }
        LazyColumn(Modifier.weight(1f)) {
            if (starred.isNotEmpty()) {
                item { SectionLabel(tr("ติดดาว")) }
                items(starred, key = { "s" + it.id }) { ConversationRow(it) { ChatStore.select(it.id); showChats(); close() } }
            }
            if (recents.isNotEmpty()) {
                item { SectionLabel(tr("ล่าสุด")) }
                items(recents, key = { it.id }) { ConversationRow(it) { ChatStore.select(it.id); showChats(); close() } }
            }
            if (filtered.isEmpty()) item {
                Text(if (query.isBlank()) tr("ยังไม่มีแชต") else tr("ไม่พบแชต"), color = p.text3, fontSize = 14.sp, modifier = Modifier.padding(20.dp))
            }
        }
        Row(Modifier.fillMaxWidth().clickable(onClick = openSettings).padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Avatar(36.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(AppSettings.userName.ifBlank { GoogleAccount.profile?.name ?: "Clay" }, color = p.text, fontWeight = FontWeight.Medium, fontSize = 15.sp, maxLines = 1)
                GoogleAccount.profile?.email?.let { Text(it, color = p.text2, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
            }
            Icon(Icons.Filled.Settings, null, tint = p.text2)
        }
    }
}

@Composable
fun Avatar(size: androidx.compose.ui.unit.Dp) {
    val p = C
    val pic = GoogleAccount.profile?.picture
    if (pic != null) {
        coil.compose.AsyncImage(pic, null, Modifier.size(size).clip(CircleShape), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
    } else {
        val initial = (AppSettings.userName.ifBlank { GoogleAccount.profile?.name ?: "C" }).take(1).uppercase()
        Box(Modifier.size(size).clip(CircleShape).background(p.accent), contentAlignment = Alignment.Center) {
            Text(initial, color = Color.White, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
fun SectionLabel(text: String) {
    Text(text, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = C.text3, modifier = Modifier.padding(start = 24.dp, top = 14.dp, bottom = 6.dp))
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ConversationRow(c: Conversation, onClick: () -> Unit) {
    val p = C
    var menu by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    val selected = ChatStore.currentId == c.id
    Box {
        Row(
            Modifier.padding(horizontal = 10.dp).fillMaxWidth().clip(RoundedCornerShape(10.dp))
                .background(if (selected) p.composer else Color.Transparent)
                .combinedClickable(onClick = onClick, onLongClick = { menu = true }).padding(horizontal = 14.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (c.theme == "love") { Text("♥", color = Color(0xFFF0457F), fontSize = 12.sp); Spacer(Modifier.width(6.dp)) }
            Text(c.title, color = p.text, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            ChatStore.project(c.projectId)?.let { Text(it.name, color = p.text3, fontSize = 11.sp, maxLines = 1, modifier = Modifier.padding(start = 6.dp)) }
        }
        DropdownMenu(menu, { menu = false }) {
            DropdownMenuItem(text = { Text(if (c.isStarred) tr("เลิกติดดาว") else tr("ติดดาว")) }, leadingIcon = { Icon(if (c.isStarred) Icons.Filled.Star else Icons.Filled.StarBorder, null) },
                onClick = { ChatStore.toggleStar(c.id); menu = false })
            DropdownMenuItem(text = { Text(tr("เปลี่ยนชื่อ")) }, leadingIcon = { Icon(Icons.Filled.Edit, null) }, onClick = { menu = false; renaming = true })
            DropdownMenuItem(text = { Text(tr("ลบ"), color = Color(0xFFE5484D)) }, leadingIcon = { Icon(Icons.Filled.Delete, null, tint = Color(0xFFE5484D)) },
                onClick = { ChatStore.delete(c.id); menu = false })
        }
    }
    if (renaming) {
        var t by remember { mutableStateOf(c.title) }
        AlertDialog(
            onDismissRequest = { renaming = false },
            title = { Text(tr("เปลี่ยนชื่อแชต")) },
            text = { OutlinedTextField(t, { t = it }, singleLine = true) },
            confirmButton = { TextButton({ ChatStore.rename(c.id, t); renaming = false }) { Text(tr("บันทึก")) } },
            dismissButton = { TextButton({ renaming = false }) { Text(tr("ยกเลิก")) } },
        )
    }
}
