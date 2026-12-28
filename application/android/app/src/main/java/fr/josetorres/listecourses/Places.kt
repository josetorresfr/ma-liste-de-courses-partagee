package fr.josetorres.listecourses

import androidx.room.withTransaction
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max

/** Où est le téléphone. [accuracy] : marge d'erreur en mètres. */
data class Fix(val lat: Double, val lon: Double, val accuracy: Float, val at: Long)

/** « Dans quel magasin êtes-vous ? » (MAG-4) */
data class Question(val position: Position, val shops: List<Shop>)

private const val MINUTE = 60_000L
private const val DAY = 24 * 60 * MINUTE

/** Rayon de recherche (MAG-3), et la place d'un très grand bâtiment autour de son centre. */
private const val NEAR = 150.0
private const val LARGEST = 250.0
private const val DEGREE = 111_195.0

/** Au-delà, la position ne désigne pas un magasin. À régler en magasin. */
private const val PRECISE = 100f

/** Sans magasin connu dans ce rayon, le téléphone est sans doute hors du répertoire (REC-3). */
private const val FAR = 5_000.0

/** Assez exact pour quelques kilomètres. */
fun meters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double =
    hypot((lon2 - lon1) * cos(Math.toRadians((lat1 + lat2) / 2)), lat2 - lat1) * DEGREE

/**
 * Trouve le magasin de chaque achat, dans le répertoire du téléphone. La position n'est gardée que si le magasin
 * reste à trouver, et ne part vers le serveur que hors du répertoire (GEN-7).
 */
class Places(
    private val library: Library,
    private val store: Store,
    private val here: suspend () -> Fix?,
    private val enabled: () -> Boolean = { true },
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val dao = store.dao()
    private val finding = Mutex()
    private val refreshing = Mutex()
    private var last: Fix? = null

    /** Les achats dont le magasin est en cours de recherche. */
    val searching = MutableStateFlow(emptySet<String>())
    val count = dao.storeCount()

    val question: Flow<Question?> = combine(dao.positions(), count) { positions, _ ->
        positions.firstNotNullOfOrNull { position -> Question(position, shops(position).take(6)).takeIf { it.shops.size > 1 } }
    }.distinctUntilChanged()

    /** Après un achat (MAG-1). */
    suspend fun bought(itemId: String, purchase: String) {
        // Localisation refusée ou coupée : le magasin se choisit à la main, sans reprise du précédent (MAG-10, MAG-11)
        if (!enabled()) return
        searching.update { it + purchase }
        try {
            // L'un après l'autre : six achats à la suite ne demandent qu'une position
            finding.withLock {
                val at = now()
                val recent = last?.takeIf { at - it.at < 2 * MINUTE }
                val fix = recent ?: here()?.takeIf { it.accuracy <= PRECISE }?.also { last = it }
                if (fix == null) previous(itemId, purchase, at) else resolve(Position(purchase, itemId, fix.lat, fix.lon, at))
            }
        } finally {
            searching.update { it - purchase }
        }
    }

    /** La localisation vient d'être autorisée : les achats tout juste faits en profitent. */
    suspend fun catchUp() {
        val me = library.me.first() ?: return
        for (item in dao.unplaced(me.id, now() - 5 * MINUTE)) bought(item.id, item.purchaseId!!)
    }

    /** Sans position utile, le magasin de mon dernier achat, s'il est récent (MAG-5). */
    private suspend fun previous(itemId: String, purchase: String, at: Long) {
        val me = library.me.first() ?: return
        val shop = dao.lastPlaced(me.id, at - 30 * MINUTE, itemId)?.store ?: return
        library.place(itemId, purchase, shop, manual = false)
    }

    private suspend fun resolve(position: Position, remote: Remote? = null) {
        val answer = answer()
        if (answer != null && answer.covers(position)) {
            return if (answer.shop == null) dao.forgetPosition(position.purchaseId)
            else library.place(position.itemId, position.purchaseId, answer.shop, manual = false)
        }
        val shops = shops(position)
        when {
            shops.size == 1 -> library.place(position.itemId, position.purchaseId, shops.single(), manual = false)
            shops.size > 1 || !dao.hasStores() -> dao.put(position)
            dao.fact("directory_online") != "true" || around(position.lat, position.lon, FAR).isNotEmpty() ->
                dao.forgetPosition(position.purchaseId)
            remote == null -> dao.put(position) // Demandé au serveur à la prochaine synchronisation
            else -> {
                val body = JSONObject().put("lat", position.lat).put("lon", position.lon)
                val found = remote.call("POST", "/stores/nearby", body).getJSONArray("stores")
                when (found.length()) {
                    0 -> dao.forgetPosition(position.purchaseId)
                    1 -> library.place(position.itemId, position.purchaseId, shopOf(found.getJSONObject(0)), manual = false)
                    else -> dao.put(position.copy(candidates = found.toString()))
                }
            }
        }
    }

    private suspend fun shops(position: Position): List<Shop> =
        position.candidates?.let { JSONArray(it).objects().map(::shopOf) } ?: around(position.lat, position.lon, NEAR).map { it.shop }

    /** Du plus proche au plus loin, en comptant depuis les murs. */
    private suspend fun around(lat: Double, lon: Double, distance: Double): List<Place> {
        val up = (distance + LARGEST) / DEGREE
        val aside = up / max(cos(Math.toRadians(lat)), 0.01)
        return dao.around(lat - up, lat + up, lon - aside, lon + aside)
            .map { it to meters(lat, lon, it.lat, it.lon) - it.radius }
            .filter { it.second <= distance }.sortedBy { it.second }.map { it.first }
    }

    // La réponse à la question, valable 2 heures dans le même rayon (MAG-4)

    private class Answer(val shop: Shop?, val lat: Double, val lon: Double, val at: Long) {
        fun covers(position: Position) =
            position.at - at < 120 * MINUTE && meters(lat, lon, position.lat, position.lon) <= NEAR
    }

    private suspend fun answer() = dao.fact("answer")?.let(::JSONObject)?.let {
        Answer(it.optJSONObject("shop")?.let(::shopOf), it.getDouble("lat"), it.getDouble("lon"), it.getLong("at"))
    }

    private suspend fun remember(shop: Shop?, lat: Double, lon: Double) {
        val json = JSONObject().put("shop", shop?.json() ?: JSONObject.NULL).put("lat", lat).put("lon", lon).put("at", now())
        dao.keep(Fact("answer", json.toString()))
    }

    /** [shop] vide : aucun des magasins proposés. */
    suspend fun reply(question: Question, shop: Shop?) = finding.withLock {
        val here = question.position
        remember(shop, here.lat, here.lon)
        for (position in dao.positions().first()) {
            if (meters(here.lat, here.lon, position.lat, position.lon) > NEAR) continue
            if (shop == null) dao.forgetPosition(position.purchaseId)
            else library.place(position.itemId, position.purchaseId, shop, manual = true)
        }
    }

    /** Choix à la main, étendu si demandé aux articles de la même course (MAG-7). */
    suspend fun choose(items: List<Item>, shop: Shop?) {
        val known = shop?.copy(brand = shop.brand ?: dao.brand(shop.name))
        for (item in items) library.place(item.id, item.purchaseId ?: continue, known, manual = true)
        // Le prochain achat au même endroit suit ce choix, au lieu de répéter l'erreur
        val me = library.me.first()?.id
        val fix = last?.takeIf { now() - it.at < 120 * MINUTE } ?: return
        if (known != null && items.any { it.buyerId == me && now() - it.boughtAt!! < 120 * MINUTE }) remember(known, fix.lat, fix.lon)
    }

    /** Des magasins à proposer : proches d'abord, ou ceux qui portent ces mots. */
    suspend fun suggestions(typed: String): List<Shop> {
        val words = plain(typed).split(' ').filter { it.isNotEmpty() }
        if (words.isEmpty()) {
            val fix = last?.takeIf { now() - it.at < 30 * MINUTE } ?: return emptyList()
            return around(fix.lat, fix.lon, 500.0).take(8).map { it.shop }
        }
        return dao.search(words.first(), words.drop(1).joinToString(" "), 40).map { it.shop }
    }

    // Le répertoire

    /** Une fois par jour au plus. Renvoie vrai si des magasins ont été trouvés pour des achats en attente. */
    suspend fun refresh(remote: Remote, download: suspend (known: String?) -> Pair<String, String>?): Boolean {
        if (!refreshing.tryLock()) return false
        try {
            val checked = dao.fact("directory_checked")?.toLong() ?: 0
            if (now() - checked > DAY || now() < checked) {
                val known = dao.fact("directory_version").takeIf { dao.hasStores() }
                try {
                    download(known)?.let { (version, text) -> replace(version, JSONObject(text)) }
                    dao.keep(Fact("directory_checked", now().toString()))
                } catch (e: ApiError) {
                    if (e.status != 404) throw e
                    dao.keep(Fact("directory_checked", (now() - DAY + 60 * MINUTE).toString())) // Pas encore prêt : dans une heure
                }
            }
            return finding.withLock {
                dao.forgetPositions(now() - 30 * DAY)
                val before = library.waitingNow()
                // Une position qui attend une réponse de la personne n'a rien à demander au serveur
                for (position in dao.positions().first()) if (shops(position).size < 2) resolve(position, remote)
                library.waitingNow() > before
            }
        } finally {
            refreshing.unlock()
        }
    }

    private suspend fun replace(version: String, json: JSONObject) {
        if (json.getInt("format") != 1) return
        val rows = json.getJSONArray("stores")
        fun JSONArray.text(at: Int) = if (isNull(at)) null else getString(at)
        val places = (0 until rows.length()).map(rows::getJSONArray).map { row ->
            val name = row.getString(2)
            val commune = row.text(3)
            Place(
                row.getString(0), row.text(1), name, commune, row.text(4), row.getDouble(5), row.getDouble(6), row.getInt(7),
                plain(listOfNotNull(name, commune).joinToString(" ")),
            )
        }
        store.withTransaction {
            dao.clearStores()
            places.chunked(1_000).forEach { dao.addStores(it) }
            dao.keep(Fact("directory_version", version))
            dao.keep(Fact("directory_online", json.getBoolean("online").toString()))
        }
    }
}

/** Les articles de la même liste achetés par la même personne le même jour (MAG-7). */
fun sameTrip(item: Item, all: List<Item>, zone: ZoneId = ZoneId.systemDefault()): List<Item> {
    fun day(millis: Long): LocalDate = Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()
    val at = item.boughtAt ?: return emptyList()
    return all.filter { it.id != item.id && it.listId == item.listId && it.buyerId == item.buyerId && it.boughtAt?.let(::day) == day(at) }
}
