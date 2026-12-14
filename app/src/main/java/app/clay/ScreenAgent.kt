package app.clay

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Display
import android.view.Gravity
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.LinearLayout
import android.widget.TextView
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume

/** Clay's accessibility service: lets the AI see the screen and tap, type and scroll in other apps (only while a task runs). */
class ClayAccessibilityService : AccessibilityService() {
    override fun onServiceConnected() {
        instance = this
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event?.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED || event?.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            lastChange = System.currentTimeMillis()
        }
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        if (instance === this) instance = null
        ScreenAgent.removeOverlay()
        super.onDestroy()
    }

    companion object {
        @Volatile var instance: ClayAccessibilityService? = null
        @Volatile var lastChange = 0L

        fun isEnabled(context: Context): Boolean {
            if (instance != null) return true
            val enabled = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
            val me = ComponentName(context, ClayAccessibilityService::class.java).flattenToString()
            return enabled.split(':').any { it.equals(me, ignoreCase = true) }
        }

        fun openSettings(context: Context) {
            try {
                context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (e: Exception) { }
        }
    }
}

/** The AI drives other apps: look at the screen, decide, act, repeat. Pauses for the user before sending, paying or deleting. */
object ScreenAgent {
    sealed class Handoff(val message: String) {
        class Help(m: String) : Handoff(m)
        class Confirm(m: String) : Handoff(m)
    }

    class RunResult(val success: Boolean, val summary: String, val steps: List<BrowserStep>)

    var isRunning by mutableStateOf(false); private set
    var status by mutableStateOf(""); private set
    val steps = mutableStateListOf<BrowserStep>()
    var activeKey by mutableStateOf<String?>(null); private set

    private var cancelled = false
    private var handoffResult: CompletableDeferred<Boolean>? = null
    private const val MAX_STEPS = 20

    // MARK: Run

    suspend fun run(task: String, app: String?, key: String): RunResult = withContext(Dispatchers.Main) {
        val service = ClayAccessibilityService.instance
            ?: return@withContext RunResult(false, tr("ยังไม่ได้เปิดสิทธิ์ควบคุมจอของ Clay"), emptyList())
        if (isRunning) return@withContext RunResult(false, tr("Clay กำลังควบคุมจออยู่แล้ว"), emptyList())
        isRunning = true
        cancelled = false
        steps.clear()
        activeKey = key
        showOverlay(service)
        try {
            runTask(service, task, app)
        } finally {
            isRunning = false
            activeKey = null
            status = ""
            handoffResult?.complete(false)
            handoffResult = null
            removeOverlay()
        }
    }

    fun stop() {
        cancelled = true
        handoffResult?.complete(false)
        handoffResult = null
    }

    private suspend fun runTask(s: ClayAccessibilityService, task: String, app: String?): RunResult {
        // Leave Clay: open the app the task is about, or go to the home screen.
        val pkg = app?.let { AppFinder.packageFor(s, it) }
        if (pkg != null) {
            addStep("globe", trf("เปิด %@", app))
            s.packageManager.getLaunchIntentForPackage(pkg)?.let { s.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        } else {
            s.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
        }
        waitForIdle()

        val history = ArrayList<String>()
        var lastSignature = ""
        var repeats = 0
        for (n in 1..MAX_STEPS) {
            if (cancelled) return stopped()
            updateStatus(tr("กำลังดูหน้าจอ…"))
            val screen = snapshot(s)
            if (screen.foreignClay) {
                // Our own app is on top (e.g. after a notification tap): step out again.
                s.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME); waitForIdle(); continue
            }
            updateStatus(tr("กำลังคิด…"))
            val commands = nextCommands(s, task, history, screen)
            if (commands.isNullOrEmpty()) return RunResult(false, tr("AI ตอบกลับไม่ได้ ลองใหม่อีกครั้ง"), steps.toList())
            if (cancelled) return stopped()
            val signature = commands.joinToString(";") { "${it.action}|${it.id}|${it.text}|${it.x},${it.y}" }
            repeats = if (signature == lastSignature) repeats + 1 else 0
            lastSignature = signature
            if (repeats >= 2) return RunResult(false, "Stuck repeating the same step in ${screen.app}. Last thought: ${commands.first().thought}", steps.toList())

            for (c in commands.take(4)) {
                if (cancelled) return stopped()
                when (val out = perform(s, c, screen, n, history)) {
                    is Outcome.Finished -> return out.result
                    Outcome.Changed -> break
                    Outcome.Next -> continue
                }
            }
        }
        return RunResult(false, "Ran out of steps. Last screen: ${snapshot(s).text.take(1500)}", steps.toList())
    }

    private sealed class Outcome {
        data object Next : Outcome()
        data object Changed : Outcome()
        class Finished(val result: RunResult) : Outcome()
    }

    private suspend fun perform(s: ClayAccessibilityService, c: Command, screen: Screen, n: Int, history: MutableList<String>): Outcome {
        when (c.action) {
            "done" -> { addStep("check", tr("เสร็จแล้ว")); return Outcome.Finished(RunResult(true, c.result ?: c.thought, steps.toList())) }
            "fail" -> { addStep("x", c.result ?: tr("ทำไม่สำเร็จ")); return Outcome.Finished(RunResult(false, c.result ?: c.thought, steps.toList())) }
            "ask_user" -> {
                val reason = c.reason ?: c.thought
                addStep("hand", trf("ขอให้คุณช่วย: %@", reason))
                if (!askUser(Handoff.Help(reason)) || cancelled) return Outcome.Finished(stopped())
                history.add("$n. Asked the user: $reason → the user says it's done.")
                return Outcome.Changed
            }
            "open_app" -> {
                val name = c.text ?: c.app ?: ""
                val pkg = AppFinder.packageFor(s, name)
                if (pkg == null) { history.add("$n. open_app failed: \"$name\" isn't installed"); return Outcome.Next }
                addStep("globe", trf("เปิด %@", name))
                s.packageManager.getLaunchIntentForPackage(pkg)?.let { s.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                waitForIdle()
                history.add("$n. Opened $name")
                return Outcome.Changed
            }
            "click", "long_press" -> {
                val el = c.id?.let { screen.element(it) }
                val label = el?.label?.ifEmpty { null } ?: c.id?.let { "#$it" } ?: "(${c.x}, ${c.y})"
                if (c.confirm == true || BrowserAgent.looksIrreversible(label)) {
                    val ok = askUser(Handoff.Confirm(trf("AI จะกด \"%@\"", BrowserAgent.short(label))))
                    if (cancelled) return Outcome.Finished(stopped())
                    if (!ok) {
                        addStep("hand", trf("คุณไม่อนุญาตให้กด \"%@\"", BrowserAgent.short(label)))
                        history.add("$n. The user did NOT allow tapping \"$label\". Don't tap it; finish with done/fail and explain.")
                        return Outcome.Changed
                    }
                }
                addStep("click", trf("กด \"%@\"", BrowserAgent.short(label)))
                updateStatus(trf("กำลังกด \"%@\"…", BrowserAgent.short(label)))
                val long = c.action == "long_press"
                val ok = when {
                    el != null -> click(s, el, long)
                    c.x != null && c.y != null -> tap(s, c.x.toFloat(), c.y.toFloat(), long)
                    else -> false
                }
                waitForIdle()
                history.add("$n. ${if (long) "Long-pressed" else "Tapped"} \"$label\"" + if (ok) "" else " (failed)")
                return Outcome.Changed
            }
            "type" -> {
                val el = c.id?.let { screen.element(it) }
                if (el == null) { history.add("$n. type failed: element ${c.id} doesn't exist"); return Outcome.Changed }
                if (el.secret) {
                    if (!askUser(Handoff.Help(tr("กรอกรหัสผ่านหรือรหัสยืนยันด้วยตัวเอง แล้วกด \"เสร็จแล้ว ทำต่อ\""))) || cancelled) return Outcome.Finished(stopped())
                    history.add("$n. The user filled in a secret field themselves.")
                    return Outcome.Changed
                }
                val text = c.text ?: ""
                addStep("keyboard", trf("พิมพ์ \"%@\"", BrowserAgent.short(text)))
                updateStatus(trf("กำลังพิมพ์ \"%@\"…", BrowserAgent.short(text)))
                val ok = typeInto(el, text)
                delay(400)
                history.add("$n. Typed \"$text\" into [${c.id}]" + if (ok) "" else " (failed)")
                return Outcome.Next
            }
            "scroll" -> {
                val down = (c.direction ?: "down").lowercase() != "up"
                addStep(if (down) "down" else "up", if (down) tr("เลื่อนลง") else tr("เลื่อนขึ้น"))
                scroll(s, screen, down, c.id)
                waitForIdle()
                history.add("$n. Scrolled ${if (down) "down" else "up"}")
                return Outcome.Changed
            }
            "back" -> {
                addStep("back", tr("ย้อนกลับ"))
                s.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
                waitForIdle()
                history.add("$n. Pressed back")
                return Outcome.Changed
            }
            "home" -> {
                s.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
                waitForIdle()
                history.add("$n. Went to the home screen")
                return Outcome.Changed
            }
            else -> {
                delay(1200)
                history.add("$n. Waited")
                return Outcome.Changed
            }
        }
    }

    private fun stopped(): RunResult {
        addStep("stop", tr("หยุดแล้ว"))
        return RunResult(false, "The user stopped the screen task.", steps.toList())
    }

    private fun addStep(icon: String, text: String) {
        steps.add(BrowserStep(icon, text))
        LiveStatus.browserProgress(text)
    }

    private fun updateStatus(t: String) {
        status = t
        overlayStatus?.post { overlayStatus?.text = t }
    }

    private suspend fun askUser(h: Handoff): Boolean {
        updateStatus(tr("รอคุณอยู่…"))
        val d = CompletableDeferred<Boolean>()
        handoffResult = d
        withContext(Dispatchers.Main) { showHandoff(h) }
        val ok = d.await()
        withContext(Dispatchers.Main) { hideHandoff() }
        return ok
    }

    // MARK: Screen reading

    class Element(val id: Int, val node: AccessibilityNodeInfo, val label: String, val bounds: Rect, val secret: Boolean, val editable: Boolean, val scrollable: Boolean)

    class Screen(val app: String, val elements: List<Element>, val lines: List<String>, val text: String, val width: Int, val height: Int, val foreignClay: Boolean) {
        fun element(id: Int) = elements.firstOrNull { it.id == id }
    }

    private fun snapshot(s: ClayAccessibilityService): Screen {
        val dm = s.resources.displayMetrics
        val root = s.rootInActiveWindow
            ?: return Screen("?", emptyList(), emptyList(), "(screen not readable)", dm.widthPixels, dm.heightPixels, false)
        val pkg = root.packageName?.toString() ?: "?"
        val appName = try { s.packageManager.getApplicationLabel(s.packageManager.getApplicationInfo(pkg, 0)).toString() } catch (e: Exception) { pkg }
        val elements = ArrayList<Element>()
        val lines = ArrayList<String>()
        val texts = StringBuilder()
        fun walk(node: AccessibilityNodeInfo?, depth: Int) {
            if (node == null || depth > 40 || elements.size >= 160) return
            if (!node.isVisibleToUser) return
            val r = Rect(); node.getBoundsInScreen(r)
            val txt = node.text?.toString()?.trim().orEmpty()
            val desc = node.contentDescription?.toString()?.trim().orEmpty()
            val hint = if (Build.VERSION.SDK_INT >= 26) node.hintText?.toString()?.trim().orEmpty() else ""
            if (txt.isNotEmpty() && texts.length < 6000) texts.append(txt).append('\n')
            val interactive = node.isClickable || node.isLongClickable || node.isEditable || node.isCheckable || node.isScrollable
            if (interactive && r.width() > 2 && r.height() > 2) {
                var label = listOf(txt, desc, hint).firstOrNull { it.isNotEmpty() } ?: childText(node)
                if (label.isEmpty()) label = node.viewIdResourceName?.substringAfterLast('/')?.replace('_', ' ') ?: ""
                label = label.replace(Regex("\\s+"), " ").take(80)
                val id = elements.size + 1
                val type = node.className?.toString()?.substringAfterLast('.') ?: "View"
                val secret = node.isPassword
                val e = Element(id, node, label, r, secret, node.isEditable, node.isScrollable)
                elements.add(e)
                var d = "[$id] $type \"$label\""
                if (node.isEditable) d += " (text field" + (if (secret) ", secret: the user must fill this in" else "") + ")"
                if (node.isCheckable) d += if (node.isChecked) " (checked)" else " (unchecked)"
                if (node.isScrollable) d += " (scrollable)"
                if (!node.isEnabled) d += " (disabled)"
                d += " @${r.centerX()},${r.centerY()}"
                lines.add(d)
            }
            for (i in 0 until node.childCount) walk(node.getChild(i), depth + 1)
        }
        walk(root, 0)
        return Screen(appName, elements, lines, texts.toString(), dm.widthPixels, dm.heightPixels, pkg == s.packageName)
    }

    private fun childText(node: AccessibilityNodeInfo): String {
        for (i in 0 until minOf(node.childCount, 8)) {
            val c = node.getChild(i) ?: continue
            val t = c.text?.toString()?.trim().orEmpty().ifEmpty { c.contentDescription?.toString()?.trim().orEmpty() }
            if (t.isNotEmpty()) return t
        }
        return ""
    }

    /** Waits until the app stops redrawing (at most ~3 s). */
    private suspend fun waitForIdle() {
        delay(350)
        val start = System.currentTimeMillis()
        while (System.currentTimeMillis() - start < 3000) {
            if (System.currentTimeMillis() - ClayAccessibilityService.lastChange > 450) break
            delay(120)
        }
    }

    // MARK: Actions

    private suspend fun click(s: ClayAccessibilityService, e: Element, long: Boolean): Boolean {
        val action = if (long) AccessibilityNodeInfo.ACTION_LONG_CLICK else AccessibilityNodeInfo.ACTION_CLICK
        var n: AccessibilityNodeInfo? = e.node
        var hops = 0
        while (n != null && hops < 4) {
            if ((if (long) n.isLongClickable else n.isClickable) && n.performAction(action)) return true
            n = n.parent; hops++
        }
        return tap(s, e.bounds.exactCenterX(), e.bounds.exactCenterY(), long)
    }

    private suspend fun tap(s: ClayAccessibilityService, x: Float, y: Float, long: Boolean): Boolean {
        val path = Path().apply { moveTo(x, y) }
        return gesture(s, GestureDescription.StrokeDescription(path, 0, if (long) 700 else 60))
    }

    private suspend fun gesture(s: ClayAccessibilityService, stroke: GestureDescription.StrokeDescription): Boolean =
        withContext(Dispatchers.Main) {
            suspendCancellableCoroutine { cont ->
                val ok = s.dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), object : AccessibilityService.GestureResultCallback() {
                    override fun onCompleted(g: GestureDescription?) { if (cont.isActive) cont.resume(true) }
                    override fun onCancelled(g: GestureDescription?) { if (cont.isActive) cont.resume(false) }
                }, null)
                if (!ok && cont.isActive) cont.resume(false)
            }
        }

    private fun typeInto(e: Element, text: String): Boolean {
        e.node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
        return e.node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    private suspend fun scroll(s: ClayAccessibilityService, screen: Screen, down: Boolean, id: Int?) {
        val target = id?.let { screen.element(it) }?.takeIf { it.scrollable } ?: screen.elements.filter { it.scrollable }.maxByOrNull { it.bounds.width() * it.bounds.height() }
        val action = if (down) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        if (target != null && target.node.performAction(action)) return
        val x = screen.width / 2f
        val (from, to) = if (down) screen.height * 0.72f to screen.height * 0.28f else screen.height * 0.28f to screen.height * 0.72f
        val path = Path().apply { moveTo(x, from); lineTo(x, to) }
        gesture(s, GestureDescription.StrokeDescription(path, 0, 350))
    }

    private suspend fun screenshot(s: ClayAccessibilityService): ImageAttachment? {
        if (Build.VERSION.SDK_INT < 30) return null
        val bmp: Bitmap = withTimeoutOrNull(4000) {
            suspendCancellableCoroutine<Bitmap?> { cont ->
                try {
                    s.takeScreenshot(Display.DEFAULT_DISPLAY, ContextCompat.getMainExecutor(s), object : AccessibilityService.TakeScreenshotCallback {
                        override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                            val hw = Bitmap.wrapHardwareBuffer(result.hardwareBuffer, result.colorSpace)
                            val copy = hw?.copy(Bitmap.Config.ARGB_8888, false)
                            result.hardwareBuffer.close()
                            if (cont.isActive) cont.resumeWith(Result.success(copy))
                        }
                        override fun onFailure(errorCode: Int) { if (cont.isActive) cont.resumeWith(Result.success(null)) }
                    })
                } catch (e: Exception) { if (cont.isActive) cont.resumeWith(Result.success(null)) }
            }
        } ?: return null
        val scale = 720f / maxOf(bmp.width, bmp.height)
        val small = Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt(), (bmp.height * scale).toInt(), true)
        val out = ByteArrayOutputStream()
        small.compress(Bitmap.CompressFormat.JPEG, 60, out)
        return ImageStore.save(out.toByteArray())
    }

    // MARK: AI

    class Command(
        val action: String, val thought: String, val id: Int? = null, val text: String? = null, val app: String? = null,
        val x: Int? = null, val y: Int? = null, val direction: String? = null, val reason: String? = null,
        val result: String? = null, val confirm: Boolean? = null,
    )

    private val SYSTEM = """
You control the user's Android phone through the Clay app to finish a task for them, like a careful human tapping the screen. Each turn you get the current app, the screen size, numbered interactive elements like [12] Button "Send" @540,1820 (the numbers after @ are the centre in pixels), and the visible text. A screenshot may be attached; use it together with the element list.
Reply with ONE JSON object and nothing else:
{"thought":"one short sentence","action":"…", …}
Several actions on the same screen at once (it stops early if the screen changes):
{"thought":"…","actions":[{"action":"type","id":5,"text":"…"},{"action":"click","id":6}]}

Actions:
{"action":"open_app","text":"LINE"}   opens an installed app by name
{"action":"click","id":12}            tap an element (or "x":540,"y":1200 for a spot with no element)
{"action":"long_press","id":12}
{"action":"type","id":5,"text":"…"}   replaces the text in a text field
{"action":"scroll","direction":"down"}   (or "up"; add "id" to scroll a specific list)
{"action":"back"}  {"action":"home"}  {"action":"wait"}
{"action":"ask_user","reason":"…"}   when a person must act: a password, PIN or one-time code, a CAPTCHA, payment details, or a choice only the user can make. Write the reason for the user, in the task's language. The app pauses until they're done.
{"action":"done","result":"…"}   the task is complete; result = what you did and anything the assistant needs to answer.
{"action":"fail","result":"why it can't be done"}

Rules:
- Only use element ids from the current screen. Scroll to find more.
- Never type passwords, PINs, card numbers or one-time codes; use ask_user.
- Before tapping anything that sends a message, posts, pays, buys, books, deletes or submits, add "confirm":true; the app asks the user first. Type the message first, then tap send with confirm.
- Look for search bars to find chats, contacts or items quickly.
- If an action didn't change the screen, try another way instead of repeating it.
- Finish with done as soon as the task is complete. You have at most 20 steps.
""".trimIndent()

    private fun models(): List<ModelOption> {
        val list = ArrayList<ModelOption>()
        val current = AppSettings.currentModel
        if (!current.isAuto && !current.isLocked) list.add(current)
        if (AppSettings.geminiKey.isNotEmpty()) list.add(ModelOption.flashLite)
        if (AppSettings.groqKey.isNotEmpty()) list.add(ModelOption.gptOss120)
        return list.distinctBy { it.id }
    }

    private suspend fun nextCommands(s: ClayAccessibilityService, task: String, history: List<String>, screen: Screen): List<Command>? {
        var prompt = "Task: $task\n\n"
        if (history.isNotEmpty()) prompt += "Steps so far:\n" + history.takeLast(14).joinToString("\n") + "\n\n"
        prompt += "Current app: ${screen.app}\nScreen: ${screen.width}x${screen.height} px\n\n"
        prompt += "Interactive elements:\n" + (if (screen.lines.isEmpty()) "(none found; use x/y taps from the screenshot)" else screen.lines.joinToString("\n")) + "\n\n"
        prompt += "Visible text:\n" + screen.text.ifEmpty { "(empty)" }.take(5000)
        var shot: ImageAttachment? = null
        try {
            for (m in models()) {
                var msg = ChatMessage(role = Role.USER, text = prompt)
                if (m.provider.supportsAttachments) {
                    if (shot == null) shot = screenshot(s)
                    shot?.let { msg = msg.copy(images = listOf(it), text = "[Screenshot of the phone screen attached]\n\n$prompt") }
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

    private fun parse(raw: String): List<Command> {
        val a = raw.indexOf('{'); val b = raw.lastIndexOf('}')
        if (a < 0 || b <= a) return emptyList()
        val obj = try { JSONObject(raw.substring(a, b + 1)) } catch (e: Exception) { return emptyList() }
        obj.optJSONArray("actions")?.let { list ->
            val thought = obj.optString("thought")
            return (0 until list.length()).mapNotNull { i -> list.optJSONObject(i)?.let { command(it, thought) } }
        }
        return listOfNotNull(command(obj, ""))
    }

    private fun command(o: JSONObject, thought: String): Command? {
        val action = o.optString("action").lowercase()
        if (action.isEmpty()) return null
        fun str(k: String) = if (o.has(k) && !o.isNull(k)) o.optString(k) else null
        fun int(k: String): Int? = when (val v = o.opt(k)) { is Number -> v.toInt(); is String -> v.filter { it.isDigit() }.toIntOrNull(); else -> null }
        fun bool(k: String): Boolean? = when (val v = o.opt(k)) { is Boolean -> v; is String -> v.lowercase() == "true"; else -> null }
        return Command(action, str("thought") ?: thought, int("id"), str("text"), str("app"), int("x"), int("y"),
            str("direction"), str("reason"), str("result"), bool("confirm"))
    }

    // MARK: Floating panel (stop / confirm), drawn by the accessibility service over every app

    private var overlay: LinearLayout? = null
    private var overlayStatus: TextView? = null
    private var overlayButtons: LinearLayout? = null
    private var overlayMessage: TextView? = null

    private fun pill(ctx: Context, text: String, bg: Int, fg: Int, onClick: () -> Unit) = TextView(ctx).apply {
        this.text = text
        setTextColor(fg)
        textSize = 14f
        setPadding(36, 18, 36, 18)
        background = GradientDrawable().apply { cornerRadius = 60f; setColor(bg) }
        setOnClickListener { onClick() }
    }

    private fun showOverlay(s: ClayAccessibilityService) {
        removeOverlay()
        val ctx = s
        val panel = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 24, 24, 24)
            background = GradientDrawable().apply { cornerRadius = 48f; setColor(Color.parseColor("#F21C1C1B")) }
        }
        val row = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val dot = TextView(ctx).apply { text = "●"; setTextColor(Color.parseColor("#D97757")); textSize = 14f; setPadding(0, 0, 16, 0) }
        val status = TextView(ctx).apply { text = tr("Clay กำลังควบคุมจอ…"); setTextColor(Color.WHITE); textSize = 14f; maxLines = 2 }
        row.addView(dot)
        row.addView(status, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(pill(ctx, "⏹ " + tr("หยุด"), Color.parseColor("#E5484D"), Color.WHITE) { stop() })
        panel.addView(row)
        val message = TextView(ctx).apply { setTextColor(Color.parseColor("#EDECE8")); textSize = 14f; setPadding(0, 18, 0, 12); visibility = android.view.View.GONE }
        val buttons = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL; visibility = android.view.View.GONE }
        panel.addView(message)
        panel.addView(buttons)
        val lp = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP; y = 90; horizontalMargin = 0.03f }
        try {
            (s.getSystemService(Context.WINDOW_SERVICE) as WindowManager).addView(panel, lp)
            overlay = panel; overlayStatus = status; overlayButtons = buttons; overlayMessage = message
        } catch (e: Exception) { }
    }

    private fun showHandoff(h: Handoff) {
        val ctx = overlay?.context ?: return
        val confirm = h is Handoff.Confirm
        overlayMessage?.apply { text = (if (confirm) tr("ยืนยันก่อนทำ") else tr("ต้องการให้คุณช่วย")) + "\n" + h.message; visibility = android.view.View.VISIBLE }
        overlayButtons?.apply {
            removeAllViews()
            addView(pill(ctx, if (confirm) tr("ยืนยัน") else tr("เสร็จแล้ว ทำต่อ"), Color.WHITE, Color.BLACK) { handoffResult?.complete(true); handoffResult = null })
            addView(android.widget.Space(ctx), LinearLayout.LayoutParams(24, 1))
            addView(pill(ctx, if (confirm) tr("ไม่ใช่") else tr("หยุดงานนี้"), Color.parseColor("#3A3A38"), Color.WHITE) { handoffResult?.complete(false); handoffResult = null })
            visibility = android.view.View.VISIBLE
        }
    }

    private fun hideHandoff() {
        overlayMessage?.visibility = android.view.View.GONE
        overlayButtons?.visibility = android.view.View.GONE
    }

    fun removeOverlay() {
        val v = overlay ?: return
        overlay = null; overlayStatus = null; overlayButtons = null; overlayMessage = null
        v.post {
            try { (v.context.getSystemService(Context.WINDOW_SERVICE) as WindowManager).removeView(v) } catch (e: Exception) { }
        }
    }
}

/** Finds an installed app's package from a name like "LINE", "ไลน์" or "youtube". */
object AppFinder {
    private val aliases = mapOf(
        "line" to "jp.naver.line.android", "ไลน์" to "jp.naver.line.android", "youtube" to "com.google.android.youtube",
        "ยูทูป" to "com.google.android.youtube", "facebook" to "com.facebook.katana", "เฟซบุ๊ก" to "com.facebook.katana",
        "messenger" to "com.facebook.orca", "instagram" to "com.instagram.android", "ig" to "com.instagram.android",
        "tiktok" to "com.zhiliaoapp.musically", "x" to "com.twitter.android", "twitter" to "com.twitter.android",
        "whatsapp" to "com.whatsapp", "gmail" to "com.google.android.gm", "chrome" to "com.android.chrome",
        "maps" to "com.google.android.apps.maps", "google maps" to "com.google.android.apps.maps", "spotify" to "com.spotify.music",
        "shopee" to "com.shopee.th", "lazada" to "com.lazada.android", "grab" to "com.grabtaxi.passenger", "lineman" to "com.linecorp.linemanth",
        "telegram" to "org.telegram.messenger", "discord" to "com.discord", "netflix" to "com.netflix.mediaclient",
        "play store" to "com.android.vending", "photos" to "com.google.android.apps.photos",
    )

    fun packageFor(context: Context, name: String): String? {
        val n = name.trim().lowercase()
        if (n.isEmpty()) return null
        val pm = context.packageManager
        aliases[n]?.let { p -> if (pm.getLaunchIntentForPackage(p) != null) return p }
        if (n.contains('.') && pm.getLaunchIntentForPackage(n) != null) return n
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(launcher, 0)
        apps.firstOrNull { it.loadLabel(pm).toString().lowercase() == n }?.let { return it.activityInfo.packageName }
        apps.firstOrNull { it.loadLabel(pm).toString().lowercase().contains(n) }?.let { return it.activityInfo.packageName }
        return null
    }
}
