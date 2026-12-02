package de.einkauf.uebersicht.domain

class RegexTimeoutException : RuntimeException("Regex-Zeitlimit überschritten")

/** Schützt vor katastrophalem Backtracking bei Benutzer-/Erweiterungs-Regex. */
class TimeLimitedCharSequence(private val s: CharSequence, private val deadlineNanos: Long) : CharSequence {
    override val length get() = s.length
    override fun get(index: Int): Char { if (System.nanoTime() > deadlineNanos) throw RegexTimeoutException(); return s[index] }
    override fun subSequence(startIndex: Int, endIndex: Int): CharSequence = TimeLimitedCharSequence(s.subSequence(startIndex, endIndex), deadlineNanos)
    override fun toString() = s.toString()
}

/**
 * Statische Prüfung von Benutzer-/Erweiterungs-Regex. Auf Android läuft die Regex-Engine nativ (ICU) und lässt sich
 * über eine CharSequence nicht unterbrechen – deshalb werden Muster mit katastrophalem Backtracking vorab abgelehnt:
 * wiederholte Gruppen, die selbst Quantoren oder Alternativen enthalten (z. B. `(a+)+`, `(a|aa)*`), Rückverweise
 * und zu viele Quantoren.
 */
object RegexSafety {
    const val MAX_LENGTH = 300
    const val MAX_QUANTIFIERS = 16

    /** Liefert eine Fehlermeldung oder null, wenn das Muster akzeptabel ist. */
    fun problem(rx: String): String? {
        if (rx.length > MAX_LENGTH) return "zu lang"
        class G(var hasQuant: Boolean = false, var hasAlt: Boolean = false)
        val stack = ArrayDeque<G>(); stack.addLast(G())
        var quantifiers = 0
        var i = 0
        fun isQuantAt(j: Int) = j < rx.length && (rx[j] == '*' || rx[j] == '+' || rx[j] == '{' && Regex("^\\{\\d+(,\\d*)?\\}").containsMatchIn(rx.substring(j)))
        while (i < rx.length) {
            when (val ch = rx[i]) {
                '\\' -> {
                    val n = rx.getOrNull(i + 1)
                    if (n != null && n in '1'..'9') return "Rückverweise sind nicht erlaubt"
                    if (n == 'k') return "Rückverweise sind nicht erlaubt"
                    i += 2; continue
                }
                '[' -> { // Zeichenklasse überspringen
                    i++; if (rx.getOrNull(i) == '^') i++; if (rx.getOrNull(i) == ']') i++
                    while (i < rx.length && rx[i] != ']') { if (rx[i] == '\\') i++; i++ }
                    i++
                    continue
                }
                '(' -> { stack.addLast(G()); if (rx.startsWith("(?", i) && rx.getOrNull(i + 2) != ':' && rx.getOrNull(i + 2) != '<' ) { /* Lookahead o. ä. */ } }
                '|' -> stack.last().hasAlt = true
                '?' -> if (i > 0 && rx[i - 1] != '(' && rx[i - 1] !in "*+?}") { quantifiers++; stack.last().hasQuant = true }
                '*', '+' -> { quantifiers++; stack.last().hasQuant = true; if (rx.getOrNull(i + 1) == '+') i++ }
                '{' -> if (isQuantAt(i)) { quantifiers++; stack.last().hasQuant = true; i = rx.indexOf('}', i).let { if (it < 0) i else it } }
                ')' -> {
                    if (stack.size <= 1) return "ungültig"
                    val g = stack.removeLast()
                    val repeated = isQuantAt(i + 1)
                    if (repeated && (g.hasQuant || g.hasAlt)) return "verschachtelte Wiederholungen sind nicht erlaubt"
                    val parent = stack.last()
                    parent.hasQuant = parent.hasQuant || g.hasQuant || repeated
                    parent.hasAlt = parent.hasAlt || false
                    if (repeated) quantifiers++
                }
                else -> {}
            }
            i++
        }
        if (stack.size != 1) return "ungültig"
        if (quantifiers > MAX_QUANTIFIERS) return "zu viele Quantoren"
        return null
    }
    fun isSafe(rx: String) = problem(rx) == null
}

object SafeRegex {
    const val DEFAULT_BUDGET_MS = 250L
    /** Obergrenze der Eingabelänge für Erweiterungs-Muster – begrenzt auch polynomielles Backtracking. */
    const val MAX_INPUT = 30_000
    private fun limited(text: String, ms: Long) = TimeLimitedCharSequence(text.take(MAX_INPUT), System.nanoTime() + ms * 1_000_000)
    fun find(rx: String, text: String, ms: Long = DEFAULT_BUDGET_MS): MatchResult? = if (!RegexSafety.isSafe(rx)) null else runCatching { Regex(rx).find(limited(text, ms)) }.getOrNull()
    fun findAll(rx: String, text: String, ms: Long = DEFAULT_BUDGET_MS): List<MatchResult> = if (!RegexSafety.isSafe(rx)) emptyList() else runCatching { Regex(rx).findAll(limited(text, ms)).toList() }.getOrDefault(emptyList())
    fun contains(rx: String, text: String, ms: Long = DEFAULT_BUDGET_MS): Boolean = if (!RegexSafety.isSafe(rx)) false else runCatching { Regex(rx, RegexOption.IGNORE_CASE).containsMatchIn(limited(text, ms)) }.getOrDefault(false)
}
