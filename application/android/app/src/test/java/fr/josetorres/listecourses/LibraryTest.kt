package fr.josetorres.listecourses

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
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import java.time.Instant

/** Un serveur dont on écrit les réponses. Ses règles sont essayées avec lui, dans test_lists.py. */
private class Script : Remote {
    var household: String? = "h1"
    val sent = mutableListOf<JSONObject>()
    val codes = mutableMapOf<String, String>()
    val pages = ArrayDeque<JSONObject>()
    val asked = mutableListOf<String>()
    var cut = false

    /** Se passe pendant que le serveur travaille. */
    var meanwhile: suspend () -> Unit = {}

    override suspend fun call(method: String, path: String, body: JSONObject?): JSONObject {
        if (cut) throw IOException("cut")
        return when {
            path == "/me" -> me("marie", household)
            path == "/operations" -> {
                val operations = body!!.getJSONArray("operations").objects()
                sent += operations
                meanwhile()
                JSONObject().put("results", JSONArray(operations.map {
                    JSONObject().put("id", it.getString("id")).put("code", codes[it.getString("kind")] ?: JSONObject.NULL)
                }))
            }
            else -> {
                asked += path
                pages.removeFirstOrNull() ?: page(1)
            }
        }
    }
}

private fun me(id: String, household: String?) = JSONObject().put("id", id).put("first_name", "Marie").put(
    "household",
    household?.let {
        val member = JSONObject().put("id", id).put("first_name", "Marie").put("administrator", true)
        JSONObject().put("id", it).put("name", "Maison").put("members", JSONArray(listOf(member)))
    } ?: JSONObject.NULL,
)

private fun page(revision: Int, items: List<JSONObject> = emptyList(), lists: List<JSONObject> = emptyList(), reset: Boolean = false, more: Boolean = false) =
    JSONObject().put("epoch", "e1").put("reset", reset).put("more", more).put("revision", revision)
        .put("lists", JSONArray(lists)).put("items", JSONArray(items))

private fun list(id: String) = JSONObject().put("id", id).put("name", "Marché").put("created_at", "2026-12-28T10:00:00Z")
    .put("archived_at", JSONObject.NULL).put("deleted_at", JSONObject.NULL)

private fun item(id: String, list: String, name: String, buyer: String? = null, at: String = "2026-12-28T10:00:00.123456Z") = JSONObject()
    .put("id", id).put("list_id", list).put("name", name).put("quantity", JSONObject.NULL).put("note", JSONObject.NULL)
    .put("created_at", "2026-12-28T10:00:00Z").put("deleted_at", JSONObject.NULL)
    .put("purchase_id", buyer?.let { "p-$it" } ?: JSONObject.NULL).put("bought_at", if (buyer == null) JSONObject.NULL else at)
    .put("buyer_id", buyer ?: JSONObject.NULL).put("buyer_name", buyer ?: JSONObject.NULL)

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class LibraryTest {
    private val store = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), Store::class.java).build()
    private var clock = Instant.parse("2026-12-28T12:00:00Z").toEpochMilli()
    private val library = Library(store) { clock++ }
    private val server = Script()

    @After
    fun close() = store.close()

    private suspend fun items() = library.items.first()
    private suspend fun lists() = library.lists.first()

    @Test
    fun `une action se voit aussitot et attend le reseau`() = runBlocking {
        library.synchronise(server)
        server.cut = true
        val shop = library.createList(" Marché ")
        val milk = library.add(shop, "Lait", "2", " ")
        library.buy(milk)
        try {
            library.synchronise(server)
            fail()
        } catch (_: IOException) {
        }
        assertEquals("Marché", lists().single().name)
        val item = items().single()
        assertEquals("Marie", item.buyerName)
        assertNull(item.note)
        assertEquals(3, library.waitingNow())

        server.cut = false
        library.synchronise(server)
        assertEquals(listOf("list.create", "item.add", "item.buy"), server.sent.map { it.getString("kind") })
        assertEquals("l'achat porte le numéro de l'opération", item.purchaseId, server.sent.last().getString("id"))
        assertEquals(0, library.waitingNow())
    }

    @Test
    fun `ce qui attend encore n'est jamais ecrase`() = runBlocking {
        server.pages += page(2, listOf(item("milk", "shop", "Lait")), listOf(list("shop")))
        library.synchronise(server)
        library.edit("milk", "Lait entier", null, null)
        // Pendant l'envoi, la personne achète l'article : le serveur ne le sait pas encore
        server.meanwhile = { library.buy("milk") ; server.meanwhile = { throw IOException("cut") } }
        try {
            library.synchronise(server)
            fail()
        } catch (_: IOException) {
        }
        assertEquals(1, library.waitingNow())
        val received = page(3, listOf(item("milk", "shop", "Lait entier")))
        server.meanwhile = {}
        server.pages += received
        library.synchronise(server)
        // La réponse, écrite avant l'achat, ne l'a pas effacé avant qu'il soit parti
        assertEquals("item.buy", server.sent.last().getString("kind"))
    }

    @Test
    fun `une action faite pendant la reception est rejouee`() = runBlocking {
        server.pages += page(2, listOf(item("milk", "shop", "Lait")), listOf(list("shop")))
        library.synchronise(server)
        val slow = object : Remote {
            override suspend fun call(method: String, path: String, body: JSONObject?): JSONObject {
                if (path.startsWith("/changes")) {
                    library.buy("milk")
                    return page(3, listOf(item("milk", "shop", "Lait de Paul")))
                }
                return server.call(method, path, body)
            }
        }
        library.synchronise(slow)
        val milk = items().single()
        assertEquals("Lait de Paul", milk.name)
        assertTrue("l'achat en attente reste visible", milk.bought)
        assertEquals(1, library.waitingNow())
    }

    @Test
    fun `le second acheteur est averti du doublon`() = runBlocking {
        server.pages += page(2, listOf(item("milk", "shop", "Lait")), listOf(list("shop")))
        library.synchronise(server)
        library.buy("milk")
        server.codes["item.buy"] = "ALREADY_BOUGHT"
        server.pages += page(3, listOf(item("milk", "shop", "Lait", buyer = "paul")))
        library.synchronise(server)
        assertEquals("paul", items().single().buyerName)
        assertEquals(listOf(Notice("milk", "DOUBLE")), library.notices.first())
        library.dismiss(Notice("milk", "DOUBLE"))
        assertTrue(library.notices.first().isEmpty())
    }

    @Test
    fun `mon achat remplace par un plus ancien est aussi un doublon`() = runBlocking {
        server.pages += page(2, listOf(item("milk", "shop", "Lait", buyer = "marie", at = "2026-12-28T11:00:00Z")), listOf(list("shop")))
        library.synchronise(server)
        server.pages += page(3, listOf(item("milk", "shop", "Lait", buyer = "paul", at = "2026-12-28T10:30:00Z")))
        library.synchronise(server)
        assertEquals("DOUBLE", library.notices.first().single().kind)
    }

    @Test
    fun `une liste refusee a la suppression reapparait`() = runBlocking {
        server.pages += page(7, listOf(item("milk", "shop", "Lait")), listOf(list("shop")))
        library.synchronise(server)
        library.deleteList("shop")
        assertTrue(lists().isEmpty())
        server.codes["list.delete"] = "LIST_HAS_PURCHASES"
        server.pages += page(8, lists = listOf(list("shop")))
        library.synchronise(server)
        assertEquals("ce que la personne voyait", 7, server.sent.single().getInt("base"))
        assertEquals("shop", lists().single().id)
        assertEquals("LIST_HAS_PURCHASES", library.notices.first().single().kind)
    }

    @Test
    fun `supprimer puis retablir, acheter puis annuler`() = runBlocking {
        library.synchronise(server)
        val shop = library.createList("Marché")
        val milk = library.add(shop, "Lait")
        library.delete(items().single())
        assertTrue(items().isEmpty())
        library.restore(milk)
        library.buy(milk)
        val bought = items().single()
        library.unbuy(bought)
        assertFalse(items().single().bought)
        library.synchronise(server)
        assertEquals(bought.purchaseId, server.sent.last().getString("purchase"))
    }

    @Test
    fun `une liste terminee est classee, puis rouverte`() = runBlocking {
        library.synchronise(server)
        server.cut = true
        val shop = library.createList("Marché")
        val milk = library.add(shop, "Lait")
        val bread = library.add(shop, "Pain")
        library.buy(milk)
        assertNull(lists().single().archivedAt)
        library.buy(bread)
        assertTrue("sans attendre le réseau", lists().single().archivedAuto)
        library.reopen(shop) // « Annuler »
        assertNull("rien ne la classe à nouveau toute seule", lists().single().archivedAt)
        library.unbuy(items().first { it.id == bread })
        library.delete(items().first { it.id == bread })
        assertTrue(lists().single().archivedAuto)
        library.restore(bread)
        assertNull(lists().single().archivedAt)
        library.delete(items().first { it.id == bread })
        library.unbuy(items().single())
        library.delete(items().single())
        assertNull("une liste vide n'est jamais classée", lists().single().archivedAt)
        library.archive(shop)
        library.add(shop, "Riz")
        assertFalse("archivée à la main, elle le reste", lists().single().archivedAuto || lists().single().archivedAt == null)
    }

    @Test
    fun `un achat en attente classe encore la liste apres une reception`() = runBlocking {
        server.pages += page(2, listOf(item("milk", "shop", "Lait")), listOf(list("shop")))
        library.synchronise(server)
        val slow = object : Remote {
            override suspend fun call(method: String, path: String, body: JSONObject?): JSONObject {
                if (!path.startsWith("/changes")) return server.call(method, path, body)
                library.buy("milk")
                return page(3, lists = listOf(list("shop"))) // Renommée par quelqu'un, avant l'achat
            }
        }
        library.synchronise(slow)
        assertTrue(lists().single().archivedAuto)
        server.pages += page(4, listOf(item("milk", "shop", "Lait", buyer = "marie")), listOf(list("shop").put("archived_at", "2026-12-28T12:00:00Z").put("archived_auto", true)))
        library.synchronise(server)
        assertTrue(lists().single().archivedAuto)
        server.pages += page(5, listOf(item("rice", "shop", "Riz")), listOf(list("shop")))
        library.synchronise(server)
        assertNull("rouverte par un article d'un autre membre", lists().single().archivedAt)
    }

    @Test
    fun `un membre retire perd les listes, et un autre foyer repart de zero`() = runBlocking {
        server.pages += page(2, listOf(item("milk", "shop", "Lait")), listOf(list("shop")))
        library.synchronise(server)
        library.buy("milk")
        server.household = null
        library.synchronise(server)
        assertTrue(lists().isEmpty() && items().isEmpty())
        assertEquals(0, library.waitingNow())
        assertNull(library.me.first()!!.household)
        server.household = "h2"
        library.synchronise(server)
        assertEquals("/changes?since=0", server.asked.last())
    }

    @Test
    fun `plusieurs pages, puis une sauvegarde restauree`() = runBlocking {
        server.pages += page(2, listOf(item("milk", "shop", "Lait")), listOf(list("shop")), more = true)
        server.pages += page(3, listOf(item("bread", "shop", "Pain")))
        library.synchronise(server)
        assertEquals(2, items().size)
        server.pages += page(0, reset = true)
        server.pages += page(1, listOf(item("milk", "shop", "Lait")), listOf(list("shop")))
        library.synchronise(server)
        assertEquals(listOf("Lait"), items().map { it.name })
        assertEquals(listOf("/changes?since=3&epoch=e1", "/changes?since=0&epoch=e1"), server.asked.takeLast(2))
    }

    @Test
    fun `seul l'administrateur du foyer est reconnu comme tel`() {
        val json = me("marie", "h1")
        val paul = JSONObject().put("id", "paul").put("first_name", "Paul").put("administrator", false)
        json.getJSONObject("household").getJSONArray("members").put(paul)
        assertTrue(Me.of(json).administrator)
        assertFalse("un autre membre l'est, pas Paul", Me.of(json.put("id", "paul")).administrator)
        assertFalse("sans foyer", Me.of(me("marie", null)).administrator)
    }
}
