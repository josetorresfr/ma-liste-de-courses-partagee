package fr.josetorres.listecourses

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

const val MAX_NAME = 50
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
)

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
) {
    val bought get() = purchaseId != null
}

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

@Database(entities = [ShoppingList::class, Item::class, Waiting::class, Notice::class, Fact::class], version = 1)
abstract class Store : RoomDatabase() {
    abstract fun dao(): StoreDao
}
