package eg.ahmed.datameter

import android.content.Context
import org.json.JSONObject
import java.io.BufferedReader
import java.net.HttpURLConnection
import java.net.URL

/**
 * ميعاد تجديد الباقة بييجي من ملف JSON صغير على لينك ثابت.
 * آخر نسخة ناجحة بتتحفظ محليًا، فلو النت قطع التطبيق بيعرض المحفوظ.
 */
object Renewal {

    const val FILE_URL =
        "https://raw.githubusercontent.com/a7medsamy3283-blip/datameter/main/renewal.json"

    private const val DAY_MS = 24L * 60L * 60L * 1000L

    /** آخر ميعاد محفوظ، أو null لو لسه مفيش. */
    fun cached(c: Context): String? {
        val raw = Store.renewDate(c) ?: return null
        val date = Dates.parseIso(raw) ?: return null
        // لو الميعاد فات، بنعدّيه شهر لقدام ونحفظ
        val rolled = Dates.rollForward(date)
        if (rolled.time != date.time) {
            Store.setRenewal(c, Dates.toIso(rolled), Store.renewOperator(c) ?: "")
        }
        return Dates.toIso(rolled)
    }

    fun cachedOperator(c: Context): String? = Store.renewOperator(c)

    fun isStale(c: Context): Boolean =
        System.currentTimeMillis() - Store.lastFetch(c) > DAY_MS

    /** قراءة الملف من النت. Blocking — شغّلها في thread. */
    fun fetch(c: Context): Boolean {
        var conn: HttpURLConnection? = null
        return try {
            conn = (URL(FILE_URL).openConnection() as HttpURLConnection).apply {
                connectTimeout = 10_000
                readTimeout = 10_000
                requestMethod = "GET"
                setRequestProperty("Cache-Control", "no-cache")
            }
            if (conn.responseCode != HttpURLConnection.HTTP_OK) return false
            val body = conn.inputStream.bufferedReader().use(BufferedReader::readText)
            val obj = JSONObject(body)
            val dateRaw = obj.optString("renewal_date", "").trim()
            if (Dates.parseIso(dateRaw) == null) return false
            val operator = obj.optString("operator", "").trim()
            Store.setRenewal(c, dateRaw, operator)
            Store.setLastFetch(c, System.currentTimeMillis())
            true
        } catch (e: Exception) {
            false
        } finally {
            conn?.disconnect()
        }
    }

    fun fetchAsync(c: Context, onDone: ((Boolean) -> Unit)? = null) {
        Thread {
            val ok = fetch(c.applicationContext)
            if (ok) onDone?.invoke(true)
        }.start()
    }
}
