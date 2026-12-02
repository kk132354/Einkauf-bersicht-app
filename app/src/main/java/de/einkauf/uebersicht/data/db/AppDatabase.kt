package de.einkauf.uebersicht.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration

@Database(
    entities = [
        AccountEntity::class, OrderEntity::class, ProductEntity::class, OrderItemEntity::class,
        ParcelEntity::class, ParcelEventEntity::class, PaymentEntity::class, RefundEntity::class,
        ReturnEntity::class, DocumentEntity::class, DocumentFieldEntity::class, TagEntity::class,
        OrderTagEntity::class, CollectionEntity::class, CollectionOrderEntity::class, SavedViewEntity::class,
        ProvenanceEntity::class, ConflictEntity::class, ChangeLogEntity::class, ErrorLogEntity::class,
        ImportCandidateEntity::class, ExchangeRateEntity::class, ExtensionEntity::class,
        DuplicateDismissalEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun orders(): OrderDao
    abstract fun parcels(): ParcelDao
    abstract fun payments(): PaymentDao
    abstract fun returns(): ReturnDao
    abstract fun documents(): DocumentDao
    abstract fun organization(): OrganizationDao
    abstract fun meta(): MetaDao
    abstract fun backup(): BackupDao

    /** Führt PRAGMA integrity_check aus. Gibt "ok" oder die gemeldeten Fehler zurück. */
    fun integrityCheck(): List<String> {
        val result = mutableListOf<String>()
        openHelper.readableDatabase.query("PRAGMA integrity_check").use { c ->
            while (c.moveToNext()) result += c.getString(0)
        }
        return result
    }

    companion object {
        const val FILE_NAME = "einkauf.db"

        /** Zukünftige Migrationen hier eintragen (Schema-Dateien liegen unter app/schemas). */
        val MIGRATIONS: Array<Migration> = arrayOf()

        fun build(context: Context): AppDatabase =
            Room.databaseBuilder(context.applicationContext, AppDatabase::class.java, FILE_NAME)
                .addMigrations(*MIGRATIONS)
                .build()
    }
}
