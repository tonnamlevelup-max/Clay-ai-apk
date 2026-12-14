package app.clay.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.ChatBubble
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.clay.AIService
import app.clay.AppActions
import app.clay.AppLanguage
import app.clay.AppSettings
import app.clay.GoogleAccount
import app.clay.MainActivity
import app.clay.PendingAction
import app.clay.Provider
import app.clay.tr
import kotlinx.coroutines.launch

@Composable
fun AppRoot() {
    val activity = MainActivity.current
    // Re-read the language whenever it changes so every label updates.
    val lang = AppSettings.languageCode
    androidx.compose.runtime.key(lang) {
        Box(Modifier.fillMaxSize().background(C.background)) {
            when {
                !AppSettings.hasOnboarded -> OnboardingFlow()
                !GoogleAccount.hasAccount -> SignInScreen { }
                else -> MainScaffold()
            }
            if (activity != null && activity.locked && AppSettings.hasOnboarded) LockScreen { activity.unlock { } }
        }
    }
}

// MARK: - Logo & art

@Composable
fun ClayMark(size: Dp, ring: Color = Color(0xFFFAF6EE), dot: Color = ring) {
    Canvas(Modifier.size(size)) {
        val s = this.size.minDimension
        val stroke = s * 0.13f
        val d = s * 0.5f
        val tl = Offset((this.size.width - d) / 2, (this.size.height - d) / 2)
        drawArc(ring, startAngle = 40f, sweepAngle = 280f, useCenter = false, topLeft = tl, size = Size(d, d), style = Stroke(stroke, cap = StrokeCap.Round))
        drawCircle(dot, radius = stroke / 2, center = Offset(this.size.width / 2 + d / 2, this.size.height / 2))
    }
}

@Composable
fun ClayLogo(size: Dp) {
    Box(
        Modifier.size(size).clip(RoundedCornerShape(size * 0.24f))
            .background(Brush.linearGradient(listOf(Color(0xFFD27652), Color(0xFFB0502F)))),
        contentAlignment = Alignment.Center,
    ) { ClayMark(size) }
}

@Composable
private fun WelcomeArt(size: Dp) {
    val p = C
    val t = rememberInfiniteTransition(label = "orbit")
    val angle by t.animateFloat(0f, 360f, infiniteRepeatable(tween(24000, easing = LinearEasing)), label = "a")
    val pulse by t.animateFloat(0.96f, 1.04f, infiniteRepeatable(tween(2400), RepeatMode.Reverse), label = "p")
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        Box(Modifier.size(size * 0.92f).scale(pulse).clip(CircleShape).background(p.accent.copy(alpha = 0.10f)))
        Canvas(Modifier.size(size)) {
            val s = this.size.minDimension
            drawCircle(p.text3.copy(alpha = 0.35f), radius = s * 0.39f, style = Stroke(1.5f, pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(6f, 14f))))
            val d = s * 0.42f
            val tl = Offset((s - d) / 2, (s - d) / 2)
            drawArc(p.text, 40f, 280f, false, tl, Size(d, d), style = Stroke(s * 0.075f, cap = StrokeCap.Round))
            drawCircle(p.accent, s * 0.045f, Offset(s / 2 + d / 2, s / 2))
        }
        val pebbles = listOf(0.085f, 0.06f, 0.07f, 0.045f)
        pebbles.forEachIndexed { i, f ->
            Box(Modifier.size(size).rotate(angle + i * 92f)) {
                Box(
                    Modifier.align(Alignment.CenterEnd).padding(end = size * 0.11f - size * f / 2)
                        .size(size * f).clip(CircleShape).background(p.accent.copy(alpha = if (i == 0) 1f else 0.85f - i * 0.15f)),
                )
            }
        }
    }
}

// MARK: - Sign in (required)

@Composable
fun SignInScreen(onSignedIn: () -> Unit) {
    val p = C
    val scope = rememberCoroutineScope()
    var langMenu by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().background(p.background).statusBarsPadding().navigationBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), horizontalArrangement = Arrangement.End) {
            Box {
                Row(
                    Modifier.clip(CircleShape).background(p.composer).clickable { langMenu = true }.padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.Language, null, tint = p.text2, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(AppSettings.language.label, color = p.text2, fontSize = 13.sp)
                }
                DropdownMenu(langMenu, { langMenu = false }) {
                    AppLanguage.entries.forEach { l -> DropdownMenuItem(text = { Text(l.label) }, onClick = { AppSettings.language = l; langMenu = false }) }
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            ClayLogo(34.dp)
            Spacer(Modifier.width(10.dp))
            Text("Clay", fontFamily = Serif, fontSize = 34.sp, color = p.text)
        }
        Spacer(Modifier.weight(1f))
        WelcomeArt(240.dp)
        Spacer(Modifier.weight(1f))
        Text(tr("AI ที่ช่วยให้ทุกอย่างง่ายขึ้น"), fontFamily = Serif, fontSize = 32.sp, textAlign = TextAlign.Center, color = p.text, modifier = Modifier.padding(horizontal = 24.dp), lineHeight = 40.sp)
        Spacer(Modifier.weight(1f))
        Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            PillButton(Color.White, onClick = {
                scope.launch {
                    if (GoogleAccount.signIn(basicOnly = true)) {
                        GoogleAccount.profile?.let { prof ->
                            if (AppSettings.userName.isBlank()) AppSettings.userName = prof.name.split(" ").firstOrNull() ?: prof.name
                        }
                        onSignedIn()
                    }
                }
            }) {
                if (GoogleAccount.isWorking) CircularProgressIndicator(Modifier.size(20.dp), color = Color.Black, strokeWidth = 2.dp)
                else GoogleGlyph(22.dp)
                Spacer(Modifier.width(12.dp))
                Text("Continue with Google", color = Color.Black, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            }
            PillButton(Color.White.copy(alpha = 0.75f), onClick = {}) {
                Text("", fontSize = 20.sp, color = Color.Black.copy(alpha = 0.45f))
                Text("Continue with Apple", color = Color.Black.copy(alpha = 0.45f), fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.width(8.dp))
                Text("Coming soon", color = p.accent, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clip(CircleShape).background(p.accent.copy(alpha = 0.15f)).padding(horizontal = 8.dp, vertical = 3.dp))
            }
            GoogleAccount.lastError?.let { Text(it, color = Color(0xFFFF9800), fontSize = 13.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth()) }
        }
        Text(tr("สร้างโดย Claycover'Teams · แชตของคุณเก็บในเครื่องนี้เท่านั้น"), color = p.text3, fontSize = 12.sp, textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 32.dp, vertical = 14.dp))
    }
}

@Composable
fun PillButton(bg: Color, onClick: () -> Unit, content: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(56.dp).clip(CircleShape).background(bg).clickable(onClick = onClick),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
    ) { content() }
}

@Composable
fun GoogleGlyph(size: Dp) {
    Canvas(Modifier.size(size)) {
        val s = this.size.minDimension
        val line = s * 0.2f
        val r = (s - line) / 2
        val tl = Offset(line / 2, line / 2)
        val sz = Size(r * 2, r * 2)
        drawArc(Color(0xFF4285F4), -40f, 85f, false, tl, sz, style = Stroke(line))
        drawArc(Color(0xFF34A853), 45f, 90f, false, tl, sz, style = Stroke(line))
        drawArc(Color(0xFFFBBC05), 135f, 65f, false, tl, sz, style = Stroke(line))
        drawArc(Color(0xFFEA4335), 200f, 120f, false, tl, sz, style = Stroke(line))
        drawRect(Color(0xFF4285F4), Offset(s / 2, s / 2 - line / 2), Size(s * 0.48f, line))
    }
}

// MARK: - Onboarding

@Composable
private fun OnboardingFlow() {
    var step by remember { mutableStateOf(0) }
    AnimatedContent(step, label = "onboarding") { s ->
        when (s) {
            0 -> SignInScreen { step = if (AppSettings.userName.isBlank()) 1 else 2 }
            1 -> NameStep { step = 2 }
            2 -> ConnectStep { step = 3 }
            else -> LockStep { AppSettings.hasOnboarded = true }
        }
    }
}

@Composable
private fun StepPage(title: String, subtitle: String, content: @Composable () -> Unit) {
    val p = C
    Column(
        Modifier.fillMaxSize().background(p.background).statusBarsPadding().navigationBarsPadding().imePadding()
            .verticalScroll(rememberScrollState()).padding(24.dp),
    ) {
        Spacer(Modifier.height(32.dp))
        Text(title, fontFamily = Serif, fontSize = 30.sp, color = p.text)
        Spacer(Modifier.height(8.dp))
        Text(subtitle, fontSize = 15.sp, color = p.text2)
        Spacer(Modifier.height(24.dp))
        content()
    }
}

@Composable
fun PrimaryButton(text: String, loading: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val p = C
    Row(
        Modifier.fillMaxWidth().height(54.dp).clip(RoundedCornerShape(14.dp)).background(if (enabled) p.text else p.text3)
            .clickable(enabled = enabled && !loading, onClick = onClick),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
    ) {
        if (loading) { CircularProgressIndicator(Modifier.size(18.dp), color = p.background, strokeWidth = 2.dp); Spacer(Modifier.width(10.dp)) }
        Text(text, color = p.background, fontWeight = FontWeight.SemiBold, fontSize = 16.sp)
    }
}

@Composable
private fun NameStep(next: () -> Unit) {
    var name by remember { mutableStateOf(AppSettings.userName) }
    StepPage(tr("ให้เราเรียกคุณว่าอะไรดี?"), tr("ใช้สำหรับทักทาย และให้ AI รู้จักคุณ")) {
        OutlinedTextField(name, { name = it }, placeholder = { Text(tr("ชื่อของคุณ")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(24.dp))
        PrimaryButton(if (name.isBlank()) tr("ข้าม") else tr("ต่อไป")) {
            AppSettings.userName = name.trim()
            next()
        }
    }
}

@Composable
private fun ConnectStep(next: () -> Unit) {
    val p = C
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var provider by remember { mutableStateOf(Provider.GEMINI) }
    var key by remember { mutableStateOf("") }
    var checking by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    StepPage(tr("เชื่อมต่อ AI"), tr("เลือกผู้ให้บริการแล้ววาง API key\nkey จะเก็บในเครื่องนี้อย่างปลอดภัย (Keychain)").replace("Keychain", "Keystore")) {
        ProviderCard("Gemini", tr("ของ Google · มีโควตาใช้ฟรี"), provider == Provider.GEMINI, badge = tr("แนะนำเริ่มต้น")) { provider = Provider.GEMINI }
        Spacer(Modifier.height(10.dp))
        ProviderCard("Groq", tr("ฟรี · เร็วมาก เก่งโค้ด"), provider == Provider.GROQ) { provider = Provider.GROQ }
        Spacer(Modifier.height(10.dp))
        ProviderCard("Claude", tr("ของ Anthropic · จ่ายตามการใช้งาน"), false, locked = true) { }
        Spacer(Modifier.height(18.dp))
        OutlinedTextField(key, { key = it; error = null }, placeholder = { Text("API key") }, singleLine = true,
            visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
            modifier = Modifier.fillMaxWidth())
        Row(
            Modifier.padding(vertical = 10.dp).clickable {
                val url = if (provider == Provider.GEMINI) "https://aistudio.google.com/apikey" else "https://console.groq.com/keys"
                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
            },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.AutoMirrored.Filled.OpenInNew, null, tint = p.accent, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(tr("ยังไม่มี key? กดเพื่อสร้าง"), color = p.accent, fontSize = 14.sp)
        }
        error?.let { Text(it, color = Color(0xFFFF9800), fontSize = 13.sp) }
        Spacer(Modifier.height(14.dp))
        PrimaryButton(if (checking) tr("กำลังตรวจสอบ…") else tr("ตรวจสอบและเชื่อมต่อ"), loading = checking, enabled = key.isNotBlank()) {
            checking = true
            scope.launch {
                try {
                    AIService.validateKey(provider, key.trim())
                    if (provider == Provider.GEMINI) AppSettings.geminiKey = key else AppSettings.groqKey = key
                    next()
                } catch (e: Exception) {
                    error = e.message
                }
                checking = false
            }
        }
        Text(tr("ข้ามไปก่อน ใส่ทีหลังได้ในตั้งค่า"), color = p.text2, fontSize = 14.sp, textAlign = TextAlign.Center,
            modifier = Modifier.fillMaxWidth().clickable { next() }.padding(16.dp))
    }
}

@Composable
private fun ProviderCard(title: String, subtitle: String, selected: Boolean, badge: String? = null, locked: Boolean = false, onClick: () -> Unit) {
    val p = C
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(p.composer)
            .border(if (selected) 1.5.dp else 0.5.dp, if (selected) p.accent else p.border, RoundedCornerShape(16.dp))
            .clickable(enabled = !locked, onClick = onClick).padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(title, fontWeight = FontWeight.SemiBold, color = if (locked) p.text3 else p.text, fontSize = 16.sp)
                if (badge != null) {
                    Spacer(Modifier.width(8.dp))
                    Text(badge, fontSize = 11.sp, color = p.accent, modifier = Modifier.clip(CircleShape).background(p.accent.copy(alpha = 0.12f)).padding(horizontal = 7.dp, vertical = 2.dp))
                }
            }
            Text(subtitle, fontSize = 13.sp, color = p.text2)
        }
        if (locked) Icon(Icons.Filled.Lock, null, tint = p.text3)
    }
}

@Composable
private fun LockStep(done: () -> Unit) {
    var enabled by remember { mutableStateOf(false) }
    StepPage(tr("ล็อกแชตของคุณ"), tr("ใช้ลายนิ้วมือหรือรหัสเครื่องก่อนเปิด Clay")) {
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(C.composer).padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(tr("ล็อกแอป"), color = C.text, modifier = Modifier.weight(1f))
            Switch(enabled, { enabled = it })
        }
        Spacer(Modifier.height(24.dp))
        PrimaryButton(tr("เริ่มแชตเลย")) {
            AppSettings.appLockEnabled = enabled
            done()
        }
    }
}

@Composable
private fun LockScreen(unlock: () -> Unit) {
    LaunchedEffect(Unit) { unlock() }
    Column(
        Modifier.fillMaxSize().background(C.background).clickable { unlock() },
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        ClayLogo(80.dp)
        Spacer(Modifier.height(20.dp))
        Text(tr("แตะเพื่อปลดล็อก"), color = C.text2)
    }
}

// MARK: - Main layout

enum class MainTab { CHATS, PROJECTS, CODE, ARTIFACTS }

@Composable
fun MainScaffold() {
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    var tab by remember { mutableStateOf(MainTab.CHATS) }
    var showSettings by remember { mutableStateOf(false) }
    val pending = AppActions.pending
    LaunchedEffect(pending) { if (pending != null) { tab = MainTab.CHATS; drawer.close() } }
    LaunchedEffect(Unit) {
        val prefs = AppSettings.prefs
        if (android.os.Build.VERSION.SDK_INT >= 33 && AppSettings.liveNotifications && !prefs.getBoolean("askedNotifications", false)) {
            prefs.edit().putBoolean("askedNotifications", true).apply()
            app.clay.requestPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    ModalNavigationDrawer(
        drawerState = drawer,
        drawerContent = {
            ModalDrawerSheet(drawerContainerColor = C.sidebar, modifier = Modifier.width(320.dp)) {
                Sidebar(
                    close = { scope.launch { drawer.close() } },
                    openSettings = { scope.launch { drawer.close() }; showSettings = true },
                    showChats = { tab = MainTab.CHATS },
                )
            }
        },
    ) {
        val openDrawer: () -> Unit = { scope.launch { drawer.open() } }
        Column(Modifier.fillMaxSize().background(C.background)) {
            Box(Modifier.weight(1f)) {
                when (tab) {
                    MainTab.CHATS -> ChatScreen(openSidebar = openDrawer, openSettings = { showSettings = true })
                    MainTab.PROJECTS -> ProjectsTab(openSidebar = openDrawer, openChats = { tab = MainTab.CHATS })
                    MainTab.CODE -> CodeTab(openSidebar = openDrawer)
                    MainTab.ARTIFACTS -> ArtifactsTab(openSidebar = openDrawer)
                }
            }
            val conv = app.clay.ChatStore.current
            if (tab != MainTab.CHATS || conv == null || conv.messages.isEmpty()) TabBar(tab) { tab = it }
        }
    }
    if (showSettings) SettingsSheet { showSettings = false }
}

@Composable
private fun TabBar(selected: MainTab, onSelect: (MainTab) -> Unit) {
    val p = C
    Row(
        Modifier.fillMaxWidth().background(p.background).navigationBarsPadding().padding(horizontal = 24.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        val items = listOf(
            MainTab.CHATS to Icons.Filled.ChatBubble, MainTab.PROJECTS to Icons.Filled.Folder,
            MainTab.CODE to Icons.Filled.Code, MainTab.ARTIFACTS to Icons.Filled.Apps,
        )
        for ((t, icon) in items) {
            Box(
                Modifier.clip(RoundedCornerShape(20.dp)).background(if (t == selected) p.composer else Color.Transparent)
                    .clickable { onSelect(t) }.padding(horizontal = 22.dp, vertical = 12.dp),
            ) { Icon(icon, null, tint = if (t == selected) p.text else p.text3) }
        }
    }
}
