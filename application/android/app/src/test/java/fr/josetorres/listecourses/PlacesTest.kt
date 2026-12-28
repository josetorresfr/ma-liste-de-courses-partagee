package fr.josetorres.listecourses

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.time.Instant

private const val MINUTE = 60_000L

/** Livry-Gargan, d'après OpenStreetMap : trois magasins voisins, et un Lidl à l'écart. */
private const val DIRECTORY = """{"format":1,"online":%s,"stores":[
["w1","Q3114675","Grand Frais","Livry-Gargan",null,48.92686,2.54941,26],
["w2","Q151954","Lidl","Livry-Gargan",null,48.92626,2.54828,24],
["n3","Q6981018","naturéO","Livry-Gargan",null,48.92546,2.55138,0],
["w4","Q151954","Lidl","Livry-Gargan","1 Rue Haute",48.91136,2.51399,32]]}"""

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class PlacesTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val store = Room.inMemoryDatabaseBuilder(context, Store::class.java).build()
    private var clock = Instant.parse("2026-12-28T12:00:00Z").toEpochMilli()
    private val library = Library(store) { clock++ }
    private var here: Fix? = null
    private var asked = 0
    private var enabled = true
    private val places = Places(library, store, { asked++; here?.copy(at = clock) }, { enabled }) { clock }
    private var nearby = JSONArray()
    private val positionsSent = mutableListOf<JSONObject>()
    private val remote = object : Remote {
        override suspend fun call(method: String, path: String, body: JSONObject?): JSONObject {
            assertEquals("/stores/nearby", path)
            positionsSent += body!!
            return JSONObject().put("stores", nearby)
        }
    }

    @After
    fun close() = store.close()

    private val lidl = Fix(48.9114, 2.5140, 15f, 0)
    private val between = Fix(48.9266, 2.5488, 15f, 0)

    private suspend fun start(online: Boolean = false) {
        library.know(JSONObject().put("id", "marie").put("first_name", "Marie").put("household", JSONObject().put("id", "h").put("name", "H").put("members", JSONArray())))
        places.refresh(remote) { "v1" to DIRECTORY.format(online) }
        library.add(library.createList("Marché"), "Lait")
    }

    private suspend fun item(name: String = "Lait") = library.items.first().first { it.name == name }

    private suspend fun buy(name: String = "Lait"): Item {
        if (library.items.first().none { it.name == name }) library.add(item().listId, name)
        val id = item(name).id
        places.bought(id, library.buy(id))
        return item(name)
    }

    private suspend fun positions() = store.dao().positions().first()

    @Test
    fun `un seul magasin proche est retenu`() = runBlocking {
        start()
        here = lidl
        val milk = buy()
        assertEquals("Lidl Livry-Gargan", milk.store?.title)
        assertEquals("1 Rue Haute", milk.store?.address)
        assertFalse(milk.storeManual)
        assertTrue("la position est effacée (GEN-7)", positions().isEmpty())
        clock += MINUTE
        assertEquals("w4", buy("Pain").store?.id)
        assertEquals("une position récente est réutilisée (MAG-1)", 1, asked)
        clock += 3 * MINUTE
        buy("Riz")
        assertEquals(2, asked)
    }

    @Test
    fun `localisation refusee, rien n'est repris`() = runBlocking {
        start()
        here = lidl
        buy()
        enabled = false
        clock += MINUTE
        assertNull(buy("Pain").store)
        assertEquals(1, asked)
        enabled = true
        assertEquals("w4", buy("Riz").store?.id)
    }

    @Test
    fun `annuler l'achat efface le magasin`() = runBlocking {
        start()
        here = lidl
        library.unbuy(buy())
        assertNull(item().store)
        here = between
        clock += 3 * MINUTE
        val milk = buy()
        assertEquals(1, positions().size)
        library.unbuy(milk)
        assertNull(places.question.first())
        library.place(milk.id, milk.purchaseId!!, Shop(name = "Lidl"), manual = true)
        assertNull("un achat annulé ne reçoit plus de magasin", item().store)
    }

    @Test
    fun `entre deux magasins la question est posee une fois`() = runBlocking {
        start()
        here = between
        buy()
        buy("Pain")
        val question = places.question.first()!!
        assertEquals(setOf("Grand Frais", "Lidl"), question.shops.map { it.name }.toSet() - "naturéO")
        places.reply(question, question.shops.first { it.name == "Grand Frais" })
        assertEquals(listOf("Grand Frais", "Grand Frais"), listOf(item(), item("Pain")).map { it.store?.name })
        assertNull(places.question.first())
        clock += 90 * MINUTE
        assertEquals("la réponse vaut encore", "Grand Frais", buy("Riz").store?.name)
        clock += 45 * MINUTE
        buy("Sel")
        assertEquals("après 2 heures, elle est reposée", "Sel", item("Sel").takeIf { it.store == null }?.name)
        places.reply(places.question.first()!!, null)
        assertNull(buy("Eau").store)
        assertNull("« Aucun de ceux-là » vaut aussi pour la suite", places.question.first())
    }

    @Test
    fun `sans position utile le dernier magasin est repris`() = runBlocking {
        start()
        assertNull("rien à reprendre (MAG-6)", buy().store)
        here = lidl
        buy("Pain")
        here = lidl.copy(accuracy = 400f)
        clock += 20 * MINUTE
        assertEquals("Lidl", buy("Riz").store?.name)
        clock += 31 * MINUTE
        assertNull("trop ancien (MAG-5)", buy("Sel").store)
    }

    @Test
    fun `un choix a la main l'emporte et sert aux suivants`() = runBlocking {
        start()
        here = lidl
        val milk = buy()
        places.choose(listOf(milk), Shop(name = "Grand Frais", commune = "Bondy"))
        assertEquals("le nom d'une enseigne connue retrouve son logo", "Q3114675", item().store?.brand)
        library.place(milk.id, milk.purchaseId!!, Shop(name = "Lidl"), manual = false)
        assertEquals("Grand Frais Bondy", item().store?.title) // CNF-7
        assertEquals("Grand Frais Bondy", buy("Pain").store?.title)
        val others = sameTrip(item(), library.items.first())
        assertEquals(listOf("Pain"), others.map { it.name })
    }

    @Test
    fun `loin du repertoire le serveur est interroge`() = runBlocking {
        start(online = true)
        here = Fix(48.39, -4.49, 10f, 0)
        assertNull(buy().store)
        assertEquals("gardée jusqu'au retour du réseau", 1, positions().size)
        nearby = JSONArray().put(Shop("n9", null, "Épicerie", "Brest").json())
        assertTrue(places.refresh(remote) { error("déjà vérifié aujourd'hui") })
        assertEquals("Épicerie Brest", item().store?.title)
        assertEquals(setOf("lat", "lon"), positionsSent.single().keys().asSequence().toSet())
        assertTrue(positions().isEmpty())
        nearby = JSONArray().put(Shop("n8", null, "A").json()).put(Shop("n9", null, "B").json())
        clock += 3 * MINUTE
        buy("Pain")
        places.refresh(remote) { null }
        assertEquals(listOf("A", "B"), places.question.first()!!.shops.map { it.name })
        places.refresh(remote) { null }
        assertEquals("la question en attente n'est pas renvoyée", 2, positionsSent.size)
    }

    @Test
    fun `dans la region rien ne part et la position n'est pas gardee`() = runBlocking {
        start(online = true)
        here = Fix(48.92, 2.53, 10f, 0) // au milieu, sans magasin à 150 m
        assertNull(buy().store)
        assertTrue(positions().isEmpty() && positionsSent.isEmpty())
    }

    @Test
    fun `un achat fait avant le repertoire est retrouve ensuite`() = runBlocking {
        library.know(JSONObject().put("id", "marie").put("first_name", "Marie").put("household", JSONObject.NULL))
        places.refresh(remote) { throw ApiError(404, "NO_DIRECTORY") }
        library.add(library.createList("Marché"), "Lait")
        here = lidl
        assertNull(buy().store)
        clock += 61 * MINUTE
        places.refresh(remote) { "v1" to DIRECTORY.format(false) }
        assertEquals("Lidl", item().store?.name)
    }

    @Test
    fun `la recherche ignore les accents et l'ordre des mots`() = runBlocking {
        start()
        assertEquals(listOf("naturéO"), places.suggestions("NATUREO livry").map { it.name })
        assertEquals(listOf("Lidl", "Lidl"), places.suggestions("livry lidl").map { it.name })
        assertTrue(places.suggestions("").isEmpty())
    }

    /** Ce qui attend d'être envoyé doit survivre à la mise à jour de l'application. */
    @Test
    fun `les bases des versions precedentes sont reprises`() = runBlocking { for (version in 1..2) reopen(version) }

    private suspend fun reopen(version: Int) {
        val schema = JSONObject(File("schemas/fr.josetorres.listecourses.Store/$version.json").readText()).getJSONObject("database")
        val path = context.getDatabasePath("old$version.db").apply { parentFile!!.mkdirs() }
        android.database.sqlite.SQLiteDatabase.openOrCreateDatabase(path, null).use { old ->
            for (table in schema.objects("entities")) {
                fun sql(text: String) = text.replace("\${TABLE_NAME}", table.getString("tableName"))
                old.execSQL(sql(table.getString("createSql")))
                table.optJSONArray("indices")?.objects()?.forEach { old.execSQL(sql(it.getString("createSql"))) }
            }
            schema.getJSONArray("setupQueries").let { all -> (0 until all.length()).forEach { old.execSQL(all.getString(it)) } }
            old.execSQL("INSERT INTO lists (id, name, createdAt) VALUES ('l', 'Marché', 1)")
            old.execSQL("INSERT INTO items (id, listId, name, createdAt, purchaseId, boughtAt) VALUES ('i', 'l', 'Lait', 1, 'p', 2)")
            old.execSQL("INSERT INTO waiting (id, body) VALUES ('w', '{}')")
            old.execSQL("INSERT INTO facts VALUES ('revision', '12'), ('epoch', 'e')")
            old.version = version
        }
        val new = Room.databaseBuilder(context, Store::class.java, "old$version.db").build()
        try {
            val milk = new.dao().items().first().single()
            assertTrue(milk.bought && milk.store == null && !milk.storeManual)
            assertEquals(1, new.dao().waitingNow())
            assertNull("tout est redemandé, avec les magasins", new.dao().fact("revision"))
            assertEquals("e", new.dao().fact("epoch"))
        } finally {
            new.close()
        }
    }
}
