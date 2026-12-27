package eu.belgium.perevoznyk.mydb

import android.content.Context

/** Small app settings kept in SharedPreferences (they are not part of the JSON backup). */
object Settings {
    const val THEME_SYSTEM = "system"
    const val THEME_LIGHT = "light"
    const val THEME_DARK = "dark"

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("settings", Context.MODE_PRIVATE)

    fun theme(ctx: Context): String = prefs(ctx).getString("theme", THEME_SYSTEM) ?: THEME_SYSTEM
    fun setTheme(ctx: Context, mode: String) = prefs(ctx).edit().putString("theme", mode).apply()

    /** Time of day (HH:mm) at which "Date + reminder" notifications are shown. */
    fun reminderTime(ctx: Context): String = prefs(ctx).getString("reminder_time", "09:00") ?: "09:00"
    fun setReminderTime(ctx: Context, time: String) = prefs(ctx).edit().putString("reminder_time", time).apply()

    /** Sort order of the record list of a table (encoded SortOrder, default: newest first). */
    fun sort(ctx: Context, tableId: Long): String = prefs(ctx).getString("sort_$tableId", "added:desc") ?: "added:desc"
    fun setSort(ctx: Context, tableId: Long, order: String) = prefs(ctx).edit().putString("sort_$tableId", order).apply()

    /** The reminder time as (hour, minute). */
    fun reminderHourMinute(ctx: Context): Pair<Int, Int> {
        val p = reminderTime(ctx).split(":").mapNotNull { it.toIntOrNull() }
        return (p.getOrNull(0) ?: 9).coerceIn(0, 23) to (p.getOrNull(1) ?: 0).coerceIn(0, 59)
    }
}
