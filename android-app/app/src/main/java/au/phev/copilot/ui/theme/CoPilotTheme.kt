package au.phev.copilot.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import au.phev.copilot.core.i18n.AppLanguage
import au.phev.copilot.core.i18n.BilingualStrings

val LocalAppLanguage = staticCompositionLocalOf { AppLanguage.ZH }
val LocalStrings = staticCompositionLocalOf { BilingualStrings(AppLanguage.ZH) }

private val LightColors = lightColorScheme(
    primary = Color(0xFF00695C),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFB2DFDB),
    onPrimaryContainer = Color(0xFF00201B),
    secondary = Color(0xFF1565C0),
    secondaryContainer = Color(0xFFD1E4FF),
    error = Color(0xFFC62828),
    background = Color(0xFFF6F8FA),
    surface = Color.White
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF4DB6AC),
    onPrimary = Color(0xFF003730),
    primaryContainer = Color(0xFF004F45),
    onPrimaryContainer = Color(0xFFB2DFDB),
    secondary = Color(0xFF90CAF9),
    secondaryContainer = Color(0xFF0D47A1),
    error = Color(0xFFEF5350),
    background = Color(0xFF101418),
    surface = Color(0xFF1A2027)
)

@Composable
fun CoPilotTheme(
    language: AppLanguage,
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    val strings = remember(language) { BilingualStrings(language) }
    CompositionLocalProvider(
        LocalAppLanguage provides language,
        LocalStrings provides strings
    ) {
        MaterialTheme(
            colorScheme = if (darkTheme) DarkColors else LightColors,
            content = content
        )
    }
}
