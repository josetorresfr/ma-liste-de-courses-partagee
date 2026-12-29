package fr.josetorres.listecourses

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.util.Log
import androidx.core.app.NotificationCompat
import com.google.firebase.FirebaseApp
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.time.Duration.Companion.seconds

private const val LIST = "list"
private const val WEEK = 7 * 24 * 3600 * 1000L

/** Ce que le téléphone retient des dernières notifications. */
private const val REMEMBERED = 20

/** Les notifications des autres membres du foyer (NOT-1 à NOT-8). Leur texte vient du serveur (notices.py). [words] : dans la langue affichée. */
class Alerts(private val context: Context, words: Context = context) {
    // À part de la base, que la déconnexion efface
    private val choices = context.getSharedPreferences("notifications", Context.MODE_PRIVATE)
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val registering = Mutex()

    /** Faux si l'application a été construite sans les réglages de Firebase. */
    val available get() = FirebaseApp.getApps(context).isNotEmpty()

    val allowed get() = manager.areNotificationsEnabled()

    /** L'explication a déjà été montrée (NOT-8). */
    var explained: Boolean
        get() = choices.getBoolean("explained", false)
        set(value) = choices.edit().putBoolean("explained", value).apply()

    /** La liste à l'écran : elle se met à jour directement, sans notification (NOT-7). */
    @Volatile
    private var viewed: String? = null

    /** Le téléphone, pour le serveur. Il ne dit rien de l'appareil. */
    private val device: String
        get() = choices.getString("device", null) ?: UUID.randomUUID().toString().also { choices.edit().putString("device", it).apply() }

    /** La personne et le jeton que le serveur connaît, ou rien. */
    private var registered: String
        get() = choices.getString("registered", null).orEmpty()
        set(value) = choices.edit().putString("registered", value).apply()

    init {
        nameChannels(words)
    }

    /** Un canal par type : Android permet aussi de régler le son de chacun. Répété, l'appel ne change que les noms. */
    fun nameChannels(words: Context) = manager.createNotificationChannels(
        listOf("list" to R.string.channel_list, "item" to R.string.channel_item, "purchase" to R.string.channel_purchase).map { (id, name) ->
            NotificationChannel(id, words.getString(name), NotificationManager.IMPORTANCE_DEFAULT)
        },
    )

    /** Donne au serveur le jeton de ce téléphone, ou le retire si les notifications sont refusées. */
    suspend fun register(remote: Remote, me: String, language: String, find: suspend () -> String? = ::token) = registering.withLock {
        val token = if (allowed) find() ?: return@withLock else null
        // Répété chaque semaine : le serveur a pu oublier ce téléphone
        val state = if (token == null) "" else "$me ${System.currentTimeMillis() / WEEK} $language $token"
        if (state == registered) return@withLock
        if (token == null) remote.call("DELETE", "/devices/$device")
        else remote.call("PUT", "/devices/$device", JSONObject().put("token", token).put("language", language))
        registered = state
    }

    /** À la déconnexion. */
    suspend fun leave(remote: Remote) = registering.withLock {
        manager.cancelAll()
        if (registered.isEmpty()) return@withLock
        registered = ""
        remote.call("DELETE", "/devices/$device")
    }

    private suspend fun token(): String? {
        if (!available) return null
        return suspendCancellableCoroutine { waiting ->
            FirebaseMessaging.getInstance().token.addOnCompleteListener { task ->
                // Rien sans réseau ou sans les services Google : la prochaine synchronisation réessaiera
                if (!task.isSuccessful) Log.w("Alerts", "no token: ${task.exception?.javaClass?.simpleName}")
                waiting.resume(if (task.isSuccessful) task.result else null)
            }
        }
    }

    /** Un message du serveur, pour la personne [me]. */
    @Synchronized
    fun received(data: Map<String, String>, me: String?) {
        val id = data["id"] ?: return
        val version = data["version"]?.toIntOrNull() ?: return
        val kind = data["kind"] ?: return
        val list = data["list"] ?: return
        val text = data["text"] ?: return
        // Destiné à la personne précédente, si le serveur n'a pas su qu'elle s'est déconnectée
        if (me == null || data["user"] != me) return
        val known = JSONObject(choices.getString("known", null) ?: "{}")
        val before = known.optJSONObject(id)
        if (before != null && before.getInt("version") >= version) return // Arrivé dans le désordre
        val hidden = !allowed || list == viewed
        val rang = before?.getBoolean("rang") == true
        known.remove(id) // Remis à la fin : le plus ancien part en premier
        known.put(id, JSONObject().put("version", version).put("rang", rang || !hidden))
        while (known.length() > REMEMBERED) known.remove(known.keys().next())
        choices.edit().putString("known", known.toString()).apply()
        if (hidden) return

        val open = Intent(context, MainActivity::class.java).setAction("open.$list").putExtra(LIST, list)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val notification = NotificationCompat.Builder(context, kind)
            .setSmallIcon(R.drawable.ic_cart).setColor(context.getColor(R.color.icon_background))
            .setContentText(text).setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(PendingIntent.getActivity(context, 0, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            .setAutoCancel(true).addExtras(Bundle().apply { putString(LIST, list) })
            .setSilent(rang) // Seule la première sonne (NOT-4)
            .build()
        manager.notify(id, 0, notification)
    }

    /** La liste affichée, ou rien. Ce qui la concerne est vu : ses notifications disparaissent. */
    fun viewing(list: String?) {
        viewed = list
        if (list == null) return
        for (shown in manager.activeNotifications) {
            if (shown.notification.extras.getString(LIST) == list) manager.cancel(shown.tag, shown.id)
        }
    }

    companion object {
        /** La liste que cette notification ouvre (NOT-5). */
        fun listOf(intent: Intent?): String? =
            intent?.takeIf { it.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0 }?.getStringExtra(LIST)
    }
}

class AlertService : FirebaseMessagingService() {
    /** Affiche d'abord, sans réseau ; reçoit ensuite les changements. Android laisse peu de temps. */
    override fun onMessageReceived(message: RemoteMessage) = runBlocking {
        val app = application as App
        app.alerts.received(message.data, app.library.person())
        withTimeoutOrNull(8.seconds) { app.scope.launch { app.trySynchronise() }.join() }
        Unit
    }

    override fun onNewToken(token: String) {
        val app = application as App
        app.scope.launch { app.trySynchronise() }
    }
}
