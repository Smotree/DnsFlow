package ru.dnsflow.app.data

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Update
import androidx.room.Upsert
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Dao
interface AppDao {
    // Sessions
    @Insert suspend fun insertSession(s: Session): Long
    @Update suspend fun updateSession(s: Session)
    @Query("SELECT * FROM sessions ORDER BY createdAt DESC") suspend fun allSessionsOnce(): List<Session>
    @Query("SELECT * FROM sessions WHERE id = :id") suspend fun session(id: Long): Session?
    @Query("SELECT * FROM sessions WHERE id = :id") fun sessionFlow(id: Long): Flow<Session?>
    @Query("SELECT * FROM sessions WHERE finishedAt IS NULL ORDER BY createdAt DESC LIMIT 1")
    fun openSession(): Flow<Session?>
    @Query("SELECT * FROM sessions WHERE uid = :uid LIMIT 1") suspend fun sessionByUid(uid: String): Session?
    @Query("UPDATE sessions SET syncRole = 0 WHERE id != :keep") suspend fun clearSyncRoleExcept(keep: Long)
    @Query("UPDATE places SET sessionId = :to WHERE sessionId = :from") suspend fun movePlaces(from: Long, to: Long)

    @Query(
        """SELECT s.*,
           (SELECT COUNT(*) FROM places p WHERE p.sessionId = s.id AND p.deleted = 0) AS placeCount,
           (SELECT COUNT(*) FROM places p WHERE p.sessionId = s.id AND p.deleted = 0 AND p.ean IS NOT NULL) AS eanCount,
           (SELECT COUNT(*) FROM places p WHERE p.sessionId = s.id AND p.deleted = 0 AND p.problem = 1) AS problemCount,
           (SELECT COUNT(*) FROM places p WHERE p.sessionId = s.id AND p.deleted = 0 AND p.verified = 1) AS verifiedCount
           FROM sessions s ORDER BY s.createdAt DESC"""
    )
    fun sessionSummaries(): Flow<List<SessionSummary>>

    /**
     * Finished acceptance whose codes have not all been shown to 1C yet.
     * When split between phones, only this phone's own part counts — otherwise another phone's
     * unfinished part would pin the card on the home screen forever.
     */
    @Query(
        """SELECT s.*,
           (SELECT COUNT(*) FROM places p
            WHERE p.sessionId = s.id AND p.deleted = 0 AND p.verified = 0
              AND (s.splitParts <= 1 OR s.myPart <= 0 OR p.part = s.myPart)) AS remaining
           FROM sessions s
           WHERE s.finishedAt IS NOT NULL
             AND EXISTS (
               SELECT 1 FROM places p
               WHERE p.sessionId = s.id AND p.deleted = 0 AND p.verified = 0
                 AND (s.splitParts <= 1 OR s.myPart <= 0 OR p.part = s.myPart)
             )
           ORDER BY s.finishedAt DESC LIMIT 1"""
    )
    fun pendingCheck(): Flow<PendingCheck?>

    @Query("DELETE FROM places WHERE sessionId = :id") suspend fun deletePlacesOf(id: Long)
    @Query("DELETE FROM sessions WHERE id = :id") suspend fun deleteSessionRow(id: Long)

    // Places
    @Insert suspend fun insertPlace(p: Place): Long
    @Update suspend fun updatePlace(p: Place)
    @Query("SELECT * FROM places WHERE id = :id") suspend fun place(id: Long): Place?
    @Query("SELECT * FROM places WHERE id = :id") fun placeFlow(id: Long): Flow<Place?>
    @Query("SELECT * FROM places WHERE sessionId = :sid AND deleted = 0 ORDER BY position") fun places(sid: Long): Flow<List<Place>>
    @Query("SELECT * FROM places WHERE sessionId = :sid AND deleted = 0 ORDER BY position") suspend fun placesOnce(sid: Long): List<Place>
    /** Including deleted ones: used for sync (deletions must reach other phones too). */
    @Query("SELECT * FROM places WHERE sessionId = :sid") suspend fun placesWithDeleted(sid: Long): List<Place>
    @Query("SELECT * FROM places WHERE sessionId = :sid AND raw = :raw LIMIT 1")
    suspend fun findPlace(sid: Long, raw: String): Place?
    @Query("SELECT COALESCE(MAX(position), 0) FROM places WHERE sessionId = :sid AND deleted = 0") suspend fun maxPosition(sid: Long): Int
    /** The place in this acceptance that already holds this marking code (codes are unique per unit). */
    @Query("SELECT * FROM places WHERE sessionId = :sid AND markCode = :code AND deleted = 0 LIMIT 1")
    suspend fun placeWithMark(sid: Long, code: String): Place?
    /** EANs of products seen with a marking code: places with these EANs need one too. */
    @Query("SELECT DISTINCT ean FROM places WHERE markCode IS NOT NULL AND ean IS NOT NULL AND deleted = 0")
    fun markedEans(): Flow<List<String>>
    @Query("SELECT * FROM places WHERE deleted = 0 ORDER BY sessionId, position") suspend fun allPlaces(): List<Place>
    /** Every place of every acceptance: searching the history by a cargo-place number or product. */
    @Query("SELECT * FROM places WHERE deleted = 0 ORDER BY sessionId, position") fun allPlacesFlow(): Flow<List<Place>>

    @Query(
        """SELECT p.*, s.title AS sessionTitle, s.createdAt AS sessionCreatedAt
           FROM places p JOIN sessions s ON s.id = p.sessionId
           WHERE p.problem = 1 AND p.deleted = 0
           ORDER BY s.createdAt DESC, p.problemResolved, p.position"""
    )
    fun problems(): Flow<List<ProblemRow>>
    @Query("SELECT * FROM places WHERE problem = 1 AND problemResolved = 0 AND deleted = 0 ORDER BY sessionId, position")
    fun openProblemPlaces(): Flow<List<Place>>
    @Query("SELECT * FROM places WHERE sessionId = :sid AND problem = 1 AND problemResolved = 0 AND deleted = 0 ORDER BY position")
    fun openProblemPlaces(sid: Long): Flow<List<Place>>
    @Query("SELECT COUNT(*) FROM places WHERE problem = 1 AND problemResolved = 0 AND deleted = 0")
    fun openProblemCount(): Flow<Int>

    // Products
    @Upsert suspend fun upsertProduct(p: Product)
    @Query("SELECT * FROM products WHERE ean = :ean") suspend fun product(ean: String): Product?
    @Query("SELECT * FROM products") fun products(): Flow<List<Product>>
    @Query("SELECT * FROM products") suspend fun productsOnce(): List<Product>
    @Query("SELECT * FROM products WHERE status IN ('PENDING', 'ERROR') AND attempts < 5")
    suspend fun pendingProducts(): List<Product>
    @Query("UPDATE products SET attempts = 0 WHERE status IN ('ERROR', 'NOT_FOUND')")
    suspend fun resetFailedProducts()
    @Query("UPDATE products SET status = 'PENDING', attempts = 0 WHERE status = 'FOUND'")
    suspend fun markFoundPending()
    @Query("UPDATE products SET status = 'PENDING' WHERE status IN ('ERROR', 'NOT_FOUND')")
    suspend fun markFailedPending()

    // Unclosed transits ("Незакрытые транзиты")
    @Insert suspend fun insertTransitList(list: TransitList): Long
    @Query("SELECT * FROM transit_lists ORDER BY updatedAt DESC") fun transitLists(): Flow<List<TransitList>>
    @Query("SELECT * FROM transit_lists WHERE id = :id") fun transitListFlow(id: Long): Flow<TransitList?>
    @Query("UPDATE transit_lists SET updatedAt = :at WHERE id = :id") suspend fun touchTransitList(id: Long, at: Long)
    @Query("DELETE FROM transit_lists WHERE id = :id") suspend fun deleteTransitListRow(id: Long)

    @Insert suspend fun insertTransitItems(items: List<TransitItem>)
    @Update suspend fun updateTransitItem(item: TransitItem)
    @Query("SELECT * FROM transit_items WHERE listId = :listId ORDER BY position") fun transitItems(listId: Long): Flow<List<TransitItem>>
    @Query("SELECT * FROM transit_items ORDER BY listId, position") fun allTransitItems(): Flow<List<TransitItem>>
    @Query("SELECT COALESCE(MAX(position), 0) FROM transit_items WHERE listId = :listId") suspend fun maxTransitPosition(listId: Long): Int
    @Query("DELETE FROM transit_items WHERE id = :id") suspend fun deleteTransitItem(id: Long)
    @Query("DELETE FROM transit_items WHERE listId = :listId") suspend fun deleteTransitItemsOf(listId: Long)

    // Storage cells ("Ячейки")
    @Upsert suspend fun upsertStorageCells(cells: List<StorageCell>)
    @Query("SELECT * FROM storage_cells ORDER BY zone, code") fun storageCells(): Flow<List<StorageCell>>
    @Query("SELECT * FROM storage_cells ORDER BY zone, code") suspend fun storageCellsOnce(): List<StorageCell>
    @Query("DELETE FROM storage_cells WHERE code = :code") suspend fun deleteStorageCell(code: String)

    @Insert suspend fun insertCellPlacement(p: CellPlacement): Long
    @Update suspend fun updateCellPlacement(p: CellPlacement)
    @Query("SELECT * FROM cell_placements WHERE id = :id") suspend fun cellPlacement(id: Long): CellPlacement?
    @Query("SELECT * FROM cell_placements WHERE deleted = 0 ORDER BY updatedAt DESC") fun activeCellPlacements(): Flow<List<CellPlacement>>
    @Query("SELECT * FROM cell_placements WHERE deleted = 0") suspend fun activeCellPlacementsOnce(): List<CellPlacement>
    @Query("SELECT * FROM cell_placements") suspend fun allCellPlacementsWithDeleted(): List<CellPlacement>
    @Query("SELECT * FROM cell_placements WHERE deleted = 0 AND (productKey = :q OR productCode = :q OR ean = :q) ORDER BY notInCell, zone, cellCode")
    suspend fun placementsForProduct(q: String): List<CellPlacement>
    @Query("SELECT * FROM cell_placements WHERE deleted = 0 AND productCode = :code ORDER BY notInCell, zone, cellCode")
    suspend fun placementsByCode(code: String): List<CellPlacement>
    @Query("SELECT * FROM cell_placements WHERE deleted = 0 AND ean = :ean")
    suspend fun placementsByEan(ean: String): List<CellPlacement>
}

@Database(
    entities = [Session::class, Place::class, Product::class, TransitList::class, TransitItem::class, StorageCell::class, CellPlacement::class],
    version = 15,
    exportSchema = false,
)
abstract class AppDb : RoomDatabase() {
    abstract fun dao(): AppDao

    companion object {
        const val NAME = "dnsflow.db"

        fun open(context: Context): AppDb =
            Room.databaseBuilder(context, AppDb::class.java, NAME)
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11, MIGRATION_11_12, MIGRATION_12_13, MIGRATION_13_14, MIGRATION_14_15)
                .build()

        private val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE sessions ADD COLUMN uid TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE places ADD COLUMN scannedBy TEXT NOT NULL DEFAULT ''")
            }
        }

        private val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE sessions ADD COLUMN splitParts INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE sessions ADD COLUMN myPart INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE places ADD COLUMN updatedAt INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE places ADD COLUMN deleted INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE places ADD COLUMN part INTEGER NOT NULL DEFAULT 0")
                db.execSQL("UPDATE places SET updatedAt = scannedAt")
            }
        }

        private val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE sessions ADD COLUMN syncRole INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE sessions ADD COLUMN syncHost TEXT NOT NULL DEFAULT ''")
            }
        }

        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE places ADD COLUMN photos TEXT NOT NULL DEFAULT ''")
            }
        }

        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE places ADD COLUMN sender TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE places ADD COLUMN recipient TEXT NOT NULL DEFAULT ''")
            }
        }

        private val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE places ADD COLUMN pieces INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE places ADD COLUMN extraEans TEXT NOT NULL DEFAULT ''")
            }
        }

        private val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                for (c in listOf("eanAt", "problemAt", "partAt", "piecesAt", "deletedAt")) {
                    db.execSQL("ALTER TABLE places ADD COLUMN $c INTEGER NOT NULL DEFAULT 0")
                    db.execSQL("UPDATE places SET $c = updatedAt")
                }
            }
        }

        private val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE places ADD COLUMN markCode TEXT")
                db.execSQL("ALTER TABLE places ADD COLUMN markAt INTEGER NOT NULL DEFAULT 0")
                db.execSQL("UPDATE places SET markAt = updatedAt")
            }
        }

        /** 2.7: a free comment per place, merged between phones on its own. */
        private val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE places ADD COLUMN comment TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE places ADD COLUMN commentAt INTEGER NOT NULL DEFAULT 0")
            }
        }

        /** 2.11: standalone tables for "Набор с приема" and "Незакрытые транзиты". */
        private val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """CREATE TABLE IF NOT EXISTS pick_lists (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        title TEXT NOT NULL,
                        orderNumber TEXT NOT NULL DEFAULT '',
                        createdAt INTEGER NOT NULL,
                        updatedAt INTEGER NOT NULL
                    )"""
                )
                db.execSQL(
                    """CREATE TABLE IF NOT EXISTS pick_items (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        listId INTEGER NOT NULL,
                        position INTEGER NOT NULL,
                        code TEXT NOT NULL,
                        name TEXT NOT NULL DEFAULT '',
                        cell TEXT NOT NULL DEFAULT '',
                        picked INTEGER NOT NULL DEFAULT 0,
                        missing INTEGER NOT NULL DEFAULT 0,
                        comment TEXT NOT NULL DEFAULT '',
                        updatedAt INTEGER NOT NULL
                    )"""
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS index_pick_items_listId ON pick_items(listId)")
                db.execSQL(
                    """CREATE TABLE IF NOT EXISTS transit_lists (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        title TEXT NOT NULL,
                        createdAt INTEGER NOT NULL,
                        updatedAt INTEGER NOT NULL
                    )"""
                )
                db.execSQL(
                    """CREATE TABLE IF NOT EXISTS transit_items (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        listId INTEGER NOT NULL,
                        position INTEGER NOT NULL,
                        placeNumber TEXT NOT NULL,
                        productCode TEXT NOT NULL DEFAULT '',
                        name TEXT NOT NULL DEFAULT '',
                        matchedRaw TEXT,
                        matchedFormat TEXT,
                        ean TEXT,
                        eanFormat TEXT,
                        markCode TEXT,
                        found INTEGER NOT NULL DEFAULT 0,
                        missing INTEGER NOT NULL DEFAULT 0,
                        comment TEXT NOT NULL DEFAULT '',
                        updatedAt INTEGER NOT NULL
                    )"""
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS index_transit_items_listId ON transit_items(listId)")
            }
        }

        /** Picking lists moved into the standalone "Наборщик" overlay app. */
        private val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DROP TABLE IF EXISTS pick_items")
                db.execSQL("DROP TABLE IF EXISTS pick_lists")
            }
        }

        /** 2.12: "Ячейки" — physical storage zones (Склад / Стекло / Тэнт) and product placements. */
        private val MIGRATION_12_13 = object : Migration(12, 13) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """CREATE TABLE IF NOT EXISTS storage_cells (
                        code TEXT NOT NULL PRIMARY KEY,
                        zone TEXT NOT NULL,
                        label TEXT NOT NULL DEFAULT '',
                        createdAt INTEGER NOT NULL
                    )"""
                )
                db.execSQL(
                    """CREATE TABLE IF NOT EXISTS cell_placements (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        productKey TEXT NOT NULL,
                        productCode TEXT NOT NULL DEFAULT '',
                        ean TEXT,
                        productName TEXT NOT NULL DEFAULT '',
                        cellCode TEXT,
                        zone TEXT NOT NULL DEFAULT '',
                        kind TEXT NOT NULL DEFAULT 'PRODUCT',
                        notInCell INTEGER NOT NULL DEFAULT 0,
                        note TEXT NOT NULL DEFAULT '',
                        updatedBy TEXT NOT NULL DEFAULT '',
                        updatedAt INTEGER NOT NULL,
                        deleted INTEGER NOT NULL DEFAULT 0
                    )"""
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS index_cell_placements_productKey ON cell_placements(productKey)")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_cell_placements_cellCode ON cell_placements(cellCode)")
            }
        }

        /** 2.13: track item quantity per cell so identical boxes scanned in the same shelf add up. */
        private val MIGRATION_13_14 = object : Migration(13, 14) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE cell_placements ADD COLUMN qty INTEGER NOT NULL DEFAULT 1")
            }
        }

        /** 2.14: record connected users/phones in each acceptance. */
        private val MIGRATION_14_15 = object : Migration(14, 15) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE sessions ADD COLUMN participants TEXT NOT NULL DEFAULT ''")
            }
        }
    }
}
