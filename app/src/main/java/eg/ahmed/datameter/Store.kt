package eg.ahmed.datameter

import android.content.Context
import android.os.SystemClock
import org.json.JSONArray
import org.json.JSONObject

/** جلسة استهلاك: من لحظة فتح الداتا لِقفلها. */
data class Session(val start: Long, val end: Long, val bytes: Long)

/**
 * كل حاجة محفوظة محليًا في SharedPreferences، مفيش سيرفر ولا رفع لأي مكان.
 */
object Store {

    private const val PREF = "datameter"

    private const val K_SESSIONS = "sessions"
    private const val K_OPEN_START = "open_start"
    private const val K_OPEN_BASE = "open_base"
    private const val K_OPEN_LAST = "open_last"
    private const val K_OPEN_LAST_TS = "open_last_ts"
    private const val K_OPEN_BOOT = "open_boot"
    private const val K_RENEW_DATE = "renew_date"
    private const val K_RENEW_OP = "renew_op"
    private const val K_LAST_ATTEMPT = "last_attempt"
    private const val K_LAST_SUCCESS = "last_success"

    private fun prefs(c: Context) =
        c.applicationContext.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    /** بيتغير بعد كل reboot، فبيه نعرف إن التليفون اتقفل وهو شغال. */
    fun bootId(): Long = System.currentTimeMillis() - SystemClock.elapsedRealtime()

    // ---------- الجلسات ----------

    fun sessions(c: Context): List<Session> {
        val raw = prefs(c).getString(K_SESSIONS, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                Session(o.optLong("s", 0L), o.optLong("e", 0L), o.optLong("b", 0L))
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    fun addSession(c: Context, s: Session) {
        val list = (listOf(s) + sessions(c)).take(50)
        val arr = JSONArray()
        list.forEach { item ->
            arr.put(JSONObject().put("s", item.start).put("e", item.end).put("b", item.bytes))
        }
        prefs(c).edit().putString(K_SESSIONS, arr.toString()).apply()
    }

    fun openStart(c: Context): Long? =
        prefs(c).getLong(K_OPEN_START, 0L).takeIf { it > 0L }

    fun openBase(c: Context): Long = prefs(c).getLong(K_OPEN_BASE, -1L)

    fun openLast(c: Context): Long = prefs(c).getLong(K_OPEN_LAST, -1L)

    fun openLastTs(c: Context): Long = prefs(c).getLong(K_OPEN_LAST_TS, 0L)

    fun openBoot(c: Context): Long = prefs(c).getLong(K_OPEN_BOOT, 0L)

    fun beginSession(c: Context, base: Long, boot: Long) {
        val now = System.currentTimeMillis()
        prefs(c).edit()
            .putLong(K_OPEN_START, now)
            .putLong(K_OPEN_BASE, base)
            .putLong(K_OPEN_LAST, base)
            .putLong(K_OPEN_LAST_TS, now)
            .putLong(K_OPEN_BOOT, boot)
            .apply()
    }

    fun updateOpen(c: Context, bytes: Long) {
        prefs(c).edit()
            .putLong(K_OPEN_LAST, bytes)
            .putLong(K_OPEN_LAST_TS, System.currentTimeMillis())
            .apply()
    }

    /** بتقفل الجلسة المفتوحة وتحفظها. endTs بيحدد وقت القفل. */
    fun closeSession(c: Context, bytes: Long, endTs: Long) {
        val start = openStart(c) ?: return
        val used = (bytes - openBase(c)).coerceAtLeast(0L)
        addSession(c, Session(start, endTs, used))
        prefs(c).edit()
            .remove(K_OPEN_START)
            .remove(K_OPEN_BASE)
            .remove(K_OPEN_LAST)
            .remove(K_OPEN_LAST_TS)
            .remove(K_OPEN_BOOT)
            .apply()
    }

    /** استهلاك الجلسة الحالية بالبايت، أو null لو مفيش جلسة. */
    fun currentSessionBytes(c: Context): Long? {
        val base = openBase(c)
        val last = openLast(c)
        if (openStart(c) == null || base < 0 || last < 0) return null
        return (last - base).coerceAtLeast(0L)
    }

    // ---------- ميعاد التجديد ----------

    fun renewDate(c: Context): String? =
        prefs(c).getString(K_RENEW_DATE, null)?.takeIf { it.isNotBlank() }

    fun renewOperator(c: Context): String? =
        prefs(c).getString(K_RENEW_OP, null)?.takeIf { it.isNotBlank() }

    fun setRenewal(c: Context, date: String, operator: String) {
        prefs(c).edit()
            .putString(K_RENEW_DATE, date)
            .putString(K_RENEW_OP, operator)
            .apply()
    }

    /** آخر مرة جرّبنا نسأل الشبكة عن الميعاد. */
    fun lastAttempt(c: Context): Long = prefs(c).getLong(K_LAST_ATTEMPT, 0L)

    fun setLastAttempt(c: Context, ts: Long) {
        prefs(c).edit().putLong(K_LAST_ATTEMPT, ts).apply()
    }

    /** آخر مرة عرفنا فيها الميعاد بنجاح. */
    fun lastSuccess(c: Context): Long = prefs(c).getLong(K_LAST_SUCCESS, 0L)

    fun setLastSuccess(c: Context, ts: Long) {
        prefs(c).edit().putLong(K_LAST_SUCCESS, ts).apply()
    }
}
