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
    private const val K_LINES = "lines"
    private const val K_LAST_ATTEMPT = "last_attempt"
    private const val K_LAST_RAW = "last_raw"
    private const val K_TARGET = "ask_target"
    private const val K_TODAY_MAP = "today_map"
    private const val K_LAST_ERROR = "last_error"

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

    // ---------- مواعيد التجديد (سطر لكل شريحة) ----------

    data class Line(val subId: Int, val operator: String, val date: String)

    fun lines(c: Context): List<Line> {
        val raw = prefs(c).getString(K_LINES, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                Line(o.optInt("sub", -1), o.optString("op", ""), o.optString("date", ""))
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    /** بيحفظ/يحدّث ميعاد شريحة واحدة. */
    fun putLine(c: Context, line: Line) {
        val list = lines(c).filter { it.subId != line.subId } + line
        val arr = JSONArray()
        list.forEach { l ->
            arr.put(JSONObject().put("sub", l.subId).put("op", l.operator).put("date", l.date))
        }
        prefs(c).edit().putString(K_LINES, arr.toString()).apply()
    }

    /** آخر مرة جرّبنا نسأل الشبكة عن المواعيد. */
    fun lastAttempt(c: Context): Long = prefs(c).getLong(K_LAST_ATTEMPT, 0L)

    fun setLastAttempt(c: Context, ts: Long) {
        prefs(c).edit().putLong(K_LAST_ATTEMPT, ts).apply()
    }

    /** آخر نص رجع من الشبكة (خام) — بيتعرض على الشاشة للمساعدة. */
    fun lastRaw(c: Context): String = prefs(c).getString(K_LAST_RAW, "") ?: ""

    fun setLastRaw(c: Context, text: String) {
        prefs(c).edit().putString(K_LAST_RAW, text.take(400)).apply()
    }

    /** استهلاك النهاردة لكل عدّاد: {"date":"2026-12-25","v":{"wifi":123,"sim:1":456}} */
    fun todayMap(c: Context): Pair<String, Map<String, Long>> {
        val raw = prefs(c).getString(K_TODAY_MAP, null) ?: return "" to emptyMap()
        return try {
            val o = JSONObject(raw)
            val date = o.optString("date", "")
            val values = o.optJSONObject("v")
            val map = HashMap<String, Long>()
            if (values != null) {
                for (key in values.keys()) map[key] = values.optLong(key, 0L)
            }
            date to map
        } catch (e: Exception) {
            "" to emptyMap()
        }
    }

    fun setTodayMap(c: Context, date: String, values: Map<String, Long>) {
        val obj = JSONObject()
        values.forEach { (k, v) -> obj.put(k, v) }
        val root = JSONObject().put("date", date).put("v", obj)
        prefs(c).edit().putString(K_TODAY_MAP, root.toString()).apply()
    }

    /** الشريحة اللي بنسألها دلوقتي (لل عرض على الشاشة). */
    fun target(c: Context): String = prefs(c).getString(K_TARGET, "") ?: ""

    fun setTarget(c: Context, text: String) {
        prefs(c).edit().putString(K_TARGET, text).apply()
    }

    /** كود الخطأ اللي رجّعه النظام لو الطلب فشل. */
    fun lastError(c: Context): String = prefs(c).getString(K_LAST_ERROR, "") ?: ""

    fun setLastError(c: Context, text: String) {
        prefs(c).edit().putString(K_LAST_ERROR, text).apply()
    }
}
