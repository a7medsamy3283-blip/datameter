package eg.ahmed.datameter

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

object Dates {

    private val MONTHS = arrayOf(
        "يناير", "فبراير", "مارس", "أبريل", "مايو", "يونيو",
        "يوليو", "أغسطس", "سبتمبر", "أكتوبر", "نوفمبر", "ديسمبر"
    )

    private fun iso() = SimpleDateFormat("yyyy-MM-dd", Locale.US)

    fun parseIso(s: String?): Date? = try {
        if (s.isNullOrBlank()) null else iso().parse(s.trim())
    } catch (e: Exception) {
        null
    }

    fun toIso(d: Date): String = iso().format(d)

    fun today(): Date {
        val c = Calendar.getInstance()
        c.set(Calendar.HOUR_OF_DAY, 0)
        c.set(Calendar.MINUTE, 0)
        c.set(Calendar.SECOND, 0)
        c.set(Calendar.MILLISECOND, 0)
        return c.time
    }

    /** بتقدّم الميعاد شهر كل مرة لحد ما يبقى في المستقبل أو النهاردة. */
    fun rollForward(date: Date): Date {
        val c = Calendar.getInstance()
        c.time = date
        val t = today()
        var guard = 0
        while (c.time.before(t) && guard < 36) {
            c.add(Calendar.MONTH, 1)
            guard++
        }
        return c.time
    }

    fun daysLeft(date: Date): Int =
        Math.floorDiv(date.time - today().time, 86400000L).toInt()

    fun arabicDayMonth(d: Date): String {
        val c = Calendar.getInstance()
        c.time = d
        return "${c.get(Calendar.DAY_OF_MONTH)} ${MONTHS[c.get(Calendar.MONTH)]}"
    }
}
