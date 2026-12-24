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

    private data class Target(val subId: Int, val operator: String, val label: String, val codes: List<String>)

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

        private val timeout = Runnable { nextCode() }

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
                        val op = arabicOperator(raw)
                        val slot = info.simSlotIndex + 1
                        list.add(Target(info.subscriptionId, op, "$op — شريحة $slot", codesFor(raw)))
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
                val op = arabicOperator(raw)
                list.add(Target(-1, op, op, codesFor(raw)))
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

        /**
         * أكواد الاستعلام لكل شبكة، بالترتيب. كلها مجانية.
         * لو الشبكة رجّعت «REQUESTED APPLICATION UNAVAILABLE» أو فشل، بنجرب اللي بعده.
         */
        private fun codesFor(raw: String): List<String> {
            val o = raw.lowercase()
            return when {
                o.contains("vodafone") || raw.contains("فودافون") ->
                    listOf("*225#", "*225*1#", "#0#", "*0#", "#100#", "*100#", "#888#", "*888#")
                o.contains("orange") || raw.contains("اورنج") ->
                    listOf("#0#", "*0#", "#100#", "*100#", "#16#", "*16#")
                o.contains("etisalat") || raw.contains("اتصالات") ->
                    listOf("#0#", "*0#", "#100#", "*100#", "#555#")
                else ->
                    listOf("#0#", "*0#", "#100#", "*100#")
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
            Store.setTarget(context, target.label)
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

        /** الكود الحالي مشي، نجرب الكود اللي بعده على نفس الشريحة. */
        private fun nextCode() {
            handler.removeCallbacks(timeout)
            val target = targets.getOrNull(index) ?: return
            step++
            if (step < target.codes.size) {
                handler.postDelayed(timeout, TIMEOUT_MS)
                send(target.codes[step])
            } else {
                nextTarget()
            }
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

                    // مفيش تاريخ ولا منيو مفهوم (زي REQUESTED APPLICATION UNAVAILABLE) → نجرب كود تاني
                    nextCode()
                }

                override fun onReceiveUssdResponseFailed(
                    telephonyManager: TelephonyManager?,
                    request: String?,
                    failureCode: Int
                ) {
                    Store.setLastError(context, "USSD error code $failureCode")
                    nextCode()
                }
            }

            try {
                tm.sendUssdRequest(code, callback, handler)
            } catch (e: SecurityException) {
                Store.setLastError(context, "SecurityException: ${e.message}")
                nextCode()
            } catch (e: Exception) {
                Store.setLastError(context, e.javaClass.simpleName + ": " + (e.message ?: ""))
                nextCode()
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
