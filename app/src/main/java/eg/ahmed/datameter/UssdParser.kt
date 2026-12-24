package eg.ahmed.datameter

import java.util.Calendar
import java.util.Date

/**
 * بيستخرج تاريخ التجديد من نص رد الشبكة.
 * بيتعامل مع: أرقام عربية/هندية، 28/12/2026 و 28-12 و 2026-12-28،
 * أسماء الشهور بالعربي والإنجليزي، وصيغة «باقي 4 أيام» / "4 days left".
 */
object UssdParser {

    private const val AR_DIGITS = "٠١٢٣٤٥٦٧٨٩"
    private const val FA_DIGITS = "۰۱۲۳۴۵۶۷۸۹"

    private val AR_MONTHS = listOf(
        "يناير", "فبراير", "مارس", "أبريل", "ابريل", "مايو", "يونيو",
        "يوليو", "أغسطس", "اغسطس", "سبتمبر", "أكتوبر", "اكتوبر", "نوفمبر", "ديسمبر"
    )

    private val EN_MONTHS = listOf(
        "january", "february", "march", "april", "may", "june",
        "july", "august", "september", "october", "november", "december"
    )

    fun normalize(raw: String): String {
        val sb = StringBuilder(raw.length)
        for (ch in raw) {
            val ar = AR_DIGITS.indexOf(ch)
            val fa = FA_DIGITS.indexOf(ch)
            when {
                ar >= 0 -> sb.append('0' + ar)
                fa >= 0 -> sb.append('0' + fa)
                else -> sb.append(ch)
            }
        }
        return sb.toString()
    }

    fun parseDate(raw: String?): Date? {
        if (raw.isNullOrBlank()) return null
        val text = normalize(raw)

        // لو الرسالة فيها كلمة تجديد/renew، بنبص حواليها الأول
        // عشان ملقفش تاريخ تاني زي صلاحية الرصيد
        val keyword = Regex("(تتجدد|هتتجدد|تجديد|التجديد|renew|Renewal|renewal)").find(text)
        if (keyword != null) {
            val start = (keyword.range.first - 80).coerceAtLeast(0)
            val end = (keyword.range.last + 120).coerceAtMost(text.length)
            val near = text.substring(start, end)
            relative(near)?.let { return it }
            absolute(near)?.let { return it }
            namedMonth(near)?.let { return it }
        }

        relative(text)?.let { return it }
        absolute(text)?.let { return it }
        namedMonth(text)?.let { return it }
        return null
    }

    /**
     * لو الرد منيو اختيارات، بيرجع رقم الاختيار اللي اسمه فيه «تجديد» أو "renew".
     * بيتعامل مع «1-الرصيد 2-التجديد» و «1. تاريخ التجديد» و «2) Renewal».
     */
    fun pickMenuOption(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val text = normalize(raw)
        val keywords = listOf("تجديد", "التجديد", "تاريخ", "renew")
        val optionRegex = Regex("(\\d{1,2})\\s*[)\\-.:]*\\s*([^\\d]{2,60})")
        for (match in optionRegex.findAll(text)) {
            val number = match.groupValues[1].toIntOrNull() ?: continue
            if (number !in 1..9) continue
            val label = match.groupValues[2].lowercase()
            if (keywords.any { label.contains(it) }) return number.toString()
        }
        return null
    }

    // «باقي 4 أيام» / "4 days remaining"
    private fun relative(text: String): Date? {
        val after = Regex("(باقي|متبقي|متبقى|فاضل|remaining)[^0-9]{0,12}(\\d{1,3})").find(text)
        if (after != null) {
            val n = after.groupValues[2].toIntOrNull() ?: return null
            if (n in 0..40) return addDays(n)
        }
        val before = Regex("(\\d{1,3})\\s*(?:days?|أيام|ايام|يوم)[^0-9]{0,14}(remaining|left|باقي|متبق|متبقى)").find(text)
        if (before != null) {
            val n = before.groupValues[1].toIntOrNull() ?: return null
            if (n in 0..40) return addDays(n)
        }
        return null
    }

    // 28/12/2026 · 28-12 · 2026-12-28
    private fun absolute(text: String): Date? {
        Regex("(\\d{4})[-/.](\\d{1,2})[-/.](\\d{1,2})").findAll(text).forEach { m ->
            build(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt(), true)
                ?.let { return it }
        }
        Regex("(\\d{1,2})[-/.](\\d{1,2})[-/.](\\d{4})").findAll(text).forEach { m ->
            build(m.groupValues[3].toInt(), m.groupValues[2].toInt(), m.groupValues[1].toInt(), true)
                ?.let { return it }
        }
        Regex("(\\d{1,2})[-/.](\\d{1,2})(?![0-9])").findAll(text).forEach { m ->
            build(0, m.groupValues[2].toInt(), m.groupValues[1].toInt(), false)
                ?.let { return it }
        }
        return null
    }

    // «28 ديسمبر 2026» / "28 December 2026"
    private fun namedMonth(text: String): Date? {
        val lower = text.lowercase()
        Regex("(\\d{1,2})\\s+([^\\s0-9]{3,12})\\s*(\\d{4})?").findAll(lower).forEach { m ->
            val day = m.groupValues[1].toIntOrNull() ?: return@forEach
            val word = m.groupValues[2].trim()
            val month = monthOf(word) ?: return@forEach
            val year = m.groupValues[3].toIntOrNull() ?: 0
            build(year, month, day, year > 0)?.let { return it }
        }
        return null
    }

    private fun monthOf(word: String): Int? {
        for (name in AR_MONTHS) if (word == name) return monthNumber(name)
        EN_MONTHS.forEachIndexed { idx, name ->
            if (word.length >= 3 && word.startsWith(name.take(3))) return idx + 1
        }
        return null
    }

    private fun monthNumber(arName: String): Int = when (arName) {
        "يناير" -> 1; "فبراير" -> 2; "مارس" -> 3; "أبريل", "ابريل" -> 4
        "مايو" -> 5; "يونيو" -> 6; "يوليو" -> 7; "أغسطس", "اغسطس" -> 8
        "سبتمبر" -> 9; "أكتوبر", "اكتوبر" -> 10; "نوفمبر" -> 11; else -> 12
    }

    /**
     * بيبني تاريخ ويقبله بس لو منطقي (يوم/شهر صح) ومش بعيد في الماضي.
     * لو السنة مش معروفة، بياخد السنة الحالية أو الجاية.
     */
    private fun build(year: Int, month: Int, day: Int, hasYear: Boolean): Date? {
        if (month !in 1..12 || day !in 1..31) return null
        val today = Calendar.getInstance()
        val cal = Calendar.getInstance()
        cal.clear()
        cal.set(if (year > 0) year else today.get(Calendar.YEAR), month - 1, day, 0, 0, 0)
        if (cal.get(Calendar.MONTH) != month - 1 || cal.get(Calendar.DAY_OF_MONTH) != day) return null

        val todayMidnight = Dates.today()
        val diffDays = Math.floorDiv(cal.timeInMillis - todayMidnight.time, 86_400_000L)

        if (!hasYear) {
            // تاريخ بدون سنة: لو فات أكتر من شهرين يبقى السنة الجاية
            if (diffDays < -60) cal.add(Calendar.YEAR, 1)
        }
        // ميعاد التجديد لازم يكون قدامنا (مسموح النهاردة أو امبارح)
        if (Math.floorDiv(cal.timeInMillis - todayMidnight.time, 86_400_000L) < -1) return null
        return cal.time
    }

    private fun addDays(n: Int): Date {
        val c = Calendar.getInstance()
        c.time = Dates.today()
        c.add(Calendar.DAY_OF_MONTH, n)
        return c.time
    }
}
