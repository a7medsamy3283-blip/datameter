package eg.ahmed.datameter

import android.content.Context
import java.util.Date

/**
 * ميعاد تجديد الباقة بيتجاب أوتوماتيك من الشبكة عن طريق كود USSD
 * (التفاصيل في UssdRenewal)، وبيتحفظ محليًا هنا.
 *
 * - مفيش إنترنت، مفيش سيرفر، مفيش لينك خارجي، مفيش إدخال يدوي.
 * - المحاولة بتتكرر كل 24 ساعة لوحدها.
 * - لو الرد مش مفهوم، التطبيق بيفضل عارض آخر تاريخ معروف ويحاول تاني بعدين.
 */
object Renewal {

    private const val DAY_MS = 24L * 60L * 60L * 1000L

    /** آخر تاريخ محفوظ (بعد تمريره لقدام لو فات). */
    fun cachedDate(c: Context): Date? {
        val raw = Store.renewDate(c) ?: return null
        val date = Dates.parseIso(raw) ?: return null
        val rolled = Dates.rollForward(date)
        if (rolled.time != date.time) {
            Store.setRenewal(c, Dates.toIso(rolled), Store.renewOperator(c) ?: "")
        }
        return rolled
    }

    fun cachedOperator(c: Context): String? = Store.renewOperator(c)

    /** هل نطلب من الشبكة تاني؟ كل 24 ساعة، أو بعد ساعة لو مفيش تاريخ خالص. */
    fun needsCheck(c: Context): Boolean {
        val last = Store.lastAttempt(c)
        if (last == 0L) return true
        val age = System.currentTimeMillis() - last
        return if (cachedDate(c) == null) age > 60L * 60L * 1000L else age > DAY_MS
    }

    fun markAttempt(c: Context) = Store.setLastAttempt(c, System.currentTimeMillis())

    fun saveSuccess(c: Context, date: Date, operator: String?) {
        Store.setRenewal(c, Dates.toIso(date), operator ?: "")
        Store.setLastSuccess(c, System.currentTimeMillis())
    }
}
