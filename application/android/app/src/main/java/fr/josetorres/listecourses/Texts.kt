package fr.josetorres.listecourses

import java.security.MessageDigest
import java.text.Normalizer
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

private val SPACES = Regex("""\s+""")
private val MARKS = Regex("""\p{Mn}+""")
private val NUMBER = Regex("""^\d{1,6}""")

/** Sans accents ni majuscules, pour chercher et comparer. */
fun plain(text: String): String {
    val letters = text.lowercase().replace("œ", "oe").replace("æ", "ae")
    return Normalizer.normalize(letters, Normalizer.Form.NFKD).replace(MARKS, "").trim().replace(SPACES, " ")
}

/** Une phrase dictée devient un nom d'article : « lait demi-écrémé. » donne « Lait demi-écrémé ». */
fun dictated(text: String): String =
    text.trim().trimEnd('.', '!', '?', ',', ';', ' ').replace(SPACES, " ").replaceFirstChar { it.titlecase(Locale.FRENCH) }.take(MAX_ITEM).trim()

/** Un de plus (ART-3) : rien devient « 2 », « 2 L » devient « 3 L », « un peu » devient « un peu + 1 ». */
fun oneMore(quantity: String?): String {
    if (quantity.isNullOrBlank()) return "2"
    val number = NUMBER.find(quantity)?.value ?: return "$quantity + 1".takeIf { it.length <= MAX_QUANTITY } ?: quantity
    return quantity.replaceFirst(number, (number.toInt() + 1).toString()).take(MAX_QUANTITY)
}

fun sha256(text: String): String =
    MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

private fun pattern(text: String) = DateTimeFormatter.ofPattern(text, Locale.ROOT)
private val HOUR = pattern("HH:mm")
private val DAY = pattern("d MMMM")
private val DAY_YEAR = pattern("d MMMM yyyy")
private val MONTH = pattern("MMMM yyyy")

/** « 14:32 » aujourd'hui, « 24 décembre à 14:32 » avant, avec l'année si ce n'est pas la nôtre. */
fun moment(millis: Long, locale: Locale, today: LocalDate = LocalDate.now(), zone: ZoneId = ZoneId.systemDefault()): String {
    val at = Instant.ofEpochMilli(millis).atZone(zone)
    val hour = at.format(HOUR)
    return if (at.toLocalDate() == today) hour else "${day(millis, locale, today, zone)} ${if (locale.language == "en") "at" else "à"} $hour"
}

fun day(millis: Long, locale: Locale, today: LocalDate = LocalDate.now(), zone: ZoneId = ZoneId.systemDefault()): String {
    val date = Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()
    return date.format((if (date.year == today.year) DAY else DAY_YEAR).withLocale(locale))
}

fun month(millis: Long, locale: Locale, zone: ZoneId = ZoneId.systemDefault()): String =
    YearMonth.from(Instant.ofEpochMilli(millis).atZone(zone)).format(MONTH.withLocale(locale)).replaceFirstChar { it.titlecase(locale) }
