package app.clay

import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.ActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import kotlinx.coroutines.CompletableDeferred
import app.clay.ui.AppRoot
import app.clay.ui.ClayTheme

class ClayApp : Application() {
    override fun onCreate() {
        super.onCreate()
        instance = this
        AppSettings.init(this)
        ChatStore.load()
        LiveStatus.createChannels(this)
        GoogleAccount.init()
        ConnectorManager.init()
    }

    companion object {
        lateinit var instance: ClayApp
            private set
    }
}

/** Things other apps, the widget or links ask Clay to do. */
sealed class PendingAction {
    data object NewChat : PendingAction()
    data object Voice : PendingAction()
    data class Ask(val text: String) : PendingAction()
    data class Share(val text: String, val images: List<ImageAttachment>) : PendingAction()
}

object AppActions {
    var pending by mutableStateOf<PendingAction?>(null)
}

class MainActivity : FragmentActivity() {
    private var permissionResult: CompletableDeferred<Map<String, Boolean>>? = null
    private val permissionLauncher = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        permissionResult?.complete(it)
        permissionResult = null
    }
    private var intentSenderResult: CompletableDeferred<ActivityResult>? = null
    private val intentSenderLauncher = registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        intentSenderResult?.complete(it)
        intentSenderResult = null
    }

    var locked by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        current = this
        enableEdgeToEdge()
        locked = AppSettings.appLockEnabled
        handle(intent)
        setContent {
            ClayTheme {
                AppRoot()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handle(intent)
    }

    override fun onResume() {
        super.onResume()
        current = this
        LiveStatus.appBecameActive()
    }

    override fun onStop() {
        super.onStop()
        if (AppSettings.appLockEnabled) locked = true
        LiveStatus.appWentToBackground(ChatStore.isStreaming, BrowserAgent.isRunning)
    }

    override fun onDestroy() {
        if (current === this) current = null
        super.onDestroy()
    }

    private fun handle(intent: Intent?) {
        intent ?: return
        when (intent.action) {
            Intent.ACTION_SEND -> {
                val text = listOfNotNull(intent.getStringExtra(Intent.EXTRA_SUBJECT), intent.getStringExtra(Intent.EXTRA_TEXT)).joinToString("\n")
                val images = ArrayList<ImageAttachment>()
                @Suppress("DEPRECATION")
                val stream = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                             else intent.getParcelableExtra(Intent.EXTRA_STREAM) as? Uri
                if (stream != null && (intent.type ?: "").startsWith("image/")) ImageStore.fromUri(this, stream)?.let { images.add(it) }
                AppActions.pending = PendingAction.Share(text, images)
            }
            Intent.ACTION_VIEW -> {
                val uri = intent.data ?: return
                if (uri.scheme != "clay") return
                when (uri.host) {
                    "oauth" -> ConnectorManager.handleRedirect(uri)
                    "new" -> AppActions.pending = PendingAction.NewChat
                    "voice" -> AppActions.pending = PendingAction.Voice
                    "ask" -> AppActions.pending = PendingAction.Ask(uri.getQueryParameter("text") ?: "")
                    else -> {}
                }
            }
        }
    }

    /** Asks for runtime permissions; true if all were granted. */
    suspend fun requestPermissions(vararg perms: String): Boolean {
        val missing = perms.filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty()) return true
        val d = CompletableDeferred<Map<String, Boolean>>()
        permissionResult = d
        permissionLauncher.launch(missing.toTypedArray())
        return d.await().values.all { it }
    }

    suspend fun launchIntentSender(request: IntentSenderRequest): ActivityResult {
        val d = CompletableDeferred<ActivityResult>()
        intentSenderResult = d
        intentSenderLauncher.launch(request)
        return d.await()
    }

    fun unlock(onDone: () -> Unit) {
        val can = BiometricManager.from(this).canAuthenticate(
            BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL
        )
        if (can != BiometricManager.BIOMETRIC_SUCCESS) { locked = false; onDone(); return }
        val prompt = BiometricPrompt(this, ContextCompat.getMainExecutor(this), object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                locked = false
                onDone()
            }
        })
        prompt.authenticate(
            BiometricPrompt.PromptInfo.Builder()
                .setTitle(tr("ปลดล็อก Clay"))
                .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL)
                .build()
        )
    }

    companion object {
        var current: MainActivity? = null
            private set
    }
}

fun hasPermission(perm: String): Boolean =
    ContextCompat.checkSelfPermission(ClayApp.instance, perm) == PackageManager.PERMISSION_GRANTED

suspend fun requestPermissions(vararg perms: String): Boolean =
    MainActivity.current?.requestPermissions(*perms) ?: perms.all { hasPermission(it) }
