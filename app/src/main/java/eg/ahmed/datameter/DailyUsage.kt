package eg.ahmed.datameter

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkStats
import android.telephony.SubscriptionManager
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * استهلاك «النهاردة» من 12 بالليل لـ 12 بالليل بتوقيت التليفون، لكل عدّاد لوحده:
 * الواي فاي، والشريحة الأولى، والشريحة التانية.
 *
 * بيستخدم NetworkStatsManager (مش TrafficStats) عشان الرقم يبقى صح لليوم الحالي،
 * وبيتصفّر لوحده لأن بداية الفترة بتتحسب من نص الليل كل مرة.
 * محتاج إذن «استخدام البيانات» (Usage access).
 */
object DailyUsage {

    const val WIFI = "wifi"

    data class Entry(val key: String, val label: String, val bytes: Long)

    fun startOfToday(): Long {
        val c = Calendar.getInstance()
        c.set(Calendar.HOUR_OF_DAY, 0)
        c.set(Calendar.MINUTE, 0)
        c.set(Calendar.SECOND, 0)
        c.set(Calendar.MILLISECOND, 0)
        return c.timeInMillis
    }

    fun todayKey(): String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

    /** كل العدّادات المتاحة على الجهاز، بأسمائها. */
    fun keys(c: Context): List<Pair<String, String>> {
        val list = ArrayList<Pair<String, String>>()
        list.add(WIFI to "واي فاي")
        try {
            val sm = c.getSystemService(Context.TELEPHONY_SUBSCRIPTION_SERVICE) as SubscriptionManager
            val subs = sm.activeSubscriptionInfoList
            if (subs != null) {
                for (info in subs) {
                    val name = (info.carrierName?.toString() ?: "").ifBlank {
                        info.displayName?.toString() ?: ""
                    }
                    val short = when {
                        name.contains("orange", true) || name.contains("اورنج") -> "أورنج"
                        name.contains("vodafone", true) || name.contains("فودافون") -> "فودافون"
                        name.contains("etisalat", true) || name.contains("اتصالات") ||
                            name.contains("e&", true) -> "e&"
                        name.contains("we", true) -> "WE"
                        name.isBlank() -> ""
                        else -> name
                    }
                    val slot = info.simSlotIndex + 1
                    val label = if (short.isBlank()) "SIM $slot" else "SIM $slot · $short"
                    list.add("sim:${info.subscriptionId}" to label)
                }
            }
        } catch (e: Exception) {
            // من غير صلاحية الخطوط بنعرض الواي فاي بس
        }
        return list
    }

    /** آخر رقم محفوظ لكل عدّاد (بيتصفّر لو اليوم اتغير). */
    fun cached(c: Context): List<Entry> {
        val (date, values) = Store.todayMap(c)
        val fresh = date == todayKey()
        return keys(c).map { (key, label) ->
            Entry(key, label, if (fresh) values[key] ?: 0L else 0L)
        }
    }

    /** بيقرا من النظام ويحفظ، ويرجع القايمة. */
    fun refresh(c: Context): List<Entry> {
        val entries = keys(c).map { (key, label) ->
            Entry(key, label, read(c, key))
        }
        val ok = entries.filter { it.bytes >= 0 }
        if (ok.isNotEmpty()) {
            Store.setTodayMap(c, todayKey(), ok.associate { it.key to it.bytes })
        }
        return cached(c)
    }

    @Suppress("DEPRECATION")
    private fun read(c: Context, key: String): Long {
        return try {
            val nsm = c.getSystemService(Context.NETWORK_STATS_SERVICE)
                as android.app.usage.NetworkStatsManager
            val start = startOfToday()
            val end = System.currentTimeMillis()
            val bucket: NetworkStats.Bucket = if (key == WIFI) {
                nsm.querySummaryForDevice(ConnectivityManager.TYPE_WIFI, null, start, end)
            } else {
                val subId = key.removePrefix("sim:").toIntOrNull() ?: -1
                val sm = c.getSystemService(Context.TELEPHONY_SUBSCRIPTION_SERVICE) as SubscriptionManager
                val info = sm.activeSubscriptionInfoList?.firstOrNull { it.subscriptionId == subId }
                nsm.querySummaryForDevice(ConnectivityManager.TYPE_MOBILE, info?.subscriberId, start, end)
            }
            bucket.rxBytes + bucket.txBytes
        } catch (e: Exception) {
            -1L
        }
    }

    fun timeLeft(): String {
        val now = Calendar.getInstance()
        val midnight = Calendar.getInstance()
        midnight.add(Calendar.DAY_OF_MONTH, 1)
        midnight.set(Calendar.HOUR_OF_DAY, 0)
        midnight.set(Calendar.MINUTE, 0)
        midnight.set(Calendar.SECOND, 0)
        midnight.set(Calendar.MILLISECOND, 0)
        val ms = midnight.timeInMillis - now.timeInMillis
        val hours = ms / 3_600_000L
        val minutes = (ms % 3_600_000L) / 60_000L
        return if (hours > 0) "$hours ساعة و$minutes دقيقة" else "$minutes دقيقة"
    }

    /** ميجا بمنزلة عشرية، أو جيجا لو عدّى 1024 ميجا. */
    fun format(bytes: Long): String {
        val mb = bytes / 1_048_576.0
        return if (mb >= 1024) {
            String.format(Locale.US, "%.2f جيجا", mb / 1024.0)
        } else {
            String.format(Locale.US, "%.1f ميجا", mb)
        }
    }
}
