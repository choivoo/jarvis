package com.itachi.mobile.predict

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Environment
import android.os.StatFs
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.itachi.mobile.ItachiApp
import com.itachi.mobile.MainActivity
import com.itachi.mobile.R
import com.itachi.mobile.data.AgendaDao
import com.itachi.mobile.data.ReminderEntity
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.LocalDateTime
import java.util.concurrent.TimeUnit

data class CalendarEvent(val title: String, val begin: Long, val end: Long, val allDay: Boolean)

fun conflicts(events: List<CalendarEvent>): List<Pair<CalendarEvent, CalendarEvent>> {
    val timed = events.filter { !it.allDay }.sortedBy { it.begin }
    return timed.indices.flatMap { i -> (i + 1 until timed.size).filter { timed[it].begin < timed[i].end }.map { timed[i] to timed[it] } }
}

object Notify {
    const val REMINDERS = "reminders"
    const val BRIEFING = "briefing"
    const val SERVICE = "service"

    fun createChannels(c: Context) = c.getSystemService(NotificationManager::class.java).createNotificationChannels(
        listOf(
            NotificationChannel(REMINDERS, "알림과 집중", NotificationManager.IMPORTANCE_HIGH),
            NotificationChannel(BRIEFING, "브리핑과 제안", NotificationManager.IMPORTANCE_LOW),
            NotificationChannel(SERVICE, "실행 중인 기능", NotificationManager.IMPORTANCE_LOW),
        )
    )

    fun allowed(c: Context): Boolean =
        (android.os.Build.VERSION.SDK_INT < 33 || c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) &&
            c.getSystemService(NotificationManager::class.java).areNotificationsEnabled()

    fun post(c: Context, id: Int, channel: String, title: String, text: String): Boolean {
        if (!allowed(c)) return false
        val open = PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        c.getSystemService(NotificationManager::class.java).notify(
            id, NotificationCompat.Builder(c, channel).setSmallIcon(R.drawable.ic_core).setContentTitle(title).setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text)).setContentIntent(open).setAutoCancel(true)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).build()
        )
        return true
    }
}

class Reminders(private val context: Context, private val dao: AgendaDao) {
    data class Scheduled(val id: Long, val exact: Boolean)

    private val alarms = context.getSystemService(AlarmManager::class.java)
    private fun intent(id: Long) = Intent(context, ReminderReceiver::class.java).setAction("com.itachi.mobile.REMIND").putExtra("id", id)
    private fun pending(id: Long, flags: Int = 0): PendingIntent? =
        PendingIntent.getBroadcast(context, id.toInt(), intent(id), flags or PendingIntent.FLAG_IMMUTABLE)

    fun exactAllowed() = alarms.canScheduleExactAlarms()

    /** Null unless both the row and the system alarm exist afterwards. */
    suspend fun schedule(text: String, at: Long, focus: Boolean = false): Scheduled? {
        val id = dao.insertReminder(ReminderEntity(text = text, at = at, focus = focus))
        val exact = arm(id, at)
        if (dao.reminder(id) == null || pending(id, PendingIntent.FLAG_NO_CREATE) == null) return null
        return Scheduled(id, exact)
    }

    private fun arm(id: Long, at: Long): Boolean {
        val pi = pending(id) ?: return false
        return if (exactAllowed()) { alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi); true }
        else { alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi); false }
    }

    suspend fun cancel(id: Long) {
        pending(id, PendingIntent.FLAG_NO_CREATE)?.let { alarms.cancel(it); it.cancel() }
        dao.deleteReminder(id)
    }

    suspend fun cancelAll() = dao.pendingReminders().forEach { cancel(it.id) }

    /** Alarms are lost on reboot and update. Late ones ring now, marked as late. */
    suspend fun rearmAll() = dao.pendingReminders().forEach { if (it.at <= System.currentTimeMillis()) fire(it.id) else arm(it.id, it.at) }

    suspend fun fire(id: Long) {
        val r = dao.reminder(id) ?: return
        val now = System.currentTimeMillis()
        if (dao.markFired(id, now) != 1) return
        val late = Duration.ofMillis(now - r.at).toMinutes()
        Notify.post(context, id.toInt(), Notify.REMINDERS, if (r.focus) "집중 종료" else "알림", r.text + if (late >= 5) " (${late}분 늦게 전달됨)" else "")
    }
}

class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val graph = (context.applicationContext as ItachiApp).graph
        val done = goAsync()
        graph.scope.launch {
            try {
                if (intent.action == "com.itachi.mobile.REMIND") graph.reminders.fire(intent.getLongExtra("id", -1)) else graph.reminders.rearmAll()
            } finally { done.finish() }
        }
    }
}

/** Once a day, only if the owner turned it on. Android decides the exact minute. */
class BriefingWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val graph = (applicationContext as ItachiApp).graph
        val s = graph.settings.now()
        if (!s.dailyBriefing || s.quiet) return Result.success()
        val fs = StatFs(Environment.getDataDirectory().path)
        val low = if (fs.availableBytes < fs.totalBytes / 20) "\n저장공간이 5% 미만 남았습니다." else ""
        Notify.post(applicationContext, 900_001, Notify.BRIEFING, "오늘 브리핑", graph.tools.briefing() + low)
        return Result.success()
    }

    companion object {
        private const val NAME = "daily-briefing"
        fun sync(context: Context, enabled: Boolean, hour: Int) {
            val wm = WorkManager.getInstance(context)
            if (!enabled) { wm.cancelUniqueWork(NAME); return }
            val now = LocalDateTime.now()
            val next = now.toLocalDate().atTime(hour, 0).let { if (it > now) it else it.plusDays(1) }
            wm.enqueueUniquePeriodicWork(
                NAME, ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE,
                PeriodicWorkRequestBuilder<BriefingWorker>(24, TimeUnit.HOURS).setInitialDelay(Duration.between(now, next)).build(),
            )
        }
    }
}
