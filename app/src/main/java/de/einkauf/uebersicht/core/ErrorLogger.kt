package de.einkauf.uebersicht.core

import de.einkauf.uebersicht.data.db.ErrorLogEntity
import de.einkauf.uebersicht.data.db.MetaDao

/** Zentrales, nachvollziehbares Fehlerprotokoll (Regel 9). Enthält nie Passwörter oder Schlüssel. */
class ErrorLogger(private val dao: MetaDao) {
    suspend fun error(component: String, message: String, t: Throwable? = null, integrationId: String? = null) {
        val details = t?.let { it.javaClass.name + ": " + (it.message ?: "") + "\n" + it.stackTrace.take(8).joinToString("\n") }
        runCatching {
            dao.insertError(ErrorLogEntity(level = "ERROR", component = component, message = message, details = details, integrationId = integrationId))
            dao.pruneErrors()
        }
    }

    suspend fun warn(component: String, message: String, integrationId: String? = null) {
        runCatching { dao.insertError(ErrorLogEntity(level = "WARN", component = component, message = message, integrationId = integrationId)) }
    }

    suspend fun info(component: String, message: String, integrationId: String? = null) {
        runCatching { dao.insertError(ErrorLogEntity(level = "INFO", component = component, message = message, integrationId = integrationId)) }
    }
}
