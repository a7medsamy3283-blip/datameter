package eg.ahmed.datameter

import android.content.Context
import java.util.Date

/**
 * مواعيد تجديد الباقة لكل شريحة، بتتجاب أوتوماتيك من الشبكة عن طريق USSD
 * (التفاصيل في UssdRenewal) وبتتحفظ محليًا.
 *
 * - مفيش إنترنت، مفيش سيرفر، مفيش لينك خارجي، مفيش إدخال يدوي.
 * - المحاولة بتتكرر كل 24 ساعة لوحدها.
 * - لو شريحة معينة ردّت برد مش مفهوم، بيفضل عارض آخر تاريخ بتاعها ويحاول تاني بعدين.
 */
object Renewal {

    private const val DAY_MS = 24L * 60L * 60L * 1000L

    /** كل الخطوط اللي عندنا ميعاد ليها، مع تمرير التاريخ لقدام لو فات. */
    fun lines(c: Context): List<Store.Line> {
        val out = ArrayList<Store.Line>()
        for (line in Store.lines(c)) {
            val parsed = Dates.parseIso(line.date) ?: continue
            val rolled = Dates.rollForward(parsed)
            val iso = Dates.toIso(rolled)
            if (iso != line.date) Store.putLine(c, line.copy(date = iso))
            out.add(line.copy(date = iso))
        }
        return out
    }

    fun hasAny(c: Context): Boolean = lines(c).isNotEmpty()

    /** هل نسأل الشبكة تاني؟ كل 24 ساعة، أو كل ساعة لو لسه مفيش ولا تاريخ. */
    fun needsCheck(c: Context): Boolean {
        val last = Store.lastAttempt(c)
        if (last == 0L) return true
        val age = System.currentTimeMillis() - last
        return if (!hasAny(c)) age > 60L * 60L * 1000L else age > DAY_MS
    }

    fun markAttempt(c: Context) = Store.setLastAttempt(c, System.currentTimeMillis())

    fun saveLine(c: Context, subId: Int, operator: String, date: Date) {
        Store.putLine(c, Store.Line(subId, operator, Dates.toIso(date)))
    }
}
