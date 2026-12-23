package com.rfandango.haku_x.ui.library

import android.content.Context
import android.content.Intent
import android.graphics.SurfaceTexture
import android.media.MediaPlayer
import android.view.Surface
import android.view.TextureView
import android.content.res.Configuration
import android.net.Uri
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.rfandango.haku_x.R
import com.rfandango.haku_x.data.AppPrefs
import com.rfandango.haku_x.data.DiscInfo
import com.rfandango.haku_x.data.Game
import com.rfandango.haku_x.data.GameOverrides
import com.rfandango.haku_x.data.ModCatalog
import com.rfandango.haku_x.data.OrdenacaoBiblioteca
import com.rfandango.haku_x.data.TempoJogo
import com.rfandango.haku_x.data.TempoJogoCodec
import com.rfandango.haku_x.data.extensaoDoJogo
import com.rfandango.haku_x.data.SaveStateStore
import com.rfandango.haku_x.data.Updates
import com.rfandango.haku_x.data.XisoConverter
import com.rfandango.haku_x.ui.common.ConfirmDialog
import com.rfandango.haku_x.ui.common.HakuXGreen
import com.rfandango.haku_x.ui.common.RedesignChip
import com.rfandango.haku_x.ui.common.RedesignFooterHint
import com.rfandango.haku_x.ui.common.RedesignLogo
import com.rfandango.haku_x.ui.common.RedesignNeon
import com.rfandango.haku_x.ui.common.RedesignSphere
import com.rfandango.haku_x.ui.common.RedesignTitle
import com.rfandango.haku_x.ui.common.consoleGlass
import com.rfandango.haku_x.ui.common.redesignGlass
import com.rfandango.haku_x.ui.common.ProgressBlock
import com.rfandango.haku_x.ui.common.XboxSphere
import com.rfandango.haku_x.ui.common.fractionOf
import com.rfandango.haku_x.ui.common.rememberFocusOnShow
import com.rfandango.haku_x.ui.update.UpdateDialog

/** Which library view the navigation asked for (sidebar / bottom bar). */
enum class LibraryFilter { ALL, FAVORITES, HISTORY }

/**
 * The home, following the approved redesign (2026-12-08): the logo and the
 * green X sphere up top (wifi only, no settings gear, no tech on the home),
 * the fixed console banner (classic Xbox + controller, Earth behind it),
 * the "Biblioteca" grid with 3D covers, and the slogan at the bottom.
 * No carousel, no per-game hero. Configuration lives in the sidebar /
 * bottom bar, not here.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
  filter: LibraryFilter = LibraryFilter.ALL,
  onLaunch: (Game) -> Unit,
  /** Only used when no games folder is set yet (the empty message's action). */
  onOpenSettings: () -> Unit,
  onGameSettings: (Game, DiscInfo?) -> Unit,
  /** Start the game right into a savestate: its store and slot. */
  onLoadState: (Game, SaveStateStore, Int) -> Unit,
  /** The game's mods and cheats (a disc whose title has some, mods/). */
  onMods: (Game, DiscInfo) -> Unit,
  /** The dashboard started (installed on C:, Dashboard). */
  onDashboard: () -> Unit,
  vm: LibraryViewModel = viewModel(),
) {
  val state by vm.state.collectAsStateWithLifecycle()
  val context = LocalContext.current
  val prefs = remember { AppPrefs(context) }
  val coverScale = prefs.libraryCoverScale
  val update by Updates.available.collectAsStateWithLifecycle()
  var updateDialog by remember { mutableStateOf(false) }
  var dashboardAsk by remember { mutableStateOf(false) }
  val pickDashboard = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
    if (uri != null) vm.installDashboard(uri)
  }
  LifecycleResumeEffect(Unit) {
    vm.onResume()
    onPauseOrDispose {}
  }

  val screenLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
  val info = state.info
  fun gameKeyFor(game: Game) =
    GameOverrides.gameKey(info[game.uri]?.titleId ?: 0L, info[game.uri]?.version ?: 0L, game.relativePath)
  var favoritesTick by remember { mutableStateOf(0) }
  val favoriteKeys = remember(favoritesTick, state.games.size) { prefs.favoriteGameKeys }
  val games = when (filter) {
    LibraryFilter.ALL -> state.visibleGames
    LibraryFilter.FAVORITES -> state.visibleGames.filter { gameKeyFor(it) in favoriteKeys }
    LibraryFilter.HISTORY -> prefs.recentGameKeys.mapNotNull { key -> state.visibleGames.find { gameKeyFor(it) == key } }
  }
  // Launching records the game as recently played (the Histórico filter).
  val launch: (Game) -> Unit = { game ->
    prefs.recordRecentGame(gameKeyFor(game))
    onLaunch(game)
  }

  Scaffold(containerColor = Color.Transparent, contentWindowInsets = WindowInsets(0, 0, 0, 0)) { padding ->
    Column(Modifier.padding(padding).fillMaxSize()) {
      // No top icon row (approved 2026-12-20): wifi/refresh/home are gone,
      // pull-to-refresh stays, and the dashboard moved onto the banner's
      // sphere. Only an available-update notice still takes this space,
      // and only while one exists.
      if (update != null) Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically,
      ) {
        Spacer(Modifier.weight(1f))
        IconButton(onClick = { updateDialog = true }) {
          Icon(painterResource(R.drawable.ic_update), contentDescription = stringResource(R.string.update_available_icon), tint = MaterialTheme.colorScheme.primary)
        }
      }
      // The pull's indicator follows the refresh (under the loading dialog):
      // it only goes once isRefreshing has been true.
      PullToRefreshBox(
        isRefreshing = state.loading,
        onRefresh = vm::refresh,
        modifier = Modifier.weight(1f).fillMaxWidth(),
      ) {
        when {
          state.loading -> Unit
          !state.folderReady -> Message(stringResource(R.string.library_no_folder)) {
            TextButton(onClick = onOpenSettings) { Text(stringResource(R.string.settings_games_folder_title)) }
          }
          games.isEmpty() && state.query.isBlank() && !state.somenteFavoritos &&
            state.regioesFiltro.isEmpty() && state.extensoesFiltro.isEmpty() -> Message(
            when (filter) {
              LibraryFilter.FAVORITES -> "Nenhum jogo favorito ainda — segure um jogo para adicioná-lo aos favoritos."
              LibraryFilter.HISTORY -> "Nenhum jogo jogado recentemente."
              else -> stringResource(R.string.library_empty_games)
            },
          )
          else -> HomeLibrary(
            games = games,
            totalGames = state.visibleGames.size.coerceAtLeast(games.size),
            showControls = filter == LibraryFilter.ALL,
            query = state.query,
            ordenacao = state.ordenacao,
            somenteFavoritos = state.somenteFavoritos,
            regioesFiltro = state.regioesFiltro,
            extensoesFiltro = state.extensoesFiltro,
            formatosPresentes = state.games.map { extensaoDoJogo(it.relativePath, it.formato) }
              .filter { it.isNotEmpty() }.distinct().sorted(),
            tempos = state.tempos,
            onQuery = vm::setQuery,
            onOrdenacao = vm::setOrdenacao,
            onSomenteFavoritos = vm::setSomenteFavoritos,
            onAlternarRegiao = vm::alternarRegiaoFiltro,
            onAlternarExtensao = vm::alternarExtensaoFiltro,
            onLimparFiltros = vm::limparFiltrosBiblioteca,
            info = state.info,
            icons = state.icons,
            covers = state.covers,
            coverScale = coverScale,
            bannerStatic = prefs.bannerStatic,
            landscape = screenLandscape,
            onDashboard = { if (state.dashboard) onDashboard() else dashboardAsk = true },
            favoriteKeys = favoriteKeys,
            onToggleFavorite = { game ->
              val key = gameKeyFor(game)
              prefs.favoriteGameKeys = if (key in favoriteKeys) favoriteKeys - key else favoriteKeys + key
              favoritesTick++
            },
            onLaunch = launch,
            onGameSettings = onGameSettings,
            onLoadState = onLoadState,
            onMods = onMods,
            onConvert = vm::askConvert,
            onDelete = vm::askDelete,
            onSetCustomCover = vm::setCustomCover,
          )
        }
      }
    }
  }

  state.deletion?.let { DeletionDialog(it, vm) }
  val conversion = state.conversion
  when {
    conversion != null -> ConversionDialog(conversion, vm)
    // The refresh after a conversion shows once its dialog is closed.
    state.loading -> LoadingDialog(state.read, state.toRead)
  }
  if (updateDialog) {
    update?.let { UpdateDialog(it, onDismiss = { updateDialog = false }) }
  }
  if (dashboardAsk) {
    ConfirmDialog(
      title = stringResource(R.string.library_dashboard_install_title),
      text = stringResource(R.string.library_dashboard_install_text),
      confirm = stringResource(R.string.library_dashboard_choose),
      onConfirm = {
        dashboardAsk = false
        pickDashboard.launch(arrayOf("application/zip", "application/x-zip-compressed"))
      },
      onDismiss = { dashboardAsk = false },
    )
  }
  state.dashboardInstall?.let { DashboardInstallDialog(it, onStart = onDashboard, onDismiss = vm::dismissDashboardInstall) }
}

/**
 * The home's content: the fixed console banner, the "Biblioteca" grid with
 * 3D covers, and the slogan. Cards stay cheap to compose (a bitmap the view
 * model decoded, the long-press menu composed only while it is open); with a
 * controller the focused card is outlined in green, A starts its game, Y
 * or select (or holding A) opens its menu. The scroll position survives a
 * rotation (rememberSaveable): it is the UI state that must not reset when
 * the screen turns (the games themselves live in the view model).
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun HomeLibrary(
  games: List<Game>,
  totalGames: Int = games.size,
  showControls: Boolean = false,
  query: String = "",
  ordenacao: OrdenacaoBiblioteca = OrdenacaoBiblioteca.NOME_AZ,
  somenteFavoritos: Boolean = false,
  regioesFiltro: Set<Int> = emptySet(),
  extensoesFiltro: Set<String> = emptySet(),
  formatosPresentes: List<String> = emptyList(),
  tempos: Map<String, TempoJogo> = emptyMap(),
  onQuery: (String) -> Unit = {},
  onOrdenacao: (OrdenacaoBiblioteca) -> Unit = {},
  onSomenteFavoritos: (Boolean) -> Unit = {},
  onAlternarRegiao: (Int) -> Unit = {},
  onAlternarExtensao: (String) -> Unit = {},
  onLimparFiltros: () -> Unit = {},
  info: Map<Uri, DiscInfo>,
  icons: Map<Uri, ImageBitmap>,
  covers: Map<Uri, ImageBitmap>,
  coverScale: Float,
  bannerStatic: Boolean,
  landscape: Boolean,
  onDashboard: () -> Unit,
  favoriteKeys: Set<String>,
  onToggleFavorite: (Game) -> Unit,
  onLaunch: (Game) -> Unit,
  onGameSettings: (Game, DiscInfo?) -> Unit,
  onLoadState: (Game, SaveStateStore, Int) -> Unit,
  onMods: (Game, DiscInfo) -> Unit,
  onConvert: (Game) -> Unit,
  onDelete: (Game) -> Unit,
  onSetCustomCover: (Game, DiscInfo?, Uri) -> Unit,
) {
  var menuFor by remember { mutableStateOf<Uri?>(null) }
  var statesFor by remember { mutableStateOf<Pair<Game, SaveStateStore>?>(null) }
  val context = LocalContext.current
  var coverTarget by remember { mutableStateOf<Pair<Game, DiscInfo?>?>(null) }
  val coverPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
    val target = coverTarget
    coverTarget = null
    if (uri != null && target != null) onSetCustomCover(target.first, target.second, uri)
  }
  val haptics = LocalHapticFeedback.current
  val colors = MaterialTheme.colorScheme
  // The list's scroll position survives a rotation; the long-press menu and
  // its dialogs are transient and close when the screen turns, as usual.
  val listState = rememberSaveable(saver = LazyListState.Saver) { LazyListState() }
  fun gameKeyFor(game: Game) =
    GameOverrides.gameKey(info[game.uri]?.titleId ?: 0L, info[game.uri]?.version ?: 0L, game.relativePath)

  // Redesign do zero (prévia Biblioteca): logo recortado + título grande +
  // esfera X à direita; grade de capas; painel de detalhe à direita em
  // paisagem. Sem o banner antigo.
  Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
    Row(
      Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 6.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Column(Modifier.weight(1f)) {
        if (!landscape) RedesignLogo(Modifier.fillMaxWidth(0.55f), height = 36.dp)
        RedesignTitle("Biblioteca", "Sua coleção de jogos do Xbox Clássico", titleSize = if (landscape) 34.sp else 27.sp)
        Text(
          "● " + (if (games.size == 1) "1 jogo" else "${games.size} jogos") + " · Xbox Clássico",
          color = RedesignNeon, fontWeight = FontWeight.Bold,
          style = MaterialTheme.typography.labelLarge,
          modifier = Modifier.padding(top = 6.dp),
        )
      }
      RedesignSphere(if (landscape) 104.dp else 64.dp, onClick = onDashboard)
    }
    Row(Modifier.weight(1f).fillMaxWidth()) {
    LazyColumn(state = listState, modifier = Modifier.weight(1f).fillMaxHeight(), contentPadding = PaddingValues(bottom = 16.dp, end = 10.dp)) {
    item(key = "library-label") {
      if (showControls) BibliotecaControles(
        query, ordenacao, somenteFavoritos, regioesFiltro, extensoesFiltro, formatosPresentes,
        onQuery, onOrdenacao, onSomenteFavoritos, onAlternarRegiao, onAlternarExtensao, onLimparFiltros,
      )
      if (games.isEmpty()) Text(
        "Nenhum jogo encontrado com essa busca/filtro.",
        Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 24.dp),
        style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant,
        textAlign = TextAlign.Center,
      )
    }
    val columns = if (landscape) 5 else 3
    items(games.chunked(columns), key = { row -> row.first().uri.toString() }) { row ->
      Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (game in row) {
          GridCard(
            game = game,
            disc = info[game.uri],
            cover = covers[game.uri],
            icon = icons[game.uri],
            coverScale = coverScale,
            tempo = tempos[gameKeyFor(game)],
            modifier = Modifier.weight(1f),
            onLaunch = onLaunch,
            onLongClick = {
              haptics.performHapticFeedback(HapticFeedbackType.LongPress)
              menuFor = game.uri
            },
          )
        }
        repeat(columns - row.size) { Spacer(Modifier.weight(1f)) }
      }
      Spacer(Modifier.height(12.dp))
    }
    item(key = "footer") {
      Row(Modifier.fillMaxWidth().padding(top = 16.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        RedesignFooterHint("Selecionar  Voltar  Favoritar  Opções")
        Spacer(Modifier.weight(1f))
        Text("${games.size} jogos encontrados", color = colors.onSurfaceVariant, style = MaterialTheme.typography.labelLarge)
      }
    }
    }
    if (landscape && games.isNotEmpty()) {
      val featured = games.first()
      val featuredDisc = info[featured.uri]
      Column(
        Modifier.width(248.dp).fillMaxHeight().padding(bottom = 12.dp)
          .redesignGlass(18.dp, alpha = 0.80f).padding(16.dp),
      ) {
        Box(Modifier.fillMaxWidth().aspectRatio(1.15f).clip(RoundedCornerShape(12.dp))) {
          SeriesXGameCover(featured, covers[featured.uri], icons[featured.uri], Modifier.fillMaxSize(), corner = 12.dp, shadow = 8.dp)
        }
        Spacer(Modifier.height(12.dp))
        Text(featured.title, color = Color.White, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text("XBOX CLÁSSICO", color = RedesignNeon, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium)
        if (featuredDisc != null && featuredDisc.titleId != 0L) IdLine(featuredDisc, SMALL_PRINT.copy(fontFamily = FontFamily.Monospace, color = colors.onSurfaceVariant), prefix = "ID: ")
        val tempo = tempos[gameKeyFor(featured)]
        if (tempo != null && tempo.segundosTotais > 0) Text(
          "Tempo jogado: " + TempoJogoCodec.formatarDuracao(tempo.segundosTotais),
          color = colors.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium,
          modifier = Modifier.padding(top = 8.dp),
        )
        Spacer(Modifier.weight(1f))
        Box(
          Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(RedesignNeon)
            .clickable { onLaunch(featured) }.padding(vertical = 14.dp),
          contentAlignment = Alignment.Center,
        ) {
          Text("▶  Jogar agora", color = Color.Black, fontWeight = FontWeight.ExtraBold, style = MaterialTheme.typography.titleMedium)
        }
        Spacer(Modifier.height(10.dp))
        Box(
          Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
            .border(1.dp, RedesignNeon.copy(alpha = 0.6f), RoundedCornerShape(14.dp))
            .clickable { menuFor = featured.uri }.padding(vertical = 12.dp),
          contentAlignment = Alignment.Center,
        ) {
          Text("···  Opções", color = Color.White, fontWeight = FontWeight.Bold)
        }
      }
    }
    }
  }

  menuFor?.let { uri ->
    val game = games.find { it.uri == uri } ?: return@let
    val disc = info[uri]
    GameMenu(
      game = game,
      disc = disc,
      context = context,
      isFavorite = gameKeyFor(game) in favoriteKeys,
      onDismiss = { menuFor = null },
      onToggleFavorite = { onToggleFavorite(game) },
      onPickCover = { coverTarget = game to disc; coverPicker.launch(arrayOf("image/*")) },
      onSettings = { onGameSettings(game, disc) },
      onLoadState = { store -> statesFor = game to store },
      onMods = { if (disc != null) onMods(game, disc) },
      onConvert = { onConvert(game) },
      onDelete = { onDelete(game) },
    )
  }
  statesFor?.let { (game, store) ->
    LoadStatesDialog(
      title = game.title,
      store = store,
      onLoad = { slot -> statesFor = null; onLoadState(game, store, slot) },
      onDismiss = { statesFor = null },
    )
  }
}

/** The home's fixed RespawnX identity banner (approved 2026-12-20): heroes,
 * muzzle flashes/projectiles and green particles in a muted loop, or the
 * still image when the user picks the static banner. The YouTube icon and
 * @emulatudo drawn in the art are clickable (transparent touch area). */
@Composable
private fun RespawnBanner(landscape: Boolean, static: Boolean, onDashboard: () -> Unit) {
  val context = LocalContext.current
  val themeMode by com.rfandango.haku_x.ui.theme.AppTheme.mode.collectAsState()
  val themePal = com.rfandango.haku_x.ui.theme.respawnPalette(themeMode)
  Box(
    Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 2.dp, bottom = 4.dp),
    contentAlignment = Alignment.Center,
  ) {
    Box(
      Modifier.then(if (landscape) Modifier.fillMaxWidth(0.62f) else Modifier.fillMaxWidth())
        .aspectRatio(16f / 9f)
        .clip(RoundedCornerShape(18.dp))
        .then(if (themePal != null) Modifier.border(2.dp, Color(themePal.primary), RoundedCornerShape(18.dp)) else Modifier),
    ) {
      Image(
        painterResource(R.drawable.respawnx_banner),
        colorFilter = themePal?.let { ColorFilter.tint(Color(it.primary), BlendMode.Hue) },
        contentDescription = "RespawnX — Emulador de Xbox Clássico, por cleiltonBR",
        contentScale = ContentScale.Crop,
        modifier = Modifier.fillMaxSize(),
      )
      if (!static) BannerVideo(Modifier.fillMaxSize())
      if (themePal != null) Box(Modifier.fillMaxSize().background(Color(themePal.primary).copy(alpha = 0.14f)))
      // Transparent touch area over the YouTube icon + @emulatudo in the art.
      Box(
        Modifier.align(Alignment.BottomStart)
          .fillMaxWidth(0.34f)
          .fillMaxHeight(0.20f)
          .clickable {
            runCatching {
              context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://youtube.com/@emulatudo")))
            }
          }
          .semantics { contentDescription = "Abrir o canal @emulatudo no YouTube" },
      )
      // The dashboard button: the metallic sphere at the banner's top-right
      // corner, aligned with the RespawnX name (approved preview v2). Same
      // action the old home icon had; comfortable 60 dp touch area.
      Box(
        Modifier.align(Alignment.TopEnd)
          .padding(top = 2.dp, end = 4.dp)
          .size(60.dp)
          .clip(RoundedCornerShape(30.dp))
          .clickable { onDashboard() }
          .semantics { contentDescription = "Dashboard do Xbox clássico" },
        contentAlignment = Alignment.Center,
      ) {
        Image(
          painterResource(R.drawable.dashboard_sphere),
          colorFilter = themePal?.let { ColorFilter.tint(Color(it.primary), BlendMode.Hue) },
          contentDescription = null,
          modifier = Modifier.size(48.dp),
        )
      }
    }
  }
}

/** The banner's muted looping video; pauses with the lifecycle (leaving the
 * home or backgrounding the app) and releases the player on dispose. The
 * still image underneath stays as the fallback if playback fails. */
@Composable
private fun BannerVideo(modifier: Modifier = Modifier) {
  val context = LocalContext.current
  val lifecycleOwner = LocalLifecycleOwner.current
  var player by remember { mutableStateOf<MediaPlayer?>(null) }
  DisposableEffect(lifecycleOwner) {
    val observer = LifecycleEventObserver { _, event ->
      when (event) {
        Lifecycle.Event.ON_PAUSE -> runCatching { player?.pause() }
        Lifecycle.Event.ON_RESUME -> runCatching { player?.start() }
        else -> Unit
      }
    }
    lifecycleOwner.lifecycle.addObserver(observer)
    onDispose {
      lifecycleOwner.lifecycle.removeObserver(observer)
      runCatching { player?.release() }
      player = null
    }
  }
  AndroidView(
    modifier = modifier,
    factory = { ctx ->
      TextureView(ctx).apply {
        isOpaque = false
        surfaceTextureListener = object : TextureView.SurfaceTextureListener {
          override fun onSurfaceTextureAvailable(surface: SurfaceTexture, w: Int, h: Int) {
            runCatching {
              val mp = MediaPlayer()
              val afd = ctx.resources.openRawResourceFd(R.raw.respawnx_banner)
              mp.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
              afd.close()
              mp.setSurface(Surface(surface))
              mp.isLooping = true
              mp.setVolume(0f, 0f)
              mp.setOnPreparedListener { it.start() }
              mp.setOnErrorListener { _, _, _ -> true }
              mp.prepareAsync()
              player = mp
            }
          }
          override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, w: Int, h: Int) {}
          override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
            runCatching { player?.release() }
            player = null
            return true
          }
          override fun onSurfaceTextureUpdated(surface: SurfaceTexture) {}
        }
      }
    },
  )
}

/** One card of the "Biblioteca" grid: the 3D cover (no card background, no
 * green frame), the bold title and the ID + region flags below it — the
 * approved grid (three columns in portrait, tight spacing). */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun GridCard(
  game: Game,
  disc: DiscInfo?,
  cover: ImageBitmap?,
  icon: ImageBitmap?,
  coverScale: Float,
  tempo: TempoJogo? = null,
  modifier: Modifier,
  onLaunch: (Game) -> Unit,
  onLongClick: () -> Unit,
) {
  val colors = MaterialTheme.colorScheme
  var focused by remember { mutableStateOf(false) }
  val idStyle = SMALL_PRINT.copy(fontFamily = FontFamily.Monospace, color = colors.onSurfaceVariant)
  Column(
    modifier
      .redesignGlass(14.dp, selected = focused, alpha = 0.55f)
      .padding(8.dp)
      .onFocusChanged { focused = it.isFocused }
      .onKeyEvent { e ->
        if (e.key != Key.ButtonY && e.key != Key.Menu) return@onKeyEvent false
        if (e.type == KeyEventType.KeyUp) onLongClick()
        true
      }
      .combinedClickable(onClick = { onLaunch(game) }, onLongClick = onLongClick),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    // The cover with its 3D tilt, a small rounded corner and a soft shadow.
    // A controller's focus keeps a green outline so navigation stays visible.
    Box(
      Modifier.fillMaxWidth(coverScale.coerceIn(0.5f, 1f))
        .aspectRatio(0.71f)
        .then(if (focused) Modifier.border(2.dp, HakuXGreen, RoundedCornerShape(6.dp)) else Modifier),
      contentAlignment = Alignment.Center,
    ) {
      SeriesXGameCover(game, cover, icon, Modifier.fillMaxSize(), corner = 6.dp, shadow = 6.dp)
    }
    Text(
      game.title,
      Modifier.fillMaxWidth().padding(top = 6.dp),
      style = MaterialTheme.typography.labelLarge.copy(color = Color.White, fontWeight = FontWeight.Bold),
      maxLines = 2,
      overflow = TextOverflow.Ellipsis,
      textAlign = TextAlign.Center,
    )
    if (disc != null && disc.titleId != 0L) IdLine(disc, idStyle, prefix = "ID: ")
    if (tempo != null && tempo.segundosTotais > 0) {
      val ultima = TempoJogoCodec.ultimaVezTexto(tempo.ultimaVezMs, System.currentTimeMillis())
      Text(
        "\u23F1 " + TempoJogoCodec.formatarDuracao(tempo.segundosTotais) +
          if (ultima.isEmpty()) "" else " \u00B7 $ultima",
        style = MaterialTheme.typography.labelMedium.copy(color = HakuXGreen, fontWeight = FontWeight.Bold),
        textAlign = TextAlign.Center,
      )
    }
  }
}

/** Busca + ordenar + filtros da biblioteca (prévia aprovada 2026-12-21):
 * campo "Buscar jogo...", botão Ordenar com as opções e a fileira de
 * chips Todos/Favoritos/Recentes/NTSC/PAL/formatos presentes. Tudo ligado
 * ao LibraryViewModel/LibraryQuery — nada decorativo. */
@Composable
private fun BibliotecaControles(
  query: String,
  ordenacao: OrdenacaoBiblioteca,
  somenteFavoritos: Boolean,
  regioesFiltro: Set<Int>,
  extensoesFiltro: Set<String>,
  formatosPresentes: List<String>,
  onQuery: (String) -> Unit,
  onOrdenacao: (OrdenacaoBiblioteca) -> Unit,
  onSomenteFavoritos: (Boolean) -> Unit,
  onAlternarRegiao: (Int) -> Unit,
  onAlternarExtensao: (String) -> Unit,
  onLimparFiltros: () -> Unit,
) {
  val colors = MaterialTheme.colorScheme
  var ordenarAberto by remember { mutableStateOf(false) }
  fun rotulo(o: OrdenacaoBiblioteca) = when (o) {
    OrdenacaoBiblioteca.NOME_AZ -> "Nome A-Z"
    OrdenacaoBiblioteca.NOME_ZA -> "Nome Z-A"
    OrdenacaoBiblioteca.RECENTES -> "Recentes"
    OrdenacaoBiblioteca.MAIS_JOGADOS -> "Mais jogados"
    OrdenacaoBiblioteca.ULTIMA_VEZ -> "Última vez"
    OrdenacaoBiblioteca.FAVORITOS_PRIMEIRO -> "Favoritos primeiro"
  }
  Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
      OutlinedTextField(
        value = query,
        onValueChange = onQuery,
        modifier = Modifier.weight(1f),
        placeholder = { Text("Buscar jogo...") },
        leadingIcon = { Icon(Icons.Filled.Search, contentDescription = "Buscar jogo") },
        singleLine = true,
        shape = RoundedCornerShape(50),
        colors = OutlinedTextFieldDefaults.colors(
          focusedBorderColor = HakuXGreen,
          unfocusedBorderColor = colors.outline,
        ),
      )
      Box {
        Column(
          Modifier.clip(RoundedCornerShape(50))
            .border(1.dp, HakuXGreen, RoundedCornerShape(50))
            .background(HakuXGreen.copy(alpha = 0.18f))
            .clickable { ordenarAberto = true }
            .padding(horizontal = 16.dp, vertical = 6.dp),
          horizontalAlignment = Alignment.CenterHorizontally,
        ) {
          Text("Ordenar", style = MaterialTheme.typography.labelSmall, color = colors.onSurfaceVariant)
          Text(rotulo(ordenacao), style = MaterialTheme.typography.labelLarge.copy(color = HakuXGreen, fontWeight = FontWeight.Bold))
        }
        DropdownMenu(expanded = ordenarAberto, onDismissRequest = { ordenarAberto = false }) {
          for (o in OrdenacaoBiblioteca.entries) DropdownMenuItem(
            text = { Text(rotulo(o)) },
            onClick = { ordenarAberto = false; onOrdenacao(o) },
          )
        }
      }
    }
    Spacer(Modifier.height(8.dp))
    Row(
      Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
      horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
      val semFiltro = !somenteFavoritos && regioesFiltro.isEmpty() && extensoesFiltro.isEmpty() &&
        ordenacao != OrdenacaoBiblioteca.RECENTES
      ChipBiblioteca("Todos", semFiltro) { onLimparFiltros() }
      ChipBiblioteca("Favoritos", somenteFavoritos) { onSomenteFavoritos(!somenteFavoritos) }
      ChipBiblioteca("Recentes", ordenacao == OrdenacaoBiblioteca.RECENTES) {
        onOrdenacao(if (ordenacao == OrdenacaoBiblioteca.RECENTES) OrdenacaoBiblioteca.NOME_AZ else OrdenacaoBiblioteca.RECENTES)
      }
      // NTSC = América do Norte + Japão; PAL = resto do mundo (bits do certificado).
      ChipBiblioteca("NTSC", DiscInfo.REGION_NA in regioesFiltro) {
        onAlternarRegiao(DiscInfo.REGION_NA); onAlternarRegiao(DiscInfo.REGION_JAPAN)
      }
      ChipBiblioteca("PAL", DiscInfo.REGION_REST_OF_WORLD in regioesFiltro) {
        onAlternarRegiao(DiscInfo.REGION_REST_OF_WORLD)
      }
      for (formato in formatosPresentes) ChipBiblioteca(formato.uppercase(), formato in extensoesFiltro) {
        onAlternarExtensao(formato)
      }
    }
    Spacer(Modifier.height(10.dp))
  }
}

@Composable
private fun ChipBiblioteca(rotulo: String, selecionado: Boolean, onClick: () -> Unit) {
  RedesignChip(rotulo, selecionado, onClick)
}

/** The long-press menu of one game: cover, settings, load state, mods, convert, favorites. */
@Composable
private fun GameMenu(
  game: Game,
  disc: DiscInfo?,
  context: Context,
  isFavorite: Boolean,
  onDismiss: () -> Unit,
  onToggleFavorite: () -> Unit,
  onPickCover: () -> Unit,
  onSettings: () -> Unit,
  onLoadState: (SaveStateStore) -> Unit,
  onMods: () -> Unit,
  onConvert: () -> Unit,
  onDelete: () -> Unit,
) {
  val key = remember(game.uri, disc) { GameOverrides.gameKey(disc?.titleId ?: 0L, disc?.version ?: 0L, game.relativePath) }
  val store = remember(key) { SaveStateStore(context, key, game.uri.toString()) }
  val hasStates = remember(store) { store.saved().isNotEmpty() }
  DropdownMenu(expanded = true, onDismissRequest = onDismiss) {
    DropdownMenuItem(
      text = { Text(if (isFavorite) "Remover dos favoritos" else "Adicionar aos favoritos") },
      leadingIcon = { Icon(Icons.Filled.Star, contentDescription = null) },
      onClick = { onDismiss(); onToggleFavorite() },
    )
    DropdownMenuItem(
      text = { Text("Escolher capa personalizada") },
      leadingIcon = { Icon(Icons.Filled.Star, contentDescription = null) },
      onClick = { onDismiss(); onPickCover() },
    )
    DropdownMenuItem(
      text = { Text(stringResource(R.string.library_menu_settings)) },
      leadingIcon = { Icon(Icons.Filled.Settings, contentDescription = null) },
      modifier = Modifier.focusRequester(rememberFocusOnShow()),
      onClick = { onDismiss(); onSettings() },
    )
    if (hasStates) DropdownMenuItem(
      text = { Text(stringResource(R.string.library_menu_load_state)) },
      leadingIcon = { Icon(Icons.Filled.PlayArrow, contentDescription = null) },
      onClick = { onDismiss(); onLoadState(store) },
    )
    if (disc != null && disc.titleId != 0L) DropdownMenuItem(
      text = { Text(if (ModCatalog.has(context, key)) "Mods e patches / atualizar catálogo" else "Baixar mods e patches") },
      leadingIcon = { Icon(Icons.Filled.Star, contentDescription = null) },
      onClick = { onDismiss(); onMods() },
    )
    if (disc?.isFullDump == true) DropdownMenuItem(
      text = { Text(stringResource(R.string.library_menu_convert)) },
      leadingIcon = { Icon(Icons.Filled.Build, contentDescription = null) },
      onClick = { onDismiss(); onConvert() },
    )
    // Destructive, last and in red: deletes the game's files from storage.
    DropdownMenuItem(
      text = { Text("Excluir jogo") },
      leadingIcon = { Icon(Icons.Filled.Delete, contentDescription = null) },
      colors = MenuDefaults.itemColors(
        textColor = Color(0xFFFF6B6B),
        leadingIconColor = Color(0xFFFF6B6B),
      ),
      onClick = { onDismiss(); onDelete() },
    )
  }
}

/** Deleting a game: the confirmation (name, space freed), the deletion, or why it failed. */
@Composable
private fun DeletionDialog(d: GameDeletion, vm: LibraryViewModel) {
  val context = LocalContext.current
  when (d.phase) {
    GameDeletion.Phase.CALCULANDO -> AlertDialog(
      onDismissRequest = vm::dismissDeletion,
      title = { Text("Excluir jogo") },
      text = { ProgressBlock(null, stringResource(R.string.library_delete_calculating)) },
      confirmButton = {},
      dismissButton = {
        TextButton(onClick = vm::dismissDeletion) { Text("Cancelar") }
      },
    )
    GameDeletion.Phase.CONFIRM -> AlertDialog(
      onDismissRequest = vm::dismissDeletion,
      title = { Text("Excluir jogo") },
      text = {
        Text(
          "Excluir \"${d.game.title}\" do armazenamento local?\n\n" +
            "Serão liberados ${Formatter.formatFileSize(context, d.totalBytes)}. " +
            (if (d.game.emPasta) {
              "A pasta inteira do jogo será apagada de forma permanente. "
            } else {
              "Os arquivos do jogo serão apagados de forma permanente. "
            }) +
            "Saves, estados salvos e texturas personalizadas não serão apagados.",
        )
      },
      confirmButton = {
        TextButton(onClick = vm::confirmDelete) { Text("Excluir", color = Color(0xFFFF6B6B)) }
      },
      dismissButton = {
        TextButton(onClick = vm::dismissDeletion) { Text("Cancelar") }
      },
    )
    GameDeletion.Phase.RUNNING -> AlertDialog(
      onDismissRequest = {},
      properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
      title = { Text("Excluindo jogo") },
      text = { ProgressBlock(null, d.game.title) },
      confirmButton = {},
    )
    GameDeletion.Phase.FAILED -> AlertDialog(
      onDismissRequest = vm::dismissDeletion,
      title = { Text("Não foi possível excluir") },
      text = { Text(d.error.orEmpty()) },
      confirmButton = { TextButton(onClick = vm::dismissDeletion) { Text(stringResource(android.R.string.ok)) } },
    )
  }
}

/** The dashboard's install from its zip: its progress, then installed (to start now) or why not. */
@Composable
private fun DashboardInstallDialog(j: DashboardInstall, onStart: () -> Unit, onDismiss: () -> Unit) {
  val context = LocalContext.current
  AlertDialog(
    onDismissRequest = { if (j.finished) onDismiss() },
    properties = DialogProperties(dismissOnBackPress = j.finished, dismissOnClickOutside = j.finished),
    title = {
      Text(stringResource(when {
        j.error != null -> R.string.hdd_dashboard_failed
        j.finished -> R.string.hdd_dashboard_done
        else -> R.string.hdd_dashboard_installing
      }))
    },
    text = {
      when {
        j.error != null -> Text(j.error)
        j.finished -> Text(stringResource(R.string.library_dashboard_installed))
        else -> ProgressBlock(
          fractionOf(j.done, j.total),
          j.what.ifEmpty { "${Formatter.formatShortFileSize(context, j.done)} / ${Formatter.formatShortFileSize(context, j.total)}" },
        )
      }
    },
    confirmButton = {
      if (j.finished && j.error == null) {
        TextButton(onClick = { onDismiss(); onStart() }) { Text(stringResource(R.string.library_dashboard_start)) }
      } else if (j.finished) {
        TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.ok)) }
      }
    },
    dismissButton = {
      if (j.finished && j.error == null) {
        TextButton(onClick = onDismiss) { Text(stringResource(R.string.library_dashboard_later)) }
      }
    },
  )
}

/**
 * A full-front Xbox case with a subtle spine and perspective. Box art always uses Fit,
 * so the complete scan (including its edges and title) remains visible.
 * The downloaded artwork already contains the complete 3D cover; do not draw
 * an extra green plastic case behind it.
 */
@Composable
private fun SeriesXGameCover(
  game: Game,
  cover: ImageBitmap?,
  icon: ImageBitmap?,
  modifier: Modifier = Modifier,
  corner: Dp = 3.dp,
  shadow: Dp = 9.dp,
) {
  val density = androidx.compose.ui.platform.LocalDensity.current
  Box(
    modifier = modifier
      .graphicsLayer {
        rotationY = -9f
        cameraDistance = 18f * density.density
      },
    contentAlignment = Alignment.Center,
  ) {
    if (cover != null) {
      Image(
        bitmap = cover,
        contentDescription = "${game.title} — capa 3D",
        contentScale = ContentScale.Fit,
        modifier = Modifier.fillMaxSize()
          .shadow(shadow, RoundedCornerShape(corner))
          .clip(RoundedCornerShape(corner)),
      )
    } else if (icon != null) {
      Image(
        bitmap = icon,
        contentDescription = "${game.title} — ícone do jogo",
        contentScale = ContentScale.Fit,
        modifier = Modifier.fillMaxSize().padding(8.dp),
      )
    } else {
      Text(
        game.title.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "?",
        style = MaterialTheme.typography.displayMedium,
        color = MaterialTheme.colorScheme.secondary,
      )
    }
  }
}

/**
 * The title ID and the region flags as one text (one layout, wrapping the
 * flags onto a second line when they don't fit), read out by TalkBack as the
 * ID and the regions' labels.
 */
@Composable
private fun IdLine(disc: DiscInfo, style: TextStyle, prefix: String = "") {
  val line = remember(disc.titleId, disc.regions) {
    buildAnnotatedString {
      if (prefix.isNotEmpty()) append(prefix)
      append(disc.titleIdText)
      for (region in REGIONS) {
        if (disc.regions and region.bit != 0) {
          append(' ')
          withStyle(FLAG_SPAN) { append(region.flag) }
        }
      }
    }
  }
  val spoken = remember(disc.titleId, disc.regions) {
    (listOf(disc.titleIdText) + REGIONS.filter { disc.regions and it.bit != 0 }.map { it.label })
      .joinToString(", ")
  }
  Text(
    line,
    style = style,
    modifier = Modifier.padding(top = 2.dp).semantics { contentDescription = spoken },
  )
}

/** Converting a dump to an XISO: the question, the progress, the outcome. */
@Composable
private fun ConversionDialog(c: Conversion, vm: LibraryViewModel) {
  val context = LocalContext.current
  val title = c.game.title
  when (c.phase) {
    Conversion.Phase.CONFIRM -> ConfirmDialog(
      title = stringResource(R.string.library_convert_title),
      text = stringResource(R.string.library_convert_message, title, c.output, XisoConverter.ORIGINALS_FOLDER),
      confirm = stringResource(R.string.library_convert_action),
      onConfirm = vm::startConversion,
      onDismiss = vm::dismissConversion,
    )
    Conversion.Phase.RUNNING -> {
      // The screen stays on: leaving the app mid-conversion risks it being stopped.
      val view = LocalView.current
      DisposableEffect(Unit) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
      }
      AlertDialog(
        onDismissRequest = {},
        properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
        title = { Text(stringResource(R.string.library_converting)) },
        text = {
          Column {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(12.dp))
            ProgressBlock(
              fractionOf(c.done, c.total),
              if (c.total > 0) {
                stringResource(
                  R.string.library_convert_progress,
                  Formatter.formatShortFileSize(context, c.done),
                  Formatter.formatShortFileSize(context, c.total),
                )
              } else null,
            )
          }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = vm::cancelConversion) { Text(stringResource(android.R.string.cancel)) } },
      )
    }
    Conversion.Phase.DONE -> AlertDialog(
      onDismissRequest = vm::dismissConversion,
      title = { Text(stringResource(R.string.library_convert_done_title)) },
      text = {
        Text(
          if (c.originalMoved) {
            stringResource(R.string.library_convert_done, c.output, XisoConverter.ORIGINALS_FOLDER)
          } else {
            stringResource(R.string.library_convert_done_kept, c.output)
          },
        )
      },
      confirmButton = { TextButton(onClick = vm::dismissConversion) { Text(stringResource(android.R.string.ok)) } },
    )
    Conversion.Phase.FAILED -> AlertDialog(
      onDismissRequest = vm::dismissConversion,
      title = { Text(stringResource(R.string.library_convert_failed_title)) },
      text = { Text(c.error.orEmpty()) },
      confirmButton = { TextButton(onClick = vm::dismissConversion) { Text(stringResource(android.R.string.ok)) } },
    )
  }
}

/** The title ID's type: smaller than the theme's smallest. */
private val SMALL_PRINT = TextStyle(fontSize = 10.sp, lineHeight = 12.sp, letterSpacing = 0.2.sp)

/** A region's flag, in the ID's line (IdLine). */
private val FLAG_SPAN = SpanStyle(fontSize = 14.sp)

/** The certificate's region bits as the flags they're known by. */
private class Region(val bit: Int, val flag: String, val label: String)

private val REGIONS = listOf(
  Region(DiscInfo.REGION_NA, "\uD83C\uDDFA\uD83C\uDDF8", "NTSC"),
  Region(DiscInfo.REGION_JAPAN, "\uD83C\uDDEF\uD83C\uDDF5", "NTSC-J"),
  Region(DiscInfo.REGION_REST_OF_WORLD, "\uD83C\uDDEA\uD83C\uDDFA", "PAL"),
)

/** The library refreshing: the folder listed, then the discs not read before. */
@Composable
private fun LoadingDialog(read: Int, toRead: Int) {
  AlertDialog(
    onDismissRequest = {},
    properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false),
    title = { Text(stringResource(R.string.library_loading_games)) },
    text = {
      // Listing the folder: how many discs there are isn't known yet.
      ProgressBlock(
        fractionOf(read.toLong(), toRead.toLong()),
        if (toRead > 0) stringResource(R.string.library_loading_discs, read, toRead) else null,
      )
    },
    confirmButton = {},
  )
}

@Composable
private fun Message(text: String, action: @Composable () -> Unit = {}) {
  // Inside the pull-to-refresh box: a scrollable column so the gesture still works.
  LazyColumn(
    Modifier.fillMaxSize(),
    verticalArrangement = Arrangement.Center,
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    item {
      Text(
        text,
        style = MaterialTheme.typography.bodyLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        textAlign = TextAlign.Center,
        modifier = Modifier.width(320.dp),
      )
      action()
    }
  }
}
