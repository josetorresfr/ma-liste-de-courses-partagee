package fr.josetorres.listecourses

import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class, sdk = [35])
class AlertsTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val manager = context.getSystemService(NotificationManager::class.java)
    private val alerts = Alerts(context)

    private fun receive(id: String, version: Int, text: String = "$id $version", list: String = "l1", user: String = "marie", me: String? = "marie") =
        alerts.received(mapOf("id" to id, "version" to "$version", "kind" to "purchase", "list" to list, "text" to text, "user" to user), me)

    private val shown get() = manager.activeNotifications.map { it.notification.extras.getString(Notification.EXTRA_TEXT) }

    /** Android regroupe à part, sous « silent », ce qui ne doit pas sonner. */
    private val silent get() = manager.activeNotifications.map { it.notification.group == "silent" }

    @Test
    fun `une seule notification est mise à jour, et ne sonne qu'une fois`() {
        receive("n1", 1, "Paul a acheté Lait")
        assertEquals(listOf(false), silent)
        receive("n1", 6, "Paul a acheté 6 articles")
        assertEquals(listOf("Paul a acheté 6 articles"), shown)
        assertEquals(listOf(true), silent)
        receive("n1", 3, "arrivé en retard")
        assertEquals(listOf("Paul a acheté 6 articles"), shown)
        // Balayée par la personne, la suite ne sonne pas non plus
        manager.cancelAll()
        receive("n1", 7)
        assertEquals(listOf(true), silent)
        receive("n2", 1)
        assertEquals(2, shown.size)
    }

    @Test
    fun `rien pour la liste à l'écran, dont les notifications disparaissent`() {
        receive("n1", 1)
        receive("n2", 1, list = "l2")
        alerts.viewing("l1")
        assertEquals(listOf("n2 1"), shown)
        receive("n1", 2)
        receive("n3", 1)
        assertEquals(listOf("n2 1"), shown)
        alerts.viewing(null)
        receive("n3", 2)
        assertEquals(setOf("n2 1", "n3 2"), shown.toSet())
        assertTrue("la première qui s'affiche sonne", silent.none { it })
    }

    @Test
    fun `rien pour la personne précédente, ni après la déconnexion`() {
        receive("n1", 1, user = "paul")
        receive("n1", 1, me = null)
        assertEquals(emptyList<String>(), shown)
    }

    @Test
    fun `les canaux suivent la langue`() {
        fun name() = manager.getNotificationChannel("purchase").name
        alerts.nameChannels(context.inLanguage("en"))
        assertEquals("Purchases", name())
        alerts.nameChannels(context.inLanguage("fr"))
        assertEquals("Achats", name())
    }

    @Test
    fun `un appui ouvre la liste`() {
        receive("n1", 1)
        val intent = shadowOf(manager.activeNotifications.single().notification.contentIntent).savedIntent
        assertEquals("l1", Alerts.listOf(intent))
        assertNull(Alerts.listOf(Intent(intent).addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY)))
        assertNull(Alerts.listOf(null))
    }

    @Test
    fun `le serveur connaît ce téléphone tant que les notifications sont permises`() = runBlocking {
        val calls = mutableListOf<String>()
        var cut = false
        val server = object : Remote {
            override suspend fun call(method: String, path: String, body: JSONObject?): JSONObject {
                if (cut) throw IOException("cut")
                calls += method + (body?.let { " " + it.getString("token") + " " + it.getString("language") } ?: "")
                return JSONObject()
            }
        }
        alerts.register(server, "marie", "fr") { null }
        cut = true
        assertTrue(runCatching { alerts.register(server, "marie", "fr") { "t1" } }.isFailure)
        cut = false
        repeat(2) { alerts.register(server, "marie", "fr") { "t1" } }
        alerts.register(server, "marie", "fr") { "t2" }
        alerts.register(server, "paul", "fr") { "t2" }
        alerts.register(server, "paul", "en") { "t2" }
        assertEquals(listOf("PUT t1 fr", "PUT t2 fr", "PUT t2 fr", "PUT t2 en"), calls)
        shadowOf(manager).setNotificationsEnabled(false)
        repeat(2) { alerts.register(server, "paul", "fr") { error("aucun jeton n'est demandé") } }
        shadowOf(manager).setNotificationsEnabled(true)
        alerts.register(server, "paul", "fr") { "t2" }
        repeat(2) { alerts.leave(server) }
        assertEquals(listOf("DELETE", "PUT t2 fr", "DELETE"), calls.drop(4))
    }
}
