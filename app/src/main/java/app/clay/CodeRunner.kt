package app.clay

import android.annotation.SuppressLint
import android.util.Base64
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

enum class CodeLanguage(val label: String) {
    PYTHON("Python"), JAVASCRIPT("JavaScript"), HTML("HTML");

    companion object {
        fun fromTag(tag: String): CodeLanguage? = when (tag.lowercase().trim()) {
            "python", "py", "python3" -> PYTHON
            "javascript", "js", "node", "jsx" -> JAVASCRIPT
            "html", "htm", "xml", "svg" -> HTML
            else -> null
        }
    }
}

class CodeRunResult(val output: String, val error: String? = null, val images: List<ByteArray> = emptyList(), val millis: Long = 0) {
    val report: String get() {
        var s = ""
        if (output.isNotEmpty()) s += "Output:\n" + if (output.length > 6000) output.take(6000) + "\n…(truncated)" else output
        if (error != null) s += (if (s.isEmpty()) "" else "\n") + "Error:\n" + error
        if (images.isNotEmpty()) s += (if (s.isEmpty()) "" else "\n") + "[${images.size} chart image(s) were shown to the user]"
        return s.ifEmpty { "(no output)" }
    }
}

/** Runs JavaScript and Python (Pyodide, WebAssembly) in a hidden WebView, on the phone. */
object CodeRunner {
    var isRunning by mutableStateOf(false); private set
    var status by mutableStateOf(""); private set
    var pythonReady by mutableStateOf(false); private set

    private const val PYODIDE = "0.27.7"
    private const val TIMEOUT = 60_000L

    private var webView: WebView? = null
    private val waiting = ConcurrentHashMap<Int, CompletableDeferred<String>>()
    private val ids = AtomicInteger(1)

    private class Bridge {
        @JavascriptInterface
        fun done(id: Int, json: String) { waiting.remove(id)?.complete(json) }
    }

    private val harness = """
<!doctype html><html><head><meta charset="utf-8"></head><body>
<script>
window.__fmt = function (v) {
  if (typeof v === 'string') return v;
  if (v === undefined) return 'undefined';
  if (v instanceof Error) return v.stack || String(v);
  try { return JSON.stringify(v, null, 2); } catch (e) { return String(v); }
};
window.__py = null;
window.__loadPython = async function () {
  if (window.__py) return true;
  if (!window.loadPyodide) {
    await new Promise(function (resolve, reject) {
      const s = document.createElement('script');
      s.src = 'https://cdn.jsdelivr.net/pyodide/v$PYODIDE/full/pyodide.js';
      s.onload = resolve; s.onerror = function () { reject(new Error('Could not download Python (check your internet)')); };
      document.head.appendChild(s);
    });
  }
  window.__py = await loadPyodide();
  return true;
};
window.__run = async function (id, b64, fnBody) {
  let result;
  try {
    const code = new TextDecoder().decode(Uint8Array.from(atob(b64), c => c.charCodeAt(0)));
    const AsyncFunction = Object.getPrototypeOf(async function(){}).constructor;
    result = await (new AsyncFunction('code', fnBody))(code);
  } catch (e) { result = {output: '', error: String(e && e.message ? e.message : e)}; }
  ClayBridge.done(id, JSON.stringify(result || {}));
};
</script></body></html>
""".trimIndent()

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun ensureView(): WebView = withContext(Dispatchers.Main) {
        webView?.let { return@withContext it }
        val w = WebView(ClayApp.instance)
        w.settings.javaScriptEnabled = true
        w.settings.domStorageEnabled = true
        w.addJavascriptInterface(Bridge(), "ClayBridge")
        val loaded = CompletableDeferred<Unit>()
        w.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) { loaded.complete(Unit) }
        }
        w.loadDataWithBaseURL("https://clay.local/", harness, "text/html", "utf-8", null)
        withTimeoutOrNull(5000) { loaded.await() }
        webView = w
        w
    }

    fun reset() {
        val w = webView
        webView = null
        pythonReady = false
        isRunning = false
        status = ""
        waiting.values.forEach { it.complete("""{"error":"Cancelled"}""") }
        waiting.clear()
        w?.post { w.stopLoading(); w.destroy() }
    }

    private suspend fun evaluate(body: String, code: String, timeout: Long): JSONObject {
        val w = ensureView()
        val id = ids.getAndIncrement()
        val d = CompletableDeferred<String>()
        waiting[id] = d
        val b64 = Base64.encodeToString(code.toByteArray(), Base64.NO_WRAP)
        val fn = JSONObject.quote(body)
        withContext(Dispatchers.Main) { w.evaluateJavascript("window.__run($id, '$b64', $fn);", null) }
        val raw = withTimeoutOrNull(timeout) { d.await() }
        if (raw == null) {
            waiting.remove(id)
            reset()
            return JSONObject().put("error", trf("หมดเวลา (%@ วินาที) โค้ดอาจวนไม่จบ", (timeout / 1000).toString()))
        }
        return try { JSONObject(raw) } catch (e: Exception) { JSONObject().put("error", raw) }
    }

    private val jsBody = """
const logs = [];
const push = (kind) => (...args) => logs.push((kind ? kind + ' ' : '') + args.map(window.__fmt).join(' '));
const saved = {log: console.log, info: console.info, warn: console.warn, error: console.error};
console.log = push(''); console.info = push(''); console.warn = push('⚠️'); console.error = push('❌');
try {
  const AsyncFunction = Object.getPrototypeOf(async function(){}).constructor;
  let fn;
  try { fn = new AsyncFunction('return (' + code + '\n)'); } catch (e) { fn = new AsyncFunction(code); }
  const value = await fn();
  if (value !== undefined) logs.push('→ ' + window.__fmt(value));
  return {output: logs.join('\n')};
} catch (e) {
  return {output: logs.join('\n'), error: (e && e.stack) ? String(e) + '\n' + e.stack.split('\n').slice(0, 3).join('\n') : String(e)};
} finally {
  Object.assign(console, saved);
}
""".trimIndent()

    private val pyBody = """
const py = window.__py;
const out = [];
py.setStdout({batched: (s) => out.push(s)});
py.setStderr({batched: (s) => out.push(s)});
try {
  await py.loadPackagesFromImports(code);
  if (code.includes('matplotlib')) await py.runPythonAsync("import matplotlib\nmatplotlib.use('Agg')");
  const value = await py.runPythonAsync(code);
  if (value !== undefined && value !== null) { out.push('→ ' + String(value)); if (value.destroy) value.destroy(); }
  let images = [];
  if (code.includes('matplotlib')) {
    const pics = await py.runPythonAsync(`
import io, base64
_clay = []
try:
    import matplotlib.pyplot as _plt
    for _n in _plt.get_fignums():
        _b = io.BytesIO()
        _plt.figure(_n).savefig(_b, format='png', dpi=110, bbox_inches='tight')
        _clay.append(base64.b64encode(_b.getvalue()).decode())
    _plt.close('all')
except Exception:
    pass
','.join(_clay)
`);
    images = pics ? String(pics).split(',').filter(Boolean) : [];
  }
  return {output: out.join('\n'), images: images};
} catch (e) {
  return {output: out.join('\n'), error: String(e && e.message ? e.message : e)};
}
""".trimIndent()

    suspend fun run(code: String, language: CodeLanguage): CodeRunResult {
        if (language == CodeLanguage.HTML) return CodeRunResult("HTML is shown as a preview, not run.")
        // Wait briefly if another run is going.
        repeat(50) { if (isRunning) delay(200) }
        if (isRunning) return CodeRunResult("", tr("กำลังรันโค้ดอื่นอยู่"))
        isRunning = true
        val start = System.currentTimeMillis()
        try {
            if (language == CodeLanguage.PYTHON && !pythonReady) {
                status = tr("กำลังโหลด Python (ครั้งแรกใช้เวลาสักครู่)…")
                val r = evaluate("await window.__loadPython(); return {ok: true};", "", 120_000)
                if (r.has("error") && !r.isNull("error")) return CodeRunResult("", r.getString("error"))
                pythonReady = true
            }
            status = tr("กำลังรัน…")
            val r = evaluate(if (language == CodeLanguage.PYTHON) pyBody else jsBody, code, TIMEOUT)
            val images = r.optJSONArray("images")?.let { a ->
                (0 until a.length()).mapNotNull { try { Base64.decode(a.getString(it), Base64.DEFAULT) } catch (e: Exception) { null } }
            } ?: emptyList()
            return CodeRunResult(
                r.optString("output"),
                if (r.has("error") && !r.isNull("error")) r.getString("error") else null,
                images, System.currentTimeMillis() - start,
            )
        } finally {
            isRunning = false
            status = ""
        }
    }
}
