package fr.josetorres.listecourses

import androidx.room.AutoMigration
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Upsert
import androidx.room.migration.AutoMigrationSpec
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

const val MAX_NAME = 50
/** Chiffres d'un code d'invitation (FOY-2). */
const val CODE_LENGTH = 4
const val MAX_ITEM = 100
const val MAX_QUANTITY = 20
const val MAX_NOTE = 200

@Entity(tableName = "lists")
data class ShoppingList(
    @PrimaryKey val id: String,
    val name: String,
    val createdAt: Long,
    val archivedAt: Long? = null,
    val deletedAt: Long? = null,
    /** Classée parce que tout était acheté, et non par une personne (LIS-8). */
    @ColumnInfo(defaultValue = "0") val archivedAuto: Boolean = false,
)

/** Un magasin : une enseigne ou un nom, et une commune (MAG-8). */
data class Shop(
    /** Identifiant OpenStreetMap ; vide si le magasin a été saisi à la main. */
    val id: String? = null,
    /** Identifiant commun de l'enseigne : le nom de son logo. */
    val brand: String? = null,
    val name: String,
    val commune: String? = null,
    val address: String? = null,
) {
    val title get() = listOfNotNull(name, commune).joinToString(" ")
}

@Entity(tableName = "items", indices = [Index("listId")])
data class Item(
    @PrimaryKey val id: String,
    val listId: String,
    val name: String,
    val quantity: String? = null,
    val note: String? = null,
    val createdAt: Long,
    val deletedAt: Long? = null,
    /** L'opération d'achat ; vide tant que l'article est à acheter. */
    val purchaseId: String? = null,
    val boughtAt: Long? = null,
    val buyerId: String? = null,
    /** Vide quand l'acheteur a supprimé son compte. */
    val buyerName: String? = null,
    @Embedded(prefix = "store_") val store: Shop? = null,
    /** Choisi par une personne, et non reconnu par le téléphone (CNF-7). */
    @ColumnInfo(defaultValue = "0") val storeManual: Boolean = false,
) {
    val bought get() = purchaseId != null
}

/** Un magasin du répertoire copié sur le téléphone (REC-2). */
@Entity(tableName = "stores", indices = [Index("lat")])
data class Place(
    @PrimaryKey val id: String,
    val brand: String?,
    val name: String,
    val commune: String?,
    val address: String?,
    val lat: Double,
    val lon: Double,
    /** Rayon du bâtiment en mètres, 0 pour un simple point. */
    val radius: Int,
    /** Nom et commune, sans accents ni majuscules. */
    val search: String,
) {
    val shop get() = Shop(id, brand, name, commune, address)
}

/** La position d'un achat, tant que son magasin n'est pas connu (GEN-7). Elle ne quitte pas le téléphone. */
@Entity(tableName = "positions")
data class Position(
    @PrimaryKey val purchaseId: String,
    val itemId: String,
    val lat: Double,
    val lon: Double,
    val at: Long,
    /** Les magasins proposés par le serveur, hors du répertoire (REC-3). */
    val candidates: String? = null,
)

/** Une action qui attend d'être envoyée. [body] est exactement ce que recevra le serveur. */
@Entity(tableName = "waiting", indices = [Index("id", unique = true)])
data class Waiting(@PrimaryKey(autoGenerate = true) val position: Long = 0, val id: String, val body: String)

/** Ce que la personne doit savoir : le serveur n'a pas pu faire ce qu'elle voyait à l'écran. */
@Entity(tableName = "notices", primaryKeys = ["target", "kind"])
data class Notice(val target: String, val kind: String)

@Entity(tableName = "facts")
data class Fact(@PrimaryKey val name: String, val value: String)

@Dao
interface StoreDao {
    @Query("SELECT * FROM lists WHERE deletedAt IS NULL ORDER BY createdAt DESC")
    fun lists(): Flow<List<ShoppingList>>

    @Query("SELECT items.* FROM items JOIN lists ON lists.id = listId WHERE items.deletedAt IS NULL AND lists.deletedAt IS NULL ORDER BY items.createdAt")
    fun items(): Flow<List<Item>>

    @Query("SELECT * FROM notices")
    fun notices(): Flow<List<Notice>>

    @Query("SELECT COUNT(*) FROM waiting")
    fun waitingCount(): Flow<Int>

    @Query("SELECT value FROM facts WHERE name = :name")
    fun watch(name: String): Flow<String?>

    @Query("SELECT value FROM facts WHERE name = :name")
    suspend fun fact(name: String): String?

    @Upsert
    suspend fun keep(fact: Fact)

    @Query("SELECT * FROM lists WHERE id = :id")
    suspend fun list(id: String): ShoppingList?

    @Query("SELECT * FROM items WHERE id = :id")
    suspend fun item(id: String): Item?

    @Query("SELECT * FROM items WHERE listId = :listId AND deletedAt IS NULL")
    suspend fun itemsOf(listId: String): List<Item>

    @Upsert
    suspend fun put(list: ShoppingList)

    @Upsert
    suspend fun put(item: Item)

    @Insert
    suspend fun add(waiting: Waiting)

    @Query("SELECT * FROM waiting ORDER BY position LIMIT :limit")
    suspend fun waiting(limit: Int): List<Waiting>

    @Query("SELECT COUNT(*) FROM waiting")
    suspend fun waitingNow(): Int

    @Query("DELETE FROM waiting WHERE id IN (:ids)")
    suspend fun sent(ids: List<String>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun add(notice: Notice)

    @Query("DELETE FROM notices WHERE target = :target AND kind = :kind")
    suspend fun dismiss(target: String, kind: String)

    @Query("SELECT * FROM stores WHERE lat BETWEEN :south AND :north AND lon BETWEEN :west AND :east")
    suspend fun around(south: Double, north: Double, west: Double, east: Double): List<Place>

    @Query("SELECT * FROM stores WHERE search LIKE '%' || :first || '%' AND search LIKE '%' || :second || '%' ORDER BY brand IS NULL, name, commune LIMIT :limit")
    suspend fun search(first: String, second: String, limit: Int): List<Place>

    @Query("SELECT brand FROM stores WHERE brand IS NOT NULL AND name = :name COLLATE NOCASE LIMIT 1")
    suspend fun brand(name: String): String?

    @Query("SELECT COUNT(*) FROM stores")
    fun storeCount(): Flow<Int>

    @Query("SELECT EXISTS (SELECT 1 FROM stores)")
    suspend fun hasStores(): Boolean

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun addStores(stores: List<Place>)

    @Query("DELETE FROM stores")
    suspend fun clearStores()

    /** Seulement celles dont l'achat tient toujours. */
    @Query("SELECT positions.* FROM positions JOIN items ON items.id = itemId AND items.purchaseId = positions.purchaseId ORDER BY positions.at DESC")
    fun positions(): Flow<List<Position>>

    @Upsert
    suspend fun put(position: Position)

    @Query("DELETE FROM positions WHERE purchaseId = :purchase")
    suspend fun forgetPosition(purchase: String)

    @Query("DELETE FROM positions WHERE at < :before")
    suspend fun forgetPositions(before: Long)

    /** Mon achat le plus récent dont le magasin est connu (MAG-5). */
    @Query("SELECT * FROM items WHERE buyerId = :buyer AND store_name IS NOT NULL AND boughtAt >= :since AND id != :except ORDER BY boughtAt DESC LIMIT 1")
    suspend fun lastPlaced(buyer: String, since: Long, except: String): Item?

    @Query("SELECT * FROM items WHERE buyerId = :buyer AND store_name IS NULL AND storeManual = 0 AND boughtAt >= :since")
    suspend fun unplaced(buyer: String, since: Long): List<Item>

    @Query("DELETE FROM lists")
    suspend fun clearLists()

    @Query("DELETE FROM items")
    suspend fun clearItems()

    @Query("DELETE FROM waiting")
    suspend fun clearWaiting()

    @Query("DELETE FROM notices")
    suspend fun clearNotices()

    @Query("DELETE FROM facts")
    suspend fun clearFacts()
}

/** Tout est redemandé au serveur : une version précédente a pu recevoir des données sans les garder. */
class AskAgain : AutoMigrationSpec {
    override fun onPostMigrate(db: SupportSQLiteDatabase) = db.execSQL("DELETE FROM facts WHERE name = 'revision'")
}

@Database(
    entities = [ShoppingList::class, Item::class, Waiting::class, Notice::class, Fact::class, Place::class, Position::class],
    version = 3,
    autoMigrations = [AutoMigration(1, 2, AskAgain::class), AutoMigration(2, 3, AskAgain::class)],
)
abstract class Store : RoomDatabase() {
    abstract fun dao(): StoreDao
}
