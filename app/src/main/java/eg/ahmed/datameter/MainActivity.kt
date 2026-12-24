package eg.ahmed.datameter

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.widget.Button
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {

    private lateinit var tvRenewalLine: TextView
    private lateinit var tvDays: TextView
    private lateinit var tvOperator: TextView
    private lateinit var tvSession: TextView

    private val handler = Handler(Looper.getMainLooper())
    private val refresh = object : Runnable {
        override fun run() {
            render()
            handler.postDelayed(this, 3_000L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        tvRenewalLine = findViewById(R.id.tvRenewalLine)
        tvDays = findViewById(R.id.tvDays)
        tvOperator = findViewById(R.id.tvOperator)
        tvSession = findViewById(R.id.tvSession)
        val btnSessions = findViewById<Button>(R.id.btnSessions)

        btnSessions.setOnClickListener { showSessions() }

        MeterService.start(this)
        askPermissions()
        checkRenewal()
        render()
    }

    override fun onResume() {
        super.onResume()
        handler.post(refresh)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(refresh)
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        checkRenewal()
        render()
    }

    /** صلاحية المكالمات (لكود USSD) وقراءة بيانات الخط (لمعرفة الشريحة). */
    private fun askPermissions() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
        val wanted = arrayOf(Manifest.permission.CALL_PHONE, Manifest.permission.READ_PHONE_STATE)
        val missing = wanted.filter {
            checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) requestPermissions(missing.toTypedArray(), 100)
    }

    private fun canCall(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.M ||
            checkSelfPermission(Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED

    /** لو عدّى 24 ساعة (أو لسه مفيش تاريخ) بنسأل الشبكة بنفسنا. */
    private fun checkRenewal() {
        if (!canCall()) return
        if (!Renewal.needsCheck(this)) return
        UssdRenewal.start(this) { runOnUiThread { render() } }
    }

    private fun render() {
        val date = Renewal.cachedDate(this)

        if (date == null) {
            tvRenewalLine.setText(
                if (canCall()) R.string.renewal_fetching else R.string.renewal_need_permission
            )
            tvDays.text = ""
            tvOperator.text = ""
        } else {
            tvRenewalLine.text = getString(R.string.renewal_line, Dates.arabicDayMonth(date))
            val days = Dates.daysLeft(date)
            tvDays.text = when {
                days > 10 -> getString(R.string.days_many, days)
                days >= 3 -> getString(R.string.days_few, days)
                days == 2 -> getString(R.string.days_two)
                days == 1 -> getString(R.string.days_one)
                days == 0 -> getString(R.string.days_today)
                else -> getString(R.string.days_past)
            }
            tvOperator.text = Renewal.cachedOperator(this) ?: ""
        }

        val bytes = Store.currentSessionBytes(this) ?: 0L
        tvSession.text = getString(R.string.mb, formatMb(bytes))
    }

    private fun showSessions() {
        val list = Store.sessions(this).take(5)
        val body = if (list.isEmpty()) {
            getString(R.string.sessions_empty)
        } else {
            val day = SimpleDateFormat("dd/MM", Locale.US)
            val time = SimpleDateFormat("HH:mm", Locale.US)
            list.joinToString("\n\n") { s ->
                val from = day.format(Date(s.start)) + "  " + time.format(Date(s.start))
                val to = if (s.end > 0) time.format(Date(s.end)) else "—"
                "$from ← $to\n${formatMb(s.bytes)} ميجا"
            }
        }

        AlertDialog.Builder(this)
            .setTitle(R.string.sessions_title)
            .setMessage(body)
            .setPositiveButton(R.string.sessions_close, null)
            .show()
    }

    private fun formatMb(bytes: Long): String =
        String.format(Locale.US, "%.1f", bytes / 1048576.0)
}
