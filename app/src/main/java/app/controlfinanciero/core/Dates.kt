package app.controlfinanciero.core

import java.text.Normalizer
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

object Dates {
    val locale: Locale = Locale.forLanguageTag("es-PE")

    private val dayFormat = DateTimeFormatter.ofPattern("EEEE d 'de' MMMM", locale)
    private val shortFormat = DateTimeFormatter.ofPattern("d MMM", locale)
    private val monthFormat = DateTimeFormatter.ofPattern("MMMM yyyy", locale)
    private val monthShortFormat = DateTimeFormatter.ofPattern("MMM", locale)

    fun zone(): ZoneId = ZoneId.systemDefault()

    fun toDate(millis: Long, zone: ZoneId = zone()): LocalDate =
        Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()

    fun startOfDay(date: LocalDate, zone: ZoneId = zone()): Long =
        date.atStartOfDay(zone).toInstant().toEpochMilli()

    /** Mediodía local: evita que un movimiento cambie de día por ajustes de zona horaria. */
    fun noon(date: LocalDate, zone: ZoneId = zone()): Long =
        date.atTime(12, 0).atZone(zone).toInstant().toEpochMilli()

    fun monthOf(millis: Long, zone: ZoneId = zone()): YearMonth = YearMonth.from(toDate(millis, zone))

    fun dayLabel(date: LocalDate, today: LocalDate = LocalDate.now()): String = when (date) {
        today -> "Hoy"
        today.minusDays(1) -> "Ayer"
        today.plusDays(1) -> "Mañana"
        else -> dayFormat.format(date).replaceFirstChar { it.titlecase(locale) }
    }

    private val timeFormat = DateTimeFormatter.ofPattern("h:mm a", locale)

    /** "14 dic · 4:14 p. m." */
    fun shortWithTime(millis: Long, zone: ZoneId = zone()): String {
        val at = Instant.ofEpochMilli(millis).atZone(zone)
        return "${short(at.toLocalDate())} · ${timeFormat.format(at)}"
    }

    fun short(date: LocalDate): String = shortFormat.format(date).removeSuffix(".")

    fun monthLabel(month: YearMonth): String =
        monthFormat.format(month).replaceFirstChar { it.titlecase(locale) }

    fun monthShort(month: YearMonth): String =
        monthShortFormat.format(month).removeSuffix(".").replaceFirstChar { it.titlecase(locale) }
}

/** Clave comparable para textos: minúsculas, sin tildes y con espacios simples. */
fun String.normalizedKey(): String =
    Normalizer.normalize(this, Normalizer.Form.NFD)
        .replace(Regex("\\p{Mn}+"), "")
        .lowercase(Dates.locale)
        .replace(Regex("\\s+"), " ")
        .trim()
