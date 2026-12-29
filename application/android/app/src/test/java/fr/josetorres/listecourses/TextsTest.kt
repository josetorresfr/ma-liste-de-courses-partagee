package fr.josetorres.listecourses

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

class TextsTest {
    @Test
    fun `les noms se comparent sans accents ni majuscules`() {
        assertEquals("creme fraiche", plain("  Crème   FRAÎCHE "))
        assertEquals("oeufs", plain("Œufs"))
    }

    @Test
    fun `un de plus`() {
        val expected = mapOf(null to "2", "" to "2", "1" to "2", "9" to "10", "2 L" to "3 L", "un peu" to "un peu + 1")
        for ((before, after) in expected) assertEquals(after, oneMore(before))
        assertTrue(oneMore("x".repeat(MAX_QUANTITY)).length <= MAX_QUANTITY)
        assertTrue(oneMore("9" + "x".repeat(MAX_QUANTITY - 1)).length <= MAX_QUANTITY)
    }

    @Test
    fun `une phrase dictee devient un article`() {
        assertEquals("Lait demi-écrémé", dictated(" lait  demi-écrémé. "))
        assertEquals("Œufs", dictated("œufs"))
        assertEquals("", dictated(" . "))
        assertEquals(MAX_ITEM, dictated("x".repeat(300)).length)
    }

    @Test
    fun `les dates se lisent dans les deux langues`() {
        val paris = ZoneId.of("Europe/Paris")
        val today = LocalDate.of(2026, 12, 28)
        val at = today.atTime(14, 32).atZone(paris).toInstant().toEpochMilli()
        assertEquals("14:32", moment(at, Locale.FRENCH, today, paris))
        assertEquals("28 décembre à 14:32", moment(at, Locale.FRENCH, today.plusDays(2), paris))
        assertEquals("28 décembre 2026 à 14:32", moment(at, Locale.FRENCH, today.plusDays(9), paris))
        assertEquals("Décembre 2026", month(at, Locale.FRENCH, paris))
        assertEquals("28 December at 14:32", moment(at, Locale.ENGLISH, today.plusDays(2), paris))
        assertEquals("December 2026", month(at, Locale.ENGLISH, paris))
    }

    @Test
    fun `seule la variante de debogage parle a localhost sans HTTPS`() {
        assertTrue(isAllowed("https", "courses.example.org", debug = false))
        assertTrue(isAllowed("http", "localhost", debug = true))
        assertFalse(isAllowed("http", "localhost", debug = false))
        assertFalse(isAllowed("http", "courses.example.org", debug = true))
    }
}
