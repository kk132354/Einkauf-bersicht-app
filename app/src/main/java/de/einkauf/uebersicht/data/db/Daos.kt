package de.einkauf.uebersicht.data.db

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Embedded
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Relation
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

data class ItemWithProduct(
    @Embedded val item: OrderItemEntity,
    @Relation(parentColumn = "productId", entityColumn = "id") val product: ProductEntity,
)

@Dao
interface OrderDao {
    @Query("SELECT * FROM orders WHERE deletedAt IS NULL ORDER BY COALESCE(orderDate, 0) DESC, id DESC")
    fun observeAll(): Flow<List<OrderEntity>>

    @Query("SELECT * FROM orders WHERE deletedAt IS NULL")
    suspend fun getAll(): List<OrderEntity>

    @Query("SELECT * FROM orders WHERE deletedAt IS NOT NULL ORDER BY deletedAt DESC")
    fun observeDeleted(): Flow<List<OrderEntity>>

    @Query("SELECT * FROM orders WHERE id = :id")
    fun observe(id: Long): Flow<OrderEntity?>

    @Query("SELECT * FROM orders WHERE id = :id")
    suspend fun get(id: Long): OrderEntity?

    @Query("SELECT * FROM orders WHERE shop = :shop AND orderNumber = :orderNumber AND deletedAt IS NULL")
    suspend fun findByKey(shop: String, orderNumber: String): List<OrderEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insert(o: OrderEntity): Long
    @Update suspend fun update(o: OrderEntity)
    @Query("DELETE FROM orders WHERE id = :id") suspend fun hardDelete(id: Long)

    @Query(
        """SELECT DISTINCT o.id FROM orders o
        LEFT JOIN order_items i ON i.orderId = o.id
        LEFT JOIN products p ON p.id = i.productId
        LEFT JOIN parcels pc ON pc.orderId = o.id AND pc.deletedAt IS NULL
        LEFT JOIN documents d ON d.orderId = o.id AND d.deletedAt IS NULL
        WHERE o.deletedAt IS NULL AND (
          o.orderNumber LIKE :q OR o.shop LIKE :q OR o.notes LIKE :q OR o.seller LIKE :q OR o.category LIKE :q
          OR p.name LIKE :q OR p.variant LIKE :q OR pc.trackingNumber LIKE :q OR d.ocrText LIKE :q OR d.title LIKE :q)"""
    )
    suspend fun searchIds(q: String): List<Long>

    // Positionen / Produkte
    @Transaction @Query("SELECT * FROM order_items") fun observeAllItems(): Flow<List<ItemWithProduct>>
    @Transaction @Query("SELECT * FROM order_items WHERE orderId = :orderId") fun observeItems(orderId: Long): Flow<List<ItemWithProduct>>
    @Transaction @Query("SELECT * FROM order_items WHERE orderId = :orderId") suspend fun getItems(orderId: Long): List<ItemWithProduct>
    @Query("SELECT * FROM order_items") suspend fun getAllItemsRaw(): List<OrderItemEntity>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertItem(i: OrderItemEntity): Long
    @Update suspend fun updateItem(i: OrderItemEntity)
    @Query("DELETE FROM order_items WHERE id = :id") suspend fun deleteItem(id: Long)
    @Query("DELETE FROM order_items WHERE orderId = :orderId") suspend fun deleteItemsOfOrder(orderId: Long)

    @Query("SELECT * FROM products ORDER BY name COLLATE NOCASE") fun observeProducts(): Flow<List<ProductEntity>>
    @Query("SELECT * FROM products WHERE id = :id") suspend fun getProduct(id: Long): ProductEntity?
    @Query("SELECT * FROM products WHERE shop = :shop AND name = :name AND COALESCE(variant,'') = COALESCE(:variant,'') LIMIT 1")
    suspend fun findProduct(shop: String, name: String, variant: String?): ProductEntity?
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertProduct(p: ProductEntity): Long
    @Update suspend fun updateProduct(p: ProductEntity)
    @Query("DELETE FROM products WHERE id NOT IN (SELECT productId FROM order_items)") suspend fun deleteOrphanProducts()
    @Query("SELECT * FROM products") suspend fun getAllProducts(): List<ProductEntity>
}

@Dao
interface ParcelDao {
    @Query("SELECT * FROM parcels WHERE deletedAt IS NULL ORDER BY createdAt DESC") fun observeAll(): Flow<List<ParcelEntity>>
    @Query("SELECT * FROM parcels WHERE deletedAt IS NULL") suspend fun getAll(): List<ParcelEntity>
    @Query("SELECT * FROM parcels WHERE id = :id") fun observe(id: Long): Flow<ParcelEntity?>
    @Query("SELECT * FROM parcels WHERE id = :id") suspend fun get(id: Long): ParcelEntity?
    @Query("SELECT * FROM parcels WHERE orderId = :orderId AND deletedAt IS NULL") fun observeForOrder(orderId: Long): Flow<List<ParcelEntity>>
    @Query("SELECT * FROM parcels WHERE orderId = :orderId AND deletedAt IS NULL") suspend fun forOrder(orderId: Long): List<ParcelEntity>
    @Query("SELECT * FROM parcels WHERE trackingNumber = :tn AND deletedAt IS NULL LIMIT 1") suspend fun findByTracking(tn: String): ParcelEntity?
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insert(p: ParcelEntity): Long
    @Update suspend fun update(p: ParcelEntity)
    @Query("DELETE FROM parcels WHERE id = :id") suspend fun hardDelete(id: Long)
    @Query("SELECT * FROM parcel_events WHERE parcelId = :parcelId ORDER BY time DESC") fun observeEvents(parcelId: Long): Flow<List<ParcelEventEntity>>
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertEvent(e: ParcelEventEntity): Long
    @Query("DELETE FROM parcel_events WHERE parcelId = :parcelId") suspend fun deleteEvents(parcelId: Long)
    @Query("SELECT * FROM parcel_events") suspend fun getAllEvents(): List<ParcelEventEntity>
    @Query("SELECT * FROM parcels WHERE deletedAt IS NOT NULL ORDER BY createdAt DESC") fun observeDeleted(): Flow<List<ParcelEntity>>
}

@Dao
interface PaymentDao {
    @Query("SELECT * FROM payments WHERE deletedAt IS NULL ORDER BY COALESCE(dueDate, paidDate, 0) DESC, id DESC") fun observeAll(): Flow<List<PaymentEntity>>
    @Query("SELECT * FROM payments WHERE deletedAt IS NULL") suspend fun getAll(): List<PaymentEntity>
    @Query("SELECT * FROM payments WHERE id = :id") suspend fun get(id: Long): PaymentEntity?
    @Query("SELECT * FROM payments WHERE orderId = :orderId AND deletedAt IS NULL") suspend fun forOrder(orderId: Long): List<PaymentEntity>
    @Query("SELECT * FROM payments WHERE orderId = :orderId AND deletedAt IS NULL") fun observeForOrder(orderId: Long): Flow<List<PaymentEntity>>
    @Query("SELECT * FROM payments WHERE reference = :ref AND provider = :provider AND deletedAt IS NULL LIMIT 1") suspend fun findByReference(provider: String, ref: String): PaymentEntity?
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insert(p: PaymentEntity): Long
    @Update suspend fun update(p: PaymentEntity)
    @Query("DELETE FROM payments WHERE id = :id") suspend fun hardDelete(id: Long)

    @Query("SELECT * FROM refunds WHERE deletedAt IS NULL ORDER BY COALESCE(date, 0) DESC, id DESC") fun observeRefunds(): Flow<List<RefundEntity>>
    @Query("SELECT * FROM refunds WHERE deletedAt IS NULL") suspend fun getAllRefunds(): List<RefundEntity>
    @Query("SELECT * FROM refunds WHERE id = :id") suspend fun getRefund(id: Long): RefundEntity?
    @Query("SELECT * FROM refunds WHERE orderId = :orderId AND deletedAt IS NULL") fun observeRefundsForOrder(orderId: Long): Flow<List<RefundEntity>>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertRefund(r: RefundEntity): Long
    @Update suspend fun updateRefund(r: RefundEntity)
    @Query("DELETE FROM refunds WHERE id = :id") suspend fun hardDeleteRefund(id: Long)
}

@Dao
interface ReturnDao {
    @Query("SELECT * FROM returns WHERE deletedAt IS NULL ORDER BY COALESCE(deadline, 9223372036854775807) ASC") fun observeAll(): Flow<List<ReturnEntity>>
    @Query("SELECT * FROM returns WHERE deletedAt IS NULL") suspend fun getAll(): List<ReturnEntity>
    @Query("SELECT * FROM returns WHERE id = :id") suspend fun get(id: Long): ReturnEntity?
    @Query("SELECT * FROM returns WHERE orderId = :orderId AND deletedAt IS NULL") fun observeForOrder(orderId: Long): Flow<List<ReturnEntity>>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insert(r: ReturnEntity): Long
    @Update suspend fun update(r: ReturnEntity)
    @Query("DELETE FROM returns WHERE id = :id") suspend fun hardDelete(id: Long)
}

@Dao
interface DocumentDao {
    @Query("SELECT * FROM documents WHERE deletedAt IS NULL ORDER BY createdAt DESC") fun observeAll(): Flow<List<DocumentEntity>>
    @Query("SELECT * FROM documents WHERE deletedAt IS NULL") suspend fun getAll(): List<DocumentEntity>
    @Query("SELECT * FROM documents WHERE id = :id") fun observe(id: Long): Flow<DocumentEntity?>
    @Query("SELECT * FROM documents WHERE id = :id") suspend fun get(id: Long): DocumentEntity?
    @Query("SELECT * FROM documents WHERE orderId = :orderId AND deletedAt IS NULL") fun observeForOrder(orderId: Long): Flow<List<DocumentEntity>>
    @Query("SELECT * FROM documents WHERE sha256 = :sha AND deletedAt IS NULL LIMIT 1") suspend fun findBySha(sha: String): DocumentEntity?
    @Query("SELECT id FROM documents WHERE deletedAt IS NULL AND (ocrText LIKE :q OR title LIKE :q OR fileName LIKE :q)") suspend fun searchIds(q: String): List<Long>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insert(d: DocumentEntity): Long
    @Update suspend fun update(d: DocumentEntity)
    @Query("DELETE FROM documents WHERE id = :id") suspend fun hardDelete(id: Long)
    @Query("SELECT * FROM documents WHERE deletedAt IS NOT NULL") fun observeDeleted(): Flow<List<DocumentEntity>>

    @Query("SELECT * FROM document_fields WHERE documentId = :id") fun observeFields(id: Long): Flow<List<DocumentFieldEntity>>
    @Query("SELECT * FROM document_fields WHERE documentId = :id") suspend fun fields(id: Long): List<DocumentFieldEntity>
    @Query("SELECT * FROM document_fields") suspend fun getAllFields(): List<DocumentFieldEntity>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertField(f: DocumentFieldEntity): Long
    @Update suspend fun updateField(f: DocumentFieldEntity)
    @Query("DELETE FROM document_fields WHERE documentId = :id") suspend fun deleteFields(id: Long)
}

@Dao
interface OrganizationDao {
    @Query("SELECT * FROM accounts ORDER BY shop, name") fun observeAccounts(): Flow<List<AccountEntity>>
    @Query("SELECT * FROM accounts") suspend fun getAccounts(): List<AccountEntity>
    @Query("SELECT * FROM accounts WHERE id = :id") suspend fun getAccount(id: Long): AccountEntity?
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertAccount(a: AccountEntity): Long
    @Update suspend fun updateAccount(a: AccountEntity)
    @Delete suspend fun deleteAccount(a: AccountEntity)

    @Query("SELECT * FROM tags ORDER BY name COLLATE NOCASE") fun observeTags(): Flow<List<TagEntity>>
    @Query("SELECT * FROM tags") suspend fun getTags(): List<TagEntity>
    @Query("SELECT * FROM tags WHERE name = :name COLLATE NOCASE LIMIT 1") suspend fun findTag(name: String): TagEntity?
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertTag(t: TagEntity): Long
    @Query("DELETE FROM tags WHERE id = :id") suspend fun deleteTag(id: Long)
    @Query("DELETE FROM order_tags WHERE tagId = :id") suspend fun deleteTagLinks(id: Long)
    @Query("SELECT * FROM order_tags") fun observeOrderTags(): Flow<List<OrderTagEntity>>
    @Query("SELECT * FROM order_tags") suspend fun getOrderTags(): List<OrderTagEntity>
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun addOrderTag(l: OrderTagEntity)
    @Delete suspend fun removeOrderTag(l: OrderTagEntity)

    @Query("SELECT * FROM collections ORDER BY name COLLATE NOCASE") fun observeCollections(): Flow<List<CollectionEntity>>
    @Query("SELECT * FROM collections") suspend fun getCollections(): List<CollectionEntity>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertCollection(c: CollectionEntity): Long
    @Query("DELETE FROM collections WHERE id = :id") suspend fun deleteCollection(id: Long)
    @Query("DELETE FROM collection_orders WHERE collectionId = :id") suspend fun deleteCollectionLinks(id: Long)
    @Query("SELECT * FROM collection_orders") fun observeCollectionOrders(): Flow<List<CollectionOrderEntity>>
    @Query("SELECT * FROM collection_orders") suspend fun getCollectionOrders(): List<CollectionOrderEntity>
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun addToCollection(l: CollectionOrderEntity)
    @Delete suspend fun removeFromCollection(l: CollectionOrderEntity)

    @Query("SELECT * FROM saved_views WHERE screen = :screen ORDER BY name") fun observeViews(screen: String): Flow<List<SavedViewEntity>>
    @Query("SELECT * FROM saved_views") suspend fun getViews(): List<SavedViewEntity>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertView(v: SavedViewEntity): Long
    @Query("DELETE FROM saved_views WHERE id = :id") suspend fun deleteView(id: Long)
}

@Dao
interface MetaDao {
    // Herkunft
    @Query("SELECT * FROM provenance WHERE entityType = :type AND entityId = :id") suspend fun provenance(type: String, id: Long): List<ProvenanceEntity>
    @Query("SELECT * FROM provenance WHERE entityType = :type AND entityId = :id") fun observeProvenance(type: String, id: Long): Flow<List<ProvenanceEntity>>
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertProvenance(p: ProvenanceEntity)
    @Query("DELETE FROM provenance WHERE entityType = :type AND entityId = :id") suspend fun deleteProvenance(type: String, id: Long)
    @Query("SELECT * FROM provenance") suspend fun getAllProvenance(): List<ProvenanceEntity>

    // Konflikte
    @Query("SELECT * FROM conflicts WHERE resolved = 0 ORDER BY createdAt DESC") fun observeOpenConflicts(): Flow<List<ConflictEntity>>
    @Query("SELECT COUNT(*) FROM conflicts WHERE resolved = 0") fun observeOpenConflictCount(): Flow<Int>
    @Query("SELECT * FROM conflicts WHERE resolved = 0 AND entityType = :type AND entityId = :id AND field = :field LIMIT 1") suspend fun openConflict(type: String, id: Long, field: String): ConflictEntity?
    @Query("SELECT * FROM conflicts WHERE id = :id") suspend fun getConflict(id: Long): ConflictEntity?
    @Query("SELECT COUNT(*) FROM conflicts WHERE resolved = 1 AND entityType = :type AND entityId = :id AND field = :field AND COALESCE(incomingValue,'') = COALESCE(:value,'')")
    suspend fun resolvedCount(type: String, id: Long, field: String, value: String?): Int
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertConflict(c: ConflictEntity): Long
    @Query("SELECT * FROM conflicts") suspend fun getAllConflicts(): List<ConflictEntity>

    // Änderungsverlauf
    @Query("SELECT * FROM change_log ORDER BY time DESC, id DESC LIMIT :limit") fun observeChanges(limit: Int): Flow<List<ChangeLogEntity>>
    @Query("SELECT * FROM change_log WHERE id = :id") suspend fun getChange(id: Long): ChangeLogEntity?
    @Insert suspend fun insertChange(c: ChangeLogEntity): Long
    @Query("UPDATE change_log SET undone = 1 WHERE id = :id") suspend fun markUndone(id: Long)
    @Query("DELETE FROM change_log WHERE time < :before") suspend fun pruneChanges(before: Long)
    @Query("SELECT * FROM change_log") suspend fun getAllChanges(): List<ChangeLogEntity>

    // Fehlerprotokoll
    @Query("SELECT * FROM error_log ORDER BY time DESC LIMIT :limit") fun observeErrors(limit: Int): Flow<List<ErrorLogEntity>>
    @Query("SELECT * FROM error_log ORDER BY time DESC LIMIT :limit") suspend fun errors(limit: Int): List<ErrorLogEntity>
    @Insert suspend fun insertError(e: ErrorLogEntity): Long
    @Query("DELETE FROM error_log") suspend fun clearErrors()
    @Query("DELETE FROM error_log WHERE id NOT IN (SELECT id FROM error_log ORDER BY time DESC LIMIT 1000)") suspend fun pruneErrors()

    // Importkandidaten
    @Query("SELECT * FROM import_candidates WHERE status IN ('NEW','FAILED') ORDER BY receivedAt DESC") fun observePendingCandidates(): Flow<List<ImportCandidateEntity>>
    @Query("SELECT COUNT(*) FROM import_candidates WHERE status = 'NEW'") fun observeNewCandidateCount(): Flow<Int>
    @Query("SELECT * FROM import_candidates WHERE id = :id") suspend fun getCandidate(id: Long): ImportCandidateEntity?
    @Query("SELECT * FROM import_candidates WHERE source = :source AND sourceRef = :ref LIMIT 1") suspend fun findCandidate(source: String, ref: String): ImportCandidateEntity?
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertCandidate(c: ImportCandidateEntity): Long
    @Update suspend fun updateCandidate(c: ImportCandidateEntity)
    @Query("SELECT * FROM import_candidates") suspend fun getAllCandidates(): List<ImportCandidateEntity>

    // Wechselkurse
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertRate(r: ExchangeRateEntity)
    @Query("SELECT * FROM exchange_rates WHERE currency = :cur AND date <= :date ORDER BY date DESC LIMIT 1") suspend fun rateOnOrBefore(cur: String, date: Long): ExchangeRateEntity?
    @Query("SELECT * FROM exchange_rates ORDER BY date DESC, currency") fun observeRates(): Flow<List<ExchangeRateEntity>>
    @Query("SELECT * FROM exchange_rates") suspend fun getAllRates(): List<ExchangeRateEntity>

    // Erweiterungen
    @Query("SELECT * FROM extensions ORDER BY installedAt DESC") fun observeExtensions(): Flow<List<ExtensionEntity>>
    @Query("SELECT * FROM extensions") suspend fun getExtensions(): List<ExtensionEntity>
    @Query("SELECT * FROM extensions WHERE id = :id") suspend fun getExtension(id: String): ExtensionEntity?
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertExtension(e: ExtensionEntity)
    @Query("DELETE FROM extensions WHERE id = :id") suspend fun deleteExtension(id: String)

    // Duplikate
    @Query("SELECT * FROM duplicate_dismissals") suspend fun dismissals(): List<DuplicateDismissalEntity>
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun dismiss(d: DuplicateDismissalEntity)
}

/** Roh-Zugriff auf alle Tabellen (inkl. gelöschter Einträge) für Backup, Export und Wiederherstellung. */
@Dao
interface BackupDao {
    @Query("SELECT * FROM orders") suspend fun orders(): List<OrderEntity>
    @Query("SELECT * FROM products") suspend fun products(): List<ProductEntity>
    @Query("SELECT * FROM order_items") suspend fun items(): List<OrderItemEntity>
    @Query("SELECT * FROM parcels") suspend fun parcels(): List<ParcelEntity>
    @Query("SELECT * FROM parcel_events") suspend fun parcelEvents(): List<ParcelEventEntity>
    @Query("SELECT * FROM payments") suspend fun payments(): List<PaymentEntity>
    @Query("SELECT * FROM refunds") suspend fun refunds(): List<RefundEntity>
    @Query("SELECT * FROM returns") suspend fun returns(): List<ReturnEntity>
    @Query("SELECT * FROM documents") suspend fun documents(): List<DocumentEntity>
    @Query("SELECT * FROM document_fields") suspend fun documentFields(): List<DocumentFieldEntity>
    @Query("SELECT * FROM accounts") suspend fun accounts(): List<AccountEntity>
    @Query("SELECT * FROM tags") suspend fun tags(): List<TagEntity>
    @Query("SELECT * FROM order_tags") suspend fun orderTags(): List<OrderTagEntity>
    @Query("SELECT * FROM collections") suspend fun collections(): List<CollectionEntity>
    @Query("SELECT * FROM collection_orders") suspend fun collectionOrders(): List<CollectionOrderEntity>
    @Query("SELECT * FROM saved_views") suspend fun savedViews(): List<SavedViewEntity>
    @Query("SELECT * FROM provenance") suspend fun provenance(): List<ProvenanceEntity>
    @Query("SELECT * FROM conflicts") suspend fun conflicts(): List<ConflictEntity>
    @Query("SELECT * FROM change_log") suspend fun changeLog(): List<ChangeLogEntity>
    @Query("SELECT * FROM import_candidates") suspend fun candidates(): List<ImportCandidateEntity>
    @Query("SELECT * FROM exchange_rates") suspend fun rates(): List<ExchangeRateEntity>
    @Query("SELECT * FROM extensions") suspend fun extensions(): List<ExtensionEntity>
    @Query("SELECT * FROM duplicate_dismissals") suspend fun dismissals(): List<DuplicateDismissalEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putOrders(l: List<OrderEntity>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putProducts(l: List<ProductEntity>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putItems(l: List<OrderItemEntity>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putParcels(l: List<ParcelEntity>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putParcelEvents(l: List<ParcelEventEntity>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putPayments(l: List<PaymentEntity>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putRefunds(l: List<RefundEntity>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putReturns(l: List<ReturnEntity>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putDocuments(l: List<DocumentEntity>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putDocumentFields(l: List<DocumentFieldEntity>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putAccounts(l: List<AccountEntity>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putTags(l: List<TagEntity>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putOrderTags(l: List<OrderTagEntity>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putCollections(l: List<CollectionEntity>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putCollectionOrders(l: List<CollectionOrderEntity>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putSavedViews(l: List<SavedViewEntity>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putProvenance(l: List<ProvenanceEntity>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putConflicts(l: List<ConflictEntity>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putChangeLog(l: List<ChangeLogEntity>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putCandidates(l: List<ImportCandidateEntity>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putRates(l: List<ExchangeRateEntity>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putExtensions(l: List<ExtensionEntity>)
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun putDismissals(l: List<DuplicateDismissalEntity>)

    @Query("DELETE FROM orders") suspend fun clearOrders()
    @Query("DELETE FROM products") suspend fun clearProducts()
    @Query("DELETE FROM order_items") suspend fun clearItems()
    @Query("DELETE FROM parcels") suspend fun clearParcels()
    @Query("DELETE FROM parcel_events") suspend fun clearParcelEvents()
    @Query("DELETE FROM payments") suspend fun clearPayments()
    @Query("DELETE FROM refunds") suspend fun clearRefunds()
    @Query("DELETE FROM returns") suspend fun clearReturns()
    @Query("DELETE FROM documents") suspend fun clearDocuments()
    @Query("DELETE FROM document_fields") suspend fun clearDocumentFields()
    @Query("DELETE FROM accounts") suspend fun clearAccounts()
    @Query("DELETE FROM tags") suspend fun clearTags()
    @Query("DELETE FROM order_tags") suspend fun clearOrderTags()
    @Query("DELETE FROM collections") suspend fun clearCollections()
    @Query("DELETE FROM collection_orders") suspend fun clearCollectionOrders()
    @Query("DELETE FROM saved_views") suspend fun clearSavedViews()
    @Query("DELETE FROM provenance") suspend fun clearProvenance()
    @Query("DELETE FROM conflicts") suspend fun clearConflicts()
    @Query("DELETE FROM change_log") suspend fun clearChangeLog()
    @Query("DELETE FROM import_candidates") suspend fun clearCandidates()
    @Query("DELETE FROM exchange_rates") suspend fun clearRates()
    @Query("DELETE FROM extensions") suspend fun clearExtensions()
    @Query("DELETE FROM duplicate_dismissals") suspend fun clearDismissals()
}
