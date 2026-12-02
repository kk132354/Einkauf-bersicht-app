package de.einkauf.uebersicht.connectors

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

data class HttpResponse(val code: Int, val body: String)

/** Minimaler HTTP-Client (HttpURLConnection); austauschbar für Tests. */
fun interface HttpClient {
    suspend fun request(method: String, url: String, headers: Map<String, String>, body: String?): HttpResponse
}

object DefaultHttpClient : HttpClient {
    override suspend fun request(method: String, url: String, headers: Map<String, String>, body: String?): HttpResponse =
        withContext(Dispatchers.IO) {
            if (!url.startsWith("https://")) throw ConnectorException(ConnectorException.Kind.UNSUPPORTED, "Nur HTTPS erlaubt")
            val conn = (URL(url).openConnection() as HttpURLConnection)
            try {
                conn.requestMethod = method
                conn.connectTimeout = 15_000
                conn.readTimeout = 20_000
                headers.forEach { (k, v) -> conn.setRequestProperty(k, v) }
                if (body != null) {
                    conn.doOutput = true
                    conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                }
                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                HttpResponse(code, stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: "")
            } catch (e: IOException) {
                throw ConnectorException(ConnectorException.Kind.TRANSIENT, "Netzwerkfehler: ${e.message}", e)
            } finally {
                conn.disconnect()
            }
        }
}

fun HttpResponse.failureOrNull(): ConnectorException? = when (code) {
    in 200..299 -> null
    401, 403 -> ConnectorException(ConnectorException.Kind.AUTH, "Zugriff verweigert (HTTP $code) – Schlüssel ungültig oder abgelaufen")
    404 -> ConnectorException(ConnectorException.Kind.NOT_FOUND, "Nicht gefunden (HTTP 404)")
    410, 501 -> ConnectorException(ConnectorException.Kind.UNSUPPORTED, "Schnittstelle wird nicht mehr unterstützt (HTTP $code)")
    429 -> ConnectorException(ConnectorException.Kind.RATE_LIMIT, "Kontingent erschöpft (HTTP 429)")
    in 500..599 -> ConnectorException(ConnectorException.Kind.TRANSIENT, "Server nicht verfügbar (HTTP $code)")
    else -> ConnectorException(ConnectorException.Kind.PARSE, "Unerwartete Antwort (HTTP $code)")
}
