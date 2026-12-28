package fr.josetorres.listecourses

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import fr.josetorres.listecourses.ui.DarkColors
import fr.josetorres.listecourses.ui.LightColors
import org.junit.Assert.assertTrue
import org.junit.Test

class ThemeTest {
    private fun contrast(a: Color, b: Color): Float {
        val (dark, light) = listOf(a.luminance(), b.luminance()).sorted()
        return (light + 0.05f) / (dark + 0.05f)
    }

    @Test
    fun `les textes restent lisibles en clair et en sombre`() {
        for (c in listOf(LightColors, DarkColors)) {
            val pairs = listOf(
                c.onSurface to c.surface, c.onSurface to c.surfaceContainer, c.onSurfaceVariant to c.surface,
                c.onSurfaceVariant to c.surfaceContainer, c.primary to c.surface, c.primary to c.surfaceContainer,
                c.primary to c.primaryContainer, c.onPrimary to c.primary, c.onPrimaryContainer to c.primaryContainer,
                c.error to c.surface, c.error to c.surfaceContainer, c.inverseOnSurface to c.inverseSurface,
            )
            for ((text, behind) in pairs) assertTrue("$text sur $behind", contrast(text, behind) >= 4.5f)
        }
    }
}
