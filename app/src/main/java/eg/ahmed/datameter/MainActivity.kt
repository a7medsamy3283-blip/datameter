package eg.ahmed.datameter

import android.app.Activity
import android.app.AlertDialog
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

        // أول ما التطبيق يفتح: نقرأ الملف، ولو النت قطع بنعرض آخر نسخة محفوظة
        Renewal.fetchAsync(this) { runOnUiThread { render() } }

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

    private fun render() {
        val iso = Renewal.cached(this)
        val date = Dates.parseIso(iso)

        if (date == null) {
            tvRenewalLine.setText(R.string.renewal_unknown)
            tvDays.text = ""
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
        }

        tvOperator.text = Renewal.cachedOperator(this) ?: ""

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
