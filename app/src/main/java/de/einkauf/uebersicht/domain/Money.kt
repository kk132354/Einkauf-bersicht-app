package de.einkauf.uebersicht.domain

import java.math.BigDecimal
import java.math.RoundingMode
import java.text.NumberFormat
import java.util.Currency
import java.util.Locale

/** Beträge werden als Minor Units (z. B. Cent) in Long gespeichert – nie als Fließkommazahl. */
object Money {
    fun digits(currency: String): Int =
        runCatching { Currency.getInstance(currency.uppercase()).defaultFractionDigits }.getOrDefault(2).coerceAtLeast(0)

    fun isValidCurrency(code: String): Boolean =
        runCatching { Currency.getInstance(code.uppercase()); true }.getOrDefault(false)

    /** Liest Beträge wie "1.234,56", "1,234.56", "12,5", "12" oder "1.234". */
    fun parse(text: String, currency: String = "EUR"): Long? {
        var s = text.trim().replace(Regex("[^0-9.,\\-]"), "")
        if (s.isEmpty() || s.none { it.isDigit() }) return null
        val negative = s.startsWith("-")
        s = s.removePrefix("-").replace("-", "")
        val lastDot = s.lastIndexOf('.')
        val lastComma = s.lastIndexOf(',')
        val digits = digits(currency)
        val normalized: String = when {
            lastDot >= 0 && lastComma >= 0 -> {
                val decimalSep = if (lastDot > lastComma) '.' else ','
                val thousandSep = if (decimalSep == '.') ',' else '.'
                s.replace(thousandSep.toString(), "").replace(decimalSep, '.')
            }
            lastDot >= 0 || lastComma >= 0 -> {
                val sep = if (lastDot >= 0) '.' else ','
                val count = s.count { it == sep }
                val after = s.length - s.lastIndexOf(sep) - 1
                if (count > 1) s.replace(sep.toString(), "")
                else if (after == 3 && digits != 3 && s.substringBefore(sep).length in 1..3 && s.substringBefore(sep) != "0") s.replace(sep.toString(), "")
                else s.replace(sep, '.')
            }
            else -> s
        }
        val value = runCatching { BigDecimal(normalized) }.getOrNull() ?: return null
        val minor = value.movePointRight(digits).setScale(0, RoundingMode.HALF_UP).longValueExact()
        return if (negative) -minor else minor
    }

    fun toMajor(minor: Long, currency: String): BigDecimal =
        BigDecimal(minor).movePointLeft(digits(currency))

    fun format(minor: Long?, currency: String, locale: Locale = Locale.getDefault()): String {
        if (minor == null) return "–"
        val nf = NumberFormat.getCurrencyInstance(locale)
        runCatching { nf.currency = Currency.getInstance(currency.uppercase()) }
        return nf.format(toMajor(minor, currency))
    }

    /** Eingabetext (z. B. im Formular) für einen Minor-Betrag. */
    fun toInput(minor: Long?, currency: String): String =
        minor?.let { toMajor(it, currency).setScale(digits(currency), RoundingMode.UNNECESSARY).toPlainString() } ?: ""

    /** Rechnet in Euro um. [eurPerUnit] ist der Wert von 1 Einheit der Quellwährung in Euro. */
    fun toEur(minor: Long, currency: String, eurPerUnit: Double): Long {
        if (currency.equals("EUR", true)) return minor
        val major = toMajor(minor, currency)
        val eur = major.multiply(BigDecimal.valueOf(eurPerUnit))
        return eur.movePointRight(2).setScale(0, RoundingMode.HALF_UP).longValueExact()
    }
}
