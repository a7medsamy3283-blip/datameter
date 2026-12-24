package eg.ahmed.datameter

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkStats
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * استهلاك بيانات الموبايل «النهاردة» من 00:00 لـ 00:00 بتوقيت التليفون.
 *
 * بيستخدم NetworkStatsManager (مش TrafficStats) عشان الرقم يبقى صحيح لليوم الحالي،
 * وبيتصفّر لوحده لأن بداية الفترة بتتحسب من نص الليل كل مرة.
 * محتاج إذن «استخدام البيانات» (Usage access) — لو مش متاح بيرجع -1.
 */
object DailyUsage {

    fun startOfToday(): Long {
        val c = Calendar.getInstance()
        c.set(Calendar.HOUR_OF_DAY, 0)
        c.set(Calendar.MINUTE, 0)
        c.set(Calendar.SECOND, 0)
        c.set(Calendar.MILLISECOND, 0)
        return c.timeInMillis
    }

    fun todayKey(): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

    /** قراءة من النظام. -1 لو الإذن مش متاح أو حصل خطأ. */
    @Suppress("DEPRECATION")
    fun query(c: Context): Long {
        return try {
            val nsm = c.getSystemService(Context.NETWORK_STATS_SERVICE)
                as android.app.usage.NetworkStatsManager
            val bucket: NetworkStats.Bucket = nsm.querySummaryForDevice(
                ConnectivityManager.TYPE_MOBILE,
                null,
                startOfToday(),
                System.currentTimeMillis()
            )
            bucket.rxBytes + bucket.txBytes
        } catch (e: Exception) {
            -1L
        }
    }

    /** آخر رقم محفوظ (بيتصفّر لو اليوم اتغير). */
    fun cached(c: Context): Long {
        if (Store.todayDate(c) != todayKey()) return 0L
        return Store.todayBytes(c)
    }

    /** بيقرا من النظام ويحفظ. بيرجع الرقم، أو آخر رقم محفوظ لو القراءة فشلت. */
    fun refresh(c: Context): Long {
        val value = query(c)
        if (value >= 0) {
            Store.setToday(c, todayKey(), value)
            return value
        }
        return cached(c)
    }

    /** فاضل كام على تصفير اليوم. */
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
