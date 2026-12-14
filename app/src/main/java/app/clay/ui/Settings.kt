package app.clay.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Extension
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.filled.Widgets
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.clay.AIService
import app.clay.AppLanguage
import app.clay.AppSettings
import app.clay.ChatStore
import app.clay.Connector
import app.clay.ConnectorManager
import app.clay.ConnectorPreset
import app.clay.GeminiLive
import app.clay.GoogleAccount
import app.clay.ModelOption
import app.clay.Provider
import app.clay.ResponseStyle
import app.clay.Skill
import app.clay.tr
import app.clay.trf
import kotlinx.coroutines.launch
import java.util.zip.ZipInputStream

private enum class Page { MAIN, ACCOUNT, GENERAL, AI, PERSONAL, CAPABILITIES, MEMORY, SKILLS, CONNECTORS, VOICE, PRIVACY, ABOUT }

@Composable
fun SettingsSheet(onClose: () -> Unit) {
    var page by remember { mutableStateOf(Page.MAIN) }
    FullScreenDialog(onClose) {
        BackHandler { if (page == Page.MAIN) onClose() else page = Page.MAIN }
        AnimatedContent(page, label = "settings") { pg ->
            Column(Modifier.fillMaxSize().navigationBarsPadding()) {
                val title = when (pg) {
                    Page.MAIN -> tr("ตั้งค่า"); Page.ACCOUNT -> "Google"; Page.GENERAL -> tr("ทั่วไป"); Page.AI -> tr("โมเดลและ API key")
                    Page.PERSONAL -> tr("ปรับให้เป็นของคุณ"); Page.CAPABILITIES -> tr("ความสามารถ"); Page.MEMORY -> tr("ความจำ")
                    Page.SKILLS -> "Skills"; Page.CONNECTORS -> "Connectors"; Page.VOICE -> tr("โหมดเสียง"); Page.PRIVACY -> tr("ความเป็นส่วนตัว")
                    Page.ABOUT -> tr("เกี่ยวกับ")
                }
                SheetHeader(title, null, { if (pg == Page.MAIN) onClose() else page = Page.MAIN })
                Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    when (pg) {
                        Page.MAIN -> MainPage { page = it }
                        Page.ACCOUNT -> AccountPage()
                        Page.GENERAL -> GeneralPage()
                        Page.AI -> AIPage()
                        Page.PERSONAL -> PersonalPage()
                        Page.CAPABILITIES -> CapabilitiesPage()
                        Page.MEMORY -> MemoryPage()
                        Page.SKILLS -> SkillsPage()
                        Page.CONNECTORS -> ConnectorsPage()
                        Page.VOICE -> VoicePage()
                        Page.PRIVACY -> PrivacyPage(onClose)
                        Page.ABOUT -> AboutPage()
                    }
                    Spacer(Modifier.size(24.dp))
                }
            }
        }
    }
}

// MARK: - Building blocks

@Composable
fun Group(title: String? = null, footer: String? = null, content: @Composable ColumnScope.() -> Unit) {
    val p = C
    Column {
        if (title != null) Text(title, fontSize = 13.sp, color = p.text2, fontWeight = FontWeight.Medium, modifier = Modifier.padding(start = 6.dp, bottom = 6.dp))
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(p.composer).border(0.5.dp, p.border, RoundedCornerShape(16.dp)), content = content)
        if (footer != null) Text(footer, fontSize = 12.sp, color = p.text3, modifier = Modifier.padding(start = 6.dp, top = 6.dp, end = 6.dp))
    }
}

@Composable
fun NavRow(icon: ImageVector?, title: String, value: String? = null, onClick: () -> Unit) {
    val p = C
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) { Icon(icon, null, tint = p.text2, modifier = Modifier.size(20.dp)); Spacer(Modifier.width(14.dp)) }
        Text(title, color = p.text, fontSize = 15.sp, modifier = Modifier.weight(1f))
        if (value != null) Text(value, color = p.text2, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 8.dp))
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = p.text3)
    }
}

@Composable
fun ToggleRow(title: String, subtitle: String? = null, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    val p = C
    Row(Modifier.fillMaxWidth().clickable(enabled = enabled) { onChange(!checked) }.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = if (enabled) p.text else p.text3, fontSize = 15.sp)
            if (subtitle != null) Text(subtitle, color = p.text2, fontSize = 12.sp)
        }
        Switch(checked, onChange, enabled = enabled)
    }
}

@Composable
fun ChoiceRow(title: String, selected: Boolean, subtitle: String? = null, enabled: Boolean = true, onClick: () -> Unit) {
    val p = C
    Row(Modifier.fillMaxWidth().clickable(enabled = enabled, onClick = onClick).padding(horizontal = 14.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = if (enabled) p.text else p.text3, fontSize = 15.sp)
            if (subtitle != null) Text(subtitle, color = p.text2, fontSize = 12.sp)
        }
        if (selected) Icon(Icons.Filled.Check, null, tint = p.accent)
        else if (!enabled) Icon(Icons.Filled.Lock, null, tint = p.text3, modifier = Modifier.size(18.dp))
    }
}

@Composable
private fun Divider() = Box(Modifier.fillMaxWidth().padding(start = 14.dp).size(width = 0.dp, height = 0.5.dp).background(C.divider))

// MARK: - Pages

@Composable
private fun MainPage(go: (Page) -> Unit) {
    val p = C
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(p.composer).clickable { go(Page.ACCOUNT) }.padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Avatar(52.dp)
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(AppSettings.userName.ifBlank { GoogleAccount.profile?.name ?: "Clay" }, fontWeight = FontWeight.SemiBold, fontSize = 17.sp, color = p.text)
            Text(GoogleAccount.profile?.email ?: tr("ยังไม่ได้ล็อกอิน"), fontSize = 13.sp, color = p.text2)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = p.text3)
    }
    Group {
        NavRow(Icons.Filled.Palette, tr("ทั่วไป"), AppSettings.language.label) { go(Page.GENERAL) }
        NavRow(Icons.Filled.Key, tr("โมเดลและ API key"), AppSettings.currentModel.name) { go(Page.AI) }
        NavRow(Icons.Filled.Person, tr("ปรับให้เป็นของคุณ")) { go(Page.PERSONAL) }
    }
    Group {
        NavRow(Icons.Filled.Tune, tr("ความสามารถ")) { go(Page.CAPABILITIES) }
        NavRow(Icons.Filled.Psychology, tr("ความจำ"), ChatStore.memories.size.toString()) { go(Page.MEMORY) }
        NavRow(Icons.Filled.AutoAwesome, "Skills", ChatStore.skills.count { it.isEnabled }.toString()) { go(Page.SKILLS) }
        NavRow(Icons.Filled.Extension, "Connectors", ConnectorManager.active.size.takeIf { it > 0 }?.toString()) { go(Page.CONNECTORS) }
        NavRow(Icons.Filled.Mic, tr("โหมดเสียง")) { go(Page.VOICE) }
    }
    Group {
        NavRow(Icons.Filled.Lock, tr("ความเป็นส่วนตัว")) { go(Page.PRIVACY) }
        NavRow(Icons.Filled.Info, tr("เกี่ยวกับ"), "Clay 9.3") { go(Page.ABOUT) }
    }
}

@Composable
private fun AccountPage() {
    val p = C
    val scope = rememberCoroutineScope()
    var confirmOut by remember { mutableStateOf(false) }
    val g = GoogleAccount
    Group {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Avatar(56.dp)
            Spacer(Modifier.width(14.dp))
            Column {
                Text(g.profile?.name ?: "-", fontWeight = FontWeight.SemiBold, fontSize = 17.sp, color = p.text)
                Text(g.profile?.email ?: "", fontSize = 13.sp, color = p.text2)
            }
        }
    }
    Group(tr("ให้ Clay ใช้บริการของ Google"), tr("เปิดเพื่อให้ AI ค้นหา อ่าน และร่างอีเมล หรืออ่านและสร้างไฟล์ใน Drive ได้ ระบบจะถามสิทธิ์จาก Google ก่อน")) {
        ToggleRow("Gmail", tr("ค้นหา อ่าน ร่าง และส่งอีเมล (ส่งต้องกดอนุญาตก่อน)"), g.hasGmail, enabled = !g.isWorking) { on -> scope.launch { g.setGmail(on) } }
        ToggleRow("Google Drive", tr("ค้นหา อ่าน และสร้าง Google Doc"), g.hasDrive, enabled = !g.isWorking) { on -> scope.launch { g.setDrive(on) } }
    }
    if (g.isWorking) CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp, color = p.accent)
    g.lastError?.let { Text(it, color = Color(0xFFFF9800), fontSize = 13.sp) }
    Group {
        Text(tr("ออกจากระบบ"), color = Color(0xFFE5484D), fontSize = 15.sp, modifier = Modifier.fillMaxWidth().clickable { confirmOut = true }.padding(16.dp))
    }
    if (confirmOut) AlertDialog(
        onDismissRequest = { confirmOut = false },
        title = { Text(tr("ออกจากระบบ Google?")) },
        text = { Text(tr("แชตในเครื่องจะยังอยู่ คุณต้องล็อกอินใหม่เพื่อใช้ Clay ต่อ")) },
        confirmButton = { TextButton({ confirmOut = false; scope.launch { g.signOut() } }) { Text(tr("ออกจากระบบ"), color = Color(0xFFE5484D)) } },
        dismissButton = { TextButton({ confirmOut = false }) { Text(tr("ยกเลิก")) } },
    )
}

@Composable
private fun GeneralPage() {
    Group(tr("ภาษาของแอป")) {
        AppLanguage.entries.forEach { l -> ChoiceRow(l.label, AppSettings.language == l) { AppSettings.language = l } }
    }
    Group(tr("ธีม")) {
        listOf("system" to tr("ตามระบบ"), "light" to tr("สว่าง"), "dark" to tr("มืด")).forEach { (k, label) ->
            ChoiceRow(label, AppSettings.appearance == k) { AppSettings.appearance = k }
        }
    }
    Group(tr("ภาษาที่พูด"), tr("ใช้กับไมค์และโหมดคุยด้วยเสียง แยกจากภาษาของแอป")) {
        listOf("th-TH" to "ไทย", "en-US" to "English").forEach { (k, label) ->
            ChoiceRow(label, AppSettings.speechLanguage == k) { AppSettings.speechLanguage = k }
        }
    }
    Group {
        ToggleRow(tr("การสั่น"), checked = AppSettings.haptics) { AppSettings.haptics = it }
    }
}

@Composable
private fun AIPage() {
    val p = C
    Group(tr("โมเดลเริ่มต้น")) {
        ModelOption.presets.forEach { m ->
            ChoiceRow(m.name, AppSettings.customModel.isBlank() && AppSettings.modelId == m.id, if (m.isLocked) tr("เร็วๆ นี้") else m.subtitle, enabled = !m.isLocked) {
                AppSettings.modelId = m.id; AppSettings.customModel = ""
            }
        }
    }
    var custom by remember { mutableStateOf(AppSettings.customModel) }
    Group(tr("โมเดลอื่น (ไม่บังคับ)"), tr("ใส่ model id ของ Gemini หรือ Groq เพื่อใช้แทนตัวที่เลือกไว้")) {
        OutlinedTextField(custom, { custom = it; AppSettings.customModel = it.trim() }, placeholder = { Text(tr("model id เช่น gemini-4-hydrogen")) },
            singleLine = true, modifier = Modifier.fillMaxWidth().padding(10.dp))
    }
    KeyField("Gemini", Provider.GEMINI, "https://aistudio.google.com/apikey")
    KeyField("Groq", Provider.GROQ, "https://console.groq.com/keys")
    Group(footer = tr("key ถูกเก็บใน Keychain ของเครื่องนี้เท่านั้น").replace("Keychain", "Keystore")) {
        ChoiceRow("Claude (Anthropic)", false, tr("เร็วๆ นี้"), enabled = false) {}
    }
    Group(tr("รูปแบบคำตอบ")) {
        ResponseStyle.entries.forEach { s ->
            val label = when (s) { ResponseStyle.NORMAL -> tr("ปกติ"); ResponseStyle.CONCISE -> tr("กระชับ"); ResponseStyle.EXPLANATORY -> tr("อธิบายละเอียด"); ResponseStyle.FORMAL -> tr("ทางการ") }
            ChoiceRow(label, AppSettings.style == s) { AppSettings.styleKey = s.key }
        }
    }
    Group {
        ToggleRow(tr("แสดงกระบวนการคิด"), checked = AppSettings.showThinking) { AppSettings.showThinking = it }
        ToggleRow(tr("ค้นหาเว็บ"), tr("ใช้ Google Search กับโมเดล Gemini"), AppSettings.webSearch) { AppSettings.webSearch = it }
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
            Text(trf("ความยาวคำตอบสูงสุด: %@ tokens", AppSettings.maxTokens.toString()), color = p.text, fontSize = 15.sp)
            Slider(AppSettings.maxTokens.toFloat(), { AppSettings.maxTokens = (it / 1024).toInt().coerceAtLeast(1) * 1024 }, valueRange = 1024f..32768f)
        }
    }
}

@Composable
private fun KeyField(name: String, provider: Provider, url: String) {
    val p = C
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val saved = AppSettings.apiKey(provider)
    var text by remember(saved) { mutableStateOf(saved) }
    var status by remember { mutableStateOf<String?>(null) }
    var checking by remember { mutableStateOf(false) }
    Group("$name API key") {
        OutlinedTextField(text, { text = it; status = null }, singleLine = true, placeholder = { Text("API key") },
            visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            modifier = Modifier.fillMaxWidth().padding(10.dp))
        Row(Modifier.padding(horizontal = 10.dp).padding(bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton({ try { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } catch (e: Exception) { } }) { Text(tr("สร้าง key"), color = p.accent) }
            Spacer(Modifier.weight(1f))
            if (saved.isNotEmpty()) TextButton({ text = ""; if (provider == Provider.GEMINI) AppSettings.geminiKey = "" else AppSettings.groqKey = ""; status = null }) { Text(tr("ลบ"), color = Color(0xFFE5484D)) }
            TextButton({
                checking = true
                scope.launch {
                    status = try {
                        AIService.validateKey(provider, text.trim())
                        if (provider == Provider.GEMINI) AppSettings.geminiKey = text else AppSettings.groqKey = text
                        "✓ " + tr("เชื่อมต่อแล้ว")
                    } catch (e: Exception) { e.message ?: tr("ใช้ไม่ได้") }
                    checking = false
                }
            }, enabled = text.isNotBlank() && !checking) { Text(if (checking) tr("กำลังตรวจสอบ…") else tr("บันทึก")) }
        }
        status?.let { Text(it, fontSize = 12.sp, color = if (it.startsWith("✓")) Color(0xFF30A46C) else Color(0xFFFF9800), modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 10.dp)) }
        if (saved.isNotEmpty() && status == null) Text("✓ " + tr("เชื่อมต่อแล้ว"), fontSize = 12.sp, color = Color(0xFF30A46C), modifier = Modifier.padding(start = 14.dp, bottom = 10.dp))
    }
}

@Composable
private fun PersonalPage() {
    var name by remember { mutableStateOf(AppSettings.userName) }
    var about by remember { mutableStateOf(AppSettings.aboutUser) }
    var system by remember { mutableStateOf(AppSettings.systemPrompt) }
    Group(tr("ชื่อที่ให้ Clay เรียก")) {
        OutlinedTextField(name, { name = it; AppSettings.userName = it }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(10.dp))
    }
    Group(tr("เกี่ยวกับคุณ"), tr("เช่น อาชีพ ความสนใจ หรืออยากให้ตอบแบบไหน")) {
        OutlinedTextField(about, { about = it; AppSettings.aboutUser = it }, modifier = Modifier.fillMaxWidth().heightIn(min = 110.dp).padding(10.dp))
    }
    Group(tr("คำสั่งเพิ่มเติม (System prompt)")) {
        OutlinedTextField(system, { system = it; AppSettings.systemPrompt = it }, modifier = Modifier.fillMaxWidth().heightIn(min = 110.dp).padding(10.dp))
    }
}

@Composable
private fun CapabilitiesPage() {
    val s = AppSettings
    Group(tr("สร้างสรรค์")) {
        ToggleRow("Artifacts", tr("เว็บ แอป เกม และเอกสารที่เปิดดูได้"), s.artifactsEnabled) { s.artifactsEnabled = it }
        ToggleRow(tr("กราฟและแผนภาพในคำตอบ"), checked = s.inlineVisualsEnabled) { s.inlineVisualsEnabled = it }
        ToggleRow(tr("สร้างไฟล์ให้ดาวน์โหลด"), checked = s.fileCreationEnabled) { s.fileCreationEnabled = it }
    }
    Group("Agent", tr("Clay ทำงานบนโทรศัพท์ให้คุณ เช่น ลงปฏิทิน ตั้งปลุก เปิดแผนที่ โทร หรือร่างข้อความ (คุณกดส่งเอง)")) {
        ToggleRow(tr("ให้ Clay ทำงานบนเครื่อง"), checked = s.agentEnabled) { s.agentEnabled = it }
        ToggleRow(tr("เปิดแอปอื่นให้อัตโนมัติ"), tr("ปิดไว้ = ต้องกดปุ่ม \"เปิด\" เอง"), s.agentAutoOpen, enabled = s.agentEnabled) { s.agentAutoOpen = it }
        ToggleRow(tr("เบราว์เซอร์ของ Clay"), tr("ให้ AI ใช้เว็บไซต์จริงแทนคุณ หยุดรอคุณเมื่อเจอ CAPTCHA หรือการชำระเงิน"), s.browserEnabled, enabled = s.agentEnabled) { s.browserEnabled = it }
        ToggleRow(tr("ตำแหน่งที่ตั้ง"), tr("ใช้หาที่ใกล้ๆ เส้นทาง และสภาพอากาศ"), s.locationEnabled, enabled = s.agentEnabled) { s.locationEnabled = it }
    }
    val context = LocalContext.current
    val serviceOn = app.clay.ClayAccessibilityService.instance != null
    Group(tr("ควบคุมหน้าจอ"), tr("ให้ Clay เปิดแอปอื่นแล้วกด พิมพ์ และเลื่อนแทนคุณ เช่น ส่งไลน์ จะหยุดถามคุณก่อนส่ง จ่ายเงิน หรือลบทุกครั้ง และไม่กรอกรหัสผ่านให้\n\nถ้าเปิดไม่ได้ (Android 13 ขึ้นไป): ตั้งค่า → แอป → Clay → ⋮ → อนุญาตการตั้งค่าที่จำกัด แล้วลองใหม่")) {
        ToggleRow(tr("ให้ AI ควบคุมหน้าจอได้"), checked = s.screenControlEnabled, enabled = s.agentEnabled) { s.screenControlEnabled = it }
        NavRow(Icons.Filled.Widgets, tr("สิทธิ์การช่วยเหลือพิเศษ"), if (serviceOn) tr("เปิดอยู่") else tr("ยังไม่ได้เปิด")) {
            app.clay.ClayAccessibilityService.openSettings(context)
        }
    }
    Group(tr("แอปแผนที่")) {
        ChoiceRow("Google Maps", s.mapsApp == "google") { s.mapsApp = "google" }
        ChoiceRow(tr("แอปแผนที่เริ่มต้นของเครื่อง"), s.mapsApp != "google") { s.mapsApp = "default" }
    }
    Group(footer = tr("แจ้งเตือนเมื่อ Clay ตอบเสร็จหรือต้องการให้คุณช่วย ขณะที่คุณอยู่นอกแอป")) {
        ToggleRow(tr("การแจ้งเตือนสถานะ"), checked = s.liveNotifications) { on ->
            s.liveNotifications = on
            if (on && android.os.Build.VERSION.SDK_INT >= 33) ChatStore.scope.launch { app.clay.requestPermissions(android.Manifest.permission.POST_NOTIFICATIONS) }
        }
    }
}

@Composable
private fun MemoryPage() {
    val p = C
    var confirm by remember { mutableStateOf(false) }
    Group(footer = tr("AI จะเก็บข้อมูลที่ควรจำจากแชต เช่น ชื่อ งาน หรือสิ่งที่ชอบ แล้วนำไปใช้ในทุกแชต ข้อมูลเก็บในเครื่องนี้เท่านั้น")) {
        ToggleRow(tr("ใช้ความจำ"), checked = AppSettings.memoryEnabled) { AppSettings.memoryEnabled = it }
    }
    if (ChatStore.memories.isEmpty()) Text(tr("ยังไม่มีความจำ"), color = p.text3, fontSize = 14.sp)
    else Group(trf("สิ่งที่ Clay จำ (%@)", ChatStore.memories.size.toString())) {
        ChatStore.memories.toList().forEach { m ->
            Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(m.text, color = p.text, fontSize = 14.sp, modifier = Modifier.weight(1f))
                ToolIcon(Icons.Filled.Delete) { ChatStore.deleteMemory(m.id) }
            }
        }
    }
    if (ChatStore.memories.isNotEmpty()) TextButton({ confirm = true }) { Text(tr("ลบความจำทั้งหมด"), color = Color(0xFFE5484D)) }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text(tr("ลบความจำทั้งหมด?")) },
        confirmButton = { TextButton({ ChatStore.memories.toList().forEach { ChatStore.deleteMemory(it.id) }; confirm = false }) { Text(tr("ลบ"), color = Color(0xFFE5484D)) } },
        dismissButton = { TextButton({ confirm = false }) { Text(tr("ยกเลิก")) } },
    )
}

/** Parses a SKILL.md (YAML front matter with name/description, then Markdown instructions). */
fun parseSkill(text: String, fileName: String): Skill {
    var name = fileName.substringBeforeLast('.')
    var summary = ""
    var body = text
    val lines = text.replace("\r\n", "\n").split("\n")
    if (lines.firstOrNull()?.trim() == "---") {
        val end = lines.drop(1).indexOfFirst { it.trim() == "---" }
        if (end >= 0) {
            for (line in lines.subList(1, end + 1)) {
                val parts = line.split(":", limit = 2).map { it.trim() }
                if (parts.size != 2) continue
                val v = parts[1].trim('"', '\'')
                when (parts[0].lowercase()) { "name" -> name = v; "description" -> summary = v }
            }
            body = lines.drop(end + 2).joinToString("\n").trim()
        }
    }
    if (name.uppercase() == "SKILL") name = tr("Skill ใหม่")
    return Skill(name = name, command = Skill.cleanCommand(name), summary = summary.ifEmpty { body.take(120) }, instructions = body)
}

@Composable
private fun SkillsPage() {
    val p = C
    val context = LocalContext.current
    var editing by remember { mutableStateOf<Skill?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val importer = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        try {
            var fileName = "skill.md"
            context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) fileName = c.getString(0) ?: fileName }
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: throw Exception()
            val ext = fileName.substringAfterLast('.', "").lowercase()
            val skill = if (ext == "zip" || ext == "skill" || (bytes.size > 3 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte())) {
                var found: Pair<String, String>? = null
                var firstMd: Pair<String, String>? = null
                ZipInputStream(bytes.inputStream()).use { zip ->
                    var e = zip.nextEntry
                    while (e != null) {
                        val n = e.name.substringAfterLast('/')
                        if (!e.isDirectory && n.lowercase().endsWith(".md")) {
                            val t = zip.readBytes().toString(Charsets.UTF_8)
                            if (n.lowercase() == "skill.md") { found = n to t; break }
                            if (firstMd == null) firstMd = n to t
                        }
                        e = zip.nextEntry
                    }
                }
                val (n, t) = found ?: firstMd ?: throw Exception(tr("ไม่พบไฟล์ SKILL.md ในไฟล์นี้"))
                parseSkill(t, if (n.lowercase() == "skill.md") fileName else n)
            } else parseSkill(bytes.toString(Charsets.UTF_8), fileName)
            ChatStore.addSkill(skill)
            error = null
        } catch (e: Exception) {
            error = e.message ?: tr("นำเข้าไม่สำเร็จ")
        }
    }
    Group(footer = tr("พิมพ์ / ในช่องแชตเพื่อเรียกใช้ Skill")) {
        ToggleRow(tr("ให้ AI เลือกใช้ Skill อัตโนมัติ"), checked = AppSettings.skillsAuto) { AppSettings.skillsAuto = it }
    }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton({ editing = Skill(name = "", command = "", instructions = "") }) { Text(tr("+ สร้าง Skill"), color = p.accent) }
        TextButton({ importer.launch(arrayOf("*/*")) }) { Text(tr("นำเข้า (.md / .skill / .zip)"), color = p.accent) }
    }
    error?.let { Text(it, color = Color(0xFFFF9800), fontSize = 13.sp) }
    Group(trf("Skill ของคุณ (%@)", ChatStore.skills.size.toString())) {
        ChatStore.skills.toList().forEach { s ->
            Row(Modifier.fillMaxWidth().clickable { editing = s }.padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(s.emoji, fontSize = 20.sp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(s.name, color = p.text, fontSize = 15.sp)
                    Text("/${s.command}", color = p.text2, fontSize = 12.sp)
                }
                Switch(s.isEnabled, { ChatStore.updateSkill(s.copy(isEnabled = it)) })
            }
        }
    }
    editing?.let { s -> SkillEditor(s) { editing = null } }
}

@Composable
private fun SkillEditor(s: Skill, onClose: () -> Unit) {
    var name by remember { mutableStateOf(s.name) }
    var emoji by remember { mutableStateOf(s.emoji) }
    var summary by remember { mutableStateOf(s.summary) }
    var instructions by remember { mutableStateOf(s.instructions) }
    val isNew = ChatStore.skills.none { it.id == s.id }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(if (isNew) tr("Skill ใหม่") else s.name) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(emoji, { emoji = it.take(2) }, modifier = Modifier.width(70.dp), singleLine = true)
                    OutlinedTextField(name, { name = it }, label = { Text(tr("ชื่อ")) }, singleLine = true)
                }
                OutlinedTextField(summary, { summary = it }, label = { Text(tr("ใช้เมื่อไหร่")) })
                OutlinedTextField(instructions, { instructions = it }, label = { Text(tr("คำสั่งสำหรับ AI")) }, modifier = Modifier.heightIn(min = 140.dp))
            }
        },
        confirmButton = {
            TextButton({
                if (name.isNotBlank() && instructions.isNotBlank()) {
                    val updated = s.copy(name = name.trim(), command = Skill.cleanCommand(name), emoji = emoji.ifBlank { "🧩" }, summary = summary.trim(), instructions = instructions.trim())
                    if (isNew) ChatStore.addSkill(updated) else ChatStore.updateSkill(updated)
                }
                onClose()
            }) { Text(tr("บันทึก")) }
        },
        dismissButton = {
            Row {
                if (!isNew) TextButton({ ChatStore.deleteSkill(s.id); onClose() }) { Text(tr("ลบ"), color = Color(0xFFE5484D)) }
                TextButton(onClose) { Text(tr("ยกเลิก")) }
            }
        },
    )
}

@Composable
private fun ConnectorsPage() {
    val p = C
    val scope = rememberCoroutineScope()
    var adding by remember { mutableStateOf<ConnectorPreset?>(null) }
    var custom by remember { mutableStateOf(false) }
    Text(tr("เชื่อม Clay กับบริการอื่นผ่าน MCP แล้วสั่งงานในแชตได้เลย"), color = p.text2, fontSize = 13.sp)
    if (ConnectorManager.connectors.isNotEmpty()) Group(tr("ที่เชื่อมไว้")) {
        ConnectorManager.connectors.toList().forEach { c ->
            val busy = c.id in ConnectorManager.busy
            Column(Modifier.fillMaxWidth().padding(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Filled.Extension, null, tint = if (c.isConnected) p.accent else p.text3)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(c.name, color = p.text, fontWeight = FontWeight.Medium)
                        Text(when { busy -> tr("กำลังเชื่อมต่อ…"); c.isConnected -> trf("%@ tools", c.tools.size.toString()); else -> c.lastError ?: tr("ยังไม่ได้เชื่อมต่อ") },
                            fontSize = 12.sp, color = if (c.lastError != null && !c.isConnected) Color(0xFFFF9800) else p.text2, maxLines = 2)
                    }
                    if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    else Switch(c.enabled, { ConnectorManager.update(c.copy(enabled = it)) })
                }
                Row {
                    if (!c.isConnected) TextButton({ scope.launch { ConnectorManager.connect(c) } }, enabled = !busy) { Text(tr("เชื่อมต่อ")) }
                    else TextButton({ scope.launch { ConnectorManager.connect(c) } }, enabled = !busy) { Text(tr("รีเฟรช")) }
                    TextButton({ ConnectorManager.update(c.copy(askBeforeChanges = !c.askBeforeChanges)) }) {
                        Text(if (c.askBeforeChanges) tr("ถามก่อนแก้ไขข้อมูล: เปิด") else tr("ถามก่อนแก้ไขข้อมูล: ปิด"))
                    }
                    Spacer(Modifier.weight(1f))
                    TextButton({ ConnectorManager.remove(c) }) { Text(tr("ลบ"), color = Color(0xFFE5484D)) }
                }
            }
        }
    }
    Group(tr("เพิ่ม connector")) {
        ConnectorPreset.all.forEach { pr ->
            Row(Modifier.fillMaxWidth().clickable { adding = pr }.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Filled.Widgets, null, tint = p.text2)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(pr.name, color = p.text)
                    Text(pr.blurb, fontSize = 12.sp, color = p.text2)
                }
            }
        }
        NavRow(null, tr("เพิ่มเอง (URL ของ MCP server)")) { custom = true }
    }
    adding?.let { pr -> ConnectorDialog(pr.name, pr.url, pr.auth, pr.howTo, pr.urlEditable, pr.id) { adding = null } }
    if (custom) ConnectorDialog("", "", "none", tr("ใส่ URL ของ MCP server (Streamable HTTP) และ token ถ้ามี"), true, null) { custom = false }
}

@Composable
private fun ConnectorDialog(name0: String, url0: String, auth0: String, howTo: String, urlEditable: Boolean, presetId: String?, onClose: () -> Unit) {
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf(name0) }
    var url by remember { mutableStateOf(url0) }
    var token by remember { mutableStateOf("") }
    var auth by remember { mutableStateOf(auth0) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(name0.ifEmpty { tr("Connector ใหม่") }) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(howTo, fontSize = 13.sp, color = C.text2)
                if (presetId == null) OutlinedTextField(name, { name = it }, label = { Text(tr("ชื่อ")) }, singleLine = true)
                if (urlEditable) OutlinedTextField(url, { url = it }, label = { Text("URL") }, singleLine = true)
                if (presetId == null) Row {
                    listOf("none" to tr("ไม่มี"), "token" to "Token", "oauth" to tr("ล็อกอิน")).forEach { (k, l) ->
                        Text(l, fontSize = 13.sp, color = if (auth == k) C.background else C.text2,
                            modifier = Modifier.padding(end = 6.dp).clip(CircleShape).background(if (auth == k) C.text else C.code).clickable { auth = k }.padding(horizontal = 12.dp, vertical = 6.dp))
                    }
                }
                if (auth == "token") OutlinedTextField(token, { token = it }, label = { Text("Token") }, singleLine = true, visualTransformation = PasswordVisualTransformation())
            }
        },
        confirmButton = {
            TextButton({
                if (url.isNotBlank() && name.isNotBlank()) {
                    val c = Connector(name = name.trim(), url = url.trim(), auth = auth, presetId = presetId)
                    ConnectorManager.update(c)
                    scope.launch { ConnectorManager.connect(c, if (auth == "token") token else null) }
                }
                onClose()
            }) { Text(tr("เชื่อมต่อ")) }
        },
        dismissButton = { TextButton(onClose) { Text(tr("ยกเลิก")) } },
    )
}

@Composable
private fun VoicePage() {
    Group(footer = tr("ต้องใส่ Gemini API key ก่อน ไม่อย่างนั้นจะใช้โหมดเสียงแบบเดิม")) {
        ToggleRow("Gemini Live", tr("คุยด้วยเสียงธรรมชาติแบบเรียลไทม์ พูดแทรกได้ ใช้ Gemini API key"), AppSettings.liveVoice) { AppSettings.liveVoice = it }
    }
    Group(tr("เสียงของ AI")) {
        GeminiLive.voices.forEach { (id, detail) -> ChoiceRow(id, AppSettings.liveVoiceName == id, detail) { AppSettings.liveVoiceName = id } }
    }
}

@Composable
private fun PrivacyPage(onClose: () -> Unit) {
    var confirm by remember { mutableStateOf(false) }
    Group(footer = tr("แชต ความจำ และ key ทั้งหมดเก็บในเครื่องนี้เท่านั้น")) {
        ToggleRow(tr("ล็อกแอป"), tr("ใช้ลายนิ้วมือหรือรหัสเครื่องก่อนเปิด Clay"), AppSettings.appLockEnabled) { AppSettings.appLockEnabled = it }
    }
    Group {
        Text(tr("ลบแชตทั้งหมด"), color = Color(0xFFE5484D), fontSize = 15.sp, modifier = Modifier.fillMaxWidth().clickable { confirm = true }.padding(16.dp))
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text(tr("ลบแชตทั้งหมด?")) },
        text = { Text(tr("ลบแล้วกู้คืนไม่ได้")) },
        confirmButton = { TextButton({ ChatStore.deleteAll(); confirm = false; onClose() }) { Text(tr("ลบ"), color = Color(0xFFE5484D)) } },
        dismissButton = { TextButton({ confirm = false }) { Text(tr("ยกเลิก")) } },
    )
}

@Composable
private fun AboutPage() {
    val p = C
    Column(Modifier.fillMaxWidth().padding(vertical = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        ClayLogo(84.dp)
        Spacer(Modifier.size(14.dp))
        Text("Clay", fontFamily = Serif, fontSize = 32.sp, color = p.text)
        Text(trf("เวอร์ชัน %@ · Android", "9.3"), color = p.text2, fontSize = 14.sp)
        Spacer(Modifier.size(18.dp))
        Text(tr("สร้างโดย Claycover'Teams"), color = p.text, fontWeight = FontWeight.Medium)
        Spacer(Modifier.size(6.dp))
        Text(tr("Clay เป็น AI และอาจผิดพลาดได้ ควรตรวจสอบข้อมูลสำคัญ"), color = p.text3, fontSize = 12.sp)
    }
    Icon(Icons.Filled.AccountCircle, null, tint = Color.Transparent)
}
