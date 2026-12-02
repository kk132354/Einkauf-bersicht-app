package de.einkauf.uebersicht.ui

import de.einkauf.uebersicht.AppContainer
import de.einkauf.uebersicht.data.db.*
import kotlinx.coroutines.flow.*

/** Hot-Streams der wichtigsten Listen, geteilt von allen Bildschirmen. */
class AppData(private val c: AppContainer) {
    private fun <T> Flow<T>.hot(initial: T): StateFlow<T> = stateIn(c.scope, SharingStarted.WhileSubscribed(5_000), initial)

    val orders = c.orders.observeOrders().hot(emptyList())
    val items = c.orders.observeItems().hot(emptyList())
    val products = c.orders.observeProducts().hot(emptyList())
    val parcels = c.parcels.observeAll().hot(emptyList())
    val payments = c.payments.observePayments().hot(emptyList())
    val refunds = c.payments.observeRefunds().hot(emptyList())
    val returns = c.returns.observeAll().hot(emptyList())
    val documents = c.documents.observeAll().hot(emptyList())
    val tags = c.org.observeTags().hot(emptyList())
    val orderTags = c.org.observeOrderTags().hot(emptyList())
    val collections = c.org.observeCollections().hot(emptyList())
    val collectionOrders = c.org.observeCollectionOrders().hot(emptyList())
    val accounts = c.org.observeAccounts().hot(emptyList())
    val openConflicts = c.conflicts.observeOpen().hot(emptyList())
    val pendingCandidates = c.candidates.observePending().hot(emptyList())
    val newCandidateCount = c.candidates.observeNewCount().hot(0)
}
