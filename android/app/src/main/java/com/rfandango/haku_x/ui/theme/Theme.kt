package com.rfandango.haku_x.ui.theme

import android.content.Context
import android.content.res.Configuration
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material.ripple.RippleAlpha
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RippleConfiguration
import androidx.compose.material3.RippleDefaults
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import com.rfandango.haku_x.data.AppPrefs
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** hakuX's look: white surfaces and the Xbox-era green, as the app had before Compose. */
private val HakuXColors = lightColorScheme(
  primary = Color(0xFF2E7D32),
  onPrimary = Color.White,
  primaryContainer = Color(0xFFC8E6C9),
  onPrimaryContainer = Color(0xFF1B5E20),
  secondary = Color(0xFF2E7D32),
  onSecondary = Color.White,
  secondaryContainer = Color(0xFFE8F5E9),
  onSecondaryContainer = Color(0xFF1B5E20),
  background = Color.White,
  onBackground = Color(0xFF1C1B1F),
  surface = Color.White,
  onSurface = Color(0xFF1C1B1F),
  surfaceVariant = Color(0xFFF5F5F5),
  onSurfaceVariant = Color(0xFF5F6368),
  surfaceContainerLowest = Color.White,
  surfaceContainerLow = Color(0xFFFAFAFA),
  surfaceContainer = Color(0xFFF5F5F5),
  surfaceContainerHigh = Color(0xFFEEEEEE),
  surfaceContainerHighest = Color(0xFFE8E8E8),
  outline = Color(0xFFDADCE0),
  outlineVariant = Color(0xFFE0E0E0),
  error = Color(0xFFD32F2F),
)

/** The same at night: near-black surfaces, the green lightened to read on them. */
private val HakuXDarkColors = darkColorScheme(
  primary = Color(0xFF39FF14),
  onPrimary = Color(0xFF001B05),
  primaryContainer = Color(0xFF075B19),
  onPrimaryContainer = Color(0xFFB7FFB0),
  secondary = Color(0xFF83F28C),
  onSecondary = Color(0xFF003A0B),
  secondaryContainer = Color(0xFF23392A),
  onSecondaryContainer = Color(0xFFC8E6C9),
  background = Color(0xFF050806),
  onBackground = Color(0xFFE6E6E6),
  surface = Color(0xFF080D09),
  onSurface = Color(0xFFE6E6E6),
  surfaceVariant = Color(0xFF111B14),
  onSurfaceVariant = Color(0xFFB4B8BC),
  surfaceContainerLowest = Color(0xFF0E0E0E),
  surfaceContainerLow = Color(0xFF08110A),
  surfaceContainer = Color(0xFF0D1710),
  surfaceContainerHigh = Color(0xFF142219),
  surfaceContainerHighest = Color(0xFF1A2B20),
  outline = Color(0xFF397346),
  outlineVariant = Color(0xFF203D29),
  error = Color(0xFFEF9A9A),
)


/** One complete RespawnX theme (Parte 1 da melhoria visual): every surface —
 * setup, settings, quick menu, icons, sliders and the touch buttons — reads
 * its colours from here, so picking a theme restyles the whole emulator. */
data class RespawnPalette(
  val id: String, val label: String,
  val primary: Long, val secondary: Long, val tertiary: Long,
  val background: Long, val surface: Long, val container: Long,
  val outline: Long, val onSurface: Long, val onSurfaceVariant: Long,
) {
  val primaryInt get() = primary.toInt()
  val secondaryInt get() = secondary.toInt()
  val tertiaryInt get() = tertiary.toInt()
  val backgroundInt get() = background.toInt()
  val surfaceInt get() = surface.toInt()
  val containerInt get() = container.toInt()
  val outlineInt get() = outline.toInt()
  val onSurfaceInt get() = onSurface.toInt()
  val onSurfaceVariantInt get() = onSurfaceVariant.toInt()
  fun scheme() = darkColorScheme(
    primary = Color(primary), onPrimary = Color(background),
    primaryContainer = Color(container), onPrimaryContainer = Color(secondary),
    secondary = Color(secondary), onSecondary = Color(background),
    secondaryContainer = Color(surface), onSecondaryContainer = Color(onSurface),
    tertiary = Color(tertiary), onTertiary = Color(background),
    tertiaryContainer = Color(container), onTertiaryContainer = Color(tertiary),
    background = Color(background), onBackground = Color(onSurface),
    surface = Color(surface), onSurface = Color(onSurface),
    surfaceVariant = Color(container), onSurfaceVariant = Color(onSurfaceVariant),
    surfaceContainerLowest = Color(background), surfaceContainerLow = Color(surface),
    surfaceContainer = Color(container), surfaceContainerHigh = Color(container),
    surfaceContainerHighest = Color(outline),
    outline = Color(outline), outlineVariant = Color(container),
    error = Color(0xFFFF8A80), onError = Color(0xFF2B0000),
  )
}

/** The eleven included themes, in the order the picker shows them. */
val RespawnPalettes = listOf(
  RespawnPalette("tema-cristal", "Cristal lapidado", 0xFF8FE8FF, 0xFFD8F6FF, 0xFFB79CFF, 0xFF070B1E, 0xFF0E1633, 0xFF1B2A5E, 0xFF3E6FD9, 0xFFF2F8FF, 0xFFA9BEDD),
  RespawnPalette("tema-esmeralda", "Cromado esmeralda", 0xFF2BFF88, 0xFFB9FFD9, 0xFFD7E3DE, 0xFF03120A, 0xFF082016, 0xFF0E3A24, 0xFF1E7A4C, 0xFFEFFFF5, 0xFFA7C9B4),
  RespawnPalette("tema-dourado", "Dourado e preto luxo", 0xFFFFC93C, 0xFFFFE9A8, 0xFFC9920E, 0xFF0D0A02, 0xFF1A1405, 0xFF33270A, 0xFF8A6A14, 0xFFFFF6DE, 0xFFD8C79A),
  RespawnPalette("tema-rubi", "Rubi", 0xFFFF3B5C, 0xFFFFC2CE, 0xFFFF8A5C, 0xFF160308, 0xFF26060F, 0xFF47101F, 0xFF9E2440, 0xFFFFF0F3, 0xFFDDA9B4),
  RespawnPalette("tema-safira", "Safira azul", 0xFF3D8BFF, 0xFFC4DEFF, 0xFF38E1FF, 0xFF020A1C, 0xFF061733, 0xFF0C2C5E, 0xFF1E5CB8, 0xFFEFF6FF, 0xFFA9C2E0),
  RespawnPalette("tema-ametista", "Ametista roxa", 0xFFB45CFF, 0xFFE7CCFF, 0xFFFF5CD0, 0xFF10031F, 0xFF1E0838, 0xFF38135F, 0xFF7430B8, 0xFFF8F0FF, 0xFFC6A9E0),
  RespawnPalette("tema-prata-platina", "Prata platina", 0xFFE8EDF2, 0xFFFFFFFF, 0xFF9FB4C7, 0xFF0A0C0F, 0xFF161A20, 0xFF262D36, 0xFF5B6B7D, 0xFFF7FAFC, 0xFFB9C4CF),
  RespawnPalette("tema-carbono", "Carbono", 0xFFFF6A1A, 0xFFFFD2B8, 0xFFFFC21A, 0xFF0B0B0C, 0xFF171719, 0xFF28282C, 0xFF55555E, 0xFFF5F5F5, 0xFFBDBDC4),
  RespawnPalette("tema-militar", "Militar", 0xFFB7C94A, 0xFFE6EBC0, 0xFFD9A441, 0xFF0D1005, 0xFF1A2010, 0xFF303A1C, 0xFF66743A, 0xFFF4F6E8, 0xFFBFC7A3),
  RespawnPalette("tema-retro-arcade", "Retrô Arcade", 0xFFFF2FB3, 0xFFFFC7EC, 0xFF22E6FF, 0xFF12031F, 0xFF20073A, 0xFF3A0F66, 0xFF7A2BD9, 0xFFFFF0FA, 0xFFD3A9E0),
  RespawnPalette("tema-oceano", "Oceano profundo", 0xFF19E3C2, 0xFFC2FFF2, 0xFF2FA8FF, 0xFF02141A, 0xFF062630, 0xFF0B4453, 0xFF147A8F, 0xFFEFFCFA, 0xFFA3CBD3),
)

/** The classic dark-green look, as a palette for the view-based screens. */
val DefaultPalette = RespawnPalette(
  "dark", "Escuro", 0xFF39FF14, 0xFFB7FFB0, 0xFF83F28C,
  0xFF050806, 0xFF0D1710, 0xFF142219, 0xFF397346, 0xFFE6E6E6, 0xFFB4B8BC,
)

fun respawnPalette(id: String): RespawnPalette? = RespawnPalettes.firstOrNull { it.id == id }

/**
 * The app's theme setting (AppPrefs.theme: the phone's, light or dark), held for the screens to
 * follow as it changes (the settings set it).
 */
object AppTheme {
  private val _mode = MutableStateFlow(AppPrefs.THEME_DARK)
  val mode: StateFlow<String> = _mode

  fun load(context: Context) {
    _mode.value = AppPrefs(context).theme
  }

  fun set(context: Context, value: String) {
    AppPrefs(context).theme = value
    _mode.value = value
  }

  /** Dark, for the setting and the phone's own night mode (systemDark). */
  fun isDark(mode: String, systemDark: Boolean) =
    mode == AppPrefs.THEME_DARK || (mode == AppPrefs.THEME_SYSTEM && systemDark) ||
      respawnPalette(mode) != null

  /** The palette in force: the chosen theme, or the classic dark green. */
  fun palette(context: Context): RespawnPalette =
    respawnPalette(AppPrefs(context).theme) ?: DefaultPalette

  /** Dark, as a view-based screen starts (the game's activity: its menus): the setting, read now. */
  fun isDark(context: Context) = isDark(
    AppPrefs(context).theme,
    (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES,
  )
}

/** Dark, as the theme setting is now (Compose: followed as it or the phone's night mode changes). */
@Composable
fun appInDarkTheme(): Boolean {
  val mode by AppTheme.mode.collectAsState()
  return AppTheme.isDark(mode, isSystemInDarkTheme())
}

/**
 * What has a controller's (or keyboard's) focus stands out: its highlight at 24 %, Material's 10 % is
 * hard to find on a handheld's screen. Presses and the rest are Material's.
 */
@OptIn(ExperimentalMaterial3Api::class)
private val FocusRipple = RippleDefaults.RippleAlpha.let {
  RippleConfiguration(
    rippleAlpha = RippleAlpha(
      draggedAlpha = it.draggedAlpha,
      focusedAlpha = 0.24f,
      hoveredAlpha = it.hoveredAlpha,
      pressedAlpha = it.pressedAlpha,
    ),
  )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HakuXTheme(dark: Boolean = true, content: @Composable () -> Unit) {
  // The chosen theme restyles every Compose screen; without one, the
  // classic dark neon-green identity stays.
  val mode by AppTheme.mode.collectAsState()
  val scheme = respawnPalette(mode)?.scheme() ?: HakuXDarkColors
  MaterialTheme(colorScheme = scheme) {
    CompositionLocalProvider(LocalRippleConfiguration provides FocusRipple, content = content)
  }
}
