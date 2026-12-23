package com.rfandango.haku_x.ui.settings

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import android.text.format.DateFormat
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.documentfile.provider.DocumentFile
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Download
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.TextButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.Slider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import android.content.res.Configuration
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rfandango.haku_x.BuildConfig
import com.rfandango.haku_x.GpuDriverHelper
import com.rfandango.haku_x.NativeCoreActivity
import com.rfandango.haku_x.R
import com.rfandango.haku_x.data.AppPrefs
import com.rfandango.haku_x.TouchStickOptions
import com.rfandango.haku_x.data.DataFolder
import com.rfandango.haku_x.data.DeviceSpecs
import com.rfandango.haku_x.data.GameSetting
import com.rfandango.haku_x.data.RecommendedSettings
import com.rfandango.haku_x.data.Logs
import com.rfandango.haku_x.data.LosslessDllStore
import com.rfandango.haku_x.data.PreviousVersion
import com.rfandango.haku_x.data.Storage
import com.rfandango.haku_x.HakuXTaskScope
import com.rfandango.haku_x.data.XisoConverter
import com.rfandango.haku_x.data.Updates
import com.rfandango.haku_x.ui.common.ActionItem
import com.rfandango.haku_x.ui.common.RedesignChip
import com.rfandango.haku_x.ui.common.RedesignNeon
import com.rfandango.haku_x.ui.common.RedesignSphere
import com.rfandango.haku_x.ui.common.RedesignTitle
import com.rfandango.haku_x.ui.common.consoleGlass
import com.rfandango.haku_x.ui.common.redesignGlass
import com.rfandango.haku_x.ui.common.BluishNavBackground
import com.rfandango.haku_x.ui.common.themePanel
import com.rfandango.haku_x.ui.common.BluishNavBorder
import com.rfandango.haku_x.ui.common.ChoiceDialog
import com.rfandango.haku_x.ui.common.ConfirmDialog
import com.rfandango.haku_x.ui.common.DeleteButton
import com.rfandango.haku_x.ui.common.Hint
import com.rfandango.haku_x.ui.common.GraphicsSlider
import com.rfandango.haku_x.ui.common.Section
import com.rfandango.haku_x.ui.common.SubScreen
import com.rfandango.haku_x.ui.common.SwitchItem
import com.rfandango.haku_x.ui.common.notify
import com.rfandango.haku_x.ui.theme.AppTheme
import com.rfandango.haku_x.ui.theme.RespawnPalettes
import com.rfandango.haku_x.ui.theme.appInDarkTheme
import com.rfandango.haku_x.ui.theme.respawnPalette
import com.rfandango.haku_x.ui.update.UpdateDialog
import com.rfandango.haku_x.overlay.GenreHud
import com.rfandango.haku_x.overlay.HudGenre
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Calendar
import java.util.GregorianCalendar
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/** What the core reads at game start, plus the games folders the library scans. */
@Composable
fun SettingsScreen(
  onBack: () -> Unit,
  onEditControls: () -> Unit,
  onControllers: () -> Unit,
  onHardDisk: () -> Unit,
  onFileManager: () -> Unit,
  onGpuDriver: () -> Unit,
  /** The first-start screen again: the xemu-based release's data brought over. */
  onMigrate: () -> Unit,
  /** Insignia's setup wizard (Xbox Live). */
  onInsignia: () -> Unit,
) {
  val context = LocalContext.current
  val prefs = remember { AppPrefs(context) }
  // the xemu-based release left its data here: its migration can run again
  val previous by produceState(false) { value = withContext(Dispatchers.IO) { PreviousVersion(context).find() != null } }
  val scope = rememberCoroutineScope()
  val snackbar = remember { SnackbarHostState() }

  var folders by remember { mutableStateOf(prefs.gamesFolders) }
  var textureDumpEnabled by remember { mutableStateOf(prefs.textureDumpEnabled) }
  var textureDumpFolder by remember { mutableStateOf(prefs.textureDumpFolderUri) }
  var textureDumpFormat by remember { mutableStateOf(prefs.textureDumpFormat) }
  var customTexturesEnabled by remember { mutableStateOf(prefs.customTexturesEnabled) }
  var customTexturesFolder by remember { mutableStateOf(prefs.customTexturesFolderUri) }
  var downloadFolder by remember { mutableStateOf(prefs.downloadFolderUri) }
  var downloadFolderError by remember { mutableStateOf<String?>(null) }
  var textureDumpFormatDialog by remember { mutableStateOf(false) }
  var replacing by remember { mutableStateOf<Uri?>(null) }     /* the folder a pick replaces; null: adds */
  var removing by remember { mutableStateOf<Uri?>(null) }
  var uncapped by remember { mutableStateOf(prefs.uncapped) }
  var asyncShaders by remember { mutableStateOf(prefs.asyncShaders) }
  var prebuildShaders by remember { mutableStateOf(prefs.prebuildShaders) }
  var consoleTiming by remember { mutableStateOf(prefs.consoleTiming) }
  var showFps by remember { mutableStateOf(prefs.showFps) }
  var bannerStatic by remember { mutableStateOf(prefs.bannerStatic) }
  var touchFloating by remember { mutableStateOf(prefs.touchFloatingCenter) }
  var touchDead by remember { mutableStateOf(prefs.touchDeadZone) }
  var touchCurve by remember { mutableStateOf(prefs.touchCurve) }
  var touchSens by remember { mutableStateOf(prefs.touchSensitivityRight) }
  var hudGenre by remember { mutableStateOf(prefs.hudGenre) }
  var hudColor by remember { mutableStateOf(prefs.hudColor) }
  var hudOpacity by remember { mutableStateOf(prefs.hudOpacity) }
  var hudSize by remember { mutableStateOf(prefs.hudSize) }
  var hudRightStick by remember { mutableStateOf(prefs.hudRightStick) }
  var hudCameraSwipe by remember { mutableStateOf(prefs.hudCameraSwipe) }
  var hudCameraSensitivity by remember { mutableStateOf(prefs.hudCameraSensitivity) }
  var hudQuickBar by remember { mutableStateOf(prefs.hudQuickBar) }
  var hudDpad by remember { mutableStateOf(prefs.hudDpad) }
  var hudDpadPosition by remember { mutableStateOf(prefs.hudDpadPosition) }
  var hudDpadSize by remember { mutableStateOf(prefs.hudDpadSize) }
  var dataFolderPath by remember { mutableStateOf(DataFolder.rootPath(context)) }
  var dataFolderBusy by remember { mutableStateOf(false) }
  var libraryCoverScale by remember { mutableStateOf(prefs.libraryCoverScale) }
  var automatic3dCovers by remember { mutableStateOf(prefs.automatic3dCovers) }
  var showHitches by remember { mutableStateOf(prefs.showHitches) }
  var scaleHalfSteps by remember { mutableIntStateOf(prefs.renderScaleHalfSteps) }
  var lsfgDllPath by remember { mutableStateOf(prefs.lsfgDllPath) }
  var lsfgEnabled by remember { mutableStateOf(prefs.lsfgEnabled) }
  var lsfgMultiplier by remember { mutableIntStateOf(prefs.lsfgMultiplier) }
  var lsfgPerformance by remember { mutableStateOf(prefs.lsfgPerformanceMode) }
  var lsfgFlowScale by remember { mutableIntStateOf(prefs.lsfgFlowScalePercent) }
  var anisotropyEnabled by remember { mutableStateOf(prefs.anisotropyEnabled) }
  var anisotropyLevel by remember { mutableIntStateOf(prefs.anisotropyLevel) }
  var aspect by remember { mutableStateOf(prefs.aspectRatio) }
  var fxaa by remember { mutableStateOf(prefs.fxaa) }
  var cas by remember { mutableStateOf(prefs.cas) }
  var casSharpness by remember { mutableStateOf(prefs.casSharpness) }
  var casSharpnessDialog by remember { mutableStateOf(false) }
  var nis by remember { mutableStateOf(prefs.nis) }
  var nisSharpness by remember { mutableStateOf(prefs.nisSharpness) }
  var nisSharpnessDialog by remember { mutableStateOf(false) }
  var upscale by remember { mutableStateOf(prefs.upscaleFilter) }
  var upscaleDialog by remember { mutableStateOf(false) }
  var format by remember { mutableStateOf(prefs.screenFormat) }
  var p480 by remember { mutableStateOf(prefs.video480p) }
  var p720 by remember { mutableStateOf(prefs.video720p) }
  var i1080 by remember { mutableStateOf(prefs.video1080i) }
  var pal60 by remember { mutableStateOf(prefs.pal60) }
  var avPack by remember { mutableStateOf(prefs.avPack) }
  var language by remember { mutableStateOf(prefs.language) }
  var languageDialog by remember { mutableStateOf(false) }
  var clockOffset by remember { mutableStateOf(prefs.clockOffset) }
  var clockDialog by remember { mutableStateOf(false) }
  var updateChecking by remember { mutableStateOf(false) }
  var updateRelease by remember { mutableStateOf<Updates.Release?>(null) }
  var formatDialog by remember { mutableStateOf(false) }
  var cableDialog by remember { mutableStateOf(false) }
  var aspectDialog by remember { mutableStateOf(false) }
  val driver = remember { driverLabel(context) }       /* read again when back from its screen */
  val theme by AppTheme.mode.collectAsState()
  var themeDialog by remember { mutableStateOf(false) }
  val dark = appInDarkTheme()
  var selectedSettingsCategory by remember { mutableStateOf("graphics") }
  var conversionProgress by remember { mutableStateOf<Pair<Long, Long>?>(null) }
  var conversionCancel by remember { mutableStateOf<AtomicBoolean?>(null) }

  val pickDataFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
    val chosen = uri?.let { DataFolder.fileFromTreeUri(it) }
    if (chosen != null) {
      dataFolderBusy = true
      scope.launch {
        val r = withContext(Dispatchers.IO) { DataFolder.migrateTo(context, chosen) }
        dataFolderBusy = false; dataFolderPath = DataFolder.rootPath(context)
        snackbar.notify(scope, if (r.isSuccess) "Dados migrados para " + chosen.absolutePath else "Falha: " + (r.exceptionOrNull()?.message ?: ""))
      }
    }
  }
  val pickFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
    val old = replacing
    replacing = null
    if (uri != null) {
      Storage.persistPermission(context, uri)
      prefs.gamesFolders = if (old != null) folders.map { if (it == old) uri else it } else folders + uri
      folders = prefs.gamesFolders
      if (old != null && old !in folders) {
        Storage.releasePermission(context, old)
      }
    }
  }
  val pickFolderToConvert = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
    if (uri != null) {
      Storage.persistPermission(context, uri)
      val cancel = AtomicBoolean(false)
      conversionCancel = cancel
      conversionProgress = 0L to 0L
      scope.launch {
        val result = withContext(Dispatchers.IO) {
          XisoConverter.convertFolder(context, uri, { copied, total -> conversionProgress = copied to total }, { cancel.get() })
        }
        conversionCancel = null
        conversionProgress = null
        when (result) {
          is XisoConverter.Result.Done -> snackbar.notify(scope, "XISO criado: " + (result.xiso.name ?: "jogo.xiso.iso"))
          is XisoConverter.Result.Failed -> snackbar.notify(scope, "Falha na conversão: " + result.message)
          XisoConverter.Result.Cancelled -> snackbar.notify(scope, "Conversão cancelada. A pasta original foi preservada.")
        }
      }
    }
  }
  val pickTextureDumpFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
    if (uri != null) {
      val old = textureDumpFolder
      Storage.persistPermission(context, uri)
      textureDumpFolder = uri
      prefs.textureDumpFolderUri = uri
      if (old != null && old != uri) Storage.releasePermission(context, old)
    }
  }
  val pickCustomTexturesFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
    if (uri != null) {
      val old = customTexturesFolder
      Storage.persistPermission(context, uri)
      customTexturesFolder = uri
      prefs.customTexturesFolderUri = uri
      if (old != null && old != uri) Storage.releasePermission(context, old)
    }
  }
  /* Destination folder for games downloaded from the integrated store (was on DownloadsScreen). */
  val pickDownloadFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
    if (uri != null) {
      Storage.persistPermission(context, uri)
      val folder = DocumentFile.fromTreeUri(context, uri)
      if (Storage.isFolderReady(context, uri) && folder?.canWrite() == true) {
        prefs.downloadFolderUri = uri
        if (uri !in prefs.gamesFolders) {
          prefs.gamesFolders = prefs.gamesFolders + uri
          folders = prefs.gamesFolders
        }
        downloadFolder = uri
        downloadFolderError = null
      } else {
        downloadFolderError = "Não foi possível acessar essa pasta para leitura e gravação. Escolha outra pasta."
      }
    }
  }
    val pickLsfgDll = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
    if (uri != null) {
      runCatching { LosslessDllStore.import(context, uri) }
        .onSuccess { file ->
          lsfgDllPath = file.absolutePath
          prefs.lsfgDllPath = file.absolutePath
          Toast.makeText(context, "Lossless.dll importada e validada.", Toast.LENGTH_LONG).show()
        }
        .onFailure { error ->
          Toast.makeText(context, error.message ?: "Falha ao importar Lossless.dll.", Toast.LENGTH_LONG).show()
        }
    }
  }
  /* The folder the logs' ZIP goes to (data/Logs.kt). */
  val pickLogsFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
    if (uri != null) {
      snackbar.notify(scope, context.getString(R.string.settings_export_logs_working))
      scope.launch {
        val name = withContext(Dispatchers.IO) { Logs.export(context, uri) }
        snackbar.notify(
          scope,
          if (name != null) context.getString(R.string.settings_export_logs_done, name)
          else context.getString(R.string.settings_export_logs_failed),
        )
      }
    }
  }
  conversionProgress?.let { values ->
    val total = values.second
    val fraction = if (total > 0L) (values.first.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
    AlertDialog(
      onDismissRequest = { conversionCancel?.set(true) },
      title = { Text("Convertendo pasta para XISO") },
      text = {
        Column {
          Text(if (total > 0L) "${(fraction * 100).toInt()}% · ${values.first / (1024 * 1024)} / ${total / (1024 * 1024)} MB" else "Preparando arquivos…")
          LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp))
        }
      },
      confirmButton = { TextButton(onClick = { conversionCancel?.set(true) }) { Text("Cancelar") } },
    )
  }
  SubScreen(title = stringResource(R.string.settings_title), onBack = onBack, snackbar = snackbar) { padding ->
    // Redesign do zero (prévia Configurações Principais): título grande,
    // fileira de cards grandes com a arte recortada da prévia e o painel
    // de detalhe abaixo. Sem o trilho lateral antigo. Cada card abre a
    // categoria real correspondente — nada decorativo.
    // Responsivo (vídeo 2026-12-23): retrato/paisagem baixa = cabeçalho e
    // cards compactos, para as opções aparecerem sem ficar ocultas.
    val cfg = LocalConfiguration.current
    val compact = cfg.orientation != Configuration.ORIENTATION_LANDSCAPE || cfg.screenHeightDp < 500
    Column(Modifier.padding(padding).fillMaxSize().padding(horizontal = if (compact) 12.dp else 16.dp)) {
      Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
          Text("RESPAWNX  /  CONFIGURAÇÕES", color = RedesignNeon, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false)
          RedesignTitle(
            "Configurações",
            if (compact) "Ajuste seu emulador do seu jeito." else "Ajuste seu emulador do seu jeito. Experiência otimizada, visual impecável.",
            accentWord = "Principais",
            titleSize = if (compact) 25.sp else 34.sp,
          )
        }
        RedesignSphere(if (compact) 58.dp else 96.dp)
      }
      Spacer(Modifier.height(if (compact) 8.dp else 12.dp))
      Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 12.dp),
      ) {
        val cards = listOf(
          Triple("graphics", "Gráficos", R.drawable.redesign_cfg_graficos) to
            ("Resolução, renderização e desempenho" to "● ${scaleHalfLabel(scaleHalfSteps)} · Vulkan"),
          Triple("audio", "Áudio", R.drawable.redesign_cfg_audio) to
            ("Saída, volume e efeitos sonoros" to "● Xbox Clássico"),
          Triple("controls", "Controles", R.drawable.redesign_cfg_controles) to
            ("Mapeamento, vibração e dispositivos" to "● HUD por gênero"),
          Triple("graphics", "Texturas", R.drawable.redesign_cfg_texturas) to
            ("Pacotes HD e carregamento" to if (customTexturesEnabled) "● Personalizadas ligadas" else "● Personalizadas desligadas"),
          Triple("display", "Temas", R.drawable.redesign_cfg_temas) to
            ("Personalize a interface" to "● ${respawnPalette(theme)?.label ?: stringResource(themeLabel(theme))}"),
        )
        for ((card, texts) in cards) {
          val (key, label, art) = card
          val selected = selectedSettingsCategory == key && label != "Texturas" ||
            (label == "Texturas" && selectedSettingsCategory == "graphics" && customTexturesEnabled)
          Column(
            Modifier.width(if (compact) 124.dp else 168.dp).redesignGlass(16.dp, selected = selected, alpha = 0.78f)
              .clickable { selectedSettingsCategory = key }
              .padding(if (compact) 9.dp else 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
          ) {
            Image(
              painterResource(art),
              contentDescription = label,
              contentScale = ContentScale.Crop,
              modifier = Modifier.fillMaxWidth().aspectRatio(if (compact) 1.7f else 1.45f).clip(RoundedCornerShape(10.dp)),
            )
            Spacer(Modifier.height(6.dp))
            Text(label, color = Color.White, style = if (compact) MaterialTheme.typography.titleMedium else MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.ExtraBold, maxLines = 1, softWrap = false)
            Text(texts.first, color = Color(0xFFC9D6CC), style = MaterialTheme.typography.bodySmall, textAlign = androidx.compose.ui.text.style.TextAlign.Center, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            Spacer(Modifier.height(5.dp))
            Text(texts.second, color = RedesignNeon, style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, maxLines = 1, softWrap = false, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
          }
        }
      }
      Spacer(Modifier.height(10.dp))
      Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        listOf(
          "games" to "Jogos", "video" to "Vídeo", "display" to "Interface", "console" to "Sistema",
          "updates" to "Atualizações", "logs" to "Diagnóstico",
        ).forEach { (key, label) ->
          RedesignChip(label, selectedSettingsCategory == key) { selectedSettingsCategory = key }
        }
      }
      Spacer(Modifier.height(10.dp))
        CompositionLocalProvider(
          LocalDensity provides Density(density = LocalDensity.current.density, fontScale = LocalDensity.current.fontScale * 0.88f),
        ) {
        Column(
          Modifier.weight(1f).fillMaxWidth().padding(bottom = 10.dp)
            .redesignGlass(18.dp, alpha = 0.72f)
            .verticalScroll(rememberScrollState()).padding(vertical = 6.dp),
        ) {
      if (selectedSettingsCategory == "games") {
      Section(stringResource(R.string.settings_section_games))
      for (f in folders) {
        ListItem(
          headlineContent = { Text(Storage.folderLabel(context, f)) },
          supportingContent = { Text(Storage.folderPlace(context, f)) },
          trailingContent = if (folders.size > 1) {
            { DeleteButton(onClick = { removing = f }, description = stringResource(R.string.settings_games_folder_remove)) }
          } else {
            null
          },
          modifier = Modifier.clickable {
            replacing = f
            pickFolder.launch(f)
          },
        )
      }
      ActionItem(
        title = stringResource(R.string.settings_games_folder_add),
        summary = stringResource(R.string.settings_games_folder_add_desc),
        icon = Icons.Filled.Add,
      ) {
        replacing = null
        pickFolder.launch(folders.lastOrNull())
      }
      ActionItem(
        title = "Converter pasta para XISO",
        summary = "Selecione uma pasta que contenha default.xbe. Cria um .xiso.iso sem mover ou apagar os arquivos originais.",
        icon = Icons.Filled.Add,
      ) {
        pickFolderToConvert.launch(null)
      }
      ListItem(
        headlineContent = { Text("Pasta de destino dos jogos") },
        supportingContent = {
          Text(
            downloadFolder?.let { Storage.folderLabel(context, it) }
              ?: "Nenhuma pasta selecionada — os downloads vão para a pasta de jogos",
          )
        },
        modifier = Modifier.clickable { pickDownloadFolder.launch(downloadFolder) },
      )
      Hint("A pasta escolhida também será adicionada às pastas monitoradas pela Biblioteca.")
      downloadFolderError?.let {
        Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 8.dp))
      }
      SwitchItem(
        title = "Carregar capas 3D automaticamente",
        summary = "Baixa e guarda as capas frontais dos jogos de Xbox. Requer internet na primeira carga; as capas ficam em cache no aparelho.",
        checked = automatic3dCovers,
        onChange = { automatic3dCovers = it; prefs.automatic3dCovers = it },
      )

      }

      if (selectedSettingsCategory == "controls") {
      Section(stringResource(R.string.settings_section_controls))
      ListItem(
        headlineContent = { Text(stringResource(R.string.settings_overlay)) },
        supportingContent = { Text(stringResource(R.string.settings_overlay_desc)) },
        modifier = Modifier.clickable(onClick = onEditControls),
      )
      ListItem(
        headlineContent = { Text(stringResource(R.string.controllers_title)) },
        supportingContent = { Text(stringResource(R.string.controllers_settings_desc)) },
        modifier = Modifier.clickable(onClick = onControllers),
      )
      SwitchItem(title = "Analógico touch: centro onde o dedo pousa", summary = "Desligado (padrão): analógicos fixos na posição deles. Ligado: o centro nasce onde o dedo pousa.", checked = touchFloating, onChange = { touchFloating = it; prefs.touchFloatingCenter = it; TouchStickOptions.floatingCenter = it })
      ListItem(headlineContent = { Text("Zona morta do analógico touch") }, supportingContent = { Column { Text("${(touchDead * 100).toInt()}%"); Slider(value = touchDead, onValueChange = { touchDead = it }, onValueChangeFinished = { prefs.touchDeadZone = touchDead; TouchStickOptions.deadZone = touchDead }, valueRange = 0f..0.3f) } })
      ListItem(headlineContent = { Text("Curva de resposta da mira") }, supportingContent = { Column { Text("%.1f".format(touchCurve)); Slider(value = touchCurve, onValueChange = { touchCurve = it }, onValueChangeFinished = { prefs.touchCurve = touchCurve; TouchStickOptions.responseExponent = touchCurve }, valueRange = 1f..2.5f) } })
      ListItem(headlineContent = { Text("Sensibilidade do analógico direito (touch)") }, supportingContent = { Column { Text("%.1f".format(touchSens)); Slider(value = touchSens, onValueChange = { touchSens = it }, onValueChangeFinished = { prefs.touchSensitivityRight = touchSens; TouchStickOptions.sensitivityRight = touchSens }, valueRange = 0.3f..2f) } })
      Section("HUD POR GÊNERO")
      ListItem(headlineContent = { Text("Botões por gênero (padrão)") }, supportingContent = { Text(HudGenre.from(hudGenre).label + " — toque para trocar. Cada jogo pode ter o seu nas configurações dele e no menu rápido.") }, modifier = Modifier.clickable { val g = HudGenre.entries; hudGenre = g[(g.indexOf(HudGenre.from(hudGenre)) + 1) % g.size].id; prefs.hudGenre = hudGenre })
      ListItem(headlineContent = { Text("Cor dos botões do HUD") }, supportingContent = { Text(GenreHud.colorLabel(hudColor) + " — toque para trocar.") }, modifier = Modifier.clickable { val c = GenreHud.colorChoices; hudColor = c[(c.indexOfFirst { it.first == hudColor }.coerceAtLeast(0) + 1) % c.size].first; prefs.hudColor = hudColor })
      ListItem(headlineContent = { Text("Transparência dos botões do HUD") }, supportingContent = { Column { Text("${(hudOpacity * 100).toInt()}%"); Slider(value = hudOpacity, onValueChange = { hudOpacity = it }, onValueChangeFinished = { prefs.hudOpacity = hudOpacity }, valueRange = 0.1f..1f) } })
      ListItem(headlineContent = { Text("Tamanho dos botões do HUD") }, supportingContent = { Column { Text("${(hudSize * 100).toInt()}%"); Slider(value = hudSize, onValueChange = { hudSize = it }, onValueChangeFinished = { prefs.hudSize = hudSize }, valueRange = 0.6f..1.6f) } })
      SwitchItem(title = "Analógico direito na tela (HUD de gênero)", summary = "Desligado: só o deslize de câmera. Ligado: o analógico direito aparece também.", checked = hudRightStick, onChange = { hudRightStick = it; prefs.hudRightStick = it })
      SwitchItem(title = "Câmera deslizando o dedo", summary = "Deslizar o dedo em área livre da tela controla a mira, como FPS mobile.", checked = hudCameraSwipe, onChange = { hudCameraSwipe = it; prefs.hudCameraSwipe = it })
      ListItem(headlineContent = { Text("Sensibilidade da câmera (deslizar o dedo)") }, supportingContent = { Column { Text("${(hudCameraSensitivity * 100).toInt()}%"); Slider(value = hudCameraSensitivity, onValueChange = { hudCameraSensitivity = it }, onValueChangeFinished = { prefs.hudCameraSensitivity = hudCameraSensitivity }, valueRange = 0.5f..6f) } })
      SwitchItem(title = "Barra rápida no HUD", summary = "START, pausa, salvar rápido e carregar rápido no topo da tela.", checked = hudQuickBar, onChange = { hudQuickBar = it; prefs.hudQuickBar = it })
      SwitchItem(title = "D-Pad direcional no HUD", summary = "Direcional para navegar nos menus e jogos em que o analógico não serve. Vale para tiro, luta e corrida, na cor do HUD.", checked = hudDpad, onChange = { hudDpad = it; prefs.hudDpad = it })
      ListItem(headlineContent = { Text("Posição do D-Pad") }, supportingContent = { Text((when (hudDpadPosition) { "baixo" -> "Canto inferior esquerdo"; "cima" -> "Esquerda, no meio"; else -> "Ao lado do analógico" }) + " — toque para trocar.") }, modifier = Modifier.clickable { val p = listOf("lado", "baixo", "cima"); hudDpadPosition = p[(p.indexOf(hudDpadPosition).coerceAtLeast(0) + 1) % p.size]; prefs.hudDpadPosition = hudDpadPosition })
      ListItem(headlineContent = { Text("Tamanho do D-Pad") }, supportingContent = { Column { Text("${(hudDpadSize * 100).toInt()}%"); Slider(value = hudDpadSize, onValueChange = { hudDpadSize = it }, onValueChangeFinished = { prefs.hudDpadSize = hudDpadSize }, valueRange = 0.7f..1.5f) } })
      }
      if (selectedSettingsCategory == "display") {
      Section(stringResource(R.string.settings_section_display))
      Section("PASTA DE DADOS")
      ListItem(headlineContent = { Text("Onde os dados do RespawnX ficam") }, supportingContent = { Text((dataFolderPath ?: "Pasta privada do aplicativo (inacessível).") + " Toque para escolher ou criar qualquer pasta no gerenciador de arquivos, fora de Android/data.") }, modifier = Modifier.clickable(enabled = !dataFolderBusy) {
        if (!DataFolder.hasAllFilesAccess()) { context.startActivity(DataFolder.permissionIntent(context)) }
        else pickDataFolder.launch(null)
      })
      ListItem(headlineContent = { Text("Manter dados privados do sistema") }, supportingContent = { Text("Volta tudo para a pasta privada do aplicativo, com migração verificada. O driver ativo fica sempre na pasta privada.") }, modifier = Modifier.clickable(enabled = !dataFolderBusy && dataFolderPath != null) {
        dataFolderBusy = true
        scope.launch {
          val r = withContext(Dispatchers.IO) { DataFolder.migrateToPrivate(context) }
          dataFolderBusy = false; dataFolderPath = DataFolder.rootPath(context)
          snackbar.notify(scope, if (r.isSuccess) "Dados privados do sistema." else "Falha: " + (r.exceptionOrNull()?.message ?: ""))
        }
      })
      if (dataFolderBusy) Hint("Migrando dados… não feche o aplicativo. A origem é mantida.")
      if (!DataFolder.hasAllFilesAccess()) Hint("É preciso permitir o acesso a todos os arquivos para escolher a pasta livre.")
      ListItem(
        headlineContent = { Text("Tamanho das capas") },
        supportingContent = {
          Column {
            Text("${(libraryCoverScale * 100).toInt()}%", color = MaterialTheme.colorScheme.primary)
            Slider(
              value = libraryCoverScale,
              onValueChange = { libraryCoverScale = it },
              onValueChangeFinished = { prefs.libraryCoverScale = libraryCoverScale },
              valueRange = 0.5f..2.0f,
              steps = 14,
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceBetween) {
              Text("50%", style = MaterialTheme.typography.labelSmall)
              Text("200%", style = MaterialTheme.typography.labelSmall)
            }
          }
        },
      )
      ListItem(
        headlineContent = { Text(stringResource(R.string.settings_theme)) },
        supportingContent = { Text(respawnPalette(theme)?.label ?: stringResource(themeLabel(theme))) },
        modifier = Modifier.clickable { themeDialog = true },
      )
      SwitchItem(
        title = "Banner estático",
        summary = "Usar imagem parada no banner da tela inicial em vez do vídeo em loop.",
        checked = bannerStatic,
        onChange = { bannerStatic = it; prefs.bannerStatic = it },
      )
      SwitchItem(
        title = stringResource(R.string.settings_uncap),
        summary = stringResource(R.string.settings_uncap_desc) + " " +
          stringResource(R.string.settings_applies_next_start),
        checked = uncapped,
        onChange = { uncapped = it; prefs.uncapped = it },
      )
      ListItem(
        headlineContent = { Text(stringResource(R.string.settings_aspect)) },
        supportingContent = {
          Text(stringResource(aspectLabel(aspect)) + ". " + stringResource(R.string.settings_applies_next_start))
        },
        modifier = Modifier.clickable { aspectDialog = true },
      )
      SwitchItem(
        title = stringResource(R.string.settings_show_fps),
        summary = stringResource(R.string.settings_show_fps_desc),
        checked = showFps,
        onChange = { showFps = it; prefs.showFps = it },
      )
      if (BuildConfig.DEBUG) {
        SwitchItem(
          title = stringResource(R.string.settings_show_hitches),
          summary = stringResource(R.string.settings_show_hitches_desc),
          checked = showHitches,
          onChange = { showHitches = it; prefs.showHitches = it },
        )
      }

      }

      if (selectedSettingsCategory == "console") {
      Section(stringResource(R.string.settings_section_console))
      ListItem(
        headlineContent = { Text(stringResource(R.string.hdd_title)) },
        supportingContent = { Text(stringResource(R.string.hdd_settings_desc)) },
        modifier = Modifier.clickable(onClick = onHardDisk),
      )
      ListItem(
        headlineContent = { Text("Gerenciador de arquivos") },
        supportingContent = { Text("Visualizar e exportar arquivos internos do RespawnX sem apagá-los.") },
        modifier = Modifier.clickable(onClick = onFileManager),
      )
      if (previous) {
        ListItem(
          headlineContent = { Text(stringResource(R.string.settings_migrate)) },
          supportingContent = { Text(stringResource(R.string.settings_migrate_desc)) },
          modifier = Modifier.clickable(onClick = onMigrate),
        )
      }
      ListItem(
        headlineContent = { Text(stringResource(R.string.settings_language)) },
        supportingContent = {
          Text(
            languageLabel(language) + ". " + stringResource(R.string.settings_language_desc)
          )
        },
        modifier = Modifier.clickable { languageDialog = true },
      )
      ListItem(
        headlineContent = { Text(stringResource(R.string.settings_clock)) },
        supportingContent = { Text(clockLabel(clockOffset) + ". " + stringResource(R.string.settings_clock_desc)) },
        modifier = Modifier.clickable { clockDialog = true },
      )
      if (BuildConfig.DEBUG) {
        SwitchItem(
          title = stringResource(R.string.settings_console_timing),
          summary = stringResource(R.string.settings_console_timing_desc) + " " +
            stringResource(R.string.settings_applies_next_start),
          checked = consoleTiming,
          onChange = { consoleTiming = it; prefs.consoleTiming = it },
        )
      }

      Section("Dump de texturas")
      SwitchItem(
        title = "Ativar captura de texturas",
        summary = "Captura texturas no formato selecionado (DDS, PNG ou ambos).",
        checked = textureDumpEnabled,
        onChange = { textureDumpEnabled = it; prefs.textureDumpEnabled = it },
      )
      ListItem(
        headlineContent = { Text("Pasta de destino") },
        supportingContent = {
          Text(textureDumpFolder?.let { Storage.folderLabel(context, it) } ?: "Nenhuma pasta selecionada")
        },
        modifier = Modifier.clickable { pickTextureDumpFolder.launch(textureDumpFolder) },
      )
      ListItem(
        headlineContent = { Text("Exportar capturas para a pasta selecionada") },
        supportingContent = { Text("As capturas também são copiadas automaticamente para essa pasta ao fechar o jogo. Use aqui para exportar novamente.") },
        modifier = Modifier.clickable {
          val destination = textureDumpFolder
          if (destination == null) {
            Toast.makeText(context, "Selecione primeiro uma pasta de destino.", Toast.LENGTH_SHORT).show()
          } else {
            HakuXTaskScope.scope.launch {
              val appContext = context.applicationContext
              runCatching { withContext(Dispatchers.IO) { Storage.exportTextureDumps(appContext, destination) } }
                .onSuccess { count ->
                  val message = if (count > 0) "$count textura(s) exportada(s)." else "Nenhuma captura encontrada. Inicie um jogo com o dump ativado."
                  Toast.makeText(appContext, message, Toast.LENGTH_LONG).show()
                }
                .onFailure { error ->
                  Toast.makeText(appContext, "Falha ao exportar: " + (error.message ?: "erro desconhecido"), Toast.LENGTH_LONG).show()
                }
            }
          }
        },
      )
      ListItem(
        headlineContent = { Text("Formato de exportação") },
        supportingContent = {
          Text(when (textureDumpFormat) {
            AppPrefs.TEXTURE_DUMP_PNG -> "PNG"
            AppPrefs.TEXTURE_DUMP_BOTH -> "DDS + PNG"
            else -> "DDS"
          })
        },
        modifier = Modifier.clickable { textureDumpFormatDialog = true },
      )

      if (selectedSettingsCategory == "console") NetworkSettings(prefs, onInsignia)

      }

      if (selectedSettingsCategory == "audio") {
      Section("ÁUDIO")
      Hint("A saída de som segue o volume do aparelho. Os ajustes de áudio de cada jogo ficam nas opções do jogo e no menu rápido durante a partida.")
      }

      if (selectedSettingsCategory == "video") {
      Section(stringResource(R.string.settings_section_console_video))
      Hint(stringResource(R.string.settings_console_video_desc))
      ListItem(
        headlineContent = { Text(stringResource(R.string.settings_screen_format)) },
        supportingContent = { Text(stringResource(formatLabel(format))) },
        modifier = Modifier.clickable { formatDialog = true },
      )
      SwitchItem(
        title = stringResource(R.string.settings_480p),
        summary = stringResource(R.string.settings_480p_desc),
        checked = p480,
        onChange = { p480 = it; prefs.video480p = it },
      )
      SwitchItem(
        title = stringResource(R.string.settings_720p),
        summary = stringResource(R.string.settings_720p_desc),
        checked = p720,
        onChange = { p720 = it; prefs.video720p = it },
      )
      SwitchItem(
        title = stringResource(R.string.settings_1080i),
        summary = stringResource(R.string.settings_1080i_desc),
        checked = i1080,
        onChange = { i1080 = it; prefs.video1080i = it },
      )
      SwitchItem(
        title = stringResource(R.string.settings_pal60),
        summary = stringResource(R.string.settings_pal60_desc),
        checked = pal60,
        onChange = { pal60 = it; prefs.pal60 = it },
      )
      ListItem(
        headlineContent = { Text(stringResource(R.string.settings_av_cable)) },
        supportingContent = { Text(stringResource(cableLabel(avPack))) },
        modifier = Modifier.clickable { cableDialog = true },
      )

      }

      if (selectedSettingsCategory == "graphics") {
      Section(stringResource(R.string.settings_section_graphics))
      Section("RECOMENDADO PARA ESTE CELULAR")
      val recProfile = remember { RecommendedSettings.profileFor(context) }
      val specs = remember { DeviceSpecs.get(context) }
      ListItem(headlineContent = { Text(recProfile.tier + " — configurações ideais") }, supportingContent = { Text(listOfNotNull(specs.soc, specs.gpuLabel, "Android " + specs.androidRelease).joinToString(" · ") + "\n" + recProfile.summary) })
      ActionItem(title = "Usar configurações recomendadas", summary = "Aplica resolução, filtro, CAS/NIS, anisotrópico, LSFG e pós-processamento ideais para este celular.", icon = Icons.Filled.Download) {
        for ((k, v) in recProfile.values) when (k) {
          GameSetting.RENDER_SCALE_HALF -> { prefs.renderScaleHalfSteps = v.toInt(); scaleHalfSteps = v.toInt() }
          GameSetting.UPSCALE -> { prefs.upscaleFilter = v; upscale = v }
          GameSetting.CAS -> { prefs.cas = v.toBoolean(); cas = v.toBoolean() }
          GameSetting.CAS_SHARPNESS -> { prefs.casSharpness = v.toFloat(); casSharpness = v.toFloat() }
          GameSetting.NIS -> { prefs.nis = v.toBoolean(); nis = v.toBoolean() }
          GameSetting.FXAA -> { prefs.fxaa = v.toBoolean(); fxaa = v.toBoolean() }
          GameSetting.ANISOTROPY -> { prefs.anisotropyEnabled = v.toBoolean(); anisotropyEnabled = v.toBoolean() }
          GameSetting.ANISOTROPY_LEVEL -> { prefs.anisotropyLevel = v.toInt(); anisotropyLevel = v.toInt() }
          GameSetting.ASYNC_SHADERS -> { prefs.asyncShaders = v.toBoolean(); asyncShaders = v.toBoolean() }
          GameSetting.PREBUILD_SHADERS -> { prefs.prebuildShaders = v.toBoolean(); prebuildShaders = v.toBoolean() }
          GameSetting.UNCAPPED -> { prefs.uncapped = v.toBoolean(); uncapped = v.toBoolean() }
          GameSetting.POSTFX -> { prefs.postfxEnabled = v.toBoolean() }
          GameSetting.LSFG -> { prefs.lsfgEnabled = v.toBoolean(); lsfgEnabled = v.toBoolean() }
          GameSetting.LSFG_MULTIPLIER -> { prefs.lsfgMultiplier = v.toInt(); lsfgMultiplier = v.toInt() }
          GameSetting.LSFG_PERFORMANCE -> { prefs.lsfgPerformanceMode = v.toBoolean(); lsfgPerformance = v.toBoolean() }
          GameSetting.LSFG_FLOW_SCALE -> { prefs.lsfgFlowScalePercent = v.toInt(); lsfgFlowScale = v.toInt() }
          GameSetting.TEXTURE_DUMP -> { prefs.textureDumpEnabled = v.toBoolean(); textureDumpEnabled = v.toBoolean() }
          else -> {}
        }
        snackbar.notify(scope, "Configurações recomendadas aplicadas.")
      }
      Section("UPSCALING")
      ListItem(
        headlineContent = { Text(stringResource(R.string.settings_upscale)) },
        supportingContent = {
          Text(
            stringResource(upscaleLabel(upscale)) + ". " + stringResource(R.string.settings_upscale_desc) + " " +
              stringResource(R.string.settings_applies_next_start)
          )
        },
        modifier = Modifier.clickable { upscaleDialog = true },
      )
      SwitchItem(
        title = stringResource(R.string.settings_nis),
        summary = stringResource(R.string.settings_nis_desc) + " " + stringResource(R.string.settings_applies_next_start),
        checked = nis,
        onChange = { nis = it; prefs.nis = it },
      )
      GraphicsSlider(
        title = stringResource(R.string.settings_nis_sharpness),
        valueLabel = "${(nisSharpness * 100).toInt()}%",
        value = nisSharpness * 100f,
        valueRange = 0f..100f,
        steps = 9,
        startLabel = "0%",
        endLabel = "100%",
        onValueChange = { nisSharpness = it / 100f; prefs.nisSharpness = nisSharpness },
        enabled = nis,
      )
      SwitchItem(
        title = stringResource(R.string.settings_cas),
        summary = stringResource(R.string.settings_cas_desc) + " " + stringResource(R.string.settings_applies_next_start),
        checked = cas,
        onChange = { cas = it; prefs.cas = it },
      )
      GraphicsSlider(
        title = stringResource(R.string.settings_cas_sharpness),
        valueLabel = String.format(Locale.getDefault(), "%.1f", casSharpness),
        value = casSharpness * 10f,
        valueRange = 0f..20f,
        steps = 19,
        startLabel = "0,0",
        endLabel = "2,0",
        onValueChange = { casSharpness = it / 10f; prefs.casSharpness = casSharpness },
        enabled = cas,
      )
      SwitchItem(
        title = "Filtro anisotrópico",
        summary = if (anisotropyEnabled) "Ativado · aplicado ao iniciar o jogo" else "Desativado · aplicado ao iniciar o jogo",
        checked = anisotropyEnabled,
        onChange = { anisotropyEnabled = it; prefs.anisotropyEnabled = it },
      )
      val anisotropyLevels = listOf(1, 2, 4, 8, 16)
      GraphicsSlider(
        title = "Nível anisotrópico",
        valueLabel = "${anisotropyLevel}x",
        value = anisotropyLevels.indexOf(anisotropyLevel).coerceAtLeast(0).toFloat(),
        valueRange = 0f..4f,
        steps = 3,
        startLabel = "1x",
        endLabel = "16x",
        onValueChange = { anisotropyLevel = anisotropyLevels[it.toInt().coerceIn(0, 4)]; prefs.anisotropyLevel = anisotropyLevel },
        enabled = anisotropyEnabled,
      )
      Section("RESOLUÇÃO")
      GraphicsSlider(
        title = stringResource(R.string.settings_scale),
        valueLabel = String.format(Locale.getDefault(), "%.1fx · %d×%d", scaleHalfSteps / 2f,
          320 * scaleHalfSteps, 240 * scaleHalfSteps),
        value = scaleHalfSteps.toFloat(),
        valueRange = 1f..16f,
        steps = 14,
        startLabel = "0,5x",
        endLabel = "8,0x",
        onValueChange = { scaleHalfSteps = it.toInt().coerceIn(1, 16); prefs.renderScaleHalfSteps = scaleHalfSteps },
      )
      SwitchItem(
        title = stringResource(R.string.settings_fxaa),
        summary = stringResource(R.string.settings_fxaa_desc) + " " +
          stringResource(R.string.settings_applies_next_start),
        checked = fxaa,
        onChange = { fxaa = it; prefs.fxaa = it },
      )
      Section("TEXTURAS")
      SwitchItem(
        title = "Carregar texturas personalizadas (PNG/DDS)",
        summary = "Substitui texturas do jogo por arquivos PNG da pasta selecionada. Aplicado ao iniciar o jogo.",
        checked = customTexturesEnabled,
        onChange = { customTexturesEnabled = it; prefs.customTexturesEnabled = it },
      )
      ListItem(
        headlineContent = { Text("Pasta de texturas personalizadas") },
        supportingContent = { Text(customTexturesFolder?.let { Storage.folderLabel(context, it) } ?: "Nenhuma pasta selecionada") },
        modifier = Modifier.clickable { pickCustomTexturesFolder.launch(customTexturesFolder) },
      )
      Section("GERAÇÃO DE QUADROS")
      SwitchItem(
        title = "Lossless Scaling (LSFG)",
        summary = "Geração de quadros aplicada ao iniciar o jogo. Requer a Lossless.dll importada abaixo.",
        checked = lsfgEnabled,
        onChange = { lsfgEnabled = it; prefs.lsfgEnabled = it },
      )
      GraphicsSlider(
        title = "Multiplicador de quadros",
        valueLabel = "${lsfgMultiplier}×",
        value = lsfgMultiplier.toFloat(),
        valueRange = 2f..4f,
        steps = 1,
        startLabel = "2×",
        endLabel = "4×",
        onValueChange = { lsfgMultiplier = it.toInt().coerceIn(2, 4); prefs.lsfgMultiplier = lsfgMultiplier },
        enabled = lsfgEnabled,
      )
      SwitchItem(
        title = "Modo desempenho do LSFG",
        summary = if (lsfgPerformance) "Ativado · menor custo de GPU" else "Desativado · prioriza qualidade",
        checked = lsfgPerformance,
        onChange = { lsfgPerformance = it; prefs.lsfgPerformanceMode = it },
      )
      GraphicsSlider(
        title = "Flow Scale do LSFG",
        valueLabel = "$lsfgFlowScale%",
        value = lsfgFlowScale.toFloat(),
        valueRange = 25f..100f,
        steps = 2,
        startLabel = "25%",
        endLabel = "100%",
        onValueChange = { lsfgFlowScale = it.toInt().coerceIn(25, 100); prefs.lsfgFlowScalePercent = lsfgFlowScale; lsfgFlowScale = prefs.lsfgFlowScalePercent },
        enabled = lsfgEnabled,
      )
      ListItem(
        headlineContent = { Text("Lossless Scaling · Frame Generation") },
        supportingContent = {
          Text(
            if (lsfgDllPath.isNotBlank() && File(lsfgDllPath).isFile)
              "DLL importada: ${File(lsfgDllPath).name} · shaders guardados nos dados privados"
            else "Nenhuma Lossless.dll importada · selecione a DLL Windows x64",
          )
        },
        modifier = Modifier.clickable { pickLsfgDll.launch(arrayOf("*/*")) },
      )
      Section("OUTROS")
      SwitchItem(
        title = stringResource(R.string.settings_async_shaders),
        summary = stringResource(R.string.settings_async_shaders_desc) + " " +
          stringResource(R.string.settings_applies_next_start),
        checked = asyncShaders,
        onChange = { asyncShaders = it; prefs.asyncShaders = it },
      )
      SwitchItem(
        title = stringResource(R.string.settings_prebuild_shaders),
        summary = stringResource(R.string.settings_prebuild_shaders_desc) + " " +
          stringResource(R.string.settings_applies_next_start),
        checked = prebuildShaders,
        onChange = { prebuildShaders = it; prefs.prebuildShaders = it },
      )
      // other drivers load on Qualcomm's GPU driver interface only (adrenotools): said, not offered, elsewhere
      val customDrivers = remember { GpuDriverHelper.supportsCustomDriverLoading() }
      ListItem(
        headlineContent = { Text(stringResource(R.string.settings_gpu_driver_title)) },
        supportingContent = { Text(driver) },
        modifier = Modifier.clickable(enabled = customDrivers, onClick = onGpuDriver),
      )

      }

      if (selectedSettingsCategory == "updates") {
      Section(stringResource(R.string.settings_section_updates))
      Section("VERSÃO")
      // The RespawnX-FSR1-LosslessScaling card: opens this project's own
      // Releases (cleiltonBR/hakuX) in the browser.
      Column(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)
          .clip(RoundedCornerShape(14.dp))
          .background(MaterialTheme.colorScheme.surfaceContainerLow)
          .border(1.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(14.dp))
          .clickable {
            runCatching {
              context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(Updates.RELEASES_URL)))
            }
          }
          .padding(horizontal = 14.dp, vertical = 12.dp),
      ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
          Icon(Icons.Filled.Download, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
          Text(
            "RespawnX-FSR1-LosslessScaling",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            color = Color.White,
            modifier = Modifier.weight(1f).padding(start = 10.dp),
          )
          Text("↗", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
        }
        Text(
          "Toque para abrir as Releases no GitHub",
          style = MaterialTheme.typography.bodyMedium,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          modifier = Modifier.padding(top = 8.dp),
        )
        Box(
          Modifier.fillMaxWidth().padding(vertical = 10.dp).height(1.dp)
            .background(MaterialTheme.colorScheme.outlineVariant),
        )
        Text(
          "Versão atual: ${Updates.installedVersion(context)}",
          style = MaterialTheme.typography.bodyMedium,
          fontWeight = FontWeight.Bold,
          color = MaterialTheme.colorScheme.secondary,
        )
      }
      // Verificar: checks cleiltonBR/hakuX's latest release; a newer one
      // opens the dialog that downloads and installs it in the app.
      Button(
        onClick = {
          updateChecking = true
          scope.launch {
            val found = runCatching { Updates.check(context) }
            updateChecking = false
            found.onSuccess { release ->
              if (release != null) {
                updateRelease = release
              } else {
                snackbar.notify(scope, context.getString(R.string.update_none, Updates.installedVersion(context)))
              }
            }.onFailure {
              snackbar.notify(
                scope, context.getString(R.string.update_check_failed, it.message ?: it.javaClass.simpleName),
              )
            }
          }
        },
        enabled = !updateChecking,
        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primaryContainer, contentColor = Color.White),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary),
        shape = RoundedCornerShape(24.dp),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
      ) {
        Text(
          if (updateChecking) stringResource(R.string.settings_update_checking)
          else "Verificar atualização",
          fontWeight = FontWeight.Bold,
        )
      }
      Hint("Baixe a versão mais recente direto das Releases oficiais do RespawnX no GitHub.")
      ListItem(
        headlineContent = { Text("Sobre o RespawnX") },
        supportingContent = {
          Text("RespawnX · versão ${Updates.installedVersion(context)}\nReviva os clássicos. Com qualidade ainda maior.")
        },
      )

      }

      if (selectedSettingsCategory == "logs") {
      Section(stringResource(R.string.settings_section_logs))
      ListItem(
        headlineContent = { Text(stringResource(R.string.settings_export_logs)) },
        supportingContent = { Text(stringResource(R.string.settings_export_logs_desc)) },
        modifier = Modifier.clickable { pickLogsFolder.launch(null) },
      )
      }

        }
        }
    }
  }

  if (textureDumpFormatDialog) {
    ChoiceDialog(
      title = "Formato de exportação",
      options = listOf(AppPrefs.TEXTURE_DUMP_DDS to "DDS", AppPrefs.TEXTURE_DUMP_PNG to "PNG", AppPrefs.TEXTURE_DUMP_BOTH to "DDS + PNG"),
      current = textureDumpFormat,
      onPick = { textureDumpFormat = it; prefs.textureDumpFormat = it; textureDumpFormatDialog = false },
      onDismiss = { textureDumpFormatDialog = false },
    )
  }
    if (languageDialog) {
    ChoiceDialog(
      title = stringResource(R.string.settings_language),
      options = LANGUAGES.map { it to languageLabel(it) },
      current = language,
      onPick = { language = it; prefs.language = it; languageDialog = false },
      onDismiss = { languageDialog = false },
    )
  }
  updateRelease?.let { UpdateDialog(it, onDismiss = { updateRelease = null }) }
  if (clockDialog) {
    ChoiceDialog(
      title = stringResource(R.string.settings_clock),
      options = listOf(false to stringResource(R.string.settings_clock_phone),
                       true to stringResource(R.string.settings_clock_set_pick)),
      current = clockOffset != null,
      onPick = { set ->
        clockDialog = false
        if (set) {
          pickClock(context, dark, System.currentTimeMillis() + (clockOffset ?: 0L)) {
            clockOffset = it - System.currentTimeMillis()
            prefs.clockOffset = clockOffset
          }
        } else {
          clockOffset = null
          prefs.clockOffset = null
        }
      },
      onDismiss = { clockDialog = false },
    )
  }
  if (formatDialog) {
    ChoiceDialog(
      title = stringResource(R.string.settings_screen_format),
      options = FORMATS.map { it to stringResource(formatLabel(it)) },
      current = format,
      onPick = { format = it; prefs.screenFormat = it; formatDialog = false },
      onDismiss = { formatDialog = false },
    )
  }
  if (cableDialog) {
    ChoiceDialog(
      title = stringResource(R.string.settings_av_cable),
      options = CABLES.map { it to stringResource(cableLabel(it)) },
      current = avPack,
      onPick = { avPack = it; prefs.avPack = it; cableDialog = false },
      onDismiss = { cableDialog = false },
    )
  }
  if (aspectDialog) {
    ChoiceDialog(
      title = stringResource(R.string.settings_aspect),
      options = ASPECTS.map { it to stringResource(aspectLabel(it)) },
      current = aspect,
      onPick = { aspect = it; prefs.aspectRatio = it; aspectDialog = false },
      onDismiss = { aspectDialog = false },
    )
  }
  if (nisSharpnessDialog) {
    val values = (0..10).map { it / 10.0f }
    ChoiceDialog(
      title = stringResource(R.string.settings_nis_sharpness),
      options = values.map { it to stringResource(R.string.settings_nis_sharpness_value, (it * 100).toInt()) },
      current = nisSharpness,
      onPick = { nisSharpness = it; prefs.nisSharpness = it; nisSharpnessDialog = false },
      onDismiss = { nisSharpnessDialog = false },
    )
  }
  if (casSharpnessDialog) {
    val values = listOf(0.0f, 0.2f, 0.4f, 0.6f, 0.8f, 1.0f, 1.2f, 1.4f, 1.6f, 1.8f, 2.0f)
    ChoiceDialog(
      title = stringResource(R.string.settings_cas_sharpness),
      options = values.map { it to stringResource(R.string.settings_cas_sharpness_value, it) },
      current = casSharpness,
      onPick = { casSharpness = it; prefs.casSharpness = it; casSharpnessDialog = false },
      onDismiss = { casSharpnessDialog = false },
    )
  }
  if (upscaleDialog) {
    ChoiceDialog(
      title = stringResource(R.string.settings_upscale),
      options = UPSCALERS.map { it to stringResource(upscaleLabel(it)) },
      current = upscale,
      onPick = { upscale = it; prefs.upscaleFilter = it; upscaleDialog = false },
      onDismiss = { upscaleDialog = false },
    )
  }
  if (themeDialog) {
    ChoiceDialog(
      title = stringResource(R.string.settings_theme),
      options = THEMES.map { it to (respawnPalette(it)?.label ?: stringResource(themeLabel(it))) },
      current = theme,
      onPick = { AppTheme.set(context, it); themeDialog = false },
      onDismiss = { themeDialog = false },
    )
  }
  removing?.let { f ->
    ConfirmDialog(
      title = stringResource(R.string.settings_games_folder_remove),
      text = stringResource(R.string.settings_games_folder_remove_text, Storage.folderPlace(context, f)),
      confirm = stringResource(R.string.settings_games_folder_remove_confirm),
      onConfirm = {
        prefs.gamesFolders = folders - f
        folders = prefs.gamesFolders
        Storage.releasePermission(context, f)
        removing = null
      },
      onDismiss = { removing = null },
    )
  }
}

/** The app's themes: the phone's, light, dark. */
private val THEMES = listOf(AppPrefs.THEME_SYSTEM, AppPrefs.THEME_LIGHT, AppPrefs.THEME_DARK) +
  RespawnPalettes.map { it.id }

private fun themeLabel(value: String) = when (value) {
  AppPrefs.THEME_LIGHT -> R.string.settings_theme_light
  AppPrefs.THEME_DARK -> R.string.settings_theme_dark
  else -> R.string.settings_theme_system
}

/** Whole-step legacy choices retained for older callers. */
internal val SCALES = (1..8).toList()

/** Whole-number render scale choices only. */

@Composable
internal fun scaleHalfLabel(value: Int): String {
  val safe = value.coerceIn(1, 16)
  val width = (640 * safe + 1) / 2
  val height = (480 * safe + 1) / 2
  val multiplier = String.format(Locale.getDefault(), "%.1fx", safe / 2.0)
  return "$multiplier · ${width}×${height}"
}

@Composable
internal fun scaleLabel(value: Int): String {
  val safe = value.coerceIn(1, 8)
  val dimensions = "${640 * safe}×${480 * safe}"
  return if (safe == 1) "${stringResource(R.string.settings_scale_native)} · $dimensions"
         else "${safe}x · $dimensions"
}

internal val ASPECTS = listOf("auto", "4:3", "16:9", "stretch")

internal val UPSCALERS = listOf(NativeCoreActivity.UPSCALE_BILINEAR, NativeCoreActivity.UPSCALE_SGSR, NativeCoreActivity.UPSCALE_FSR)
internal val FORMATS = listOf(AppPrefs.FORMAT_NORMAL, AppPrefs.FORMAT_LETTERBOX, AppPrefs.FORMAT_WIDESCREEN)
internal val CABLES = listOf(AppPrefs.AV_HDTV, AppPrefs.AV_STANDARD, AppPrefs.AV_SVIDEO)
internal val LANGUAGES = listOf(AppPrefs.LANG_AUTO) + AppPrefs.XBOX_LANGUAGES

/* Each language in its own words, as the dashboard lists them. */
private val LANGUAGE_NAMES = mapOf(
  "en" to "English",
  "ja" to "日本語",
  "de" to "Deutsch",
  "fr" to "Français",
  "es" to "Español",
  "it" to "Italiano",
  "ko" to "한국어",
  "zh" to "中文（繁體）",
  "pt" to "Português",
)

@Composable
internal fun languageLabel(value: String) =
  if (value == AppPrefs.LANG_AUTO) {
    stringResource(R.string.settings_language_auto, LANGUAGE_NAMES.getValue(AppPrefs.autoLanguage()))
  } else {
    LANGUAGE_NAMES[value] ?: value
  }

/** The console's clock: the phone's time, or the time set by hand it shows now. */
@Composable
private fun clockLabel(offset: Long?) =
  if (offset == null) {
    stringResource(R.string.settings_clock_phone)
  } else {
    val now = System.currentTimeMillis() + offset
    stringResource(
      R.string.settings_clock_set,
      DateUtils.formatDateTime(
        LocalContext.current, now,
        DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_YEAR or DateUtils.FORMAT_SHOW_TIME,
      ),
    )
  }

/**
 * The console's date (2001-2099), then its time, from the given moment (ms), in the phone's own
 * pickers (they fit a landscape screen), light or dark as the app is; onSet gets the moment picked.
 */
private fun pickClock(context: Context, dark: Boolean, from: Long, onSet: (Long) -> Unit) {
  val c = Calendar.getInstance().apply { timeInMillis = from }
  val style = if (dark) R.style.Theme_HakuX_Picker_Dark else R.style.Theme_HakuX_Picker
  val date = DatePickerDialog(context, style, { _, year, month, day ->
    TimePickerDialog(context, style, { _, hour, minute ->
      c.set(year, month, day, hour, minute, 0)
      c.set(Calendar.MILLISECOND, 0)
      onSet(c.timeInMillis)
    }, c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE), DateFormat.is24HourFormat(context)).show()
  }, c.get(Calendar.YEAR), c.get(Calendar.MONTH), c.get(Calendar.DAY_OF_MONTH))
  date.datePicker.minDate = GregorianCalendar(2001, Calendar.JANUARY, 1).timeInMillis
  date.datePicker.maxDate = GregorianCalendar(2099, Calendar.DECEMBER, 31).timeInMillis
  date.show()
}

internal fun formatLabel(value: String) = when (value) {
  AppPrefs.FORMAT_LETTERBOX -> R.string.settings_format_letterbox
  AppPrefs.FORMAT_WIDESCREEN -> R.string.settings_format_widescreen
  else -> R.string.settings_format_normal
}

internal fun cableLabel(value: String) = when (value) {
  AppPrefs.AV_STANDARD -> R.string.settings_av_standard
  AppPrefs.AV_SVIDEO -> R.string.settings_av_svideo
  else -> R.string.settings_av_hdtv
}

internal fun upscaleLabel(value: String) = when (value) {
  NativeCoreActivity.UPSCALE_SGSR -> R.string.settings_upscale_sgsr
  NativeCoreActivity.UPSCALE_FSR -> R.string.settings_upscale_fsr
  else -> R.string.settings_upscale_bilinear
}

internal fun aspectLabel(value: String) = when (value) {
  "4:3" -> R.string.settings_aspect_4_3
  "16:9" -> R.string.settings_aspect_16_9
  "stretch" -> R.string.settings_aspect_stretch
  else -> R.string.settings_aspect_auto
}

/** The driver in use, for the settings' GPU driver item (its version, when its package names one). */
private fun driverLabel(context: android.content.Context): String {
  GpuDriverHelper.init(context)
  if (!GpuDriverHelper.supportsCustomDriverLoading()) {
    return context.getString(R.string.settings_gpu_driver_not_supported)
  }
  val d = GpuDriverHelper.getActiveDriver() ?: return context.getString(R.string.settings_gpu_driver_system)
  val name = d.name ?: context.getString(R.string.settings_gpu_driver_custom)
  return d.driverVersion?.let { context.getString(R.string.settings_gpu_driver_active_version, name, it) } ?: name
}
