package com.rfandango.haku_x.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rfandango.haku_x.BuildConfig
import com.rfandango.haku_x.R
import com.rfandango.haku_x.data.AppPrefs
import com.rfandango.haku_x.GpuDriverHelper
import com.rfandango.haku_x.data.GameOverrides
import com.rfandango.haku_x.data.GameSetting
import com.rfandango.haku_x.data.PerGameDriver
import com.rfandango.haku_x.data.RecommendedSettings
import com.rfandango.haku_x.overlay.GenreHud
import com.rfandango.haku_x.overlay.HudGenre
import com.rfandango.haku_x.ui.common.ChoiceDialog
import com.rfandango.haku_x.ui.common.HakuXGreen
import com.rfandango.haku_x.ui.common.Hint
import com.rfandango.haku_x.ui.common.Section
import com.rfandango.haku_x.ui.common.SubScreen
import com.rfandango.haku_x.ui.common.SwitchItem
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A setting a game can override: its values (as stored) and how they read. */
private class Overridable(
  val setting: GameSetting,
  val title: Int,
  val values: List<String>,
  val global: (AppPrefs) -> String,
  val label: @Composable (String) -> String,
  /** Title as text, for the item-6 settings without a string resource yet. */
  val titleText: String? = null,
) {
  @Composable fun titleLabel(): String = titleText ?: stringResource(title)
}

private val ON_OFF = listOf("true", "false")

@Composable
private fun onOff(value: String) =
  stringResource(if (value == "true") R.string.game_settings_on else R.string.game_settings_off)

private val SECTIONS: List<Pair<Int, List<Overridable>>> = listOf(
  R.string.settings_section_graphics to listOf(
    Overridable(GameSetting.TEXTURE_DUMP, R.string.settings_texture_dump, ON_OFF, { it.textureDumpEnabled.toString() }, { onOff(it) }),
    Overridable(GameSetting.CUSTOM_TEXTURES_ENABLED, R.string.settings_custom_textures, ON_OFF, { it.customTexturesEnabled.toString() }, { onOff(it) }),
    Overridable(GameSetting.RENDER_SCALE_HALF, R.string.settings_scale, (1..16).map { it.toString() }, { it.renderScaleHalfSteps.toString() }, { scaleHalfLabel(it.toInt()) }),
    Overridable(GameSetting.FXAA, R.string.settings_fxaa, ON_OFF, { it.fxaa.toString() }, { onOff(it) }),
    Overridable(GameSetting.UPSCALE, R.string.settings_upscale, UPSCALERS, { it.upscaleFilter }, { stringResource(upscaleLabel(it)) }),
    Overridable(GameSetting.CAS, R.string.settings_cas, ON_OFF, { it.cas.toString() }, { onOff(it) }),
    Overridable(GameSetting.CAS_SHARPNESS, R.string.settings_cas_sharpness, listOf("0.0", "0.2", "0.4", "0.6", "0.8", "1.0", "1.2", "1.4", "1.6", "1.8", "2.0"), { it.casSharpness.toString() }, { stringResource(R.string.settings_cas_sharpness_value, it.toFloat()) }),
    Overridable(GameSetting.NIS, R.string.settings_nis, ON_OFF, { it.nis.toString() }, { onOff(it) }),
    Overridable(GameSetting.NIS_SHARPNESS, R.string.settings_nis_sharpness, (0..10).map { (it / 10.0f).toString() }, { it.nisSharpness.toString() }, { stringResource(R.string.settings_nis_sharpness_value, (it.toFloat() * 100).toInt()) }),
    Overridable(GameSetting.POSTFX, R.string.settings_postfx, ON_OFF, { it.postfxEnabled.toString() }, { onOff(it) }),
    Overridable(GameSetting.POSTFX_BLOOM, R.string.settings_postfx_bloom, ON_OFF, { it.postfxBloom.toString() }, { onOff(it) }),
    Overridable(GameSetting.POSTFX_BLOOM_STRENGTH, R.string.settings_postfx_bloom_strength, listOf("0.0", "0.2", "0.4", "0.6", "0.8", "1.0", "1.2", "1.4", "1.6", "1.8", "2.0"), { it.postfxBloomStrength.toString() }, { stringResource(R.string.settings_postfx_bloom_strength_value, it.toFloat()) }),
    Overridable(GameSetting.POSTFX_VIBRANCE, R.string.settings_postfx_vibrance, ON_OFF, { it.postfxVibrance.toString() }, { onOff(it) }),
    Overridable(GameSetting.POSTFX_VIBRANCE_STRENGTH, R.string.settings_postfx_vibrance_strength, listOf("0.0", "0.2", "0.4", "0.6", "0.8", "1.0", "1.2", "1.4", "1.6", "1.8", "2.0"), { it.postfxVibranceStrength.toString() }, { stringResource(R.string.settings_postfx_vibrance_strength_value, it.toFloat()) }),
    Overridable(GameSetting.POSTFX_COLOR, R.string.settings_postfx_color, ON_OFF, { it.postfxColor.toString() }, { onOff(it) }),
    Overridable(GameSetting.POSTFX_SATURATION, R.string.settings_postfx_saturation, listOf("0.0", "0.2", "0.4", "0.6", "0.8", "1.0", "1.2", "1.4", "1.6", "1.8", "2.0"), { it.postfxSaturation.toString() }, { stringResource(R.string.settings_postfx_saturation_value, it.toFloat()) }),
    Overridable(GameSetting.POSTFX_VIGNETTE, R.string.settings_postfx_vignette, listOf("0.0", "0.1", "0.2", "0.3", "0.4", "0.5", "0.6", "0.7", "0.8", "0.9", "1.0"), { it.postfxVignette.toString() }, { stringResource(R.string.settings_postfx_vignette_value, it.toFloat()) }),
    Overridable(GameSetting.TEXTURE_DUMP_FORMAT, 0, listOf(AppPrefs.TEXTURE_DUMP_DDS, AppPrefs.TEXTURE_DUMP_PNG, AppPrefs.TEXTURE_DUMP_BOTH), { it.textureDumpFormat }, { when (it) { AppPrefs.TEXTURE_DUMP_PNG -> "PNG"; AppPrefs.TEXTURE_DUMP_BOTH -> "DDS + PNG"; else -> "DDS" } }, "Formato de exportação do dump de texturas"),
    Overridable(GameSetting.ANISOTROPY, 0, ON_OFF, { it.anisotropyEnabled.toString() }, { onOff(it) }, "Filtro anisotrópico"),
    Overridable(GameSetting.ANISOTROPY_LEVEL, 0, listOf("1", "2", "4", "8", "16"), { it.anisotropyLevel.toString() }, { "${it}x" }, "Nível anisotrópico"),
    Overridable(GameSetting.LSFG, 0, ON_OFF, { it.lsfgEnabled.toString() }, { onOff(it) }, "Geração de quadros LSFG"),
    Overridable(GameSetting.LSFG_MULTIPLIER, 0, listOf("2", "3", "4"), { it.lsfgMultiplier.toString() }, { "${it}×" }, "Multiplicador LSFG"),
    Overridable(GameSetting.LSFG_PERFORMANCE, 0, ON_OFF, { it.lsfgPerformanceMode.toString() }, { if (it == "true") "Desempenho" else "Qualidade" }, "Modo LSFG"),
    Overridable(GameSetting.LSFG_FLOW_SCALE, 0, listOf("25", "50", "75", "100"), { it.lsfgFlowScalePercent.toString() }, { "$it%" }, "Flow Scale LSFG"),
    Overridable(GameSetting.POSTFX_BLOOM_THRESHOLD, 0, listOf("0.0", "0.1", "0.2", "0.3", "0.4", "0.5", "0.6", "0.7", "0.75", "0.8", "0.9", "1.0"), { it.postfxBloomThreshold.toString() }, { "%.2f".format(java.util.Locale.US, it.toFloat()) }, "Limiar do bloom"),
    Overridable(GameSetting.POSTFX_CONTRAST, 0, listOf("0.0", "0.2", "0.4", "0.6", "0.8", "1.0", "1.2", "1.4", "1.6", "1.8", "2.0"), { it.postfxContrast.toString() }, { "%.1f".format(java.util.Locale.US, it.toFloat()) }, "Contraste"),
    Overridable(GameSetting.POSTFX_TEMPERATURE, 0, listOf("-1.0", "-0.8", "-0.6", "-0.4", "-0.2", "0.0", "0.2", "0.4", "0.6", "0.8", "1.0"), { it.postfxTemperature.toString() }, { "%.1f".format(java.util.Locale.US, it.toFloat()) }, "Temperatura"),
    Overridable(GameSetting.ASYNC_SHADERS, R.string.settings_async_shaders, ON_OFF, { it.asyncShaders.toString() }, { onOff(it) }),
    Overridable(GameSetting.PREBUILD_SHADERS, R.string.settings_prebuild_shaders, ON_OFF, { it.prebuildShaders.toString() }, { onOff(it) }),
  ),
  R.string.settings_section_display to listOf(
    Overridable(GameSetting.UNCAPPED, R.string.settings_uncap, ON_OFF, { it.uncapped.toString() }, { onOff(it) }),
    Overridable(GameSetting.ASPECT, R.string.settings_aspect, ASPECTS, { it.aspectRatio }, { stringResource(aspectLabel(it)) }),
    Overridable(GameSetting.SHOW_FPS, R.string.settings_show_fps, ON_OFF, { it.showFps.toString() }, { onOff(it) }),
    Overridable(GameSetting.CONTROLLER_VIBRATION, R.string.controllers_vibration_title, ON_OFF, { it.controllerVibration.toString() }, { onOff(it) }),
    // Segunda etapa: HUD por gênero deste jogo (remapeamento no menu rápido).
    Overridable(GameSetting.HUD_GENRE, 0, HudGenre.entries.map { it.id }, { it.hudGenre }, { HudGenre.from(it).label }, "HUD por gênero (botões deste jogo)"),
    Overridable(GameSetting.HUD_COLOR, 0, GenreHud.colorChoices.map { it.first }, { it.hudColor }, { GenreHud.colorLabel(it) }, "Cor dos botões do HUD"),
    Overridable(GameSetting.HUD_OPACITY, 0, (1..10).map { (it / 10.0f).toString() }, { it.hudOpacity.toString() }, { "${(it.toFloat() * 100).toInt()}%" }, "Transparência dos botões do HUD"),
    Overridable(GameSetting.HUD_SIZE, 0, listOf("0.6", "0.8", "1.0", "1.2", "1.4", "1.6"), { it.hudSize.toString() }, { "${(it.toFloat() * 100).toInt()}%" }, "Tamanho dos botões do HUD"),
    Overridable(GameSetting.HUD_RIGHT_STICK, 0, ON_OFF, { it.hudRightStick.toString() }, { onOff(it) }, "Analógico direito na tela"),
    Overridable(GameSetting.HUD_CAMERA_SWIPE, 0, ON_OFF, { it.hudCameraSwipe.toString() }, { onOff(it) }, "Câmera deslizando o dedo"),
    Overridable(GameSetting.HUD_CAMERA_SENSITIVITY, 0, listOf("0.5", "0.75", "1.0", "1.25", "1.5", "2.0", "2.5", "3.0", "3.5", "4.0", "4.5", "5.0", "5.5", "6.0"), { it.hudCameraSensitivity.toString() }, { "${(it.toFloat() * 100).toInt()}%" }, "Sensibilidade da câmera (deslizar o dedo)"),
    Overridable(GameSetting.HUD_QUICK_BAR, 0, ON_OFF, { it.hudQuickBar.toString() }, { onOff(it) }, "Barra rápida (Start/pausa/salvar/carregar)"),
    Overridable(GameSetting.HUD_DPAD, 0, ON_OFF, { it.hudDpad.toString() }, { onOff(it) }, "D-Pad direcional"),
    Overridable(GameSetting.HUD_DPAD_POSITION, 0, listOf("lado", "baixo", "cima"), { it.hudDpadPosition }, { when (it) { "baixo" -> "Canto inferior esquerdo"; "cima" -> "Esquerda, no meio"; else -> "Ao lado do analógico" } }, "Posição do D-Pad"),
    Overridable(GameSetting.HUD_DPAD_SIZE, 0, listOf("0.7", "0.85", "1.0", "1.15", "1.3", "1.5"), { it.hudDpadSize.toString() }, { "${(it.toFloat() * 100).toInt()}%" }, "Tamanho do D-Pad"),
  ),
  R.string.settings_section_console to listOfNotNull(
    Overridable(GameSetting.LANGUAGE, R.string.settings_language, LANGUAGES, { it.language }, { languageLabel(it) }),
    // debug builds only: elsewhere always on (RunSettings.consoleTiming)
    if (BuildConfig.DEBUG) {
      Overridable(GameSetting.CONSOLE_TIMING, R.string.settings_console_timing, ON_OFF, { it.consoleTiming.toString() }, { onOff(it) })
    } else null,
  ),
  R.string.settings_section_console_video to listOf(
    Overridable(GameSetting.SCREEN_FORMAT, R.string.settings_screen_format, FORMATS, { it.screenFormat }, { stringResource(formatLabel(it)) }),
    Overridable(GameSetting.VIDEO_480P, R.string.settings_480p, ON_OFF, { it.video480p.toString() }, { onOff(it) }),
    Overridable(GameSetting.VIDEO_720P, R.string.settings_720p, ON_OFF, { it.video720p.toString() }, { onOff(it) }),
    Overridable(GameSetting.VIDEO_1080I, R.string.settings_1080i, ON_OFF, { it.video1080i.toString() }, { onOff(it) }),
    Overridable(GameSetting.PAL60, R.string.settings_pal60, ON_OFF, { it.pal60.toString() }, { onOff(it) }),
    Overridable(GameSetting.AV_PACK, R.string.settings_av_cable, CABLES, { it.avPack }, { stringResource(cableLabel(it)) }),
  ),
)

/** One game's settings: each follows the app's until the game overrides it. */
@Composable
fun GameSettingsScreen(gameKey: String, title: String, onBack: () -> Unit, onPlay: (() -> Unit)? = null) {
  val context = LocalContext.current
  val prefs = remember { AppPrefs(context) }
  val overrides = remember(gameKey) { GameOverrides(context, gameKey) }
  val values = remember(gameKey) {
    mutableStateMapOf<GameSetting, String?>().apply { GameSetting.entries.forEach { put(it, overrides[it]) } }
  }
  // Master switch: on means every setting follows the app's (no overrides);
  // off means this game's own values. Turning it on clears the overrides.
  var useGlobal by remember(gameKey) { mutableStateOf(values.values.all { it == null }) }
  var editing by remember { mutableStateOf<Overridable?>(null) }
  // Item 7: the recommended profile for this phone (previewed, applied on tap).
  val recommended = remember { RecommendedSettings.profileFor(context) }
  var recommendedApplied by remember(gameKey) { mutableStateOf<String?>(null) }
  // Item 6: the stored driver packages this game can choose from.
  var drivers by remember { mutableStateOf<List<GpuDriverHelper.DriverMetadata>>(emptyList()) }
  var driverEditing by remember { mutableStateOf(false) }
  LaunchedEffect(gameKey) {
    drivers = withContext(Dispatchers.IO) {
      GpuDriverHelper.init(context)
      GpuDriverHelper.getAvailableDrivers()
    }
  }
  fun driverLabel(id: String?): String = when {
    id == null -> "Global (o driver do app)"
    id == PerGameDriver.SYSTEM -> "Driver do sistema"
    else -> drivers.firstOrNull { it.path?.let { path -> File(path).name } == id }
      ?.let { it.name ?: id.removeSuffix(".zip") } ?: id.removeSuffix(".zip")
  }
  val coverPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
    if (uri != null) {
      runCatching { context.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
      overrides[GameSetting.CUSTOM_3D_COVER] = uri.toString()
      values[GameSetting.CUSTOM_3D_COVER] = uri.toString()
    }
  }
  val customTexturesFolderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
    if (uri != null) {
      runCatching {
        context.contentResolver.takePersistableUriPermission(
          uri,
          android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
        )
      }
      overrides[GameSetting.CUSTOM_TEXTURES_FOLDER] = uri.toString()
      values[GameSetting.CUSTOM_TEXTURES_FOLDER] = uri.toString()
    }
  }

  SubScreen(
    title = stringResource(R.string.game_settings_title),
    subtitle = title,
    onBack = onBack,
    actions = {
      TextButton(
        onClick = {
          overrides.clear()
          GameSetting.entries.forEach { values[it] = null }
          useGlobal = true
        },
        enabled = values.values.any { it != null },
      ) { Text(stringResource(R.string.game_settings_reset)) }
    },
  ) { padding ->
    Column(Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState())) {
      Column(
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp)
          .clip(RoundedCornerShape(20.dp))
          .background(Brush.linearGradient(listOf(MaterialTheme.colorScheme.surfaceContainerHigh, MaterialTheme.colorScheme.surface, MaterialTheme.colorScheme.background)))
          .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(20.dp))
          .padding(20.dp),
      ) {
        Text("PERFIL POR JOGO  /  RESPAWNX", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.secondary, letterSpacing = 1.1.sp)
        Text(title, style = MaterialTheme.typography.headlineSmall, color = Color.White, modifier = Modifier.padding(top = 10.dp), maxLines = 2)
        Text("Configurações individuais deste jogo", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 6.dp))
        if (onPlay != null) {
          Button(
            onClick = onPlay,
            colors = ButtonDefaults.buttonColors(containerColor = HakuXGreen, contentColor = Color.White),
            shape = RoundedCornerShape(10.dp),
            modifier = Modifier.padding(top = 12.dp),
          ) { Text("Jogar", fontWeight = FontWeight.Bold) }
        }
      }

      SwitchItem(
        title = "Usar configurações globais",
        summary = if (useGlobal) "Este jogo segue as configurações do app · toque numa opção abaixo para personalizar só este jogo" else "Este jogo usa valores próprios · ligue para voltar às configurações do app",
        checked = useGlobal,
        onChange = { on ->
          if (on) {
            overrides.clear()
            GameSetting.entries.forEach { values[it] = null }
          }
          useGlobal = on
        },
      )

      Section("RECOMENDADO PARA ESTE CELULAR")
      ListItem(
        headlineContent = { Text("Usar configurações recomendadas") },
        supportingContent = {
          Text(recommendedApplied ?: recommended.summary)
        },
      )
      Button(
        onClick = {
          val applied = RecommendedSettings.apply(context, overrides)
          applied.values.forEach { (setting, value) -> values[setting] = value }
          useGlobal = false
          recommendedApplied = "Aplicado neste jogo: " + applied.summary
        },
        colors = ButtonDefaults.buttonColors(containerColor = HakuXGreen, contentColor = Color.White),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
      ) { Text("Usar configurações recomendadas", fontWeight = FontWeight.Bold) }
      Hint("Grava os valores recomendados no perfil deste jogo (resolução, filtro, anisotrópico, LSFG, shaders). O driver e as opções de imagem/console não são alterados; dá para ajustar cada item abaixo depois.")

      Section("DRIVER DA GPU DESTE JOGO")
      ListItem(
        headlineContent = { Text("Driver da GPU") },
        supportingContent = {
          Text(
            if (values[GameSetting.GPU_DRIVER] != null) {
              "Neste jogo: " + driverLabel(values[GameSetting.GPU_DRIVER])
            } else {
              driverLabel(null)
            } + if (drivers.isEmpty()) " · nenhum driver baixado/armazenado ainda" else "",
          )
        },
        modifier = Modifier.clickable { useGlobal = false; driverEditing = true },
      )
      Hint("Ao abrir este jogo, o driver escolhido entra em uso; ao abrir um jogo sem escolha própria, o driver global do app volta. Baixar drivers fica em Configurações > Driver da GPU.")

      Section("CAPA 3D DO JOGO")
      ListItem(
        headlineContent = { Text("Capa 3D personalizada") },
        supportingContent = { Text(if (values[GameSetting.CUSTOM_3D_COVER] != null) "Imagem escolhida do armazenamento do celular" else "Usar a capa automática ou escolher uma imagem do celular") },
        modifier = Modifier.clickable { useGlobal = false; coverPicker.launch(arrayOf("image/*")) },
      )
      if (values[GameSetting.CUSTOM_3D_COVER] != null) {
        TextButton(onClick = {
          overrides[GameSetting.CUSTOM_3D_COVER] = null
          values[GameSetting.CUSTOM_3D_COVER] = null
        }, modifier = Modifier.padding(horizontal = 16.dp)) { Text("Remover capa personalizada") }
      }
      Hint(stringResource(R.string.game_settings_desc))
      Section("TEXTURAS PERSONALIZADAS")
      ListItem(
        headlineContent = { Text("Pasta PNG deste jogo") },
        supportingContent = {
          Text(
            when {
              values[GameSetting.CUSTOM_TEXTURES_FOLDER] != null -> "Pasta específica selecionada para este jogo"
              prefs.customTexturesFolderUri != null -> "Usando a pasta global"
              else -> "Nenhuma pasta global ou individual selecionada"
            },
          )
        },
        modifier = Modifier.clickable { useGlobal = false; customTexturesFolderPicker.launch(null) },
      )
      if (values[GameSetting.CUSTOM_TEXTURES_FOLDER] != null) {
        TextButton(
          onClick = {
            overrides[GameSetting.CUSTOM_TEXTURES_FOLDER] = null
            values[GameSetting.CUSTOM_TEXTURES_FOLDER] = null
          },
          modifier = Modifier.padding(horizontal = 16.dp),
        ) { Text("Usar pasta global") }
      }
      for ((section, items) in SECTIONS) {
        Section(stringResource(section))
        for (item in items) {
          val own = values[item.setting]
          ListItem(
            headlineContent = { Text(item.titleLabel()) },
            supportingContent = {
              if (own != null) {
                Text(
                  stringResource(R.string.game_settings_this_game, item.label(own)),
                  color = MaterialTheme.colorScheme.primary,
                )
              } else {
                Text(stringResource(R.string.game_settings_global, item.label(item.global(prefs))))
              }
            },
            modifier = Modifier.clickable { useGlobal = false; editing = item },
          )
        }
      }
      if (onPlay != null) {
        Button(
          onClick = onPlay,
          colors = ButtonDefaults.buttonColors(containerColor = HakuXGreen, contentColor = Color.White),
          shape = RoundedCornerShape(12.dp),
          modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 16.dp),
        ) {
          Text("Salvar e jogar", fontWeight = FontWeight.Bold, modifier = Modifier.padding(vertical = 4.dp))
        }
      }
    }
  }

  if (driverEditing) {
    ChoiceDialog(
      title = "Driver da GPU deste jogo",
      options = listOf<String?>(null).map { it to driverLabel(it) } +
        listOf<String?>(PerGameDriver.SYSTEM).map { it to driverLabel(it) } +
        drivers.map { d -> d.path?.let { File(it).name } to driverLabel(d.path?.let { File(it).name }) },
      current = values[GameSetting.GPU_DRIVER],
      onPick = { v ->
        overrides[GameSetting.GPU_DRIVER] = v
        values[GameSetting.GPU_DRIVER] = v
        useGlobal = values.values.all { it == null }
        driverEditing = false
      },
      onDismiss = { driverEditing = false },
    )
  }

  editing?.let { item ->
    val useGlobalLabel = stringResource(R.string.game_settings_use_global, item.label(item.global(prefs)))
    ChoiceDialog(
      title = item.titleLabel(),
      options = listOf<String?>(null).map { it to useGlobalLabel } + item.values.map { it to item.label(it) },
      current = values[item.setting],
      onPick = { v ->
        overrides[item.setting] = v
        values[item.setting] = v
        useGlobal = values.values.all { it == null }
        editing = null
      },
      onDismiss = { editing = null },
    )
  }
}
