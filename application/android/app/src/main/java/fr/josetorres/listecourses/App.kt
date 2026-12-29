package fr.josetorres.listecourses

import android.app.Application
import android.content.Context
import android.content.res.Configuration
import android.net.ConnectivityManager
import android.net.Network
import androidx.room.Room
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.IOException
import kotlin.time.Duration.Companion.seconds

/** Les textes dans la langue choisie dans l'application, qui peut différer de celle du téléphone. */
fun Context.inLanguage(language: String?): Context {
    if (language == null) return this
    val configuration = Configuration(resources.configuration).apply { setLocale(Locale.forLanguageTag(language)) }
    return createConfigurationContext(configuration)
}

class App : Application() {
    val account by lazy { Account(this) }
    val library by lazy { Library(Room.databaseBuilder(this, Store::class.java, "courses.db").build()) }

    val here by lazy { Here(this) }
    val alerts by lazy { Alerts(this, words) }

    // À part de la base, que la déconnexion efface : la personne suivante ne lit peut-être que cette langue
    private val choices by lazy { getSharedPreferences("language", MODE_PRIVATE) }

    /** La langue choisie, ou rien pour suivre le téléphone. */
    val language by lazy { MutableStateFlow(choices.getString("language", null)) }

    /** Les textes hors des écrans, dans la langue affichée. */
    val words: Context get() = inLanguage(language.value)

    val places by lazy { Places(library, library.store, here::fix, { here.wanted && here.allowed }) }

    /** Survit aux écrans : une action commencée va jusqu'au bout. */
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** Le dernier essai a échoué : l'écran montre peut-être d'anciennes données. */
    val offline = MutableStateFlow(false)
    private val working = Mutex()
    private val networkBack = Channel<Unit>(Channel.CONFLATED)

    fun speak(chosen: String) {
        if (chosen == language.value) return
        choices.edit().putString("language", chosen).apply()
        language.value = chosen
        alerts.nameChannels(words)
    }

    override fun onCreate() {
        super.onCreate()
        val watcher = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                networkBack.trySend(Unit)
                if (offline.value) scope.launch { trySynchronise() }
            }

            // Sans attendre l'échec d'un appel : le bandeau apparaît tout de suite (HLG-1)
            override fun onLost(network: Network) {
                offline.value = true
            }
        }
        getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(watcher)
    }

    /** Une action de la personne : enregistrée tout de suite, envoyée dès que possible. */
    fun act(action: suspend Library.() -> Unit) = scope.launch {
        library.action()
        SyncWorker.start(this@App)
        trySynchronise()
    }

    /** L'achat est enregistré et affiché tout de suite ; son magasin suit quand il est connu (MAG-2). */
    fun buy(itemId: String) = act {
        val purchase = buy(itemId)
        scope.launch { sending { places.bought(itemId, purchase) } }
    }

    /** Une action sur les magasins, envoyée ensuite. */
    fun place(action: suspend Places.() -> Unit) = scope.launch { sending { places.action() } }

    private suspend fun sending(action: suspend () -> Unit) {
        action()
        SyncWorker.start(this)
        trySynchronise()
    }

    suspend fun trySynchronise() {
        try {
            synchronise()
        } catch (_: IOException) {
            SyncWorker.start(this)
        } catch (_: ApiError) {
            // Le foyer a pu changer entre deux appels : la prochaine fois le dira
        } catch (_: SignedOut) {
            // L'écran de connexion le dit
        }
    }

    suspend fun synchronise() = withContext(Dispatchers.IO) {
        working.withLock {
            account.load()
            if (account.session.value == null) return@withLock
            try {
                val api = Api(account::token)
                library.synchronise(api)
                offline.value = false
                // À part : un long téléchargement ne doit pas retarder les listes
                scope.launch { refreshStores(api) }
                scope.launch { quietly { library.person()?.let { alerts.register(api, it, words.getString(R.string.language_code)) } } }
            } catch (e: IOException) {
                offline.value = true
                throw e
            }
        }
    }

    private suspend fun refreshStores(api: Api) = quietly { if (places.refresh(api, api::directory)) trySynchronise() }

    /** Sans gravité si cela échoue : la prochaine synchronisation réessaiera. */
    private suspend fun quietly(action: suspend () -> Unit) {
        try {
            action()
        } catch (_: IOException) {
        } catch (_: ApiError) {
        } catch (_: SignedOut) {
        }
    }

    /** Écran ouvert : écoute le serveur, et revient dès que le réseau le permet (GEN-1). */
    suspend fun live() {
        var wait = 2.seconds
        while (true) {
            networkBack.tryReceive()
            val start = System.nanoTime()
            try {
                Api(account::token).listen {
                    synchronise()
                    wait = 2.seconds
                }
                // Fin normale : le jeton a expiré, le suivant prend la suite. Un flux coupé aussitôt attend, lui
                if (System.nanoTime() - start > 10_000_000_000) continue
            } catch (_: IOException) {
                trySynchronise()
            } catch (_: ApiError) {
                trySynchronise()
            } catch (_: SignedOut) {
                return
            }
            withTimeoutOrNull(wait) { networkBack.receive() }
            wait = (wait * 2).coerceAtMost(30.seconds)
        }
    }

    /** Une demande qui a besoin du serveur tout de suite : la gestion du foyer (HLG-4). */
    suspend fun online(method: String, path: String, body: JSONObject? = null): JSONObject {
        val answer = Api(account::token).call(method, path, body)
        trySynchronise()
        return answer
    }

    suspend fun signOut() = withContext(Dispatchers.IO) {
        working.withLock {
            quietly { alerts.leave(Api(account::token)) }
            library.clear()
            account.signOut()
        }
    }

    suspend fun deleteAccount() {
        Api(account::token).call("DELETE", "/me")
        signOut()
    }
}

/** Envoie ce qui attend, dès qu'il y a du réseau, même après un redémarrage du téléphone (HLG-2). */
class SyncWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val app = applicationContext as App
        return try {
            if (app.library.waitingNow() > 0) app.synchronise()
            Result.success()
        } catch (_: IOException) {
            Result.retry()
        } catch (_: ApiError) {
            Result.retry()
        } catch (_: SignedOut) {
            Result.success() // Repris après la connexion
        }
    }

    companion object {
        fun start(context: Context) {
            val network = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()
            val request = OneTimeWorkRequestBuilder<SyncWorker>().setConstraints(network).build()
            WorkManager.getInstance(context).enqueueUniqueWork("sync", ExistingWorkPolicy.KEEP, request)
        }
    }
}
