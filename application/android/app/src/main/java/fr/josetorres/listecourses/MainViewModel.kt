package fr.josetorres.listecourses

import android.app.Application
import android.content.Intent
import android.content.res.Resources
import android.util.Log
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import net.openid.appauth.AuthorizationException
import org.json.JSONObject
import java.io.IOException

private val MESSAGES = mapOf(
    "INVITATION_INVALID" to R.string.error_invitation_invalid,
    "TOO_MANY_ATTEMPTS" to R.string.error_too_many_attempts,
    "ALREADY_IN_HOUSEHOLD" to R.string.error_already_in_household,
    "HOUSEHOLDS_CLOSED" to R.string.error_households_closed,
    "ADMINISTRATOR_MUST_STAY" to R.string.error_administrator_must_stay,
    "ADMINISTRATOR_ONLY" to R.string.error_administrator_only,
)

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val app = getApplication<App>()

    var ready by mutableStateOf(false)
        private set
    var session by mutableStateOf<Session?>(null)
        private set
    var me by mutableStateOf<Me?>(null)
        private set

    /** Vide tant que la base n'a pas été lue. */
    var lists by mutableStateOf<List<ShoppingList>?>(null)
        private set
    var items by mutableStateOf<Map<String, List<Item>>>(emptyMap())
        private set
    var waiting by mutableStateOf(0)
        private set
    var offline by mutableStateOf(false)
        private set
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
    var question by mutableStateOf<Question?>(null)
        private set
    var searching by mutableStateOf(emptySet<String>())
        private set
    var storeCount by mutableStateOf(0)
        private set
    var explaining by mutableStateOf(false)
        private set
    var locationWanted by mutableStateOf(app.here.wanted)
        private set
    var locationAllowed by mutableStateOf(app.here.allowed)
        private set
    /** La liste que la notification touchée demande d'ouvrir. */
    var asked by mutableStateOf<String?>(null)
    var alertsAllowed by mutableStateOf(app.alerts.allowed)
        private set
    var alertsExplained by mutableStateOf(app.alerts.explained)
        private set
    val alertsAvailable = app.alerts.available
    private var notices by mutableStateOf<List<Notice>>(emptyList())

    init {
        viewModelScope.launch {
            app.account.load()
            ready = true
        }
        app.account.session.into { session = it }
        app.library.me.into {
            me = it
            it?.language?.let(app::speak)
        }
        app.library.lists.into { lists = it }
        app.library.items.into { all -> items = all.groupBy { it.listId } }
        app.library.waiting.into { waiting = it }
        app.library.notices.into { notices = it }
        app.offline.into { offline = it }
        app.places.question.into { question = it }
        app.places.searching.into { searching = it }
        app.places.count.into { storeCount = it }
    }

    private fun <T> Flow<T>.into(keep: (T) -> Unit) {
        viewModelScope.launch { collect { keep(it) } }
    }

    fun act(action: suspend Library.() -> Unit) = app.act(action)

    // Magasins

    fun buy(item: Item) {
        app.buy(item.id)
        if (app.here.wanted && !app.here.allowed && !app.here.explained) explaining = true
    }

    fun explained() {
        app.here.explained = true
        explaining = false
    }

    /** La personne a répondu à la demande d'Android, ou revient des réglages du téléphone. */
    fun locationAnswered() {
        val before = locationAllowed
        locationAllowed = app.here.allowed
        if (locationAllowed && !before) app.place { catchUp() }
    }

    fun wantLocation(wanted: Boolean) {
        app.here.wanted = wanted
        locationWanted = wanted
    }

    // Notifications

    fun alertsExplained() {
        app.alerts.explained = true
        alertsExplained = true
    }

    /** Après la réponse à Android, ou au retour des réglages du téléphone. */
    fun alertsAnswered() {
        val before = alertsAllowed
        alertsAllowed = app.alerts.allowed
        if (alertsAllowed != before) refresh()
    }

    fun viewing(list: String?) = app.alerts.viewing(list)

    fun reply(question: Question, shop: Shop?) = app.place { reply(question, shop) }

    fun choose(items: List<Item>, shop: Shop?) = app.place { choose(items, shop) }

    suspend fun suggestions(typed: String) = app.places.suggestions(typed)

    suspend fun live() = app.live()

    fun refresh() = work { app.trySynchronise() }

    fun signIn(language: String, open: (Intent) -> Unit) = work { open(app.account.signInPage(language)) }

    fun signedIn(answer: Intent) = work {
        app.account.finishSignIn(answer)
        app.trySynchronise()
    }

    fun signOut() = work { app.signOut() }

    fun deleteAccount() = work { app.deleteAccount() }

    /** Gestion du foyer : immédiate, donc avec du réseau (HLG-4). */
    fun online(method: String, path: String, body: JSONObject? = null, done: (JSONObject) -> Unit = {}) =
        work { done(app.online(method, path, body)) }

    /** Affichée tout de suite, puis gardée avec le compte. */
    fun speak(language: String) {
        app.speak(language)
        online("PATCH", "/me", JSONObject().put("language", language))
    }

    fun noticeTexts(words: Resources): List<Pair<Notice, String>> = notices.mapNotNull { notice ->
        val item = items.values.flatten().find { it.id == notice.target }
        val list = lists?.find { it.id == notice.target }
        fun aboutItem(named: Int, someone: Int) =
            item?.let { if (it.buyerName == null) words.getString(someone, it.name) else words.getString(named, it.buyerName, it.name) }
        when (notice.kind) {
            "DOUBLE" -> aboutItem(R.string.notice_double, R.string.notice_double_someone)
            "NOT_DELETED" -> aboutItem(R.string.notice_not_deleted, R.string.notice_not_deleted_someone)
            "LIST_HAS_PURCHASES" -> list?.let { words.getString(R.string.notice_list_purchases, it.name) }
            "LIST_CHANGED" -> list?.let { words.getString(R.string.notice_list_changed, it.name) }
            else -> null
        }?.let { notice to it }
    }

    private fun work(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        viewModelScope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (e != AuthorizationException.GeneralErrors.USER_CANCELED_AUTH_FLOW) {
                    Log.w("Main", "failed: $e")
                    error = when (e) {
                        is ApiError -> MESSAGES[e.code]?.let(app.words::getString) ?: app.words.getString(R.string.error_action, e.code ?: "${e.status}")
                        is SignedOut -> null
                        is IOException -> app.words.getString(R.string.error_offline)
                        else -> app.words.getString(R.string.error_sign_in)
                    }
                }
            } finally {
                busy = false
            }
        }
    }
}
