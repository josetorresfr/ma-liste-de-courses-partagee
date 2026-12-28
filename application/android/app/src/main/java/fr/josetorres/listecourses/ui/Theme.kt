package fr.josetorres.listecourses.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import fr.josetorres.listecourses.R

// Les mêmes couleurs que la page de connexion (thème Keycloak)

internal val LightColors = scheme(
    lightColorScheme(), page = Color(0xFFF2F7F0), card = Color.White, ink = Color(0xFF1C2F24), muted = Color(0xFF4D6355),
    line = Color(0xFFCBDACD), brand = Color(0xFF2B6E43), onBrand = Color.White, soft = Color(0xFFD6EADB),
    danger = Color(0xFFA3262A), onDanger = Color.White,
)

internal val DarkColors = scheme(
    darkColorScheme(), page = Color(0xFF14201A), card = Color(0xFF1E2D25), ink = Color(0xFFE3EEE6), muted = Color(0xFFA9BDB0),
    line = Color(0xFF3B4F43), brand = Color(0xFF8CD3A3), onBrand = Color(0xFF0E2A18), soft = Color(0xFF2A4635),
    danger = Color(0xFFFFB3AE), onDanger = Color(0xFF4A0D0F),
)

private fun scheme(
    base: ColorScheme, page: Color, card: Color, ink: Color, muted: Color, line: Color, brand: Color, onBrand: Color,
    soft: Color, danger: Color, onDanger: Color,
) = base.copy(
    primary = brand, onPrimary = onBrand, primaryContainer = soft, onPrimaryContainer = ink,
    secondary = brand, onSecondary = onBrand, secondaryContainer = soft, onSecondaryContainer = ink,
    background = page, onBackground = ink, surface = page, onSurface = ink, surfaceVariant = card, onSurfaceVariant = muted,
    surfaceContainerLowest = card, surfaceContainerLow = card, surfaceContainer = card, surfaceContainerHigh = card,
    surfaceContainerHighest = card, inverseSurface = ink, inverseOnSurface = page, inversePrimary = soft,
    outline = muted, outlineVariant = line, error = danger, onError = onDanger,
)

/** Une police variable : un seul fichier pour toutes les graisses. */
@OptIn(ExperimentalTextApi::class)
private val figtree = FontFamily(
    listOf(FontWeight.Normal, FontWeight.Medium, FontWeight.SemiBold).map {
        Font(R.font.figtree, it, variationSettings = FontVariation.Settings(FontVariation.weight(it.weight)))
    },
)

private fun typography(): Typography {
    val base = Typography()
    fun TextStyle.sized(size: Int, line: Int, weight: FontWeight = FontWeight.Normal) =
        copy(fontFamily = figtree, fontSize = size.sp, lineHeight = line.sp, fontWeight = weight, letterSpacing = 0.sp)
    return Typography(
        headlineMedium = base.headlineMedium.sized(26, 34, FontWeight.SemiBold),
        headlineSmall = base.headlineSmall.sized(22, 30, FontWeight.SemiBold),
        titleLarge = base.titleLarge.sized(20, 28, FontWeight.SemiBold),
        titleMedium = base.titleMedium.sized(17, 24, FontWeight.SemiBold),
        titleSmall = base.titleSmall.sized(14, 20, FontWeight.SemiBold),
        bodyLarge = base.bodyLarge.sized(17, 24),
        bodyMedium = base.bodyMedium.sized(15, 21),
        bodySmall = base.bodySmall.sized(14, 20),
        labelLarge = base.labelLarge.sized(16, 22, FontWeight.Medium),
        labelMedium = base.labelMedium.sized(14, 20, FontWeight.Medium),
        labelSmall = base.labelSmall.sized(14, 20, FontWeight.Medium),
    )
}

/** Clair ou sombre, comme le téléphone (GEN-5). */
@Composable
fun AppTheme(content: @Composable () -> Unit) =
    MaterialTheme(if (isSystemInDarkTheme()) DarkColors else LightColors, typography = remember { typography() }, content = content)
