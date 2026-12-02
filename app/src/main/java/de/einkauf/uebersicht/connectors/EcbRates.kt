package de.einkauf.uebersicht.connectors

import de.einkauf.uebersicht.data.db.ExchangeRateEntity
import de.einkauf.uebersicht.data.db.MetaDao
import java.time.LocalDate

/**
 * Euro-Referenzkurse der EZB (öffentlich, kein Schlüssel). Liefert pro Währung „1 EUR = x Fremdwährung“;
 * gespeichert wird der Wert von 1 Einheit Fremdwährung in EUR zusammen mit dem Kursdatum.
 */
class EcbRates(private val http: HttpClient, private val dao: MetaDao, private val url: String = "https://www.ecb.europa.eu/stats/eurofxref/eurofxref-daily.xml") {
    data class Parsed(val date: LocalDate, val perEur: Map<String, Double>)

    suspend fun refresh(): Int {
        val resp = http.request("GET", url, mapOf("Accept" to "application/xml"), null)
        resp.failureOrNull()?.let { throw it }
        val parsed = parse(resp.body)
        parsed.perEur.forEach { (cur, perEur) -> dao.upsertRate(ExchangeRateEntity(cur, parsed.date.toEpochDay(), 1.0 / perEur, "ECB")) }
        return parsed.perEur.size
    }

    companion object {
        private val dateRx = Regex("<Cube\\s+time=['\"](\\d{4}-\\d{2}-\\d{2})['\"]")
        private val rateRx = Regex("<Cube\\s+currency=['\"]([A-Z]{3})['\"]\\s+rate=['\"]([0-9.]+)['\"]")

        fun parse(xml: String): Parsed {
            val date = dateRx.find(xml)?.groupValues?.get(1)?.let { LocalDate.parse(it) }
                ?: throw ConnectorException(ConnectorException.Kind.PARSE, "EZB: kein Datum in der Antwort")
            val rates = rateRx.findAll(xml).associate { it.groupValues[1] to it.groupValues[2].toDouble() }.filterValues { it > 0 }
            if (rates.isEmpty()) throw ConnectorException(ConnectorException.Kind.PARSE, "EZB: keine Kurse in der Antwort")
            return Parsed(date, rates)
        }
    }
}
