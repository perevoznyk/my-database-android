package eu.belgium.perevoznyk.mydb

import android.Manifest
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import java.time.LocalDate
import java.time.ZoneId

/** One date of a "Date + reminder" field. The notification is shown [daysBefore] days earlier at the reminder time of the settings. */
class ReminderItem(
    val key: String, val tableName: String, val title: String, val fieldName: String,
    val date: LocalDate, val daysBefore: Int
) {
    fun triggerAt(hour: Int, minute: Int): Long =
        date.minusDays(daysBefore.toLong()).atTime(hour, minute).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
}

/**
 * Reminder notifications with a single alarm: it is always set for the next reminder that is due. When it
 * fires (or the phone restarts, or the app is opened or closed) [refresh] shows what became due and sets the
 * next alarm. The alarm is "inexact" (it can be a few minutes late), so no special permission is needed.
 */
object Reminders {
    private const val CHANNEL = "reminders"
    private const val ACTION = "eu.belgium.perevoznyk.mydb.REMINDER"
    private const val PREFS = "reminders"
    private const val KEY_LAST = "last_processed"

    const val GRACE_APP = 15 * 60_000L          // when the app calls: only reminders from the last 15 minutes
    const val GRACE_ALARM = 24 * 3_600_000L     // alarm / restart: also catch up reminders missed within a day

    /** Blocking: call from a background thread. */
    @Synchronized
    fun refresh(ctx: Context, db: Db, graceMs: Long) {
        val app = ctx.applicationContext
        val now = System.currentTimeMillis()
        val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val from = maxOf(prefs.getLong(KEY_LAST, 0L), now - graceMs)
        val items = db.reminders()
        val (hour, minute) = Settings.reminderHourMinute(app)
        items.filter { val t = it.triggerAt(hour, minute); t > from && t <= now }.forEach { show(app, it) }
        prefs.edit().putLong(KEY_LAST, now).apply()

        val alarms = app.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pending = pendingIntent(app)
        val next = items.map { it.triggerAt(hour, minute) }.filter { it > now }.minOrNull()
        if (next == null) alarms.cancel(pending) else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pending)
    }

    private fun pendingIntent(ctx: Context) = PendingIntent.getBroadcast(
        ctx, 0, Intent(ctx, ReminderReceiver::class.java).setAction(ACTION),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    private fun show(ctx: Context, item: ReminderItem) {
        if (Build.VERSION.SDK_INT >= 33 &&
            ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Reminders", NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(
            ctx, 0,
            Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val text = when (item.daysBefore) {
            0 -> "${item.fieldName}: today"
            1 -> "${item.fieldName}: tomorrow (${formatDate(item.date.toString())})"
            else -> "${item.fieldName}: in ${item.daysBefore} days (${formatDate(item.date.toString())})"
        }
        val notification = Notification.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("${item.tableName}: ${item.title}")
            .setContentText(text)
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        nm.notify(item.key.hashCode(), notification)
    }
}

/** Receives the alarm and the "phone has restarted" broadcast. */
class ReminderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val pending = goAsync()
        val app = context.applicationContext
        Thread {
            try {
                Reminders.refresh(app, Db.get(app), Reminders.GRACE_ALARM)
            } finally {
                pending.finish()
            }
        }.start()
    }
}
