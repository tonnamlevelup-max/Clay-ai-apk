package app.clay

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.AlarmClock
import android.provider.CalendarContract
import android.provider.ContactsContract
import android.provider.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

enum class AgentKind(val raw: String) {
    CALENDAR_READ("calendar.read"), CALENDAR_CREATE("calendar.create"),
    REMINDER_READ("reminder.read"), REMINDER_CREATE("reminder.create"),
    CONTACTS_FIND("contacts.find"),
    ALARM("alarm"), TIMER("timer"), MAPS("maps"), OPEN("open"), CALL("call"), MESSAGE("message"),
    BROWSER("browser"), SCREEN("screen"), CHATS_SEARCH("chats.search"), MCP("mcp"), CODE_RUN("code.run"),
    GMAIL_SEARCH("gmail.search"), GMAIL_READ("gmail.read"), GMAIL_DRAFT("gmail.draft"), GMAIL_SEND("gmail.send"),
    DRIVE_SEARCH("drive.search"), DRIVE_READ("drive.read"), DRIVE_CREATE("drive.create"),
    UNKNOWN("unknown");

    val isGoogle: Boolean get() = this in setOf(GMAIL_SEARCH, GMAIL_READ, GMAIL_DRAFT, GMAIL_SEND, DRIVE_SEARCH, DRIVE_READ, DRIVE_CREATE)

    /** Looks something up; the result goes back to the AI, which then answers. */
    val isRead: Boolean get() = this in setOf(CALENDAR_READ, REMINDER_READ, CONTACTS_FIND, BROWSER, SCREEN, CHATS_SEARCH, MCP, CODE_RUN) || isGoogle

    val opensApp: Boolean get() = this in setOf(MAPS, OPEN, CALL, MESSAGE)
    val canUndo: Boolean get() = this in setOf(CALENDAR_CREATE, REMINDER_CREATE)

    val title: String get() = when (this) {
        CALENDAR_READ -> tr("ดูปฏิทิน")
        CALENDAR_CREATE -> tr("เพิ่มในปฏิทิน")
        REMINDER_READ -> tr("ดูรายการเตือนความจำ")
        REMINDER_CREATE -> tr("เพิ่มเตือนความจำ")
        CONTACTS_FIND -> tr("ค้นหารายชื่อ")
        ALARM -> tr("ตั้งปลุก")
        TIMER -> tr("จับเวลา")
        MAPS -> tr("แผนที่")
        OPEN -> tr("เปิดแอป")
        CALL -> tr("โทร")
        MESSAGE -> tr("ส่งข้อความ")
        BROWSER -> tr("ใช้เบราว์เซอร์")
        SCREEN -> tr("ควบคุมหน้าจอ")
        CHATS_SEARCH -> tr("ค้นแชตเก่า")
        MCP -> "Connector"
        CODE_RUN -> tr("รันโค้ด")
        GMAIL_SEARCH -> tr("ค้นหาอีเมล")
        GMAIL_READ -> tr("อ่านอีเมล")
        GMAIL_DRAFT -> tr("ร่างอีเมลใน Gmail")
        GMAIL_SEND -> tr("ส่งอีเมล")
        DRIVE_SEARCH -> tr("ค้นหาใน Drive")
        DRIVE_READ -> tr("อ่านไฟล์ใน Drive")
        DRIVE_CREATE -> tr("สร้าง Google Doc")
        UNKNOWN -> tr("คำสั่ง")
    }

    companion object {
        fun from(type: String): AgentKind {
            val t = type.trim().lowercase()
            return entries.firstOrNull { it.raw == t } ?: UNKNOWN
        }
    }
}

object AgentExecutor {
    class Outcome(val result: AgentResult, val report: String? = null, val opened: Boolean = false)

    private val ctx: Context get() = MainActivity.current ?: ClayApp.instance

    private fun failed(detail: String, needsSettings: Boolean = false) =
        Outcome(AgentResult(status = "failed", detail = detail, needsSettings = needsSettings), report = "Failed: $detail")

    private fun ready(detail: String) = Outcome(AgentResult(status = "ready", detail = detail))

    suspend fun run(action: AgentAction, allowOpen: Boolean, key: String, confirmed: Boolean = false): Outcome = try {
        when (action.kind) {
            AgentKind.CALENDAR_READ -> calendarRead(action)
            AgentKind.CALENDAR_CREATE -> calendarCreate(action, confirmed)
            AgentKind.REMINDER_READ -> Outcome(AgentResult(detail = trf("มี %@ รายการ", Reminders.open().size.toString())), Reminders.describe())
            AgentKind.REMINDER_CREATE -> reminderCreate(action)
            AgentKind.CONTACTS_FIND -> contactsFind(action)
            AgentKind.ALARM -> alarm(action, allowOpen || confirmed)
            AgentKind.TIMER -> timer(action, allowOpen || confirmed)
            AgentKind.MAPS -> maps(action, allowOpen || confirmed)
            AgentKind.OPEN -> openApp(action, allowOpen || confirmed)
            AgentKind.CALL -> call(action, allowOpen || confirmed)
            AgentKind.MESSAGE -> message(action, allowOpen || confirmed)
            AgentKind.CHATS_SEARCH -> {
                val q = action.attr("query") ?: action.trimmedBody
                if (q == null) failed(tr("ไม่มีคำค้นหา")) else {
                    val (report, count) = ChatStore.searchChats(q)
                    Outcome(AgentResult(detail = trf("พบ %@ แชต", count.toString())), report)
                }
            }
            AgentKind.CODE_RUN -> codeRun(action)
            AgentKind.BROWSER -> browser(action, key)
            AgentKind.SCREEN -> screen(action, key, confirmed)
            AgentKind.MCP -> mcp(action, confirmed)
            AgentKind.GMAIL_SEARCH, AgentKind.GMAIL_READ, AgentKind.GMAIL_DRAFT, AgentKind.GMAIL_SEND,
            AgentKind.DRIVE_SEARCH, AgentKind.DRIVE_READ, AgentKind.DRIVE_CREATE -> google(action, confirmed)
            AgentKind.UNKNOWN -> failed(trf("ยังไม่รองรับคำสั่ง \"%@\"", action.type))
        }
    } catch (e: Exception) {
        failed(e.message ?: tr("เกิดข้อผิดพลาด"))
    }

    suspend fun undo(kind: AgentKind, undoId: String): Boolean = withContext(Dispatchers.IO) {
        when (kind) {
            AgentKind.CALENDAR_CREATE -> try {
                val id = undoId.toLong()
                ctx.contentResolver.delete(ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, id), null, null) > 0
            } catch (e: Exception) { false }
            AgentKind.REMINDER_CREATE -> Reminders.remove(undoId)
            else -> false
        }
    }

    // MARK: Dates

    private val tz: TimeZone get() = TimeZone.getDefault()

    /** Parses "YYYY-MM-DDTHH:mm" (or with seconds) and "YYYY-MM-DD". Second value: all-day. */
    fun parseDate(s: String?): Pair<Date, Boolean>? {
        val t = s?.trim()?.replace(" ", "T") ?: return null
        val patterns = listOf("yyyy-MM-dd'T'HH:mm:ss", "yyyy-MM-dd'T'HH:mm", "yyyy-MM-dd")
        for (p in patterns) {
            val f = SimpleDateFormat(p, Locale.US).apply { timeZone = tz; isLenient = false }
            try {
                val d = f.parse(t.take(p.replace("'", "").length)) ?: continue
                return d to (p == "yyyy-MM-dd")
            } catch (e: Exception) { }
        }
        return null
    }

    private fun pretty(d: Date, allDay: Boolean = false): String =
        SimpleDateFormat(if (allDay) "EEE d MMM yyyy" else "EEE d MMM yyyy HH:mm", if (L10n.language == AppLanguage.EN) Locale.US else Locale("th", "TH")).format(d)

    // MARK: Calendar

    private suspend fun calendarRead(a: AgentAction): Outcome {
        if (!requestPermissions(Manifest.permission.READ_CALENDAR)) return failed(tr("ยังไม่ได้อนุญาตให้เข้าถึงปฏิทิน"), needsSettings = true)
        val from = parseDate(a.attr("from"))?.first ?: Date()
        val toRaw = parseDate(a.attr("to"))?.first ?: from
        val start = Calendar.getInstance().apply { time = from; set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0) }.timeInMillis
        val end = Calendar.getInstance().apply { time = toRaw; set(Calendar.HOUR_OF_DAY, 23); set(Calendar.MINUTE, 59); set(Calendar.SECOND, 59) }.timeInMillis
        val lines = withContext(Dispatchers.IO) {
            val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
                ContentUris.appendId(it, start); ContentUris.appendId(it, end)
            }.build()
            val out = ArrayList<String>()
            ctx.contentResolver.query(
                uri,
                arrayOf(CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN, CalendarContract.Instances.END,
                    CalendarContract.Instances.ALL_DAY, CalendarContract.Instances.EVENT_LOCATION, CalendarContract.Instances.CALENDAR_DISPLAY_NAME),
                null, null, CalendarContract.Instances.BEGIN + " ASC",
            )?.use { c ->
                val f = SimpleDateFormat("EEE yyyy-MM-dd HH:mm", Locale.US)
                val fd = SimpleDateFormat("EEE yyyy-MM-dd", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
                while (c.moveToNext() && out.size < 80) {
                    val title = c.getString(0) ?: "(no title)"
                    val allDay = c.getInt(3) == 1
                    val b = c.getLong(1); val e = c.getLong(2)
                    val time = if (allDay) fd.format(Date(b)) + " (all day)" else f.format(Date(b)) + " – " + SimpleDateFormat("HH:mm", Locale.US).format(Date(e))
                    val loc = c.getString(4)?.takeIf { it.isNotBlank() }?.let { " @ $it" } ?: ""
                    out.add("- $time: $title$loc [${c.getString(5) ?: ""}]")
                }
            }
            out
        }
        val range = SimpleDateFormat("yyyy-MM-dd", Locale.US).let { "${it.format(Date(start))} to ${it.format(Date(end))}" }
        val report = if (lines.isEmpty()) "No calendar events from $range." else "Calendar events from $range:\n" + lines.joinToString("\n")
        return Outcome(AgentResult(detail = trf("พบ %@ นัด", lines.size.toString())), report)
    }

    private suspend fun calendarCreate(a: AgentAction, confirmed: Boolean): Outcome {
        val title = a.attr("title") ?: return failed(tr("ไม่มีชื่อนัด"))
        val (start, allDay) = parseDate(a.attr("start")) ?: return failed(tr("วันเวลาไม่ถูกต้อง"))
        val end = parseDate(a.attr("end"))?.first ?: Date(start.time + if (allDay) 86_400_000L else 3_600_000L)
        if (!requestPermissions(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)) {
            // No permission: hand it to the Calendar app instead.
            val i = Intent(Intent.ACTION_INSERT, CalendarContract.Events.CONTENT_URI)
                .putExtra(CalendarContract.Events.TITLE, title)
                .putExtra(CalendarContract.EXTRA_EVENT_BEGIN_TIME, start.time)
                .putExtra(CalendarContract.EXTRA_EVENT_END_TIME, end.time)
                .putExtra(CalendarContract.EXTRA_EVENT_ALL_DAY, allDay)
                .putExtra(CalendarContract.Events.EVENT_LOCATION, a.attr("location") ?: "")
                .putExtra(CalendarContract.Events.DESCRIPTION, a.trimmedBody ?: "")
            if (!confirmed) return ready(tr("แตะเพื่อเพิ่มในแอปปฏิทิน"))
            return if (launch(i)) Outcome(AgentResult(detail = tr("เปิดแอปปฏิทินแล้ว")), opened = true) else failed(tr("ไม่พบแอปปฏิทิน"))
        }
        val id = withContext(Dispatchers.IO) {
            val calId = writableCalendar() ?: return@withContext null
            val v = ContentValues().apply {
                put(CalendarContract.Events.CALENDAR_ID, calId)
                put(CalendarContract.Events.TITLE, title)
                put(CalendarContract.Events.DESCRIPTION, a.trimmedBody ?: "")
                put(CalendarContract.Events.EVENT_LOCATION, a.attr("location") ?: "")
                if (allDay) {
                    val utc = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
                    val local = Calendar.getInstance().apply { time = start }
                    utc.clear(); utc.set(local.get(Calendar.YEAR), local.get(Calendar.MONTH), local.get(Calendar.DAY_OF_MONTH))
                    put(CalendarContract.Events.DTSTART, utc.timeInMillis)
                    put(CalendarContract.Events.DTEND, utc.timeInMillis + 86_400_000L)
                    put(CalendarContract.Events.ALL_DAY, 1)
                    put(CalendarContract.Events.EVENT_TIMEZONE, "UTC")
                } else {
                    put(CalendarContract.Events.DTSTART, start.time)
                    put(CalendarContract.Events.DTEND, end.time)
                    put(CalendarContract.Events.EVENT_TIMEZONE, tz.id)
                }
            }
            val uri = ctx.contentResolver.insert(CalendarContract.Events.CONTENT_URI, v) ?: return@withContext null
            val eventId = ContentUris.parseId(uri)
            a.attr("alert")?.toIntOrNull()?.let { mins ->
                ctx.contentResolver.insert(CalendarContract.Reminders.CONTENT_URI, ContentValues().apply {
                    put(CalendarContract.Reminders.EVENT_ID, eventId)
                    put(CalendarContract.Reminders.MINUTES, mins)
                    put(CalendarContract.Reminders.METHOD, CalendarContract.Reminders.METHOD_ALERT)
                })
            }
            eventId
        } ?: return failed(tr("ไม่พบปฏิทินที่เขียนได้ในเครื่อง (เพิ่มบัญชี Google ในเครื่องก่อน)"))
        return Outcome(AgentResult(detail = "$title · ${pretty(start, allDay)}", undoId = id.toString()), report = "Event created.")
    }

    private fun writableCalendar(): Long? {
        ctx.contentResolver.query(
            CalendarContract.Calendars.CONTENT_URI,
            arrayOf(CalendarContract.Calendars._ID, CalendarContract.Calendars.IS_PRIMARY, CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL, CalendarContract.Calendars.VISIBLE),
            null, null, null,
        )?.use { c ->
            var best: Long? = null
            while (c.moveToNext()) {
                val access = c.getInt(2)
                if (access < CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR || c.getInt(3) == 0) continue
                if (c.getInt(1) == 1) return c.getLong(0)
                if (best == null) best = c.getLong(0)
            }
            return best
        }
        return null
    }

    // MARK: Reminders

    private fun reminderCreate(a: AgentAction): Outcome {
        val title = a.attr("title") ?: a.trimmedBody ?: return failed(tr("ไม่มีชื่อรายการ"))
        val due = parseDate(a.attr("due"))?.let { (d, allDay) -> if (allDay) Date(d.time + 9 * 3_600_000L) else d }
            ?: return failed(tr("ไม่มีเวลาเตือน"))
        val r = Reminder(title = title, notes = if (a.attr("title") != null) a.trimmedBody ?: "" else "", due = due.time)
        Reminders.add(r)
        return Outcome(AgentResult(detail = "$title · ${pretty(due)}", undoId = r.id), report = "Reminder created.")
    }

    // MARK: Contacts

    private data class Person(val name: String, val phones: List<String>, val emails: List<String>)

    private suspend fun findPeople(name: String): List<Person>? {
        if (!requestPermissions(Manifest.permission.READ_CONTACTS)) return null
        return withContext(Dispatchers.IO) {
            val people = LinkedHashMap<String, Person>()
            val sel = ContactsContract.Contacts.DISPLAY_NAME_PRIMARY + " LIKE ?"
            ctx.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                arrayOf(ContactsContract.Contacts.DISPLAY_NAME_PRIMARY, ContactsContract.CommonDataKinds.Phone.NUMBER),
                sel, arrayOf("%$name%"), null,
            )?.use { c ->
                while (c.moveToNext()) {
                    val n = c.getString(0) ?: continue
                    val p = people[n] ?: Person(n, emptyList(), emptyList())
                    people[n] = p.copy(phones = (p.phones + (c.getString(1) ?: "")).filter { it.isNotBlank() }.distinct())
                }
            }
            ctx.contentResolver.query(
                ContactsContract.CommonDataKinds.Email.CONTENT_URI,
                arrayOf(ContactsContract.Contacts.DISPLAY_NAME_PRIMARY, ContactsContract.CommonDataKinds.Email.ADDRESS),
                sel, arrayOf("%$name%"), null,
            )?.use { c ->
                while (c.moveToNext()) {
                    val n = c.getString(0) ?: continue
                    val p = people[n] ?: Person(n, emptyList(), emptyList())
                    people[n] = p.copy(emails = (p.emails + (c.getString(1) ?: "")).filter { it.isNotBlank() }.distinct())
                }
            }
            people.values.take(15)
        }
    }

    private suspend fun contactsFind(a: AgentAction): Outcome {
        val name = a.attr("name") ?: a.trimmedBody ?: return failed(tr("ไม่มีชื่อที่จะค้นหา"))
        val people = findPeople(name) ?: return failed(tr("ยังไม่ได้อนุญาตให้เข้าถึงรายชื่อ"), needsSettings = true)
        val report = if (people.isEmpty()) "No contacts match \"$name\"." else "Contacts matching \"$name\":\n" + people.joinToString("\n") {
            "- ${it.name}: phones ${it.phones.joinToString(", ").ifEmpty { "-" }}; emails ${it.emails.joinToString(", ").ifEmpty { "-" }}"
        }
        return Outcome(AgentResult(detail = trf("พบ %@ คน", people.size.toString())), report)
    }

    private fun looksLikeNumber(s: String) = s.count { it.isDigit() } >= 3 && s.all { it.isDigit() || it in "+-() " }

    private suspend fun resolvePhone(to: String): String? {
        if (looksLikeNumber(to)) return to.filter { it.isDigit() || it == '+' }
        return findPeople(to)?.firstOrNull { it.phones.isNotEmpty() }?.phones?.first()?.filter { it.isDigit() || it == '+' }
    }

    private suspend fun resolveEmail(to: String): String? {
        if (to.contains("@")) return to
        return findPeople(to)?.firstOrNull { it.emails.isNotEmpty() }?.emails?.first()
    }

    // MARK: Launching

    private suspend fun launch(i: Intent): Boolean = withContext(Dispatchers.Main) {
        try {
            val a = MainActivity.current
            if (a != null) a.startActivity(i) else ClayApp.instance.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (e: ActivityNotFoundException) { false } catch (e: SecurityException) { false }
    }

    private suspend fun openOrReady(i: Intent, allowOpen: Boolean, doneText: String, readyText: String, missing: String): Outcome {
        if (!allowOpen) return ready(readyText)
        return if (launch(i)) Outcome(AgentResult(detail = doneText), opened = true) else failed(missing)
    }

    private suspend fun alarm(a: AgentAction, allowOpen: Boolean): Outcome {
        val time = a.attr("time") ?: return failed(tr("ไม่มีเวลาปลุก"))
        val parts = time.split(":").mapNotNull { it.trim().take(2).toIntOrNull() }
        if (parts.isEmpty()) return failed(tr("เวลาไม่ถูกต้อง"))
        val i = Intent(AlarmClock.ACTION_SET_ALARM)
            .putExtra(AlarmClock.EXTRA_HOUR, parts[0]).putExtra(AlarmClock.EXTRA_MINUTES, parts.getOrElse(1) { 0 })
            .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        a.attr("label")?.let { i.putExtra(AlarmClock.EXTRA_MESSAGE, it) }
        val label = "%02d:%02d".format(parts[0], parts.getOrElse(1) { 0 }) + (a.attr("label")?.let { " · $it" } ?: "")
        return if (launch(i)) Outcome(AgentResult(detail = label), report = "Alarm set.")
        else failed(tr("ไม่พบแอปนาฬิกาที่รองรับ"))
    }

    private suspend fun timer(a: AgentAction, allowOpen: Boolean): Outcome {
        val secs = a.attr("seconds")?.toDoubleOrNull()?.toInt() ?: a.attr("minutes")?.toDoubleOrNull()?.let { (it * 60).toInt() }
            ?: return failed(tr("ไม่มีระยะเวลา"))
        val i = Intent(AlarmClock.ACTION_SET_TIMER).putExtra(AlarmClock.EXTRA_LENGTH, secs).putExtra(AlarmClock.EXTRA_SKIP_UI, true)
        a.attr("label")?.let { i.putExtra(AlarmClock.EXTRA_MESSAGE, it) }
        val m = secs / 60; val s = secs % 60
        val label = (if (m > 0) "$m " + tr("นาที") + " " else "") + (if (s > 0) "$s " + tr("วินาที") else "")
        return if (launch(i)) Outcome(AgentResult(detail = label.trim()), report = "Timer started.")
        else failed(tr("ไม่พบแอปนาฬิกาที่รองรับ"))
    }

    private suspend fun maps(a: AgentAction, allowOpen: Boolean): Outcome {
        val dest = a.attr("destination")
        val query = a.attr("query")
        val mode = when (a.attr("mode")?.lowercase()) { "walking" -> "w"; "bicycling", "cycling" -> "b"; "motorcycle", "two-wheeler" -> "l"; "transit" -> "transit"; else -> "d" }
        val i: Intent = when {
            dest != null && a.attr("navigate") == "true" && a.attr("origin") == null && mode != "transit" ->
                Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=${Uri.encode(dest)}&mode=$mode"))
            dest != null -> {
                val travel = when (mode) { "w" -> "walking"; "b" -> "bicycling"; "l" -> "two-wheeler"; "transit" -> "transit"; else -> "driving" }
                var url = "https://www.google.com/maps/dir/?api=1&destination=${Uri.encode(dest)}&travelmode=$travel"
                a.attr("origin")?.let { url += "&origin=${Uri.encode(it)}" }
                if (a.attr("navigate") == "true") url += "&dir_action=navigate"
                Intent(Intent.ACTION_VIEW, Uri.parse(url))
            }
            query != null -> Intent(Intent.ACTION_VIEW, Uri.parse("geo:0,0?q=${Uri.encode(query)}"))
            else -> return failed(tr("ไม่มีปลายทาง"))
        }
        if (AppSettings.mapsApp == "google") i.setPackage("com.google.android.apps.maps")
        val label = dest ?: query ?: ""
        if (!allowOpen) return ready(label)
        if (launch(i)) return Outcome(AgentResult(detail = label), opened = true)
        i.setPackage(null)
        return if (launch(i)) Outcome(AgentResult(detail = label), opened = true) else failed(tr("ไม่พบแอปแผนที่"))
    }

    private val packages = mapOf(
        "youtube" to "com.google.android.youtube", "spotify" to "com.spotify.music", "line" to "jp.naver.line.android",
        "instagram" to "com.instagram.android", "facebook" to "com.facebook.katana", "messenger" to "com.facebook.orca",
        "tiktok" to "com.zhiliaoapp.musically", "x" to "com.twitter.android", "twitter" to "com.twitter.android",
        "whatsapp" to "com.whatsapp", "gmail" to "com.google.android.gm", "chrome" to "com.android.chrome",
        "maps" to "com.google.android.apps.maps", "google maps" to "com.google.android.apps.maps",
        "photos" to "com.google.android.apps.photos", "play store" to "com.android.vending", "shopee" to "com.shopee.th",
        "lazada" to "com.lazada.android", "grab" to "com.grabtaxi.passenger", "netflix" to "com.netflix.mediaclient",
        "discord" to "com.discord", "telegram" to "org.telegram.messenger", "calculator" to "com.google.android.calculator",
    )

    private suspend fun openApp(a: AgentAction, allowOpen: Boolean): Outcome {
        a.attr("url")?.let { url ->
            val u = if (url.startsWith("http")) url else "https://$url"
            return openOrReady(Intent(Intent.ACTION_VIEW, Uri.parse(u)), allowOpen, u, u, tr("เปิดลิงก์ไม่ได้"))
        }
        val app = a.attr("app")?.lowercase() ?: return failed(tr("ไม่ได้ระบุแอป"))
        val q = a.attr("query")
        val pm = ctx.packageManager
        val intent: Intent? = when {
            app == "youtube" && q != null -> Intent(Intent.ACTION_VIEW, Uri.parse("https://www.youtube.com/results?search_query=${Uri.encode(q)}"))
            app == "spotify" && q != null -> Intent(Intent.ACTION_VIEW, Uri.parse("spotify:search:${Uri.encode(q)}"))
            app == "play store" && q != null -> Intent(Intent.ACTION_VIEW, Uri.parse("market://search?q=${Uri.encode(q)}"))
            app == "settings" -> Intent(Settings.ACTION_SETTINGS)
            app == "camera" -> Intent(android.provider.MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA)
            app == "calendar" -> Intent(Intent.ACTION_VIEW, CalendarContract.CONTENT_URI.buildUpon().appendPath("time").build())
            app == "clock" -> Intent(AlarmClock.ACTION_SHOW_ALARMS)
            else -> {
                val pkg = packages[app] ?: pm.getInstalledApplications(0).firstOrNull { info ->
                    pm.getApplicationLabel(info).toString().lowercase() == app
                }?.packageName
                pkg?.let { pm.getLaunchIntentForPackage(it) ?: Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$it")) }
            }
        }
        if (intent == null) return failed(trf("ไม่พบแอป %@ ในเครื่อง", app))
        val label = app.replaceFirstChar { it.uppercase() } + (q?.let { " · $it" } ?: "")
        return openOrReady(intent, allowOpen, label, label, trf("ไม่พบแอป %@ ในเครื่อง", app))
    }

    private suspend fun call(a: AgentAction, allowOpen: Boolean): Outcome {
        val to = a.attr("to") ?: return failed(tr("ไม่ได้ระบุคนหรือเบอร์"))
        val number = resolvePhone(to) ?: return failed(trf("ไม่พบเบอร์ของ %@", to))
        return openOrReady(Intent(Intent.ACTION_DIAL, Uri.parse("tel:$number")), allowOpen, "$to · $number", "$to · $number", tr("โทรไม่ได้"))
    }

    private suspend fun message(a: AgentAction, allowOpen: Boolean): Outcome {
        val app = a.attr("app")?.lowercase() ?: "sms"
        val to = a.attr("to") ?: ""
        val body = a.trimmedBody ?: ""
        val i: Intent = when (app) {
            "email", "mail", "gmail" -> {
                val email = if (to.isBlank()) "" else resolveEmail(to) ?: to
                Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:${Uri.encode(email)}"))
                    .putExtra(Intent.EXTRA_SUBJECT, a.attr("subject") ?: "").putExtra(Intent.EXTRA_TEXT, body)
            }
            "line" -> Intent(Intent.ACTION_VIEW, Uri.parse("https://line.me/R/msg/text/?" + Uri.encode(body)))
            "whatsapp" -> {
                val num = if (to.isBlank()) "" else resolvePhone(to)?.trimStart('+') ?: ""
                Intent(Intent.ACTION_VIEW, Uri.parse("https://wa.me/$num?text=" + Uri.encode(body)))
            }
            else -> {
                val num = if (to.isBlank()) "" else resolvePhone(to) ?: return failed(trf("ไม่พบเบอร์ของ %@", to))
                Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:$num")).putExtra("sms_body", body)
            }
        }
        val label = listOf(app.uppercase(), to).filter { it.isNotBlank() }.joinToString(" · ")
        return openOrReady(i, allowOpen, label + " · " + tr("กดส่งในแอปได้เลย"), label, tr("เปิดแอปส่งข้อความไม่ได้"))
    }

    // MARK: Code, browser, connectors, Google

    private suspend fun codeRun(a: AgentAction): Outcome {
        val code = a.trimmedBody ?: return failed(tr("ไม่มีโค้ด"))
        val lang = CodeLanguage.fromTag(a.attr("language") ?: "python") ?: CodeLanguage.PYTHON
        val out = CodeRunner.run(code, lang)
        val images = out.images.mapNotNull { ImageStore.save(it) }
        val text = out.output.ifBlank { "(no output)" }
        val report = (if (out.error != null) "Error:\n${out.error}\n\nOutput before the error:\n" else "Output:\n") + text.take(8000) +
            if (images.isNotEmpty()) "\n\n(${images.size} chart(s) shown to the user.)" else ""
        val detail = if (out.error != null) tr("โค้ดมีข้อผิดพลาด") else text.lineSequence().firstOrNull { it.isNotBlank() }?.take(80) ?: tr("รันเสร็จ")
        return Outcome(AgentResult(status = if (out.error != null) "failed" else "done", detail = detail, images = images), report)
    }

    private suspend fun browser(a: AgentAction, key: String): Outcome {
        if (!AppSettings.browserEnabled) return failed(tr("ปิดการใช้เบราว์เซอร์อยู่ในตั้งค่า"), needsSettings = true)
        val task = a.trimmedBody ?: return failed(tr("ไม่มีงานให้ทำ"))
        val r = BrowserAgent.run(task, a.attr("url"), key)
        return Outcome(
            AgentResult(status = if (r.success) "done" else "failed", detail = r.summary.take(140), steps = r.steps),
            report = "Browser task: $task\n\n${if (r.success) "Result" else "Stopped"}:\n${r.report.take(10000)}",
        )
    }

    private suspend fun screen(a: AgentAction, key: String, confirmed: Boolean): Outcome {
        if (!AppSettings.screenControlEnabled) return failed(tr("ปิดการควบคุมหน้าจออยู่ในตั้งค่า"), needsSettings = true)
        val task = a.trimmedBody ?: return failed(tr("ไม่มีงานให้ทำ"))
        if (!ClayAccessibilityService.isEnabled(ctx) || ClayAccessibilityService.instance == null) {
            if (confirmed) ClayAccessibilityService.openSettings(ctx)
            return Outcome(AgentResult(status = "ready", detail = tr("เปิดสิทธิ์ \"ควบคุมหน้าจอ\" ของ Clay ก่อน แล้วกดลองอีกครั้ง")))
        }
        val r = ScreenAgent.run(task, a.attr("app"), key)
        return Outcome(
            AgentResult(status = if (r.success) "done" else "failed", detail = r.summary.take(140), steps = r.steps),
            report = "Screen task: $task\n\n${if (r.success) "Result" else "Stopped"}:\n${r.summary.take(6000)}",
            opened = true,
        )
    }

    private suspend fun mcp(a: AgentAction, confirmed: Boolean): Outcome {
        val server = a.attr("server") ?: return failed(tr("ไม่ได้ระบุ connector"))
        val tool = a.attr("tool") ?: return failed(tr("ไม่ได้ระบุ tool"))
        val c = ConnectorManager.connector(server) ?: return failed(trf("ยังไม่ได้เชื่อมต่อ %@", server), needsSettings = true)
        val info = c.tools.firstOrNull { it.name == tool }
        if (c.askBeforeChanges && info?.readOnly != true && !confirmed) return ready("${c.name} · $tool")
        val args = try { a.trimmedBody?.let { JSONObject(it) } ?: JSONObject() } catch (e: Exception) { return failed(tr("อาร์กิวเมนต์ไม่ใช่ JSON")) }
        val (text, isError) = ConnectorManager.callTool(c, tool, args)
        return Outcome(
            AgentResult(status = if (isError) "failed" else "done", detail = "${c.name} · $tool"),
            report = (if (isError) "Tool error:\n" else "") + text.take(12000),
        )
    }

    private suspend fun google(a: AgentAction, confirmed: Boolean): Outcome {
        val g = GoogleAccount
        val needDrive = a.kind.name.startsWith("DRIVE")
        if (needDrive && !g.hasDrive || !needDrive && !g.hasGmail) {
            return failed(if (needDrive) tr("ยังไม่ได้เปิดสิทธิ์ Google Drive (ตั้งค่า → Google)") else tr("ยังไม่ได้เปิดสิทธิ์ Gmail (ตั้งค่า → Google)"), needsSettings = true)
        }
        return when (a.kind) {
            AgentKind.GMAIL_SEARCH -> {
                val q = a.attr("query") ?: a.trimmedBody ?: ""
                Outcome(AgentResult(detail = q.ifEmpty { "Inbox" }), g.gmailSearch(q, a.attr("max")?.toIntOrNull() ?: 10))
            }
            AgentKind.GMAIL_READ -> {
                val id = a.attr("id") ?: return failed(tr("ไม่มี id ของอีเมล"))
                val text = g.gmailRead(id)
                Outcome(AgentResult(detail = text.lineSequence().firstOrNull { it.startsWith("Subject:") }?.removePrefix("Subject:")?.trim() ?: id), text)
            }
            AgentKind.GMAIL_DRAFT, AgentKind.GMAIL_SEND -> {
                val to = a.attr("to") ?: return failed(tr("ไม่ได้ระบุผู้รับ"))
                val email = resolveEmail(to) ?: return failed(trf("ไม่พบอีเมลของ %@", to))
                val subject = a.attr("subject") ?: ""
                val send = a.kind == AgentKind.GMAIL_SEND
                if (send && !confirmed) return ready("$email · $subject")
                val r = g.gmailCompose(email, subject, a.trimmedBody ?: "", send)
                Outcome(AgentResult(detail = (if (send) tr("ส่งแล้ว") else tr("บันทึกฉบับร่างแล้ว")) + " · $email"), r)
            }
            AgentKind.DRIVE_SEARCH -> {
                val q = a.attr("query") ?: a.trimmedBody ?: ""
                Outcome(AgentResult(detail = q.ifEmpty { tr("ไฟล์ล่าสุด") }), g.driveSearch(q))
            }
            AgentKind.DRIVE_READ -> {
                val id = a.attr("id") ?: return failed(tr("ไม่มี id ของไฟล์"))
                val text = g.driveRead(id)
                Outcome(AgentResult(detail = text.lineSequence().firstOrNull()?.removePrefix("File:")?.trim() ?: id), text)
            }
            AgentKind.DRIVE_CREATE -> {
                val title = a.attr("title") ?: "Clay"
                Outcome(AgentResult(detail = title), g.driveCreateDoc(title, a.trimmedBody ?: ""))
            }
            else -> failed(tr("คำสั่ง"))
        }
    }
}
