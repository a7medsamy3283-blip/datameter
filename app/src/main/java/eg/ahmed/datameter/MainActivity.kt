package eg.ahmed.datameter

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : Activity() {

    private lateinit var linesContainer: LinearLayout
    private lateinit var countersContainer: LinearLayout
    private lateinit var tvRaw: TextView
    private lateinit var tvReset: TextView
    private lateinit var tvTarget: TextView
    private lateinit var tvCounter: TextView
    private lateinit var btnUsage: Button
    private lateinit var tvError: TextView
    private var checking = false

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

        linesContainer = findViewById(R.id.linesContainer)
        countersContainer = findViewById(R.id.countersContainer)
        tvRaw = findViewById(R.id.tvRaw)
        tvReset = findViewById(R.id.tvReset)
        tvTarget = findViewById(R.id.tvTarget)
        tvCounter = findViewById(R.id.tvCounter)
        btnUsage = findViewById(R.id.btnUsage)
        btnUsage.setOnClickListener {
            try {
                startActivity(android.content.Intent(android.provider.Settings.ACTION_USAGE_ACCESS_SETTINGS))
            } catch (e: Exception) {
                // مفيش شاشة استخدام بيانات على الجهاز
            }
        }
        tvError = findViewById(R.id.tvError)
        val btnSessions = findViewById<Button>(R.id.btnSessions)
        val btnRetry = findViewById<Button>(R.id.btnRetry)

        btnSessions.setOnClickListener { showSessions() }
        btnRetry.setOnClickListener {
            if (!canCall()) {
                askPermissions()
            } else {
                checking = true
                render()
                UssdRenewal.start(this) {
                    runOnUiThread {
                        checking = false
                        render()
                    }
                }
            }
        }

        MeterService.start(this)
        askPermissions()
        checkRenewal()
        render()
    }

    override fun onResume() {
        super.onResume()
        handler.post(refresh)
        handler.post(refreshDay)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(refresh)
        handler.removeCallbacks(refreshDay)
    }

    /** استهلاك النهاردة: بنقراه من النظام في ثريد، وكل دقيقة طول ما الشاشة مفتوحة. */
    private val refreshDay = object : Runnable {
        override fun run() {
            Thread {
                DailyUsage.refresh(this@MainActivity)
                runOnUiThread { render() }
            }.start()
            handler.postDelayed(this, 60_000L)
        }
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

    /** صلاحية المكالمات (لكود USSD) وقراءة بيانات الخط (لمعرفة الشرائح). */
    private fun askPermissions() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
        val wanted = arrayOf(Manifest.permission.CALL_PHONE, Manifest.permission.READ_PHONE_STATE)
        val missing = wanted.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) requestPermissions(missing.toTypedArray(), 100)
    }

    private fun canCall(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.M ||
            checkSelfPermission(Manifest.permission.CALL_PHONE) == PackageManager.PERMISSION_GRANTED

    /** لو عدّى 24 ساعة (أو لسه مفيش ولا تاريخ) بنسأل كل شريحة بنفسنا. */
    private fun checkRenewal() {
        if (!canCall()) return
        if (!Renewal.needsCheck(this)) return
        checking = true
        UssdRenewal.start(this) {
            runOnUiThread {
                checking = false
                render()
            }
        }
    }

    private fun render() {
        val lines = Renewal.lines(this)
        linesContainer.removeAllViews()

        if (lines.isEmpty()) {
            val message = when {
                !canCall() -> getString(R.string.renewal_need_permission)
                checking -> getString(R.string.renewal_fetching)
                else -> getString(R.string.renewal_unknown)
            }
            linesContainer.addView(textView(message, 18f, Color.parseColor("#5A5A5A"), false))
        } else {
            for (line in lines) {
                linesContainer.addView(lineBlock(line))
            }
        }

        renderCounters()
        tvReset.text = if (!Traffic.hasUsageAccess(this) && Traffic.source(this) == Traffic.SRC_NONE) {
            getString(R.string.day_na)
        } else {
            getString(R.string.day_reset, DailyUsage.timeLeft())
        }
        tvCounter.text = when (source) {
            Traffic.SRC_TRAFFIC_STATS -> getString(R.string.counter_traffic)
            Traffic.SRC_NETWORK_STATS -> getString(R.string.counter_netstats)
            else -> getString(R.string.counter_none)
        }
        btnUsage.visibility =
            if (source == Traffic.SRC_NONE) android.view.View.VISIBLE else android.view.View.GONE

        val target = Store.target(this)
        tvTarget.text = if (target.isBlank()) "" else getString(R.string.target_label, target)

        val raw = Store.lastRaw(this)
        tvRaw.text = if (raw.isBlank()) "" else getString(R.string.raw_label, raw)
        tvError.text = Store.lastError(this)
    }

    /** تلات عدادات: واي فاي + شريحة لكل خط. */
    private fun renderCounters() {
        val entries = DailyUsage.cached(this)
        countersContainer.removeAllViews()
        if (entries.isEmpty()) {
            countersContainer.addView(textView(getString(R.string.session_na), 13f, Color.parseColor("#8A8A8A"), false))
            return
        }
        for (entry in entries) {
            val column = LinearLayout(this)
            column.orientation = LinearLayout.VERTICAL
            column.gravity = Gravity.CENTER_HORIZONTAL
            val params = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            params.setMargins(dp(3), 0, dp(3), 0)
            column.layoutParams = params

            column.addView(textView(entry.label, 11f, Color.parseColor("#6B6B6B"), false))
            column.addView(textView(DailyUsage.format(entry.bytes), 17f, Color.parseColor("#111111"), true))
            countersContainer.addView(column)
        }
    }

    private fun lineBlock(line: Store.Line): LinearLayout {
        val block = LinearLayout(this)
        block.orientation = LinearLayout.VERTICAL
        block.gravity = Gravity.CENTER_HORIZONTAL
        val params = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        params.bottomMargin = dp(14)
        block.layoutParams = params

        block.addView(
            textView(line.operator, 14f, Color.parseColor("#8A8A8A"), false)
        )

        val date = Dates.parseIso(line.date)
        if (date == null) {
            block.addView(textView(getString(R.string.renewal_unknown), 16f, Color.parseColor("#5A5A5A"), false))
            return block
        }

        block.addView(
            textView(getString(R.string.renewal_line, Dates.arabicDayMonth(date)), 18f, Color.parseColor("#5A5A5A"), false)
        )

        val days = Dates.daysLeft(date)
        val daysText = when {
            days > 10 -> getString(R.string.days_many, days)
            days >= 3 -> getString(R.string.days_few, days)
            days == 2 -> getString(R.string.days_two)
            days == 1 -> getString(R.string.days_one)
            days == 0 -> getString(R.string.days_today)
            else -> getString(R.string.days_past)
        }
        block.addView(textView(daysText, 34f, Color.parseColor("#0B6E4F"), true))
        return block
    }

    private fun textView(text: String, sizeSp: Float, color: Int, bold: Boolean): TextView {
        val view = TextView(this)
        view.text = text
        view.setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        view.setTextColor(color)
        view.gravity = Gravity.CENTER
        view.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        if (bold) view.setTypeface(null, android.graphics.Typeface.BOLD)
        return view
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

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
