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
 * بيسأل كل شريحة لوحدها بكود الشبكة (USSD) ويقرا الرد — من غير أي تدخل من المستخدم.
 *
 * - أورنج: #0#   |   فودافون: *225# (وبعدها 1 لو لزم)
 * - لو الرد منيو اختيارات، بيدور على الاختيار اللي اسمه فيه «تجديد» أو "renew"
 *   ويبعت رقمه، ويكمّل لحد 3 خطوات.
 * - لو فيه خطين، بيسأل الأول وبعدين التاني ويحفظ تاريخ كل واحد باسم شبكته.
 * - بيحفظ آخر نص رد خام وآخر كود خطأ عشان يظهروا على الشاشة.
 */
object UssdRenewal {

    private const val TIMEOUT_MS = 25_000L
    private const val MAX_MENU_STEPS = 3

    fun start(context: Context, onDone: ((Boolean) -> Unit)? = null) {
        val ctx = context.applicationContext
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            Renewal.markAttempt(ctx)
            Store.setLastError(ctx, "USSD needs Android 8+")
            onDone?.invoke(false)
            return
        }
        if (ctx.checkSelfPermission(Manifest.permission.CALL_PHONE) != PackageManager.PERMISSION_GRANTED) {
            Store.setLastError(ctx, "CALL_PHONE not granted")
            onDone?.invoke(false)
            return
        }
        Checker(ctx, onDone).run()
    }

    private data class Target(val subId: Int, val operator: String, val codes: List<String>)

    private class Checker(
        private val context: Context,
        private val onDone: ((Boolean) -> Unit)?
    ) {
        private val handler = Handler(Looper.getMainLooper())
        private var targets: List<Target> = emptyList()
        private var index = 0
        private var step = 0
        private var menuSteps = 0
        private var anySuccess = false
        private var finished = false
        private var manager: TelephonyManager? = null

        private val timeout = Runnable { nextTarget() }

        fun run() {
            Renewal.markAttempt(context)
            Store.setLastError(context, "")
            targets = buildTargets()
            if (targets.isEmpty()) {
                Store.setLastError(context, "no SIM found")
                finish()
                return
            }
            index = 0
            beginTarget()
        }

        /** شريحة لكل خط في التليفون، ولو مفيش معلومات بنستخدم الشريحة الافتراضية. */
        private fun buildTargets(): List<Target> {
            val list = ArrayList<Target>()
            try {
                val sm = context.getSystemService(Context.TELEPHONY_SUBSCRIPTION_SERVICE) as SubscriptionManager
                val subs = sm.activeSubscriptionInfoList
                if (subs != null) {
                    for (info in subs) {
                        val raw = (info.carrierName?.toString() ?: "").ifBlank {
                            info.displayName?.toString() ?: ""
                        }
                        list.add(Target(info.subscriptionId, arabicOperator(raw), codesFor(raw)))
                    }
                }
            } catch (e: Exception) {
                // من غير صلاحية قراءة الخطوط، بنكمل بالشريحة الافتراضية
            }
            if (list.isEmpty()) {
                val raw = try {
                    (context.getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager)
                        .networkOperatorName ?: ""
                } catch (e: Exception) {
                    ""
                }
                list.add(Target(-1, arabicOperator(raw), codesFor(raw)))
            }
            return list
        }

        private fun arabicOperator(raw: String): String {
            val o = raw.lowercase()
            return when {
                o.contains("orange") || raw.contains("اورنج") -> "أورنج"
                o.contains("vodafone") || raw.contains("فودافون") -> "فودافون"
                o.contains("etisalat") || raw.contains("اتصالات") -> "اتصالات"
                o == "we" || o.contains("telecom egypt") -> "WE"
                raw.isBlank() -> "الخط"
                else -> raw
            }
        }

        private fun codesFor(raw: String): List<String> {
            val o = raw.lowercase()
            return when {
                o.contains("vodafone") || raw.contains("فودافون") -> listOf("*225#", "1")
                else -> listOf("#0#")
            }
        }

        private fun beginTarget() {
            if (index >= targets.size) {
                finish()
                return
            }
            val target = targets[index]
            step = 0
            menuSteps = 0
            manager = try {
                val base = context.getSystemService(Context.TELEPHONY_SERVICE) as TelephonyManager
                if (target.subId >= 0) base.createForSubscriptionId(target.subId) else base
            } catch (e: Exception) {
                null
            }
            if (manager == null) {
                nextTarget()
                return
            }
            handler.removeCallbacks(timeout)
            handler.postDelayed(timeout, TIMEOUT_MS)
            send(target.codes[0])
        }

        private fun nextTarget() {
            handler.removeCallbacks(timeout)
            index++
            beginTarget()
        }

        private fun send(code: String) {
            if (finished) return
            val target = targets.getOrNull(index) ?: return
            val tm = manager ?: return
            val operatorName = target.operator
            val subId = target.subId

            val callback = object : TelephonyManager.UssdResponseCallback() {
                override fun onReceiveUssdResponse(
                    telephonyManager: TelephonyManager?,
                    request: String?,
                    response: CharSequence?
                ) {
                    if (finished) return
                    val text = response?.toString() ?: ""
                    Store.setLastRaw(context, if (text.isBlank()) "(رد فاضي)" else text)

                    val date = UssdParser.parseDate(text)
                    if (date != null) {
                        Renewal.saveLine(context, subId, operatorName, date)
                        anySuccess = true
                        nextTarget()
                        return
                    }

                    // منيو اختيارات؟ نبعت رقم الاختيار اللي فيه «تجديد»
                    if (menuSteps < MAX_MENU_STEPS) {
                        val option = UssdParser.pickMenuOption(text)
                        if (option != null) {
                            menuSteps++
                            step++
                            send(option)
                            return
                        }
                    }

                    // وإلا نكمّل بخطوات الكود المعروفة (زي فودافون *225# ثم 1)
                    if (step + 1 < target.codes.size) {
                        step++
                        send(target.codes[step])
                    } else {
                        nextTarget()
                    }
                }

                override fun onReceiveUssdResponseFailed(
                    telephonyManager: TelephonyManager?,
                    request: String?,
                    failureCode: Int
                ) {
                    Store.setLastError(context, "USSD error code $failureCode")
                    nextTarget()
                }
            }

            try {
                tm.sendUssdRequest(code, callback, handler)
            } catch (e: SecurityException) {
                Store.setLastError(context, "SecurityException: ${e.message}")
                nextTarget()
            } catch (e: Exception) {
                Store.setLastError(context, e.javaClass.simpleName + ": " + (e.message ?: ""))
                nextTarget()
            }
        }

        private fun finish() {
            if (finished) return
            finished = true
            handler.removeCallbacks(timeout)
            onDone?.invoke(anySuccess)
        }
    }
}
