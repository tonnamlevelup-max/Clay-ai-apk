package app.clay

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.location.Geocoder
import android.location.Location
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.CancellationSignal
import android.widget.RemoteViews
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.coroutines.resume

// MARK: - Location

object LocationProvider {
    private var cached: Pair<Long, String>? = null

    /** A short line about where the user is, for the prompt. Null if unavailable or not allowed. */
    suspend fun context(allowPrompt: Boolean): String? {
        cached?.let { (t, s) -> if (System.currentTimeMillis() - t < 5 * 60_000) return s }
        val ok = hasPermission(Manifest.permission.ACCESS_COARSE_LOCATION) ||
            (allowPrompt && requestPermissions(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
        if (!ok) return null
        val loc = withTimeoutOrNull(6000) { current() } ?: return null
        val place = withContext(Dispatchers.IO) {
            try {
                @Suppress("DEPRECATION")
                Geocoder(ClayApp.instance, Locale.getDefault()).getFromLocation(loc.latitude, loc.longitude, 1)?.firstOrNull()?.let { a ->
                    listOfNotNull(a.thoroughfare, a.subLocality, a.locality, a.subAdminArea, a.adminArea, a.countryName).distinct().joinToString(", ")
                }
            } catch (e: Exception) { null }
        }
        val line = "The user's current location (from the phone's GPS; use it for nearby places, directions and weather; don't mention coordinates unless asked): " +
            (place?.let { "$it " } ?: "") + "(lat %.5f, lon %.5f)".format(Locale.US, loc.latitude, loc.longitude)
        cached = System.currentTimeMillis() to line
        return line
    }

    @SuppressLint("MissingPermission")
    private suspend fun current(): Location? {
        val lm = ClayApp.instance.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.PASSIVE_PROVIDER)
            .filter { try { lm.isProviderEnabled(it) } catch (e: Exception) { false } }
        val last = providers.mapNotNull { try { lm.getLastKnownLocation(it) } catch (e: Exception) { null } }.maxByOrNull { it.time }
        if (last != null && System.currentTimeMillis() - last.time < 10 * 60_000) return last
        if (Build.VERSION.SDK_INT >= 30) {
            val provider = providers.firstOrNull { it != LocationManager.PASSIVE_PROVIDER } ?: return last
            return suspendCancellableCoroutine { cont ->
                val signal = CancellationSignal()
                cont.invokeOnCancellation { signal.cancel() }
                try {
                    lm.getCurrentLocation(provider, signal, ContextCompat.getMainExecutor(ClayApp.instance)) { cont.resume(it ?: last) }
                } catch (e: Exception) { cont.resume(last) }
            }
        }
        return last
    }
}

// MARK: - Live status (Android's take on Live Activities: ongoing notifications)

object LiveStatus {
    private const val CH_LIVE = "clay.live"
    private const val CH_DONE = "clay.done"
    const val CH_REMIND = "clay.reminders"
    private const val ID_LIVE = 7001
    private const val ID_DONE = 7002
    private var inBackground = false

    fun createChannels(context: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = context.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_LIVE, "Clay · " + tr("กำลังทำงาน"), NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(CH_DONE, "Clay · " + tr("ตอบเสร็จแล้ว"), NotificationManager.IMPORTANCE_DEFAULT))
        nm.createNotificationChannel(NotificationChannel(CH_REMIND, "Clay · " + tr("การเตือน"), NotificationManager.IMPORTANCE_HIGH))
    }

    private fun canNotify(): Boolean = AppSettings.liveNotifications &&
        (Build.VERSION.SDK_INT < 33 || hasPermission(Manifest.permission.POST_NOTIFICATIONS))

    fun openAppIntent(context: Context, uri: String? = null): PendingIntent {
        val i = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            if (uri != null) { action = Intent.ACTION_VIEW; data = Uri.parse(uri) }
        }
        return PendingIntent.getActivity(context, uri?.hashCode() ?: 0, i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    @SuppressLint("MissingPermission")
    private fun post(id: Int, n: Notification) {
        if (!canNotify()) return
        try { NotificationManagerCompat.from(ClayApp.instance).notify(id, n) } catch (e: Exception) { }
    }

    private fun cancel(id: Int) = NotificationManagerCompat.from(ClayApp.instance).cancel(id)

    fun appWentToBackground(streaming: Boolean, browsing: Boolean) {
        inBackground = true
        if (!streaming && !browsing) return
        val ctx = ClayApp.instance
        val text = if (browsing) tr("Clay กำลังใช้เบราว์เซอร์ให้คุณ…") else tr("Clay กำลังเขียนคำตอบ…")
        post(ID_LIVE, NotificationCompat.Builder(ctx, CH_LIVE)
            .setSmallIcon(R.drawable.ic_stat_clay).setContentTitle("Clay").setContentText(text)
            .setOngoing(true).setProgress(0, 0, true).setContentIntent(openAppIntent(ctx)).setSilent(true).build())
    }

    fun appBecameActive() {
        inBackground = false
        cancel(ID_LIVE)
        cancel(ID_DONE)
    }

    fun browserProgress(step: String) {
        if (!inBackground) return
        val ctx = ClayApp.instance
        post(ID_LIVE, NotificationCompat.Builder(ctx, CH_LIVE)
            .setSmallIcon(R.drawable.ic_stat_clay).setContentTitle(tr("Clay กำลังใช้เบราว์เซอร์ให้คุณ…")).setContentText(step)
            .setOngoing(true).setProgress(0, 0, true).setContentIntent(openAppIntent(ctx)).setSilent(true).build())
    }

    fun browserNeedsUser(reason: String) {
        val ctx = ClayApp.instance
        cancel(ID_LIVE)
        post(ID_DONE, NotificationCompat.Builder(ctx, CH_DONE)
            .setSmallIcon(R.drawable.ic_stat_clay).setContentTitle(tr("Clay รอคุณอยู่")).setContentText(reason)
            .setAutoCancel(true).setContentIntent(openAppIntent(ctx)).build())
    }

    fun replyFinished(text: String, failed: Boolean) {
        cancel(ID_LIVE)
        if (!inBackground) return
        val ctx = ClayApp.instance
        val preview = Parser.strip(text).replace(Regex("[#*`>_]"), "").trim().take(200)
        post(ID_DONE, NotificationCompat.Builder(ctx, CH_DONE)
            .setSmallIcon(R.drawable.ic_stat_clay)
            .setContentTitle(if (failed) tr("เกิดข้อผิดพลาด") else tr("Clay ตอบเสร็จแล้ว"))
            .setContentText(preview).setStyle(NotificationCompat.BigTextStyle().bigText(preview))
            .setAutoCancel(true).setContentIntent(openAppIntent(ctx)).build())
    }
}

// MARK: - Reminders (Clay's own, with a notification at the due time)

@Serializable
data class Reminder(val id: String = newId(), val title: String, val notes: String = "", val due: Long, val done: Boolean = false)

object Reminders {
    private val file: File get() = File(ClayApp.instance.filesDir, "reminders.json")
    private val serializer = ListSerializer(Reminder.serializer())

    @Synchronized fun all(): List<Reminder> = try { ClayJson.decodeFromString(serializer, file.readText()) } catch (e: Exception) { emptyList() }
    @Synchronized private fun write(list: List<Reminder>) { try { file.writeText(ClayJson.encodeToString(serializer, list)) } catch (e: Exception) { } }

    fun add(r: Reminder) { write(all() + r); schedule(r) }

    fun remove(id: String): Boolean {
        val list = all()
        val r = list.firstOrNull { it.id == id } ?: return false
        write(list.filter { it.id != id })
        alarmManager().cancel(pending(r))
        NotificationManagerCompat.from(ClayApp.instance).cancel(r.id.hashCode())
        return true
    }

    fun markDone(id: String) = write(all().map { if (it.id == id) it.copy(done = true) else it })

    fun open(): List<Reminder> = all().filter { !it.done }.sortedBy { it.due }

    private fun alarmManager() = ClayApp.instance.getSystemService(Context.ALARM_SERVICE) as AlarmManager

    private fun pending(r: Reminder): PendingIntent {
        val i = Intent(ClayApp.instance, ReminderReceiver::class.java).putExtra("id", r.id)
        return PendingIntent.getBroadcast(ClayApp.instance, r.id.hashCode(), i, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    fun schedule(r: Reminder) {
        if (r.done || r.due < System.currentTimeMillis()) return
        val am = alarmManager()
        try {
            if (Build.VERSION.SDK_INT >= 31 && !am.canScheduleExactAlarms()) am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, r.due, pending(r))
            else am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, r.due, pending(r))
        } catch (e: SecurityException) {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, r.due, pending(r))
        }
    }

    fun rescheduleAll() = open().forEach { schedule(it) }

    fun describe(): String {
        val list = open()
        if (list.isEmpty()) return "The user has no open Clay reminders."
        val f = SimpleDateFormat("EEE d MMM yyyy HH:mm", Locale.US)
        return "Open Clay reminders:\n" + list.joinToString("\n") { "- ${it.title} — due ${f.format(Date(it.due))}" + if (it.notes.isBlank()) "" else " (${it.notes})" }
    }
}

class ReminderReceiver : BroadcastReceiver() {
    @SuppressLint("MissingPermission")
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra("id") ?: return
        val r = Reminders.all().firstOrNull { it.id == id } ?: return
        LiveStatus.createChannels(context)
        val n = NotificationCompat.Builder(context, LiveStatus.CH_REMIND)
            .setSmallIcon(R.drawable.ic_stat_clay)
            .setContentTitle(r.title).setContentText(r.notes.ifBlank { tr("การเตือนจาก Clay") })
            .setPriority(NotificationCompat.PRIORITY_HIGH).setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setAutoCancel(true).setContentIntent(LiveStatus.openAppIntent(context))
            .build()
        if (Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
            NotificationManagerCompat.from(context).notify(r.id.hashCode(), n)
        }
        Reminders.markDone(id)
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) Reminders.rescheduleAll()
    }
}

// MARK: - Home-screen widget

class ClayWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        for (id in ids) {
            val views = RemoteViews(context.packageName, R.layout.widget_clay)
            views.setOnClickPendingIntent(R.id.widget_ask, LiveStatus.openAppIntent(context, "clay://new"))
            views.setOnClickPendingIntent(R.id.widget_voice, LiveStatus.openAppIntent(context, "clay://voice"))
            manager.updateAppWidget(id, views)
        }
    }
}
