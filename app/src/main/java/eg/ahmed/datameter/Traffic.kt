package eg.ahmed.datameter

import android.app.AppOpsManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.TrafficStats
import android.os.Process
import android.os.SystemClock

/**
 * مصدر عدّاد بيانات الموبايل.
 *
 * 1) الطريقة الأساسية: TrafficStats.getMobileRxBytes() + getMobileTxBytes() (عدّاد تراكمي من البوت).
 * 2) لو الجهاز رجّع -1 (غير مدعوم على بعض الأجهزة): NetworkStatsManager من وقت البوت لحد دلوقتي،
 *    وده محتاج إذن «استخدام البيانات» (Usage access) من إعدادات التطبيق.
 * 3) لو الاتنين مش متاحين: بنرجّع -1 والتطبيق بيقول للمستخدم إن العدّاد مش متاح.
 */
object Traffic {

    const val SRC_TRAFFIC_STATS = "traffics"
    const val SRC_NETWORK_STATS = "netstats"
    const val SRC_NONE = "none"

    fun hasUsageAccess(c: Context): Boolean {
        return try {
            val appOps = c.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
            val mode = appOps.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                c.packageName
            )
            mode == AppOpsManager.MODE_ALLOWED
        } catch (e: Exception) {
            false
        }
    }

    /** أي طريقة شغالة على الجهاز ده. */
    fun source(c: Context): String {
        val rx = TrafficStats.getMobileRxBytes()
        val tx = TrafficStats.getMobileTxBytes()
        if (rx >= 0 && tx >= 0) return SRC_TRAFFIC_STATS
        if (hasUsageAccess(c) && networkStatsBytes(c) >= 0) return SRC_NETWORK_STATS
        return SRC_NONE
    }

    /** عدّاد تراكمي للموبايل من وقت البوت، أو -1 لو مش متاح. */
    fun mobileBytes(c: Context): Long {
        val rx = TrafficStats.getMobileRxBytes()
        val tx = TrafficStats.getMobileTxBytes()
        if (rx >= 0 && tx >= 0) return rx + tx
        return networkStatsBytes(c)
    }

    @Suppress("DEPRECATION")
    private fun networkStatsBytes(c: Context): Long {
        return try {
            val nsm = c.getSystemService(Context.NETWORK_STATS_SERVICE)
                as android.app.usage.NetworkStatsManager
            val boot = System.currentTimeMillis() - SystemClock.elapsedRealtime()
            val bucket = nsm.querySummaryForDevice(
                ConnectivityManager.TYPE_MOBILE, null, boot, System.currentTimeMillis()
            )
            if (bucket == null) -1L else bucket.rxBytes + bucket.txBytes
        } catch (e: Exception) {
            -1L
        }
    }
}
