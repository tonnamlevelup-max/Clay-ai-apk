package app.clay.ui

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Color as AColor
import android.view.ViewGroup
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.Widgets
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import app.clay.Artifact
import app.clay.ChatStore
import app.clay.ClayApp
import app.clay.CodeLanguage
import app.clay.CodeRunner
import app.clay.GeneratedFile
import app.clay.ImageStore
import app.clay.InlineVisual
import app.clay.Parser
import app.clay.Renderer
import app.clay.tr
import app.clay.trf
import kotlinx.coroutines.launch
import java.io.File

/** A WebView showing an HTML string. */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun HtmlView(html: String, modifier: Modifier = Modifier, transparent: Boolean = false, onHeight: ((Int) -> Unit)? = null) {
    val context = LocalContext.current
    AndroidView(
        modifier = modifier,
        factory = {
            WebView(it).apply {
                layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                settings.javaScriptEnabled = true
                settings.domStorageEnabled = true
                settings.mediaPlaybackRequiresUserGesture = false
                if (transparent) setBackgroundColor(AColor.TRANSPARENT)
                webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                        if (!request.isForMainFrame || !request.hasGesture()) return false
                        try { context.startActivity(Intent(Intent.ACTION_VIEW, request.url)) } catch (e: Exception) { }
                        return true
                    }
                    override fun onPageFinished(view: WebView, url: String?) {
                        if (onHeight != null) view.evaluateJavascript("document.documentElement.scrollHeight") { h ->
                            h?.toFloatOrNull()?.let { v -> onHeight(v.toInt()) }
                        }
                    }
                }
                tag = html
                loadDataWithBaseURL("https://clay.local/", html, "text/html", "utf-8", null)
            }
        },
        update = { w -> if (w.tag != html) { w.tag = html; w.loadDataWithBaseURL("https://clay.local/", html, "text/html", "utf-8", null) } },
    )
}

@Composable
fun FullScreenDialog(onDismiss: () -> Unit, content: @Composable () -> Unit) {
    Dialog(onDismiss, DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Box(Modifier.fillMaxSize().background(C.background)) { content() }
    }
}

@Composable
fun SheetHeader(title: String, subtitle: String? = null, onClose: () -> Unit, actions: @Composable () -> Unit = {}) {
    val p = C
    Row(Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClose) { Icon(Icons.Filled.Close, tr("ปิด"), tint = p.text) }
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold, fontSize = 16.sp, color = p.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (subtitle != null) Text(subtitle, fontSize = 12.sp, color = p.text2, maxLines = 1)
        }
        actions()
    }
}

// MARK: - Inline visuals

@Composable
fun InlineVisualView(v: InlineVisual) {
    val p = C
    if (!v.isComplete) {
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(p.code).padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp, color = p.text2)
            Spacer(Modifier.width(10.dp))
            Text(trf("กำลังวาด %@…", v.title.ifEmpty { tr("แผนภาพ") }), color = p.text2, fontSize = 14.sp)
        }
        return
    }
    val html = remember(v.content, p.dark) {
        when (v.type) {
            "chart" -> Renderer.chart(v.content.trim(), p.dark)
            "mermaid" -> Renderer.mermaid(v.content, p.dark)
            else -> "<!DOCTYPE html><html><head><meta name=\"viewport\" content=\"width=device-width, initial-scale=1\"><style>body{margin:0;display:flex;justify-content:center;background:transparent}svg{max-width:100%;height:auto}</style></head><body>${v.content}</body></html>"
        }
    }
    var height by remember { mutableIntStateOf(if (v.type == "chart") 260 else 300) }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).border(0.5.dp, p.border, RoundedCornerShape(14.dp)).background(if (v.type == "chart") Color.Transparent else p.composer)) {
        if (v.title.isNotEmpty()) Text(v.title, fontWeight = FontWeight.SemiBold, fontSize = 14.sp, color = p.text, modifier = Modifier.padding(start = 14.dp, top = 12.dp, end = 14.dp))
        HtmlView(html, Modifier.fillMaxWidth().height(height.coerceIn(120, 600).dp).animateContentSize(), transparent = true) { h ->
            if (v.type != "chart") height = h + 8
        }
    }
}

// MARK: - Artifacts

@Composable
fun ArtifactCard(a: Artifact, versions: Int, onOpen: () -> Unit) {
    val p = C
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(p.composer).border(0.5.dp, p.border, RoundedCornerShape(14.dp))
            .clickable(enabled = a.isComplete, onClick = onOpen).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)).background(p.code), contentAlignment = Alignment.Center) {
            if (a.isComplete) Icon(if (a.type == "code") Icons.Filled.Code else Icons.Filled.Widgets, null, tint = p.accent)
            else CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = p.accent)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(a.title.ifEmpty { a.typeLabel }, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = p.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                if (!a.isComplete) trf("กำลังสร้าง… %@ บรรทัด", a.content.lines().size.toString())
                else if (versions > 1) trf("%@ · %@ เวอร์ชัน", a.typeLabel, versions.toString()) else trf("%@ · แตะเพื่อเปิด", a.typeLabel),
                fontSize = 13.sp, color = p.text2,
            )
        }
    }
}

@Composable
fun ArtifactViewer(id: String, onClose: () -> Unit) {
    val p = C
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current
    val messages = ChatStore.current?.messages ?: emptyList()
    val versions = remember(messages.size, id) { Parser.versions(id, messages) }
    var index by remember(versions.size) { mutableIntStateOf((versions.size - 1).coerceAtLeast(0)) }
    val a = versions.getOrNull(index) ?: run { onClose(); return }
    var showCode by remember { mutableStateOf(!a.canPreview) }
    var reloadKey by remember { mutableIntStateOf(0) }
    FullScreenDialog(onClose) {
        Column(Modifier.fillMaxSize().navigationBarsPadding()) {
            SheetHeader(a.title, a.typeLabel + if (versions.size > 1) " · v${index + 1}/${versions.size}" else "", onClose) {
                if (a.canPreview) IconButton({ showCode = !showCode }) { Icon(if (showCode) Icons.Filled.Visibility else Icons.Filled.Code, null, tint = p.text) }
                IconButton({ reloadKey++ }) { Icon(Icons.Filled.Refresh, null, tint = p.text) }
                IconButton({ clipboard.setText(AnnotatedString(a.content)) }) { Icon(Icons.Filled.ContentCopy, null, tint = p.text) }
                IconButton({ shareText(context, a.content, "${a.id}.${a.fileExtension}") }) { Icon(Icons.Filled.Share, null, tint = p.text) }
            }
            if (versions.size > 1) {
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    versions.indices.forEach { i ->
                        Text("v${i + 1}", fontSize = 13.sp, color = if (i == index) p.background else p.text2,
                            modifier = Modifier.clip(CircleShape).background(if (i == index) p.text else p.composer).clickable { index = i }.padding(horizontal = 12.dp, vertical = 6.dp))
                    }
                }
            }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (showCode) {
                    SelectionContainer {
                        Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).horizontalScroll(rememberScrollState())) {
                            Text(highlight(a.content, a.language.ifEmpty { a.type }, p), fontFamily = FontFamily.Monospace, fontSize = 13.sp, modifier = Modifier.padding(14.dp))
                        }
                    }
                } else if (a.type == "markdown") {
                    Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(18.dp)) { MarkdownView(a.content) }
                } else {
                    androidx.compose.runtime.key(reloadKey, index) { HtmlView(Renderer.html(a), Modifier.fillMaxSize()) }
                }
            }
        }
    }
}

@Composable
fun HtmlPreviewSheet(html: String, onClose: () -> Unit) {
    FullScreenDialog(onClose) {
        Column(Modifier.fillMaxSize().navigationBarsPadding()) {
            SheetHeader(tr("พรีวิว"), null, onClose)
            val doc = remember(html) {
                val l = html.lowercase()
                if (l.contains("<html") || l.contains("<!doctype")) html
                else "<!DOCTYPE html><html><head><meta name=\"viewport\" content=\"width=device-width, initial-scale=1\"></head><body>$html</body></html>"
            }
            HtmlView(doc, Modifier.weight(1f).fillMaxWidth())
        }
    }
}

// MARK: - Generated files

@Composable
fun GeneratedFileCard(f: GeneratedFile) {
    val p = C
    val context = LocalContext.current
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(p.composer).border(0.5.dp, p.border, RoundedCornerShape(14.dp))
            .clickable(enabled = f.isComplete) { shareText(context, f.content, f.name) }.padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(44.dp).clip(RoundedCornerShape(10.dp)).background(p.code), contentAlignment = Alignment.Center) {
            if (f.isComplete) Icon(Icons.AutoMirrored.Filled.InsertDriveFile, null, tint = p.accent)
            else CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = p.accent)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(f.name, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, color = p.text, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(if (f.isComplete) "%.1f KB".format(f.content.toByteArray().size / 1024.0) + " · " + tr("แตะเพื่อบันทึกหรือแชร์") else tr("กำลังสร้างไฟล์…"), fontSize = 13.sp, color = p.text2)
        }
        if (f.isComplete) Icon(Icons.Filled.Download, null, tint = p.text2)
    }
}

/** Writes text to a cache file and opens the share sheet (save to Files/Drive, send, open in another app). */
fun shareText(context: android.content.Context, content: String, name: String) {
    val safe = name.replace(Regex("[^\\p{L}\\p{N}._ -]"), "_").ifEmpty { "clay.txt" }
    val dir = File(ClayApp.instance.cacheDir, "share").apply { mkdirs() }
    val file = File(dir, safe)
    file.writeText(content)
    shareFile(context, file)
}

fun shareFile(context: android.content.Context, file: File, mime: String? = null) {
    val uri = FileProvider.getUriForFile(context, context.packageName + ".files", file)
    val type = mime ?: android.webkit.MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase()) ?: "text/plain"
    val i = Intent(Intent.ACTION_SEND).setType(type).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    try { context.startActivity(Intent.createChooser(i, file.name)) } catch (e: Exception) { }
}

// MARK: - Code playground (run a code block)

@Composable
fun CodePlaygroundSheet(initial: String, language: CodeLanguage, onClose: () -> Unit) {
    FullScreenDialog(onClose) {
        Column(Modifier.fillMaxSize().navigationBarsPadding()) {
            SheetHeader(language.label, tr("รันบนเครื่องนี้"), onClose)
            CodeWorkspace(initial, language, Modifier.weight(1f))
        }
    }
}

@Composable
fun CodeWorkspace(initial: String, initialLanguage: CodeLanguage, modifier: Modifier = Modifier, onCodeChange: ((String, CodeLanguage) -> Unit)? = null) {
    val p = C
    val scope = rememberCoroutineScope()
    var code by remember(initial) { mutableStateOf(initial) }
    var language by remember(initialLanguage) { mutableStateOf(initialLanguage) }
    var output by remember { mutableStateOf<app.clay.CodeRunResult?>(null) }
    var preview by remember { mutableStateOf(false) }
    Column(modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            CodeLanguage.entries.forEach { l ->
                Text(l.label, fontSize = 13.sp, color = if (l == language) p.background else p.text2,
                    modifier = Modifier.clip(CircleShape).background(if (l == language) p.text else p.composer)
                        .clickable { language = l; onCodeChange?.invoke(code, l) }.padding(horizontal = 12.dp, vertical = 6.dp))
            }
            Spacer(Modifier.weight(1f))
            Row(
                Modifier.clip(CircleShape).background(p.accent).clickable(enabled = !CodeRunner.isRunning) {
                    if (language == CodeLanguage.HTML) { preview = true; return@clickable }
                    scope.launch { output = CodeRunner.run(code, language) }
                }.padding(horizontal = 14.dp, vertical = 7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (CodeRunner.isRunning) CircularProgressIndicator(Modifier.size(14.dp), color = Color.White, strokeWidth = 2.dp)
                else Icon(Icons.Filled.PlayArrow, null, tint = Color.White, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(4.dp))
                Text(if (language == CodeLanguage.HTML) tr("พรีวิว") else tr("รัน"), color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        Box(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 12.dp).clip(RoundedCornerShape(12.dp)).background(p.code)) {
            androidx.compose.foundation.text.BasicTextField(
                code, { code = it; onCodeChange?.invoke(it, language) },
                textStyle = androidx.compose.ui.text.TextStyle(fontFamily = FontFamily.Monospace, fontSize = 13.sp, color = p.text, lineHeight = 19.sp),
                cursorBrush = androidx.compose.ui.graphics.SolidColor(p.accent),
                modifier = Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(12.dp),
            )
        }
        if (CodeRunner.status.isNotEmpty()) Text(CodeRunner.status, fontSize = 12.sp, color = p.text2, modifier = Modifier.padding(horizontal = 14.dp, vertical = 4.dp))
        output?.let { r ->
            Column(Modifier.fillMaxWidth().heightIn(max = 280.dp).padding(12.dp).clip(RoundedCornerShape(12.dp)).background(p.composer)
                .border(0.5.dp, p.border, RoundedCornerShape(12.dp)).verticalScroll(rememberScrollState()).padding(12.dp)) {
                Text(trf("ผลลัพธ์ · %@ วินาที", "%.1f".format(r.millis / 1000.0)), fontSize = 12.sp, color = p.text3)
                if (r.output.isNotEmpty()) SelectionContainer { Text(r.output, fontFamily = FontFamily.Monospace, fontSize = 13.sp, color = p.text) }
                r.error?.let { SelectionContainer { Text(it, fontFamily = FontFamily.Monospace, fontSize = 13.sp, color = Color(0xFFE5484D)) } }
                r.images.forEach { bytes ->
                    android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.let { bmp ->
                        androidx.compose.foundation.Image(bmp.asImageBitmap(), null, Modifier.fillMaxWidth().padding(top = 8.dp).clip(RoundedCornerShape(8.dp)))
                    }
                }
                if (r.output.isEmpty() && r.error == null && r.images.isEmpty()) Text(tr("(ไม่มีผลลัพธ์)"), color = p.text2, fontSize = 13.sp)
            }
        }
    }
    if (preview) HtmlPreviewSheet(code) { preview = false }
}


@Composable
fun ImageThumb(a: app.clay.ImageAttachment, modifier: Modifier = Modifier) {
    coil.compose.AsyncImage(
        model = ImageStore.file(a), contentDescription = null,
        contentScale = androidx.compose.ui.layout.ContentScale.Crop, modifier = modifier,
    )
}

@Composable
fun ImageViewer(a: app.clay.ImageAttachment, onClose: () -> Unit) {
    val context = LocalContext.current
    FullScreenDialog(onClose) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            coil.compose.AsyncImage(ImageStore.file(a), null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Fit)
            Row(Modifier.statusBarsPadding().padding(8.dp)) {
                IconButton(onClose) { Icon(Icons.Filled.Close, null, tint = Color.White) }
                Spacer(Modifier.weight(1f))
                IconButton({ shareFile(context, ImageStore.file(a), "image/jpeg") }) { Icon(Icons.Filled.Share, null, tint = Color.White) }
            }
        }
    }
}

@Composable
fun LoadingOnce(block: suspend () -> Unit) { LaunchedEffect(Unit) { block() } }
