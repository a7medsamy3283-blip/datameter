package eg.ahmed.datameter

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.TrafficStats
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Settings

/**
 * خدمة foreground: بتراقب الداتا وهي فاتحة، بتسجّل الجلسة، وبتحدّث ميعاد التجديد مرة في اليوم.
 * الشاشة ممكن تكون مقفولة، الخدمة شغالة.
 */
class MeterService : Service() {

    private val handler = Handler(Looper.getMainLooper())
    private var cm: ConnectivityManager? = null
    private var callback: ConnectivityManager.NetworkCallback? = null
    private var offScheduled = false

    private val tick = object : Runnable {
        override fun run() {
            onTick()
            handler.postDelayed(this, TICK_MS)
        }
    }

    private val endRunnable = Runnable {
        offScheduled = false
        if (!mobileDataOn()) endSession()
    }

    override fun onCreate() {
        super.onCreate()
        startForeground(NOTIF_ID, buildNotification())
        handleReboot()
        cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        registerCallback()
        if (mobileDataOn()) startSession()
        handler.post(tick)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // لو النظام رجّع الخدمة بعد ما قتلها
        handleReboot()
        if (mobileDataOn()) startSession()
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        callback?.let { cb -> try { cm?.unregisterNetworkCallback(cb) } catch (e: Exception) { } }
        super.onDestroy()
    }

    // ---------- مراقبة الشبكة ----------

    private fun registerCallback() {
        val manager = cm ?: return
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_CELLULAR)
            .build()
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                handler.post {
                    if (mobileDataOn()) {
                        offScheduled = false
                        handler.removeCallbacks(endRunnable)
                        startSession()
                    }
                }
            }

            override fun onLost(network: Network) {
                handler.post {
                    if (mobileDataOn()) {
                        // ممكن تكون لحظة شبكة ضعيفة، بنستنى شوية قبل ما نقفل
                        if (!offScheduled) {
                            offScheduled = true
                            handler.postDelayed(endRunnable, GRACE_MS)
                        }
                    } else {
                        endSession()
                    }
                }
            }
        }
        callback = cb
        try {
            manager.registerNetworkCallback(request, cb)
        } catch (e: Exception) {
            // لو مش مسموح، الـ tick هيكمّل الشغل
        }
    }

    private fun cellularUp(): Boolean {
        val manager = cm ?: return false
        val net = manager.activeNetwork ?: return false
        val caps = manager.getNetworkCapabilities(net) ?: return false
        return caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)
    }

    private fun mobileDataOn(): Boolean {
        // الأفضل: حالة الداتا من الشبكة نفسها
        try {
            val tm = getSystemService(Context.TELEPHONY_SERVICE) as android.telephony.TelephonyManager
            val state = tm.dataState
            if (state == android.telephony.TelephonyManager.DATA_CONNECTED) return true
            if (state == android.telephony.TelephonyManager.DATA_DISCONNECTED) return false
        } catch (e: Exception) {
            // نكمل بالطريقة التانية
        }
        return try {
            Settings.Global.getInt(contentResolver, "mobile_data") == 1
        } catch (e: Exception) {
            true
        }
    }

    // ---------- عدّاد البايت ----------

    private fun mobileBytes(): Long = Traffic.mobileBytes(this)

    private fun startSession() {
        val open = Store.openStart(this)
        if (open != null) {
            if (Store.openBoot(this) != Store.bootId()) {
                // التليفون اتقفل وهو شغال: نقفل القديمة ونبدأ واحدة جديدة
                Store.closeSession(this, Store.openLast(this), Store.openLastTs(this))
            } else {
                return
            }
        }
        val base = mobileBytes()
        if (base < 0) return
        Store.beginSession(this, base, Store.bootId())
        updateNotification()
    }

    private fun endSession() {
        if (Store.openStart(this) == null) return
        val now = mobileBytes()
        val last = if (now >= 0) now else Store.openLast(this)
        Store.closeSession(this, last, System.currentTimeMillis())
        updateNotification()
    }

    private fun handleReboot() {
        if (Store.openStart(this) == null) return
        if (Store.openBoot(this) != Store.bootId()) {
            Store.closeSession(this, Store.openLast(this), Store.openLastTs(this))
        }
    }

    // ---------- الشغل الدوري ----------

    private fun onTick() {
        handleReboot()

        val open = Store.openStart(this)
        if (open != null) {
            if (!mobileDataOn()) {
                endSession()
            } else {
                val now = mobileBytes()
                if (now >= 0) Store.updateOpen(this, now)
                updateNotification()
            }
        } else if (mobileDataOn()) {
            startSession()
        }

        // استهلاك النهاردة من عدّاد النظام
        DailyUsage.refresh(this)

        // كل 24 ساعة: بنسأل الشبكة بنفسنا عن ميعاد التجديد (USSD)
        if (Renewal.needsCheck(this)) {
            UssdRenewal.start(this) { updateNotification() }
        }
    }

    // ---------- الإشعار ----------

    private fun buildNotification(): Notification {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notif_channel),
                NotificationManager.IMPORTANCE_MIN
            )
            channel.setShowBadge(false)
            manager.createNotificationChannel(channel)
        }

        val openIntent = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(this, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }

        return builder
            .setContentTitle(getString(R.string.notif_title))
            .setContentText(sessionText())
            .setSmallIcon(R.drawable.ic_stat)
            .setOngoing(true)
            .setContentIntent(openIntent)
            .build()
    }

    private fun sessionText(): String {
        val bytes = Store.currentSessionBytes(this) ?: 0L
        return getString(R.string.mb, formatMb(bytes))
    }

    private fun updateNotification() {
        try {
            val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            manager.notify(NOTIF_ID, buildNotification())
        } catch (e: Exception) {
            // مفيش مشكلة، الشاشة بتقرأ من التخزين على طول
        }
    }

    private fun formatMb(bytes: Long): String =
        String.format(java.util.Locale.US, "%.1f", bytes / 1048576.0)

    companion object {
        private const val CHANNEL_ID = "meter"
        private const val NOTIF_ID = 42
        private const val TICK_MS = 60_000L
        private const val GRACE_MS = 45_000L

        fun start(context: Context) {
            val intent = Intent(context, MeterService::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }
    }
}
