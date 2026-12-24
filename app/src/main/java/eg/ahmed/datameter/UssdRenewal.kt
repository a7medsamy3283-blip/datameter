package eg.ahmed.datameter

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager

/**
 * بيبعت كود الشبكة بنفسه (USSD) ويقرا الرد، من غير أي تدخل من المستخدم.
 *
 * - أورنج: #0#   |   فودافون: *225# وبعدها 1
 * - بيختار الشريحة الصح لو التليفون فيه خطين (بالـ subscriptionId).
 * - لو الرد فيه تاريخ تجديد → بيتحفظ. لو الرد منيو → بيبعت الاختيار اللي بعده.
 * - لو الشبكة رفضت أو التليفون منع الطلب، بيرجع false والتطبيق يفضل على آخر تاريخ معروف.
 */
object UssdRenewal {

    private const val TIMEOUT_MS = 40_000L

    fun start(context: Context, onDone: ((Boolean) -> Unit)? = null) {
        val ctx = context.applicationContext
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            Renewal.markAttempt(ctx)
            onDone?.invoke(false)
            return
        }
        if (ctx.checkSelfPermission(Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED) {
            // من غير صلاحية المكالمات مفيش USSD
            onDone?.invoke(false)
            return
        }
        Checker(ctx, onDone).run()
    }

    private class Checker(
        private val context: Context,
        private val onDone: ((Boolean) -> Unit)?
    ) {
        private val handler = Handler(Looper.getMainLooper())
        private var finished = false
        private var step = 0
        private var codes: List<String> = emptyList()
        private var operatorName: String = ""
        private var tm: TelephonyManager? = null

        private val timeout = Runnable { finish(false) }

        fun run() {
            Renewal.markAttempt(context)
            val target = pickSubscription()
            operatorName = target.second
            codes = codesFor(operatorName)
            tm = if (target.first >= 0) {
                val base = context.getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager
                base.createForSubscriptionId(target.first)
            } else {
                context.getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager
            }
            handler.postDelayed(timeout, TIMEOUT_MS)
            sendNext()
        }

        /** بيرجع (subscriptionId, اسم الشبكة) — أول شريحة أورنج، وإلا فودافون، وإلا الأولى. */
        private fun pickSubscription(): Pair<Int, String> {
            var firstId = -1
            var firstCarrier = ""
            var vodafoneId = -1
            try {
                val sm = context.getSystemService(Context.TELEPHONY_SUBSCRIPTION_SERVICE) as SubscriptionManager
                val list = sm.activeSubscriptionInfoList
                if (list != null) {
                    for (info in list) {
                        val carrier = (info.carrierName?.toString() ?: "").trim()
                        val display = (info.displayName?.toString() ?: "").trim()
                        val hay = "$carrier $display".lowercase()
                        if (firstId < 0) {
                            firstId = info.subscriptionId
                            firstCarrier = carrier
                        }
                        if (hay.contains("orange") || hay.contains("اورنج")) return info.subscriptionId to "Orange"
                        if (vodafoneId < 0 && (hay.contains("vodafone") || hay.contains("فودافون"))) {
                            vodafoneId = info.subscriptionId
                            operatorName = "Vodafone"
                        }
                    }
                }
            } catch (e: Exception) {
                // من غير صلاحية قراءة بيانات الخط، بنكمل بالشريحة الافتراضية
            }
            if (vodafoneId >= 0) return vodafoneId to "Vodafone"
            if (firstId >= 0) return firstId to firstCarrier

            // آخر محاولة: اسم الشبكة من الـ TelephonyManager
            val guess = try {
                val t = context.getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager
                (t.networkOperatorName ?: t.simOperatorName ?: "").trim()
            } catch (e: Exception) {
                ""
            }
            return -1 to guess
        }

        private fun codesFor(operator: String): List<String> {
            val o = operator.lowercase()
            return when {
                o.contains("vodafone") || o.contains("فودافون") -> listOf("*225#", "1")
                o.contains("orange") || o.contains("اورنج") -> listOf("#0#")
                else -> listOf("#0#")
            }
        }

        private fun sendNext() {
            if (finished) return
            if (step >= codes.size) {
                finish(false)
                return
            }
            val code = codes[step]
            val manager = tm
            if (manager == null) {
                finish(false)
                return
            }

            val callback = object : TelephonyManager.UssdResponseCallback() {
                override fun onReceiveUssdResponse(
                    telephonyManager: TelephonyManager?,
                    request: String?,
                    response: CharSequence?
                ) {
                    val text = response?.toString() ?: ""
                    val date = UssdParser.parseDate(text)
                    if (date != null) {
                        Renewal.saveSuccess(context, date, operatorName.ifBlank { null })
                        finish(true)
                    } else if (step + 1 < codes.size) {
                        // الرد منيو (زي فودافون *225#) → بنبعت الاختيار اللي بعده
                        step++
                        sendNext()
                    } else {
                        finish(false)
                    }
                }

                override fun onReceiveUssdResponseFailed(
                    telephonyManager: TelephonyManager?,
                    request: String?,
                    failureCode: Int
                ) {
                    finish(false)
                }
            }

            try {
                manager.sendUssdRequest(code, callback, handler)
            } catch (e: SecurityException) {
                finish(false)
            } catch (e: Exception) {
                finish(false)
            }
        }

        private fun finish(ok: Boolean) {
            if (finished) return
            finished = true
            handler.removeCallbacks(timeout)
            onDone?.invoke(ok)
        }
    }
}
