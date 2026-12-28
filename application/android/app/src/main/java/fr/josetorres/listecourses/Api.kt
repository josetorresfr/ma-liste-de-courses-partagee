package fr.josetorres.listecourses

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** Le serveur a compris, et il a dit non. */
class ApiError(val status: Int, val code: String?) : Exception("$status $code")

/** La session est terminée : il faut se connecter à nouveau. */
class SignedOut : Exception()

/** HTTPS, sauf la pile de développement avec la variante de débogage. */
fun isAllowed(scheme: String?, host: String?, debug: Boolean = BuildConfig.DEBUG) =
    !host.isNullOrEmpty() && (scheme == "https" || (debug && scheme == "http" && host == "localhost"))

/** Aucune redirection : le jeton ne va qu'au serveur de l'application. */
fun connect(address: String): HttpURLConnection {
    val url = URL(address)
    if (!isAllowed(url.protocol, url.host)) throw IOException("address refused")
    return (url.openConnection() as HttpURLConnection).apply {
        connectTimeout = 10_000
        readTimeout = 60_000
        instanceFollowRedirects = false
    }
}

/** Le serveur, vu par la synchronisation. */
interface Remote {
    suspend fun call(method: String, path: String, body: JSONObject? = null): JSONObject
}

/** [token] donne le jeton d'accès, ou un nouveau quand le précédent a été refusé. */
class Api(private val token: suspend (refused: Boolean) -> String) : Remote {

    override suspend fun call(method: String, path: String, body: JSONObject?): JSONObject = withContext(Dispatchers.IO) {
        renewing { token ->
            val connection = open(path, token)
            try {
                connection.requestMethod = method
                connection.setRequestProperty("X-Client-Time", System.currentTimeMillis().toString())
                if (body != null) {
                    connection.doOutput = true
                    connection.setRequestProperty("Content-Type", "application/json")
                    connection.outputStream.use { it.write(body.toString().toByteArray()) }
                }
                connection.check()
                val text = connection.inputStream.use { it.readBytes().decodeToString() }
                if (text.isEmpty()) JSONObject() else parsed(text) ?: throw IOException("unexpected answer")
            } finally {
                connection.disconnect()
            }
        }
    }

    /** Le répertoire des magasins et sa version, ou rien si le téléphone a déjà [known]. */
    suspend fun directory(known: String?): Pair<String, String>? = withContext(Dispatchers.IO) {
        renewing { token ->
            val connection = open("/stores/directory", token) // Android décompresse de lui-même
            try {
                if (known != null) connection.setRequestProperty("If-None-Match", known)
                if (connection.responseCode == HttpURLConnection.HTTP_NOT_MODIFIED) return@renewing null
                connection.check()
                val text = connection.inputStream.use { it.readBytes().decodeToString() }
                (connection.getHeaderField("ETag") ?: throw IOException("no version")) to text
            } finally {
                connection.disconnect()
            }
        }
    }

    /** Appelle [changed] à chaque annonce du serveur, jusqu'à la fin du flux. */
    suspend fun listen(changed: suspend () -> Unit) = coroutineScope {
        val opened = CompletableDeferred<HttpURLConnection>()
        // La lecture ne s'interrompt qu'en coupant la connexion, hors du fil de l'écran
        val closer = launch(Dispatchers.IO) {
            val connection = opened.await()
            try {
                awaitCancellation()
            } finally {
                connection.disconnect()
            }
        }
        try {
            withContext(Dispatchers.IO) {
                val lines = renewing { token ->
                    val connection = open("/events", token)
                    connection.setRequestProperty("Accept", "text/event-stream")
                    connection.check()
                    opened.complete(connection)
                    connection.inputStream.bufferedReader()
                }
                while (true) {
                    val line = lines.readLine() ?: break
                    if (line.startsWith("data:")) changed()
                }
            }
        } finally {
            closer.cancel()
        }
    }

    private fun open(path: String, token: String) = connect("${BuildConfig.SERVER}/api/v1$path").apply {
        setRequestProperty("Authorization", "Bearer $token")
    }

    private suspend fun <T> renewing(action: (token: String) -> T): T =
        try {
            action(token(false))
        } catch (e: ApiError) {
            if (e.status != 401) throw e
            try {
                action(token(true))
            } catch (again: ApiError) {
                throw if (again.status == 401) SignedOut() else again
            }
        }

    private fun HttpURLConnection.check() {
        val status = responseCode
        if (status in 200..299) return
        val code = errorStream?.use { it.readBytes().decodeToString() }?.let(::parsed)?.text("code")
        // Le reste est un serveur ou un proxy en difficulté : cela passera
        if (status in 400..499 && status != 408 && status != 429 && (code != null || status == 401)) {
            throw ApiError(status, code)
        }
        throw IOException("status $status")
    }
}

private fun parsed(text: String) = runCatching { JSONObject(text) }.getOrNull()

fun JSONObject.text(name: String): String? = if (isNull(name)) null else getString(name)

fun JSONObject.objects(name: String): List<JSONObject> = getJSONArray(name).objects()

fun JSONArray.objects() = (0 until length()).map(::getJSONObject)
