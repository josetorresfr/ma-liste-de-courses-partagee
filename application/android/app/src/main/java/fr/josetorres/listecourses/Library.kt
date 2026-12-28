package fr.josetorres.listecourses

import androidx.room.withTransaction
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.time.Instant
import java.util.UUID

data class Member(val id: String, val name: String, val administrator: Boolean)

data class Household(val id: String, val name: String, val members: List<Member>)

/** La personne connectée, telle que le serveur la connaît. */
data class Me(val id: String, val name: String, val household: Household?) {
    val administrator get() = household?.members?.any { it.id == id && it.administrator } == true

    companion object {
        fun of(json: JSONObject) = Me(
            json.getString("id"),
            json.getString("first_name"),
            json.optJSONObject("household")?.let { home ->
                Household(
                    home.getString("id"),
                    home.getString("name"),
                    home.objects("members").map { Member(it.getString("id"), it.getString("first_name"), it.getBoolean("administrator")) },
                )
            },
        )
    }
}

private const val BATCH = 100

/**
 * Les listes du téléphone. Une action change la base et rejoint la file d'envoi dans la même transaction :
 * elle se voit aussitôt et n'est jamais perdue (GEN-2, HLG-2).
 *
 * La base contient ce que dit le serveur, plus les actions en attente, rejouées par [apply] après chaque réception.
 */
class Library(private val store: Store, private val now: () -> Long = System::currentTimeMillis) {
    private val dao = store.dao()
    val lists = dao.lists()
    val items = dao.items()
    val notices = dao.notices()
    val waiting = dao.waitingCount()
    val me: Flow<Me?> = dao.watch("me").map { it?.let { text -> Me.of(JSONObject(text)) } }

    // Actions

    suspend fun createList(name: String): String = newId().also { act("list.create", it) { put("name", name.trim()) } }

    suspend fun renameList(id: String, name: String) = act("list.rename", id) { put("name", name.trim()) }

    suspend fun archive(id: String) = act("list.archive", id)

    suspend fun reopen(id: String) = act("list.reopen", id)

    suspend fun deleteList(id: String) {
        val seen = revision()
        act("list.delete", id) { put("base", seen) }
    }

    suspend fun add(listId: String, name: String, quantity: String? = null, note: String? = null): String =
        newId().also { act("item.add", it) { put("list_id", listId).content(name, quantity, note) } }

    suspend fun edit(id: String, name: String, quantity: String?, note: String?) =
        act("item.edit", id) { content(name, quantity, note) }

    suspend fun buy(id: String) = act("item.buy", id)

    suspend fun unbuy(item: Item) = act("item.unbuy", item.id) { put("purchase", item.purchaseId) }

    suspend fun delete(item: Item) = act("item.delete", item.id) { put("purchase", item.purchaseId ?: JSONObject.NULL) }

    suspend fun restore(id: String) = act("item.restore", id)

    suspend fun dismiss(notice: Notice) = dao.dismiss(notice.target, notice.kind)

    private fun newId() = UUID.randomUUID().toString()

    private fun JSONObject.content(name: String, quantity: String?, note: String?) = put("name", name.trim())
        .put("quantity", quantity?.trim()?.ifEmpty { null } ?: JSONObject.NULL)
        .put("note", note?.trim()?.ifEmpty { null } ?: JSONObject.NULL)

    private suspend fun act(kind: String, target: String, more: JSONObject.() -> Unit = {}) {
        val body = JSONObject().put("id", newId()).put("kind", kind).put("target", target)
            .put("at", Instant.ofEpochMilli(now()).toString()).apply(more)
        store.withTransaction {
            apply(body)
            dao.add(Waiting(id = body.getString("id"), body = body.toString()))
        }
    }

    /** L'effet d'une action sur ce téléphone, avec les règles du serveur (operations.py). */
    private suspend fun apply(op: JSONObject) {
        val target = op.getString("target")
        val at = time(op.getString("at"))
        when (val kind = op.getString("kind")) {
            "list.create" -> if (dao.list(target) == null) dao.put(ShoppingList(target, op.getString("name"), at))
            "item.add" -> if (dao.item(target) == null) {
                revive(op.getString("list_id"))
                dao.put(Item(target, op.getString("list_id"), op.getString("name"), op.text("quantity"), op.text("note"), at))
            }
            "list.rename", "list.archive", "list.reopen", "list.delete" -> {
                val list = dao.list(target) ?: return
                dao.put(
                    when (kind) {
                        "list.rename" -> list.copy(name = op.getString("name"))
                        "list.archive" -> list.copy(archivedAt = list.archivedAt ?: at)
                        "list.reopen" -> list.copy(archivedAt = null)
                        else -> list.copy(deletedAt = at)
                    },
                )
            }
            else -> {
                val item = dao.item(target) ?: return
                val seen = op.text("purchase")
                dao.put(
                    when (kind) {
                        "item.edit" -> item.copy(name = op.getString("name"), quantity = op.text("quantity"), note = op.text("note"))
                        "item.buy" -> {
                            if (item.boughtAt != null && item.boughtAt <= at) return
                            revive(item.listId)
                            val me = me()
                            item.copy(purchaseId = op.getString("id"), boughtAt = at, buyerId = me?.id, buyerName = me?.name, deletedAt = null)
                        }
                        "item.unbuy" -> {
                            if (item.purchaseId != seen) return
                            item.copy(purchaseId = null, boughtAt = null, buyerId = null, buyerName = null)
                        }
                        "item.delete" -> {
                            if (item.bought && item.purchaseId != seen) return
                            item.copy(deletedAt = at)
                        }
                        "item.restore" -> {
                            revive(item.listId)
                            item.copy(deletedAt = null)
                        }
                        else -> return
                    },
                )
            }
        }
    }

    private suspend fun revive(listId: String) {
        val list = dao.list(listId) ?: return
        if (list.deletedAt != null) dao.put(list.copy(deletedAt = null))
    }

    // Synchronisation

    private suspend fun me() = dao.fact("me")?.let { Me.of(JSONObject(it)) }

    private suspend fun revision() = dao.fact("revision")?.toLong() ?: 0

    suspend fun waitingNow() = dao.waitingNow()

    /** Tout effacer : déconnexion, autre personne, ou foyer quitté (FOY-4). */
    suspend fun clear() = store.withTransaction {
        clearContent()
        dao.clearWaiting()
        dao.clearNotices()
        dao.clearFacts()
    }

    private suspend fun clearContent() {
        dao.clearLists()
        dao.clearItems()
        dao.keep(Fact("revision", "0"))
    }

    /** Garde ce que le serveur dit de la personne. Un autre foyer, ou plus de foyer : rien n'est gardé de l'ancien. */
    suspend fun know(json: JSONObject) = store.withTransaction {
        val new = Me.of(json)
        val old = me()
        if (old != null && (old.id != new.id || old.household?.id != new.household?.id)) clear()
        dao.keep(Fact("me", json.toString()))
    }

    /** Envoie ce qui attend, puis reçoit ce qui a changé. */
    suspend fun synchronise(remote: Remote) {
        know(remote.call("GET", "/me"))
        if (me()?.household == null) return
        send(remote)
        while (receive(remote)) Unit
    }

    private suspend fun send(remote: Remote) {
        while (true) {
            val batch = dao.waiting(BATCH)
            if (batch.isEmpty()) return
            val bodies = batch.map { JSONObject(it.body) }
            val answer = remote.call("POST", "/operations", JSONObject().put("operations", JSONArray(bodies)))
            val codes = answer.objects("results").associate { it.getString("id") to it.text("code") }
            if (!batch.all { it.id in codes }) throw IOException("missing results")
            store.withTransaction {
                for (op in bodies) {
                    val code = codes[op.getString("id")]
                    val kind = op.getString("kind")
                    when {
                        code == "INVALID" || code == "NOT_FOUND" -> clearContent() // Le serveur dira l'état réel
                        code == "ALREADY_BOUGHT" && kind == "item.buy" -> dao.add(Notice(op.getString("target"), "DOUBLE"))
                        code == "ALREADY_BOUGHT" -> dao.add(Notice(op.getString("target"), "NOT_DELETED"))
                        code == "LIST_HAS_PURCHASES" || code == "LIST_CHANGED" -> dao.add(Notice(op.getString("target"), code))
                    }
                }
                dao.sent(batch.map { it.id })
            }
        }
    }

    /** Une page de changements. Renvoie vrai s'il en reste. */
    private suspend fun receive(remote: Remote): Boolean {
        val since = revision()
        val epoch = dao.fact("epoch")
        val page = remote.call("GET", "/changes?since=$since" + if (epoch == null) "" else "&epoch=$epoch")
        store.withTransaction {
            if (page.getBoolean("reset")) {
                clearContent()
            } else {
                page.objects("lists").forEach { dao.put(listOf(it)) }
                val me = me()?.id
                for (json in page.objects("items")) {
                    val new = itemOf(json)
                    val old = dao.item(new.id)
                    // Mon achat a cédé la place à un achat plus ancien (CNF-1)
                    if (old != null && old.buyerId == me && new.buyerId != me && new.bought && old.bought && new.boughtAt!! <= old.boughtAt!!) {
                        dao.add(Notice(new.id, "DOUBLE"))
                    }
                    dao.put(new)
                }
                dao.keep(Fact("revision", page.getLong("revision").toString()))
            }
            dao.keep(Fact("epoch", page.getString("epoch")))
            // Ce qui attend encore n'est jamais écrasé par ce qui arrive
            if (!page.getBoolean("more")) dao.waiting(Int.MAX_VALUE).forEach { apply(JSONObject(it.body)) }
        }
        return page.getBoolean("reset") || page.getBoolean("more")
    }
}

private fun time(text: String) = Instant.parse(text).toEpochMilli()

private fun JSONObject.time(name: String) = text(name)?.let(::time)

private fun listOf(json: JSONObject) =
    ShoppingList(json.getString("id"), json.getString("name"), json.time("created_at")!!, json.time("archived_at"), json.time("deleted_at"))

private fun itemOf(json: JSONObject) = Item(
    json.getString("id"), json.getString("list_id"), json.getString("name"), json.text("quantity"), json.text("note"),
    json.time("created_at")!!, json.time("deleted_at"),
    json.text("purchase_id"), json.time("bought_at"), json.text("buyer_id"), json.text("buyer_name"),
)
