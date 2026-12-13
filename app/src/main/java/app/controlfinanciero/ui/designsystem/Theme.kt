package app.controlfinanciero.ui.designsystem

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Colores semánticos. Ninguna pantalla usa colores sueltos: todo sale de aquí. */
@Immutable
data class AppColors(
    val background: Color,
    val surface: Color,
    val surfaceRaised: Color,
    val label: Color,
    val secondaryLabel: Color,
    val tertiaryLabel: Color,
    val separator: Color,
    val fill: Color,
    val accent: Color,
    val onAccent: Color,
    val positive: Color,
    val negative: Color,
    val warning: Color,
    /** Series de los gráficos; validadas para daltonismo y contraste en ambos temas. */
    val seriesIncome: Color,
    val seriesExpense: Color,
    val isDark: Boolean,
)

private val LightColors = AppColors(
    background = Color(0xFFF2F2F7),
    surface = Color(0xFFFFFFFF),
    surfaceRaised = Color(0xFFFFFFFF),
    label = Color(0xFF1C1C1E),
    secondaryLabel = Color(0xFF6C6C70),
    tertiaryLabel = Color(0xFFA1A1A6),
    separator = Color(0x1F3C3C43),
    fill = Color(0x1F787880),
    accent = Color(0xFF007AFF),
    onAccent = Color(0xFFFFFFFF),
    positive = Color(0xFF1F8A3D),
    negative = Color(0xFFD9342B),
    warning = Color(0xFFC46A00),
    seriesIncome = Color(0xFF007AFF),
    seriesExpense = Color(0xFFD97700),
    isDark = false,
)

private val DarkColors = AppColors(
    background = Color(0xFF000000),
    surface = Color(0xFF1C1C1E),
    surfaceRaised = Color(0xFF2C2C2E),
    label = Color(0xFFFFFFFF),
    secondaryLabel = Color(0xFFAEAEB2),
    tertiaryLabel = Color(0xFF6E6E73),
    separator = Color(0x5C545458),
    fill = Color(0x3D787880),
    accent = Color(0xFF0A84FF),
    onAccent = Color(0xFFFFFFFF),
    positive = Color(0xFF30D158),
    negative = Color(0xFFFF453A),
    warning = Color(0xFFFF9F0A),
    seriesIncome = Color(0xFF0A84FF),
    seriesExpense = Color(0xFFD97700),
    isDark = true,
)

object Spacing {
    val xs = 4.dp
    val sm = 8.dp
    val md = 12.dp
    val lg = 16.dp
    val xl = 24.dp
    val xxl = 32.dp
}

object Radii {
    val sm = 10.dp
    val md = 14.dp
    val lg = 20.dp
}

/** Escala tipográfica. Los montos usan cifras tabulares para que no "bailen" al cambiar. */
object Type {
    private const val TABULAR = "tnum"
    val largeTitle = TextStyle(fontSize = 34.sp, lineHeight = 41.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.2.sp)
    val title = TextStyle(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.Bold)
    val headline = TextStyle(fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold)
    val body = TextStyle(fontSize = 17.sp, lineHeight = 22.sp)
    val callout = TextStyle(fontSize = 16.sp, lineHeight = 21.sp)
    val subhead = TextStyle(fontSize = 15.sp, lineHeight = 20.sp)
    val footnote = TextStyle(fontSize = 13.sp, lineHeight = 18.sp)
    val caption = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Medium)

    val moneyHero = TextStyle(fontSize = 40.sp, lineHeight = 46.sp, fontWeight = FontWeight.Bold, fontFeatureSettings = TABULAR)
    val moneyLarge = TextStyle(fontSize = 28.sp, lineHeight = 34.sp, fontWeight = FontWeight.Bold, fontFeatureSettings = TABULAR)
    val money = TextStyle(fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = TABULAR)
    val moneySmall = TextStyle(fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium, fontFeatureSettings = TABULAR)
}

/** Colores que se pueden asignar a categorías y cuentas. */
val SwatchPalette: List<Long> = listOf(
    0xFF0A84FF, 0xFF34C759, 0xFFFF9500, 0xFFFF375F, 0xFFBF5AF2, 0xFF5E5CE6,
    0xFF30B0C7, 0xFFFFCC00, 0xFFFF6482, 0xFF64D2FF, 0xFFAC8E68, 0xFF8E8E93,
)

private val LocalAppColors = staticCompositionLocalOf { LightColors }

object Ui {
    val colors: AppColors
        @Composable @ReadOnlyComposable get() = LocalAppColors.current
}

@Composable
fun AppTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val colors = if (dark) DarkColors else LightColors
    // El esquema de Material se deriva de los mismos tokens para que hojas, diálogos y
    // selectores de fecha se vean igual que el resto de la app.
    val scheme = if (dark) {
        darkColorScheme(
            primary = colors.accent, onPrimary = colors.onAccent,
            background = colors.background, onBackground = colors.label,
            surface = colors.surface, onSurface = colors.label,
            surfaceVariant = colors.surfaceRaised, onSurfaceVariant = colors.secondaryLabel,
            surfaceContainer = colors.surface, surfaceContainerLow = colors.surface,
            surfaceContainerHigh = colors.surfaceRaised, surfaceContainerHighest = colors.surfaceRaised,
            outline = colors.tertiaryLabel, outlineVariant = colors.separator,
            error = colors.negative, primaryContainer = colors.accent, onPrimaryContainer = colors.onAccent,
            secondaryContainer = colors.surfaceRaised, onSecondaryContainer = colors.label,
        )
    } else {
        lightColorScheme(
            primary = colors.accent, onPrimary = colors.onAccent,
            background = colors.background, onBackground = colors.label,
            surface = colors.surface, onSurface = colors.label,
            surfaceVariant = colors.background, onSurfaceVariant = colors.secondaryLabel,
            surfaceContainer = colors.surface, surfaceContainerLow = colors.surface,
            surfaceContainerHigh = colors.surface, surfaceContainerHighest = colors.background,
            outline = colors.tertiaryLabel, outlineVariant = colors.separator,
            error = colors.negative, primaryContainer = colors.accent, onPrimaryContainer = colors.onAccent,
            secondaryContainer = colors.background, onSecondaryContainer = colors.label,
        )
    }
    CompositionLocalProvider(LocalAppColors provides colors) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}
