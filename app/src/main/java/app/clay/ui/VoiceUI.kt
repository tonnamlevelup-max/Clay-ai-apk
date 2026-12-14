package app.clay.ui

import android.Manifest
import android.graphics.Bitmap
import android.graphics.Matrix
import android.view.ViewGroup
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.CallEnd
import androidx.compose.material.icons.filled.Cameraswitch
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.MicOff
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.VideocamOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import app.clay.AppSettings
import app.clay.BrowserAgent
import app.clay.ClassicVoice
import app.clay.GeminiLive
import app.clay.MainActivity
import app.clay.requestPermissions
import app.clay.tr
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors

@Composable
fun VoiceScreen(onClose: () -> Unit) {
    val useLive = AppSettings.liveVoice && AppSettings.geminiKey.isNotEmpty()
    FullScreenDialog({ if (useLive) GeminiLive.stop() else ClassicVoice.stop(); onClose() }) {
        if (useLive) LiveVoice(onClose) else ClassicVoiceView(onClose)
    }
}

@Composable
private fun Orb(level: Float, speaking: Boolean, onClick: () -> Unit) {
    val p = C
    val scale by animateFloatAsState(1f + level * 0.35f, spring(stiffness = 300f), label = "orb")
    Box(Modifier.size(240.dp), contentAlignment = Alignment.Center) {
        Box(Modifier.size(220.dp).scale(scale * 1.08f).clip(CircleShape).background(p.accent.copy(alpha = 0.12f)))
        Box(
            Modifier.size(170.dp).scale(scale).clip(CircleShape)
                .background(Brush.radialGradient(listOf(p.accent.copy(alpha = if (speaking) 1f else 0.85f), Color(0xFFB0502F))))
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) { ClayMark(70.dp) }
    }
}

@Composable
private fun LiveVoice(onClose: () -> Unit) {
    val p = C
    var camera by remember { mutableStateOf(false) }
    var front by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    DisposableEffect(Unit) {
        GeminiLive.start()
        onDispose { GeminiLive.stop() }
    }
    Box(Modifier.fillMaxSize()) {
        if (camera) CameraFeed(front, Modifier.fillMaxSize()) { GeminiLive.sendFrame(it) }
        Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Gemini Live", color = if (camera) Color.White else p.text2, fontSize = 13.sp,
                    modifier = Modifier.clip(CircleShape).background(if (camera) Color.Black.copy(alpha = 0.4f) else p.composer).padding(horizontal = 12.dp, vertical = 6.dp))
                Spacer(Modifier.weight(1f))
                GeminiLive.toolActivity?.let {
                    Text("⚙︎ $it", color = p.accent, fontSize = 13.sp, modifier = Modifier.clip(CircleShape).background(p.composer).padding(horizontal = 10.dp, vertical = 6.dp))
                }
            }
            Spacer(Modifier.weight(1f))
            when (val s = GeminiLive.state) {
                GeminiLive.State.Connecting, GeminiLive.State.Idle -> {
                    CircularProgressIndicator(color = p.accent)
                    Spacer(Modifier.height(16.dp))
                    Text(tr("กำลังเชื่อมต่อ…"), color = p.text2)
                }
                is GeminiLive.State.Failed -> {
                    Text(tr("เชื่อมต่อไม่ได้"), fontFamily = Serif, fontSize = 24.sp, color = p.text)
                    Spacer(Modifier.height(8.dp))
                    Text(s.reason, color = p.text2, fontSize = 13.sp, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(16.dp))
                    PillChoice(tr("ลองใหม่")) { GeminiLive.start() }
                    Spacer(Modifier.height(8.dp))
                    PillChoice(tr("ใช้โหมดเสียงแบบเดิม")) { AppSettings.liveVoice = false; GeminiLive.stop(); onClose() }
                }
                GeminiLive.State.Ended -> {
                    Text(tr("จบการสนทนาแล้ว"), fontFamily = Serif, fontSize = 24.sp, color = p.text)
                    Spacer(Modifier.height(16.dp))
                    PillChoice(tr("เริ่มคุยใหม่")) { GeminiLive.start() }
                }
                GeminiLive.State.Ready -> {
                    if (!camera) Orb(maxOf(GeminiLive.inputLevel, GeminiLive.outputLevel), GeminiLive.isModelSpeaking) { GeminiLive.interrupt() }
                }
            }
            Spacer(Modifier.height(24.dp))
            Column(Modifier.fillMaxWidth().heightIn(max = 200.dp).verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
                if (GeminiLive.userText.isNotEmpty()) Text(GeminiLive.userText, color = if (camera) Color.White.copy(alpha = 0.8f) else p.text2, fontSize = 15.sp, textAlign = TextAlign.Center)
                if (GeminiLive.modelText.isNotEmpty()) {
                    Spacer(Modifier.height(8.dp))
                    Text(GeminiLive.modelText, color = if (camera) Color.White else p.text, fontSize = 18.sp, textAlign = TextAlign.Center, lineHeight = 26.sp)
                }
            }
            Spacer(Modifier.weight(1f))
            Row(horizontalArrangement = Arrangement.spacedBy(18.dp), verticalAlignment = Alignment.CenterVertically) {
                RoundIcon(if (camera) Icons.Filled.VideocamOff else Icons.Filled.Videocam, p.composer, p.text, 58.dp) {
                    if (!camera) scope.launch { if (requestPermissions(Manifest.permission.CAMERA)) camera = true } else camera = false
                }
                if (camera) RoundIcon(Icons.Filled.Cameraswitch, p.composer, p.text, 58.dp) { front = !front }
                RoundIcon(if (GeminiLive.isMuted) Icons.Filled.MicOff else Icons.Filled.Mic, if (GeminiLive.isMuted) p.text else p.composer, if (GeminiLive.isMuted) p.background else p.text, 58.dp) {
                    GeminiLive.isMuted = !GeminiLive.isMuted
                }
                RoundIcon(Icons.Filled.CallEnd, Color(0xFFE5484D), Color.White, 58.dp) { GeminiLive.stop(); onClose() }
            }
        }
    }
}

@Composable
private fun PillChoice(text: String, onClick: () -> Unit) {
    Text(text, color = C.text, fontWeight = FontWeight.SemiBold, modifier = Modifier.clip(CircleShape).background(C.composer).clickable(onClick = onClick).padding(horizontal = 20.dp, vertical = 12.dp))
}

@Composable
private fun ClassicVoiceView(onClose: () -> Unit) {
    val p = C
    DisposableEffect(Unit) {
        ClassicVoice.start()
        onDispose { ClassicVoice.stop() }
    }
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Row(Modifier.fillMaxWidth()) {
            Spacer(Modifier.weight(1f))
            IconButton({ ClassicVoice.stop(); onClose() }) { Icon(Icons.Filled.Close, null, tint = p.text) }
        }
        Spacer(Modifier.weight(1f))
        Orb(if (ClassicVoice.listening) ClassicVoice.level else if (ClassicVoice.speaking) 0.3f else 0f, ClassicVoice.speaking) {
            if (ClassicVoice.speaking) ClassicVoice.listen() else if (!ClassicVoice.listening) ClassicVoice.listen()
        }
        Spacer(Modifier.height(24.dp))
        val status = when {
            ClassicVoice.error != null -> ClassicVoice.error!!
            ClassicVoice.listening -> tr("กำลังฟัง…")
            app.clay.ChatStore.isStreaming -> tr("กำลังคิด…")
            ClassicVoice.speaking -> tr("แตะเพื่อพูดแทรก")
            else -> tr("แตะวงกลมเพื่อพูด")
        }
        Text(status, color = p.text2, fontSize = 15.sp)
        Spacer(Modifier.height(12.dp))
        Text(ClassicVoice.partial, color = p.text, fontSize = 20.sp, textAlign = TextAlign.Center, fontFamily = Serif)
        Spacer(Modifier.weight(1f))
        RoundIcon(Icons.Filled.CallEnd, Color(0xFFE5484D), Color.White, 58.dp) { ClassicVoice.stop(); onClose() }
    }
}

/** Camera preview that hands Gemini about one JPEG frame a second. */
@Composable
fun CameraFeed(front: Boolean, modifier: Modifier, onFrame: (ByteArray) -> Unit) {
    val context = LocalContext.current
    val owner = MainActivity.current ?: return
    val executor = remember { Executors.newSingleThreadExecutor() }
    val previewView = remember { PreviewView(context).apply { layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT); scaleType = PreviewView.ScaleType.FILL_CENTER } }
    DisposableEffect(front) {
        val future = ProcessCameraProvider.getInstance(context)
        var provider: ProcessCameraProvider? = null
        future.addListener({
            val pr = future.get()
            provider = pr
            val preview = Preview.Builder().build().also { it.setSurfaceProvider(previewView.surfaceProvider) }
            var last = 0L
            val analysis = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .setOutputImageFormat(ImageAnalysis.OUTPUT_IMAGE_FORMAT_RGBA_8888)
                .build()
            analysis.setAnalyzer(executor) { image ->
                val now = System.currentTimeMillis()
                if (now - last >= 1000) {
                    last = now
                    try {
                        val bmp = image.toBitmap()
                        val m = Matrix().apply { postRotate(image.imageInfo.rotationDegrees.toFloat()) }
                        val scale = 768f / maxOf(bmp.width, bmp.height)
                        m.postScale(scale, scale)
                        val out = Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
                        val bytes = ByteArrayOutputStream().also { out.compress(Bitmap.CompressFormat.JPEG, 70, it) }.toByteArray()
                        ContextCompat.getMainExecutor(context).execute { onFrame(bytes) }
                    } catch (e: Exception) { }
                }
                image.close()
            }
            try {
                pr.unbindAll()
                pr.bindToLifecycle(owner, if (front) CameraSelector.DEFAULT_FRONT_CAMERA else CameraSelector.DEFAULT_BACK_CAMERA, preview, analysis)
            } catch (e: Exception) { }
        }, ContextCompat.getMainExecutor(context))
        onDispose { provider?.unbindAll() }
    }
    AndroidView({ previewView }, modifier)
}

// MARK: - Browser panel (above the composer)

@Composable
fun BrowserPanel() {
    val p = C
    val b = BrowserAgent
    val expanded = b.isExpanded
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp).clip(RoundedCornerShape(18.dp)).background(p.composer).border(0.5.dp, p.border, RoundedCornerShape(18.dp))) {
        Row(Modifier.fillMaxWidth().clickable { b.isExpanded = !expanded }.padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.Language, null, tint = p.accent, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Column(Modifier.weight(1f)) {
                Text(b.pageTitle.ifEmpty { tr("เบราว์เซอร์") }, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = p.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(if (b.isRunning) b.status else (android.net.Uri.parse(b.pageUrl).host ?: ""), fontSize = 12.sp, color = p.text2, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (b.isRunning) IconButton({ b.stop() }) { Icon(Icons.Filled.Stop, tr("หยุด"), tint = p.text) }
            IconButton({ b.reload() }) { Icon(Icons.Filled.Refresh, null, tint = p.text2) }
            IconButton({ b.openExternally() }) { Icon(Icons.AutoMirrored.Filled.OpenInNew, null, tint = p.text2) }
            Icon(if (expanded) Icons.Filled.ExpandMore else Icons.Filled.ExpandLess, null, tint = p.text2)
            if (!b.isRunning) IconButton({ b.hide() }) { Icon(Icons.Filled.Close, null, tint = p.text2) }
        }
        if (b.progress in 0.01f..0.99f) LinearProgressIndicator({ b.progress }, Modifier.fillMaxWidth().height(2.dp), color = p.accent)
        b.handoff?.let { h ->
            val confirm = h is BrowserAgent.Handoff.Confirm
            Column(Modifier.fillMaxWidth().background(p.accent.copy(alpha = 0.10f)).padding(12.dp)) {
                Text(if (confirm) tr("ยืนยันก่อนทำ") else tr("ต้องการให้คุณช่วย"), fontWeight = FontWeight.SemiBold, color = p.text, fontSize = 14.sp)
                Text(h.message, color = p.text2, fontSize = 13.sp)
                Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(if (confirm) tr("ยืนยัน") else tr("เสร็จแล้ว ทำต่อ"), color = p.background, fontWeight = FontWeight.SemiBold, fontSize = 13.sp,
                        modifier = Modifier.clip(CircleShape).background(p.text).clickable { b.resolveHandoff(true) }.padding(horizontal = 14.dp, vertical = 8.dp))
                    Text(if (confirm) tr("ไม่ใช่") else tr("หยุดงานนี้"), color = p.text, fontSize = 13.sp,
                        modifier = Modifier.clip(CircleShape).background(p.code).clickable { b.resolveHandoff(false) }.padding(horizontal = 14.dp, vertical = 8.dp))
                }
            }
        }
        if (expanded) {
            AndroidView(
                factory = { ctx ->
                    val w = b.webView()
                    (w.parent as? ViewGroup)?.removeView(w)
                    android.widget.FrameLayout(ctx).apply { addView(w, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)) }
                },
                onRelease = { frame -> frame.removeAllViews() },
                modifier = Modifier.fillMaxWidth().height(420.dp),
            )
        }
    }
    LaunchedEffect(Unit) { }
}
