package de.einkauf.uebersicht.domain

class RegexTimeoutException : RuntimeException("Regex-Zeitlimit überschritten")

/** Schützt vor katastrophalem Backtracking bei Benutzer-/Erweiterungs-Regex. */
class TimeLimitedCharSequence(private val s: CharSequence, private val deadlineNanos: Long) : CharSequence {
    override val length get() = s.length
    override fun get(index: Int): Char { if (System.nanoTime() > deadlineNanos) throw RegexTimeoutException(); return s[index] }
    override fun subSequence(startIndex: Int, endIndex: Int): CharSequence = TimeLimitedCharSequence(s.subSequence(startIndex, endIndex), deadlineNanos)
    override fun toString() = s.toString()
}

object SafeRegex {
    const val DEFAULT_BUDGET_MS = 250L
    private fun limited(text: String, ms: Long) = TimeLimitedCharSequence(text, System.nanoTime() + ms * 1_000_000)
    fun find(rx: String, text: String, ms: Long = DEFAULT_BUDGET_MS): MatchResult? = runCatching { Regex(rx).find(limited(text, ms)) }.getOrNull()
    fun findAll(rx: String, text: String, ms: Long = DEFAULT_BUDGET_MS): List<MatchResult> = runCatching { Regex(rx).findAll(limited(text, ms)).toList() }.getOrDefault(emptyList())
    fun contains(rx: String, text: String, ms: Long = DEFAULT_BUDGET_MS): Boolean = runCatching { Regex(rx, RegexOption.IGNORE_CASE).containsMatchIn(limited(text, ms)) }.getOrDefault(false)
}
