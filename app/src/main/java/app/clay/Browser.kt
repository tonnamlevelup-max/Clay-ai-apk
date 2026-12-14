package app.clay

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.os.Message
import android.view.View
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream

/** The AI's web browser: one WebView for the whole app session (sign-ins persist, separately from Chrome). */
object BrowserAgent {
    sealed class Handoff(val message: String) {
        class Help(m: String) : Handoff(m)      // a person must do something (CAPTCHA, sign-in, code, payment)
        class Confirm(m: String) : Handoff(m)   // the AI wants to press something that can't be undone
    }

    class RunResult(val success: Boolean, val summary: String, val steps: List<BrowserStep>) {
        val report: String get() = summary
    }

    var isPanelVisible by mutableStateOf(false)
    var isExpanded by mutableStateOf(false)
    var isRunning by mutableStateOf(false); private set
    var status by mutableStateOf(""); private set
    val steps = mutableStateListOf<BrowserStep>()
    var handoff by mutableStateOf<Handoff?>(null); private set
    var pageTitle by mutableStateOf(""); private set
    var pageUrl by mutableStateOf(""); private set
    var progress by mutableStateOf(0f); private set
    var activeKey by mutableStateOf<String?>(null); private set

    private var handoffResult: CompletableDeferred<Boolean>? = null
    private var cancelled = false
    private var loading = false
    private const val MAX_STEPS = 15

    private var view: WebView? = null

    @SuppressLint("SetJavaScriptEnabled")
    fun webView(): WebView {
        view?.let { return it }
        val w = WebView(MainActivity.current ?: ClayApp.instance)
        w.settings.javaScriptEnabled = true
        w.settings.domStorageEnabled = true
        w.settings.setSupportMultipleWindows(true)
        w.settings.javaScriptCanOpenWindowsAutomatically = true
        w.settings.mediaPlaybackRequiresUserGesture = false
        w.settings.loadWithOverviewMode = true
        w.settings.useWideViewPort = true
        CookieManager.getInstance().setAcceptThirdPartyCookies(w, true)
        w.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(v: WebView, request: WebResourceRequest): Boolean {
                val scheme = request.url.scheme?.lowercase() ?: return false
                if (scheme in setOf("http", "https", "about", "data", "blob", "javascript")) return false
                if (request.hasGesture()) try {
                    val i = if (scheme == "intent") Intent.parseUri(request.url.toString(), Intent.URI_INTENT_SCHEME) else Intent(Intent.ACTION_VIEW, request.url)
                    (MainActivity.current ?: return true).startActivity(i)
                } catch (e: Exception) { }
                return true
            }
            override fun onPageStarted(v: WebView, url: String?, favicon: Bitmap?) { loading = true; pageUrl = url ?: "" }
            override fun onPageFinished(v: WebView, url: String?) { loading = false; pageUrl = url ?: ""; pageTitle = v.title ?: "" }
        }
        w.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(v: WebView, p: Int) { progress = p / 100f }
            override fun onReceivedTitle(v: WebView, title: String?) { pageTitle = title ?: "" }
            // Links that open a new window load in the same view instead.
            override fun onCreateWindow(v: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean {
                val temp = WebView(v.context)
                temp.webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(t: WebView, request: WebResourceRequest): Boolean {
                        v.loadUrl(request.url.toString()); t.destroy(); return true
                    }
                }
                (resultMsg.obj as WebView.WebViewTransport).webView = temp
                resultMsg.sendToTarget()
                return true
            }
        }
        view = w
        return w
    }

    /** A detached WebView has no size: give it a phone-sized layout so pages render and scripts see a viewport. */
    private fun ensureLayout(w: WebView) {
        if (w.width > 0 && w.height > 0) return
        val dm = ClayApp.instance.resources.displayMetrics
        val width = dm.widthPixels
        val height = (dm.heightPixels * 0.8).toInt()
        w.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY))
        w.layout(0, 0, width, height)
    }

    // MARK: User controls

    fun show(expanded: Boolean = false) { isPanelVisible = true; isExpanded = expanded }
    fun hide() { isPanelVisible = false; isExpanded = false }

    fun stop() {
        cancelled = true
        resolveHandoff(false)
        view?.stopLoading()
    }

    fun resolveHandoff(ok: Boolean) {
        handoff = null
        handoffResult?.complete(ok)
        handoffResult = null
    }

    fun openExternally() {
        val url = view?.url ?: return
        try { MainActivity.current?.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } catch (e: Exception) { }
    }

    fun reload() { view?.reload() }

    // MARK: Run a task

    suspend fun run(task: String, startUrl: String?, key: String): RunResult = withContext(Dispatchers.Main) {
        if (isRunning) return@withContext RunResult(false, tr("เบราว์เซอร์กำลังทำงานอื่นอยู่"), emptyList())
        isRunning = true
        cancelled = false
        steps.clear()
        activeKey = key
        status = tr("กำลังเริ่ม…")
        show()
        try {
            runTask(task, startUrl)
        } finally {
            isRunning = false
            activeKey = null
            status = ""
            handoff = null
        }
    }

    private suspend fun runTask(task: String, startUrl: String?): RunResult {
        val w = webView()
        ensureLayout(w)
        val start = startUrl?.let { Uri.parse(it) }?.takeIf { it.scheme?.lowercase() in setOf("http", "https") }
        if (start != null) {
            addStep("globe", trf("เปิด %@", start.host ?: start.toString()))
            w.loadUrl(start.toString())
            waitForPage()
        } else if (w.url == null) {
            w.loadUrl("https://www.google.com")
            waitForPage()
        }

        val history = ArrayList<String>()
        var lastSignature = ""
        var repeats = 0
        for (stepNumber in 1..MAX_STEPS) {
            if (cancelled) return stopped()
            status = tr("กำลังอ่านหน้าเว็บ…")
            val page = snapshot()
            if (page.captcha) {
                val ok = askUser(Handoff.Help(tr("ยืนยันว่าไม่ใช่บอท (CAPTCHA) แล้วกด \"เสร็จแล้ว ทำต่อ\"")))
                if (!ok || cancelled) return stopped()
                history.add("$stepNumber. The user solved a CAPTCHA / bot check.")
                continue
            }
            status = tr("กำลังคิด…")
            val commands = nextCommands(task, history, page)
            if (commands.isNullOrEmpty()) return RunResult(false, tr("AI ตอบกลับไม่ได้ ลองใหม่อีกครั้ง"), steps.toList())
            val first = commands.first()
            if (cancelled) return stopped()
            val signature = commands.joinToString(";") { "${it.action}|${it.id ?: -1}|${it.text ?: ""}|${it.url ?: ""}" }
            repeats = if (signature == lastSignature) repeats + 1 else 0
            lastSignature = signature
            if (repeats >= 2) return RunResult(false, "Stuck repeating the same step on ${page.url}. Last thought: ${first.thought}", steps.toList())

            for (c in commands.take(4)) {
                if (cancelled) return stopped()
                when (val out = perform(c, page, stepNumber, history)) {
                    is Outcome.Finished -> return out.result
                    Outcome.PageChanged -> break
                    Outcome.Next -> continue
                }
            }
        }
        val page = snapshot()
        return RunResult(false, "Ran out of steps. Last page: ${page.title} (${page.url}). Visible text: ${page.text.take(1500)}", steps.toList())
    }

    private sealed class Outcome {
        data object Next : Outcome()
        data object PageChanged : Outcome()
        class Finished(val result: RunResult) : Outcome()
    }

    private suspend fun perform(c: Command, page: Page, n: Int, history: MutableList<String>): Outcome {
        val w = webView()
        when (c.action) {
            "done" -> {
                addStep("check", tr("เสร็จแล้ว"))
                return Outcome.Finished(RunResult(true, c.result ?: c.thought, steps.toList()))
            }
            "fail" -> {
                addStep("x", c.result ?: tr("ทำไม่สำเร็จ"))
                return Outcome.Finished(RunResult(false, c.result ?: c.thought, steps.toList()))
            }
            "ask_user" -> {
                val reason = c.reason ?: c.thought
                addStep("hand", trf("ขอให้คุณช่วย: %@", reason))
                val ok = askUser(Handoff.Help(reason))
                if (!ok || cancelled) return Outcome.Finished(stopped())
                history.add("$n. Asked the user: $reason → the user says it's done.")
                return Outcome.PageChanged
            }
            "navigate" -> {
                val raw = c.url
                val u = raw?.let { Uri.parse(it) }
                if (u == null || u.scheme?.lowercase() !in setOf("http", "https")) {
                    history.add("$n. navigate failed: invalid URL"); return Outcome.Next
                }
                addStep("globe", trf("เปิด %@", u.host ?: raw))
                status = trf("กำลังเปิด %@…", u.host ?: raw)
                w.loadUrl(raw)
                waitForPage()
                history.add("$n. Opened $raw")
                return Outcome.PageChanged
            }
            "click" -> {
                val id = c.id
                val el = id?.let { page.element(it) }
                if (id == null || el == null) { history.add("$n. click failed: element ${c.id ?: -1} doesn't exist"); return Outcome.PageChanged }
                val label = el.label.ifEmpty { "#$id" }
                if (c.confirm == true || looksIrreversible(label)) {
                    val ok = askUser(Handoff.Confirm(trf("AI จะกด \"%@\"", label)))
                    if (cancelled) return Outcome.Finished(stopped())
                    if (!ok) {
                        addStep("hand", trf("คุณไม่อนุญาตให้กด \"%@\"", label))
                        history.add("$n. The user did NOT allow clicking \"$label\". Don't click it; finish with done/fail and explain.")
                        return Outcome.PageChanged
                    }
                }
                addStep("click", trf("กด \"%@\"", short(label)))
                status = trf("กำลังกด \"%@\"…", short(label))
                val clicked = js(CLICK_JS.replace("__ID__", id.toString())) == "true"
                waitForPage()
                history.add("$n. Clicked [$id] \"$label\"" + if (clicked) "" else " (element not found)")
                return Outcome.PageChanged
            }
            "type" -> {
                val id = c.id
                val el = id?.let { page.element(it) }
                if (id == null || el == null) { history.add("$n. type failed: element ${c.id ?: -1} doesn't exist"); return Outcome.PageChanged }
                if (el.isSecret) {
                    val ok = askUser(Handoff.Help(tr("กรอกรหัสผ่านหรือรหัสยืนยันด้วยตัวเอง แล้วกด \"เสร็จแล้ว ทำต่อ\"")))
                    if (!ok || cancelled) return Outcome.Finished(stopped())
                    history.add("$n. The user filled in a secret field themselves.")
                    return Outcome.PageChanged
                }
                val text = c.text ?: ""
                val submit = c.submit == true
                addStep("keyboard", trf("พิมพ์ \"%@\"", short(text)))
                status = trf("กำลังพิมพ์ \"%@\"…", short(text))
                val typed = js(TYPE_JS.replace("__ID__", id.toString()).replace("__TEXT__", JSONObject.quote(text)).replace("__SUBMIT__", submit.toString())) == "true"
                if (submit) waitForPage() else delay(150)
                history.add("$n. Typed \"$text\" into [$id]" + (if (submit) " and pressed Enter" else "") + if (typed) "" else " (element not found)")
                return if (submit) Outcome.PageChanged else Outcome.Next
            }
            "select" -> {
                val id = c.id ?: return Outcome.Next
                val option = c.option ?: c.text ?: ""
                addStep("list", trf("เลือก \"%@\"", short(option)))
                val ok = js(SELECT_JS.replace("__ID__", id.toString()).replace("__OPTION__", JSONObject.quote(option))) == "true"
                delay(500)
                history.add("$n. Selected \"$option\" in [$id]" + if (ok) "" else " (option not found)")
                return Outcome.Next
            }
            "scroll" -> {
                val down = (c.direction ?: "down").lowercase() != "up"
                addStep(if (down) "down" else "up", if (down) tr("เลื่อนลง") else tr("เลื่อนขึ้น"))
                js("window.scrollBy(0, ${if (down) 1 else -1} * window.innerHeight * 0.85); true")
                delay(500)
                history.add("$n. Scrolled ${if (down) "down" else "up"}")
                return Outcome.PageChanged
            }
            "back" -> {
                addStep("back", tr("ย้อนกลับ"))
                if (w.canGoBack()) w.goBack()
                waitForPage()
                history.add("$n. Went back")
                return Outcome.PageChanged
            }
            else -> {
                delay(1200)
                history.add("$n. Waited")
                return Outcome.PageChanged
            }
        }
    }

    private fun stopped(): RunResult {
        addStep("stop", tr("หยุดแล้ว"))
        return RunResult(false, "The user stopped the browser task.", steps.toList())
    }

    private fun addStep(icon: String, text: String) {
        steps.add(BrowserStep(icon, text))
        LiveStatus.browserProgress(text)
    }

    private suspend fun askUser(h: Handoff): Boolean {
        LiveStatus.browserNeedsUser(h.message)
        status = tr("รอคุณอยู่…")
        isPanelVisible = true
        isExpanded = true
        val d = CompletableDeferred<Boolean>()
        handoffResult = d
        handoff = h
        val ok = d.await()
        isExpanded = false
        return ok
    }

    fun short(s: String): String { val one = s.replace("\n", " "); return if (one.length > 40) one.take(40) + "…" else one }

    fun looksIrreversible(label: String): Boolean {
        val l = label.lowercase()
        val words = listOf("buy", "purchase", "pay", "checkout", "check out", "place order", "order now", "book now", "confirm",
            "submit", "send", "post", "delete", "remove account", "subscribe",
            "ซื้อ", "ชำระ", "จ่าย", "สั่งซื้อ", "จอง", "ยืนยัน", "ส่ง", "โพสต์", "ลบ", "สมัคร")
        return words.any { l.contains(it) }
    }

    // MARK: Page

    class Element(val id: Int, val label: String, val isSecret: Boolean)

    class Page(
        val url: String = "", val title: String = "", val elements: List<String> = emptyList(),
        val meta: List<Element> = emptyList(), val text: String = "", val captcha: Boolean = false, val scroll: String = "",
    ) {
        fun element(id: Int) = meta.firstOrNull { it.id == id }
    }

    /** Runs a script; returns the result as JSON text (strings come back quoted). */
    private suspend fun js(script: String): String? = withContext(Dispatchers.Main) {
        val d = CompletableDeferred<String?>()
        webView().evaluateJavascript(script) { d.complete(it) }
        d.await()
    }

    private suspend fun snapshot(): Page {
        val w = webView()
        ensureLayout(w)
        val raw = js(SNAPSHOT_JS)
        val json = try {
            // evaluateJavascript returns the string JSON-encoded: decode twice.
            val inner = JSONArray("[$raw]").getString(0)
            JSONObject(inner)
        } catch (e: Exception) { null } ?: return Page(w.url ?: "", w.title ?: "", text = "(page not readable yet)")
        val metaArr = json.optJSONArray("meta") ?: JSONArray()
        val els = json.optJSONArray("elements") ?: JSONArray()
        return Page(
            url = json.optString("url"), title = json.optString("title"),
            elements = (0 until els.length()).map { els.getString(it) },
            meta = (0 until metaArr.length()).map { metaArr.getJSONObject(it) }.map { Element(it.optInt("id"), it.optString("label"), it.optBoolean("secret")) },
            text = json.optString("text"), captcha = json.optBoolean("captcha"), scroll = json.optString("scroll"),
        )
    }

    /** Waits until the page has loaded, then a moment for scripts to settle. */
    private suspend fun waitForPage() {
        delay(250)
        var waited = 0
        while (waited < 10_000) {
            if (cancelled) return
            val state = js("document.readyState")
            if (!loading && state == "\"complete\"") break
            delay(150); waited += 150
        }
        delay(400)
    }

    // MARK: AI

    class Command(
        val action: String, val thought: String, val id: Int? = null, val text: String? = null, val url: String? = null,
        val submit: Boolean? = null, val direction: String? = null, val option: String? = null, val reason: String? = null,
        val result: String? = null, val confirm: Boolean? = null,
    )

    private fun models(): List<ModelOption> {
        val list = ArrayList<ModelOption>()
        val current = AppSettings.currentModel
        if (!current.isAuto && !current.isLocked) list.add(current)
        if (AppSettings.geminiKey.isNotEmpty()) list.add(ModelOption.flashLite)
        if (AppSettings.groqKey.isNotEmpty()) list.add(ModelOption.gptOss120)
        return list.distinctBy { it.id }
    }

    private suspend fun screenshot(): ImageAttachment? = withContext(Dispatchers.Main) {
        val w = webView()
        if (w.width <= 0 || w.height <= 0) return@withContext null
        try {
            val scale = 600f / w.width
            val bmp = Bitmap.createBitmap(600, (w.height * scale).toInt().coerceAtLeast(1), Bitmap.Config.RGB_565)
            val canvas = Canvas(bmp)
            canvas.scale(scale, scale)
            w.draw(canvas)
            val out = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.JPEG, 60, out)
            ImageStore.save(out.toByteArray())
        } catch (e: Exception) { null }
    }

    private suspend fun nextCommands(task: String, history: List<String>, page: Page): List<Command>? {
        var prompt = "Task: $task\n\n"
        if (history.isNotEmpty()) prompt += "Steps so far:\n" + history.takeLast(12).joinToString("\n") + "\n\n"
        prompt += "Current page\nURL: ${page.url}\nTitle: ${page.title}\nScroll: ${page.scroll}\n\n"
        prompt += "Interactive elements:\n" + (if (page.elements.isEmpty()) "(none)" else page.elements.joinToString("\n")) + "\n\n"
        prompt += "Visible text:\n" + page.text.ifEmpty { "(empty)" }
        var shot: ImageAttachment? = null
        try {
            for (m in models()) {
                var msg = ChatMessage(role = Role.USER, text = prompt)
                if (m.provider.supportsAttachments) {
                    if (shot == null) shot = screenshot()
                    shot?.let { msg = msg.copy(images = listOf(it), text = "[Screenshot of the visible part of the page attached]\n\n$prompt") }
                }
                val req = ChatRequest(model = m.id, provider = m.provider, apiKey = AppSettings.apiKey(m.provider),
                    system = SYSTEM, messages = listOf(msg), maxTokens = 1500, showThinking = false, webSearch = false)
                val raw = try { AIService.complete(req) } catch (e: Exception) { continue }
                val cmds = parse(raw)
                if (cmds.isNotEmpty()) return cmds
            }
            return null
        } finally {
            shot?.let { ImageStore.delete(it) }
        }
    }

    fun parse(raw: String): List<Command> {
        val s = raw.indexOf('{'); val e = raw.lastIndexOf('}')
        if (s < 0 || e <= s) return emptyList()
        val obj = try { JSONObject(raw.substring(s, e + 1)) } catch (ex: Exception) { return emptyList() }
        obj.optJSONArray("actions")?.let { list ->
            val thought = obj.optString("thought")
            return (0 until list.length()).mapNotNull { list.optJSONObject(it)?.let { o -> command(o, thought) } }
        }
        return listOfNotNull(command(obj, ""))
    }

    private fun command(o: JSONObject, thought: String): Command? {
        val action = o.optString("action").lowercase().ifEmpty { return null }
        fun str(k: String) = if (o.has(k) && !o.isNull(k)) o.optString(k) else null
        fun int(k: String): Int? = when (val v = o.opt(k)) { is Number -> v.toInt(); is String -> v.filter { it.isDigit() }.toIntOrNull(); else -> null }
        fun bool(k: String): Boolean? = when (val v = o.opt(k)) { is Boolean -> v; is String -> v.lowercase() == "true"; else -> null }
        return Command(action, str("thought") ?: thought, int("id"), str("text"), str("url"), bool("submit"),
            str("direction"), str("option"), str("reason"), str("result"), bool("confirm"))
    }

    private const val CLICK_JS = """(function(){
const el = document.querySelector('[data-clay-id="__ID__"]');
if (!el) return false;
el.scrollIntoView({block: 'center'});
if (el.focus) el.focus();
const opts = {bubbles: true, cancelable: true, view: window};
el.dispatchEvent(new PointerEvent('pointerdown', opts));
el.dispatchEvent(new MouseEvent('mousedown', opts));
el.dispatchEvent(new PointerEvent('pointerup', opts));
el.dispatchEvent(new MouseEvent('mouseup', opts));
el.click();
return true;
})()"""

    private const val TYPE_JS = """(function(){
const text = __TEXT__; const submit = __SUBMIT__;
const el = document.querySelector('[data-clay-id="__ID__"]');
if (!el) return false;
el.scrollIntoView({block: 'center'});
el.focus();
if (el.isContentEditable) { el.innerText = text; }
else {
  const proto = el.tagName === 'TEXTAREA' ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype;
  Object.getOwnPropertyDescriptor(proto, 'value').set.call(el, text);
}
el.dispatchEvent(new Event('input', {bubbles: true}));
el.dispatchEvent(new Event('change', {bubbles: true}));
if (submit) {
  const key = {key: 'Enter', code: 'Enter', keyCode: 13, which: 13, bubbles: true, cancelable: true};
  const notHandled = el.dispatchEvent(new KeyboardEvent('keydown', key));
  el.dispatchEvent(new KeyboardEvent('keypress', key));
  el.dispatchEvent(new KeyboardEvent('keyup', key));
  if (notHandled && el.form) { if (el.form.requestSubmit) el.form.requestSubmit(); else el.form.submit(); }
}
return true;
})()"""

    private const val SELECT_JS = """(function(){
const option = __OPTION__;
const el = document.querySelector('[data-clay-id="__ID__"]');
if (!el || !el.options) return false;
const want = option.trim().toLowerCase();
const opt = Array.from(el.options).find(o => o.text.trim().toLowerCase() === want)
         || Array.from(el.options).find(o => o.text.trim().toLowerCase().includes(want));
if (!opt) return false;
el.value = opt.value;
el.dispatchEvent(new Event('input', {bubbles: true}));
el.dispatchEvent(new Event('change', {bubbles: true}));
return true;
})()"""

    private const val SNAPSHOT_JS = """(function(){
  const out=[], meta=[]; let n=0;
  const sel='a[href],button,input:not([type=hidden]),textarea,select,[role=button],[role=link],[role=tab],[role=menuitem],[role=option],[role=checkbox],[role=switch],[role=combobox],[role=searchbox],[onclick],[contenteditable=true],summary';
  document.querySelectorAll('[data-clay-id]').forEach(e=>e.removeAttribute('data-clay-id'));
  const vh=window.innerHeight;
  for (const el of document.querySelectorAll(sel)) {
    const r=el.getBoundingClientRect();
    if (r.width<2||r.height<2) continue;
    const st=getComputedStyle(el);
    if (st.visibility==='hidden'||st.display==='none'||st.opacity==='0') continue;
    if (r.bottom<-vh*0.5||r.top>vh*2.5) continue;
    n++; if (n>150) break;
    el.setAttribute('data-clay-id', String(n));
    const tag=el.tagName.toLowerCase();
    const type=(el.getAttribute('type')||'').toLowerCase();
    let label=(el.getAttribute('aria-label')||el.innerText||el.getAttribute('placeholder')||el.getAttribute('title')||el.getAttribute('alt')||el.getAttribute('name')||'').replace(/\s+/g,' ').trim().slice(0,90);
    if (!label) { const img=el.querySelector('img[alt]'); if (img) label=img.alt.slice(0,90); }
    const secret = type==='password' || /otp|one-time|cvv|cvc|card.?number|cc-number|pin/i.test((el.getAttribute('autocomplete')||'')+' '+(el.getAttribute('name')||'')+' '+(el.id||''));
    let d='['+n+'] '+tag+(type?'('+type+')':'');
    if (tag==='input'||tag==='textarea') {
      d+=' placeholder="'+(el.getAttribute('placeholder')||'').slice(0,50)+'" value="'+(secret?'***':(el.value||'').slice(0,50))+'"';
      if (label) d+=' "'+label+'"';
      if (secret) d+=' (secret: the user must fill this in)';
    } else if (tag==='select') {
      d+=' "'+label.slice(0,40)+'" options: '+Array.from(el.options).slice(0,20).map(o=>o.text.trim()).join(' | ');
    } else {
      d+=' "'+label+'"';
    }
    if (tag==='a') { const h=el.getAttribute('href')||''; if (h && !h.startsWith('javascript')) d+=' -> '+h.slice(0,90); }
    if (r.top<0||r.top>vh) d+=' (off-screen)';
    out.push(d); meta.push({id:n,label:label,secret:secret});
  }
  const body=document.body?document.body.innerText:'';
  const text=body.replace(/\n{3,}/g,'\n\n').slice(0,6000);
  const html=document.documentElement.outerHTML.slice(0,300000);
  const hint=(document.title+' '+body.slice(0,3000)).toLowerCase();
  const frames=Array.from(document.querySelectorAll('iframe')).some(f=>/recaptcha|hcaptcha|turnstile|challenges\.cloudflare|captcha/i.test(f.src||''));
  const captcha=(frames||/cf-chl|challenge-platform/i.test(html)) && /captcha|robot|human|verify|ยืนยัน|โปรแกรมอัตโนมัติ|just a moment|security check|unusual traffic/.test(hint);
  return JSON.stringify({url:location.href,title:document.title,elements:out,meta:meta,text:text,captcha:captcha,
    scroll:Math.round(scrollY)+' of '+Math.max(0,document.documentElement.scrollHeight-vh)+' px'});
})()"""

    private const val SYSTEM = """You control a real web browser inside the Clay Android app to finish a task for the user. Each turn you get the current page: URL, title, numbered interactive elements like [12] button "Search", and the visible text.
Reply with ONE JSON object and nothing else:
{"thought":"one short sentence","action":"…", …}
To do several things on the same page at once (faster), send a list; it stops early if the page changes:
{"thought":"…","actions":[{"action":"type","id":5,"text":"…"},{"action":"click","id":6}]}
A screenshot of the visible part of the page may be attached; use it together with the element list.

Actions:
{"action":"navigate","url":"https://…"}
{"action":"click","id":12}
{"action":"type","id":5,"text":"…","submit":true}   (submit presses Enter)
{"action":"select","id":7,"option":"visible option text"}
{"action":"scroll","direction":"down"}   (or "up")
{"action":"back"}
{"action":"wait"}
{"action":"ask_user","reason":"…"}   when a person must act: CAPTCHA or "are you human" check, signing in, a password or one-time code, payment details, or a choice only the user can make. Write the reason for the user, in the task's language. The app pauses until they're done.
{"action":"done","result":"…"}   the task is complete. result = everything the assistant needs to answer: the facts, numbers, times, prices, names and the page URL. Be specific and complete.
{"action":"fail","result":"why it can't be done"}

Rules:
- Be efficient: go straight to a URL when you can, e.g. https://www.google.com/search?q=…, https://www.youtube.com/results?search_query=…, https://www.google.com/maps/search/… . You have at most 15 steps.
- Only use element ids from the current page. Scroll to see more of a long page.
- Never type passwords, card numbers or one-time codes; use ask_user.
- Before clicking anything that buys, pays, books, sends, posts, deletes or submits a form, add "confirm":true; the app asks the user first.
- Close cookie banners and pop-ups if they block the page (choose the most privacy-friendly option).
- If an action didn't change the page, try a different way instead of repeating it.
- When the answer is already visible, finish with done right away."""
}
