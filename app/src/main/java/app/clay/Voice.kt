package app.clay

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Base64
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.sqrt

/** Real-time voice (and camera) conversation with Gemini over the Live API (WebSocket). */
object GeminiLive {
    sealed class State {
        data object Idle : State()
        data object Connecting : State()
        data object Ready : State()
        data class Failed(val reason: String) : State()
        data object Ended : State()
    }

    var state by mutableStateOf<State>(State.Idle); private set
    var userText by mutableStateOf(""); private set
    var modelText by mutableStateOf(""); private set
    var isModelSpeaking by mutableStateOf(false); private set
    var inputLevel by mutableFloatStateOf(0f); private set
    var outputLevel by mutableFloatStateOf(0f); private set
    var isMuted by mutableStateOf(false)
    var toolActivity by mutableStateOf<String?>(null); private set

    val models = listOf("gemini-3.8-live", "gemini-2.5-flash-native-audio-preview-12-2025")
    val voices = listOf("Kore" to "Firm", "Aoede" to "Breezy", "Leda" to "Youthful", "Zephyr" to "Bright",
        "Puck" to "Upbeat", "Charon" to "Informative", "Fenrir" to "Excitable", "Orus" to "Firm")

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val client = AIService.http.newBuilder().readTimeout(0, TimeUnit.MILLISECONDS).pingInterval(20, TimeUnit.SECONDS).build()
    private var socket: WebSocket? = null
    private var modelIndex = 0
    private var apiKey = ""
    private var system = ""
    private var voice = "Kore"
    private var wantsTools = false
    private var toolsThisAttempt = false
    private var setupDone = false
    private var closedByUser = false

    private var record: AudioRecord? = null
    private var track: AudioTrack? = null
    private var micJob: Job? = null
    private var echoCanceller: AcousticEchoCanceler? = null
    @Volatile private var halfDuplex = false
    @Volatile private var speakingUntil = 0L

    private var turnUser = ""
    private var turnModel = ""
    private var turnFinished = false

    val modelName: String get() = models[modelIndex.coerceAtMost(models.size - 1)]

    fun start() {
        val s = AppSettings
        closedByUser = false
        modelIndex = 0
        userText = ""; modelText = ""
        wantsTools = s.agentEnabled
        toolsThisAttempt = wantsTools
        apiKey = s.geminiKey
        voice = s.liveVoiceName
        state = State.Connecting
        scope.launch {
            if (!requestPermissions(Manifest.permission.RECORD_AUDIO)) {
                state = State.Failed(tr("ยังไม่ได้อนุญาตให้ใช้ไมโครโฟน"))
                return@launch
            }
            var extras = ChatStore.voiceExtras()
            if (wantsTools && s.locationEnabled) LocationProvider.context(allowPrompt = false)?.let { extras += "\n\n$it" }
            if (wantsTools) extras += "\n\n" + TOOL_INSTRUCTIONS
            system = Prompts.live(extras)
            open()
        }
    }

    fun stop() {
        closedByUser = true
        socket?.close(1000, null)
        socket = null
        stopAudio()
        commitTurn()
        if (state != State.Idle) state = State.Ended
        toolActivity = null
    }

    fun sendFrame(jpeg: ByteArray) {
        if (state != State.Ready) return
        send(JSONObject().put("realtimeInput", JSONObject().put("video", JSONObject()
            .put("mimeType", "image/jpeg").put("data", Base64.encodeToString(jpeg, Base64.NO_WRAP)))))
    }

    /** Tap the orb while Gemini talks (useful when echo cancellation is missing). */
    fun interrupt() {
        track?.pause(); track?.flush(); track?.play()
        speakingUntil = 0
        isModelSpeaking = false
    }

    // MARK: Socket

    private fun open() {
        state = State.Connecting
        setupDone = false
        val url = "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent?key=$apiKey"
        val ws = client.newWebSocket(Request.Builder().url(url).build(), Listener())
        socket = ws
        val setup = JSONObject()
            .put("model", "models/$modelName")
            .put("generationConfig", JSONObject()
                .put("responseModalities", JSONArray().put("AUDIO"))
                .put("speechConfig", JSONObject().put("voiceConfig", JSONObject().put("prebuiltVoiceConfig", JSONObject().put("voiceName", voice)))))
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
            .put("inputAudioTranscription", JSONObject())
            .put("outputAudioTranscription", JSONObject())
        if (toolsThisAttempt) {
            setup.put("tools", JSONArray().put(JSONObject().put("googleSearch", JSONObject()))
                .put(JSONObject().put("functionDeclarations", JSONArray().put(actionFunction()))))
        }
        ws.send(JSONObject().put("setup", setup).toString())
    }

    private fun send(o: JSONObject) { socket?.send(o.toString()) }

    private class Listener : WebSocketListener() {
        override fun onMessage(webSocket: WebSocket, text: String) {
            val json = try { JSONObject(text) } catch (e: Exception) { return }
            scope.launch { if (webSocket === socket) handle(json) }
        }
        override fun onMessage(webSocket: WebSocket, bytes: okio.ByteString) = onMessage(webSocket, bytes.utf8())
        override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
            webSocket.close(1000, null)
            scope.launch { if (webSocket === socket && !closedByUser) closed(reason.ifEmpty { "closed ($code)" }) }
        }
        override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
            scope.launch { if (webSocket === socket && !closedByUser) closed(t.message ?: tr("เชื่อมต่อไม่ได้")) }
        }
    }

    private fun closed(reason: String) {
        if (!setupDone && toolsThisAttempt) { toolsThisAttempt = false; socket?.cancel(); open(); return }
        if (!setupDone && modelIndex + 1 < models.size) { modelIndex++; toolsThisAttempt = wantsTools; socket?.cancel(); open(); return }
        stopAudio()
        commitTurn()
        socket = null
        state = if (setupDone) State.Ended else State.Failed(reason)
    }

    private fun handle(json: JSONObject) {
        if (json.has("setupComplete")) {
            setupDone = true
            state = State.Ready
            startAudio()
            return
        }
        json.optJSONObject("toolCall")?.optJSONArray("functionCalls")?.let { handleTools(it); return }
        val content = json.optJSONObject("serverContent") ?: return
        content.optJSONObject("inputTranscription")?.optString("text")?.takeIf { it.isNotEmpty() }?.let { t ->
            if (turnFinished) { turnFinished = false; userText = ""; modelText = "" }
            turnUser += t
            userText = turnUser.trim()
        }
        content.optJSONObject("outputTranscription")?.optString("text")?.takeIf { it.isNotEmpty() }?.let { t ->
            turnFinished = false
            turnModel += t
            modelText = turnModel.trim()
        }
        content.optJSONObject("modelTurn")?.optJSONArray("parts")?.let { parts ->
            for (i in 0 until parts.length()) {
                val data = parts.getJSONObject(i).optJSONObject("inlineData")?.optString("data") ?: continue
                if (data.isNotEmpty()) play(Base64.decode(data, Base64.DEFAULT))
            }
        }
        if (content.optBoolean("interrupted")) {
            interrupt()
            if (turnModel.isNotEmpty()) turnModel += "…"
            commitTurn()
        }
        if (content.optBoolean("turnComplete")) commitTurn()
    }

    private fun commitTurn() {
        val u = turnUser.trim(); val m = turnModel.trim()
        turnUser = ""; turnModel = ""; turnFinished = true
        if (u.isEmpty() && m.isEmpty()) return
        ChatStore.appendVoiceTurn(u, m, "Gemini Live")
    }

    // MARK: Tools

    private val actionTypes = listOf("calendar.read", "calendar.create", "reminder.read", "reminder.create", "contacts.find",
        "alarm", "timer", "maps", "open", "call", "message", "chats.search")

    private fun actionFunction(): JSONObject {
        val props = JSONObject().put("type", JSONObject().put("type", "STRING").put("enum", JSONArray(actionTypes)).put("description", "Which action to run."))
        for (f in listOf("title", "start", "end", "location", "alert", "due", "time", "label", "minutes", "seconds", "destination",
            "origin", "mode", "navigate", "query", "app", "url", "to", "subject", "name", "from")) props.put(f, JSONObject().put("type", "STRING"))
        props.put("text", JSONObject().put("type", "STRING").put("description", "Notes or message text."))
        return JSONObject().put("name", "clay_action")
            .put("description", "Do something on the user's Android phone: read or add calendar events and reminders, find a contact, set an alarm or timer, open maps or directions, open an app, call, draft a message, or search the user's past Clay chats. Dates are local time as YYYY-MM-DDTHH:mm.")
            .put("parameters", JSONObject().put("type", "OBJECT").put("properties", props).put("required", JSONArray().put("type")))
    }

    private const val TOOL_INSTRUCTIONS = "You can act on the user's Android phone with the clay_action function: read or add calendar events (calendar.read from/to, calendar.create title/start/end/location), reminders (reminder.read, reminder.create title/due), find a contact (contacts.find name), set an alarm (alarm time=\"HH:mm\" label) or a timer (timer minutes/seconds label), maps (maps destination/origin/mode, or query for places nearby), open an app (open app/query), call (call to), draft a message (message app=sms|line|whatsapp|email to text), or search past chats (chats.search query). Use the current date and time above for relative dates. Say briefly what you're doing, then call the function, then tell the user the result in one short sentence. Opening another app leaves Clay, so mention that before doing it. You can also use Google Search for current information."

    private fun handleTools(calls: JSONArray) {
        scope.launch {
            val responses = JSONArray()
            for (i in 0 until calls.length()) {
                val call = calls.getJSONObject(i)
                val args = call.optJSONObject("args") ?: JSONObject()
                val attrs = HashMap<String, String>()
                args.keys().forEach { k -> attrs[k.lowercase()] = args.opt(k)?.toString() ?: "" }
                toolActivity = attrs["type"] ?: call.optString("name")
                val action = AgentAction(0, attrs["type"] ?: "", attrs, attrs["text"] ?: "", true)
                val response = if (action.kind == AgentKind.UNKNOWN || action.kind == AgentKind.BROWSER || action.kind == AgentKind.SCREEN) {
                    JSONObject().put("status", "failed").put("detail", "This action isn't available in a voice call.")
                } else {
                    val out = AgentExecutor.run(action, true, "live", confirmed = true)
                    JSONObject().put("status", out.result.status).put("detail", out.result.detail).apply { out.report?.let { put("result", it.take(4000)) } }
                }
                responses.put(JSONObject().put("id", call.optString("id")).put("name", call.optString("name")).put("response", response))
            }
            toolActivity = null
            send(JSONObject().put("toolResponse", JSONObject().put("functionResponses", responses)))
        }
    }

    // MARK: Audio

    @SuppressLint("MissingPermission")
    private fun startAudio() {
        stopAudio()
        val inRate = 16000
        val minIn = AudioRecord.getMinBufferSize(inRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = try {
            AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, inRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(minIn, 6400))
        } catch (e: Exception) { null }
        if (rec == null || rec.state != AudioRecord.STATE_INITIALIZED) {
            state = State.Failed(tr("เปิดไมโครโฟนไม่ได้"))
            return
        }
        if (AcousticEchoCanceler.isAvailable()) {
            echoCanceller = try { AcousticEchoCanceler.create(rec.audioSessionId)?.also { it.enabled = true } } catch (e: Exception) { null }
        }
        if (NoiseSuppressor.isAvailable()) try { NoiseSuppressor.create(rec.audioSessionId)?.enabled = true } catch (e: Exception) { }
        halfDuplex = echoCanceller == null
        record = rec

        val outRate = 24000
        val minOut = AudioTrack.getMinBufferSize(outRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val t = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(outRate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
            .setBufferSizeInBytes(maxOf(minOut, outRate * 2))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        track = t
        t.play()
        (ClayApp.instance.getSystemService(android.content.Context.AUDIO_SERVICE) as AudioManager).isSpeakerphoneOn = true

        rec.startRecording()
        micJob = scope.launch(Dispatchers.IO) {
            val buf = ByteArray(3200) // 100 ms
            while (isActive) {
                val n = rec.read(buf, 0, buf.size)
                if (n <= 0) continue
                var sum = 0.0
                for (i in 0 until n / 2) {
                    val s = ((buf[2 * i + 1].toInt() shl 8) or (buf[2 * i].toInt() and 0xff)).toShort().toDouble()
                    sum += s * s
                }
                val level = (sqrt(sum / (n / 2)) / 6000.0).toFloat().coerceIn(0f, 1f)
                val gated = halfDuplex && System.currentTimeMillis() < speakingUntil
                withContext(Dispatchers.Main) {
                    inputLevel = if (isMuted || gated) 0f else level
                    if (System.currentTimeMillis() > speakingUntil) { isModelSpeaking = false; outputLevel = 0f }
                }
                if (isMuted || gated) continue
                socket?.send(JSONObject().put("realtimeInput", JSONObject().put("audio", JSONObject()
                    .put("mimeType", "audio/pcm;rate=16000").put("data", Base64.encodeToString(buf, 0, n, Base64.NO_WRAP)))).toString())
            }
        }
    }

    private fun play(pcm: ByteArray) {
        val t = track ?: return
        scope.launch(Dispatchers.IO) { t.write(pcm, 0, pcm.size) }
        val ms = pcm.size / 48L // 24 kHz × 2 bytes
        speakingUntil = maxOf(speakingUntil, System.currentTimeMillis()) + ms
        isModelSpeaking = true
        var sum = 0.0
        val step = 8
        var count = 0
        var i = 0
        while (i + 1 < pcm.size) {
            val s = ((pcm[i + 1].toInt() shl 8) or (pcm[i].toInt() and 0xff)).toShort().toDouble()
            sum += s * s; count++; i += 2 * step
        }
        outputLevel = if (count == 0) 0f else (sqrt(sum / count) / 7000.0).toFloat().coerceIn(0f, 1f)
    }

    private fun stopAudio() {
        micJob?.cancel(); micJob = null
        try { record?.stop() } catch (e: Exception) { }
        record?.release(); record = null
        echoCanceller?.release(); echoCanceller = null
        try { track?.stop() } catch (e: Exception) { }
        track?.release(); track = null
        isModelSpeaking = false
        inputLevel = 0f; outputLevel = 0f
        try { (ClayApp.instance.getSystemService(android.content.Context.AUDIO_SERVICE) as AudioManager).isSpeakerphoneOn = false } catch (e: Exception) { }
    }
}

/** Voice without Gemini Live: Android speech recognition → chat → text-to-speech. */
object ClassicVoice {
    var listening by mutableStateOf(false); private set
    var partial by mutableStateOf(""); private set
    var speaking by mutableStateOf(false); private set
    var level by mutableFloatStateOf(0f); private set
    var error by mutableStateOf<String?>(null); private set
    var active by mutableStateOf(false); private set

    private var recognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var watchJob: Job? = null

    fun start() {
        active = true
        error = null
        if (tts == null) tts = TextToSpeech(ClayApp.instance) { ttsReady = it == TextToSpeech.SUCCESS }
        scope.launch {
            if (!requestPermissions(Manifest.permission.RECORD_AUDIO)) { error = tr("ยังไม่ได้อนุญาตให้ใช้ไมโครโฟน"); return@launch }
            listen()
        }
    }

    fun stop() {
        active = false
        watchJob?.cancel()
        recognizer?.destroy(); recognizer = null
        tts?.stop()
        listening = false; speaking = false; partial = ""
    }

    fun listen() {
        if (!active) return
        tts?.stop(); speaking = false
        val ctx = MainActivity.current ?: return
        if (!SpeechRecognizer.isRecognitionAvailable(ctx)) { error = tr("เครื่องนี้ไม่มีระบบรู้จำเสียง"); return }
        recognizer?.destroy()
        val r = SpeechRecognizer.createSpeechRecognizer(ctx)
        recognizer = r
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) { listening = true; partial = "" }
            override fun onBeginningOfSpeech() {}
            override fun onRmsChanged(rmsdB: Float) { level = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f) }
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() { listening = false; level = 0f }
            override fun onError(code: Int) {
                listening = false; level = 0f
                if (code == SpeechRecognizer.ERROR_NO_MATCH || code == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) return
                error = tr("ฟังไม่ชัด ลองอีกครั้ง")
            }
            override fun onResults(results: Bundle?) {
                val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim().orEmpty()
                partial = text
                if (text.isNotEmpty()) ask(text)
            }
            override fun onPartialResults(partialResults: Bundle?) {
                partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let { partial = it }
            }
            override fun onEvent(eventType: Int, params: Bundle?) {}
        })
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, AppSettings.speechLanguage)
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
        r.startListening(i)
    }

    private fun ask(text: String) {
        ChatStore.send(text)
        watchJob?.cancel()
        watchJob = scope.launch {
            // Wait for the reply to finish, then read it aloud.
            kotlinx.coroutines.delay(300)
            while (ChatStore.isStreaming) kotlinx.coroutines.delay(200)
            val reply = ChatStore.current?.messages?.lastOrNull { it.role == Role.ASSISTANT && !it.isHidden }
            if (reply != null && !reply.isError) speak(Parser.strip(reply.text))
        }
    }

    fun speak(text: String) {
        val t = tts ?: return
        val clean = text.replace(Regex("```[\\s\\S]*?```"), " ").replace(Regex("[#*_`>|]"), "").trim()
        if (clean.isEmpty() || !ttsReady) { listen(); return }
        t.language = Locale.forLanguageTag(AppSettings.speechLanguage)
        t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) { scope.launch { speaking = true } }
            override fun onDone(utteranceId: String?) { scope.launch { speaking = false; if (active) listen() } }
            @Deprecated("Deprecated in Java") override fun onError(utteranceId: String?) { scope.launch { speaking = false } }
        })
        t.speak(clean.take(3900), TextToSpeech.QUEUE_FLUSH, null, "clay")
    }

    /** One-off "read aloud" from a message's menu. */
    fun readAloud(text: String) {
        if (tts == null) {
            tts = TextToSpeech(ClayApp.instance) { status ->
                ttsReady = status == TextToSpeech.SUCCESS
                if (ttsReady) readAloud(text)
            }
            return
        }
        val clean = Parser.strip(text).replace(Regex("```[\\s\\S]*?```"), " ").replace(Regex("[#*_`>|]"), "").trim()
        val thai = clean.any { it in '฀'..'๿' }
        tts?.language = if (thai) Locale("th", "TH") else Locale.US
        tts?.speak(clean.take(3900), TextToSpeech.QUEUE_FLUSH, null, "read")
    }

    fun stopReading() { tts?.stop() }
}
