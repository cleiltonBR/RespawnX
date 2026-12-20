package com.rfandango.haku_x

import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.view.KeyEvent
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.SideEffect
import android.provider.DocumentsContract
import android.widget.Toast
import com.rfandango.haku_x.data.AppPrefs
import com.rfandango.haku_x.data.FormatoJogo
import com.rfandango.haku_x.data.Game
import com.rfandango.haku_x.data.GameScanner
import com.rfandango.haku_x.data.PreviousVersion
import com.rfandango.haku_x.data.SaveStateStore
import com.rfandango.haku_x.data.Storage
import com.rfandango.haku_x.data.hdd.Dashboard
import com.rfandango.haku_x.data.hdd.HddStore
import com.rfandango.haku_x.input.InputCapture
import com.rfandango.haku_x.ui.HakuXApp
import com.rfandango.haku_x.ui.theme.AppTheme
import com.rfandango.haku_x.ui.theme.HakuXTheme
import com.rfandango.haku_x.ui.theme.appInDarkTheme
import java.io.File

/**
 * The app's one screen host (Compose: setup, library, settings), and the
 * entry for frontends that launch a game directly (a VIEW intent with the
 * image, or a rom_path extra): those go straight to the core.
 */
class LauncherActivity : ComponentActivity() {
  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    val prefs = AppPrefs(this)

    val usableFolders = prefs.gamesFolders.filter { Storage.hasReadPermission(this, it) }
    val folderReady = usableFolders.isNotEmpty()
    val lastGame = prefs.lastGameUri
    val lastGameUsable = prefs.lastGamePath?.let { File(it).isFile } == true ||
      (lastGame != null && (Storage.hasReadPermission(this, lastGame) || folderReady))
    prefs.dropStale(lastGameUsable, usableFolders)
    Thread { HddStore(this).deleteLeftovers() }.start()
    // the first start after the update from the xemu-based release: its data comes over first
    val needsMigration = !prefs.previousMigrated && PreviousVersion(this).find() != null

    if (folderReady && launchExternal()) {
      return
    }

    // Insignia's setup started the Setup Assistant or the dashboard, now closed: it opens again
    val openInsignia = prefs.insigniaWizardResume.also { if (it) prefs.insigniaWizardResume = false }

    AppTheme.load(this)
    var windowDark = AppTheme.isDark(this)
    windowTheme(windowDark)
    setContent {
      val dark = appInDarkTheme()
      if (dark != windowDark) {
        SideEffect {
          windowDark = dark
          windowTheme(dark)
        }
      }
      HakuXTheme(dark) {
        HakuXApp(
          needsMigration = needsMigration,
          needsSetup = !folderReady,
          onLaunchGame = { game: Game ->
            Log.i(TAG, "launch: path=${game.relativePath} formato=${game.formato} size=${game.sizeBytes}")
            Storage.persistPermission(this, game.uri)
            startCore(game, launchedExternally = false)
          },
          onLaunchState = { game: Game, store: SaveStateStore, slot: Int ->
            Log.i(TAG, "launch: path=${game.relativePath} formato=${game.formato} into savestate slot $slot")
            Storage.persistPermission(this, game.uri)
            /* the state's frame on screen while the core starts (NativeCoreActivity holds it) */
            val held = RelaunchActivity.heldFrame(this)
            runCatching { store.thumb(slot).copyTo(held, overwrite = true) }.onFailure { held.delete() }
            startCore(game, launchedExternally = false, state = store.state(slot).absolutePath)
          },
          onLaunchDashboard = {
            Log.i(TAG, "launch: the dashboard")
            /* not remembered as the last game: no disc */
            startActivity(Intent(this, NativeCoreActivity::class.java)
              .putExtra(NativeCoreActivity.EXTRA_DVD_URI, Dashboard.URI))
            finish()
          },
          onLaunchSetup = { uri: Uri ->
            Log.i(TAG, "launch: $uri (Insignia's setup)")
            /* not a library game: not remembered as the last one */
            startActivity(Intent(this, NativeCoreActivity::class.java)
              .putExtra(NativeCoreActivity.EXTRA_DVD_URI, uri.toString()))
            finish()
          },
          openInsignia = openInsignia,
        )
      }
    }
  }

  /** The system bars' icons and the window behind Compose, light or dark as the app's theme is. */
  private fun windowTheme(dark: Boolean) {
    val bars = if (dark) SystemBarStyle.dark(Color.TRANSPARENT) else SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
    enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
    window.setBackgroundDrawable(ColorDrawable(if (dark) DARK_WINDOW else Color.WHITE))
  }

  /** The core runs in its own process; this one is done until the next launch. */
  private fun startCore(game: Game, launchedExternally: Boolean, state: String? = null) =
    startCore(game.uri, game.relativePath, game.title, launchedExternally, state, game.formato, game.xbeUri)

  private fun startCore(
    uri: Uri,
    relativePath: String?,
    title: String?,
    launchedExternally: Boolean,
    state: String? = null,
    formato: FormatoJogo = FormatoJogo.IMAGEM,
    xbeUri: Uri? = null,
  ) {
    AppPrefs(this).rememberLaunch(uri, relativePath, title, formato, xbeUri)
    startActivity(Intent(this, NativeCoreActivity::class.java).apply {
      putExtra(NativeCoreActivity.EXTRA_DVD_URI, uri.toString())
      putExtra(NativeCoreActivity.EXTRA_FORMATO, formato.name)
      if (xbeUri != null) putExtra(NativeCoreActivity.EXTRA_XBE_URI, xbeUri.toString())
      putExtra(EXTRA_LAUNCHED_EXTERNALLY, launchedExternally)
      if (state != null) putExtra(NativeCoreActivity.EXTRA_LOADSTATE, state)
      /* a frontend's: the game alone in the app's task (a library left in it
       * goes), so that what's under it when it closes is the frontend */
      if (launchedExternally) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
    })
    finish()
  }

  /* A frontend's launch while the library is open (singleTop). */
  override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    setIntent(intent)
    if (AppPrefs(this).gamesFolders.any { Storage.hasReadPermission(this, it) }) {
      launchExternal()
    }
  }

  /**
   * The game a frontend asked for, straight to the core; false: none asked
   * (or one that can't run from here, said in Portuguese, library shown).
   * An image runs as before; a folder URI runs as a folder game when its
   * files are reachable through it (the manifest says so clearly when
   * they aren't); a loose default.xbe or a plain folder path has no
   * reachable siblings, so it is refused instead of crashing.
   */
  private fun launchExternal(): Boolean {
    val external = externalGame() ?: return false
    val formato = formatoExterno(external)
    if (formato == null) {
      Toast.makeText(this, R.string.folder_external_unsupported, Toast.LENGTH_LONG).show()
      return false
    }
    Storage.persistPermission(this, external, write = false)
    startCore(external, null, null, launchedExternally = true, formato = formato)
    return true
  }

  /** O formato de um lançamento externo; null: pasta solta/default.xbe sem irmãos acessíveis. */
  private fun formatoExterno(uri: Uri): FormatoJogo? {
    if (uri.scheme == "file") {
      val file = uri.path?.let(::File) ?: return null
      return if (file.isFile && !GameScanner.ehDefaultXbe(file.name, null)) FormatoJogo.IMAGEM else null
    }
    val mime = runCatching { contentResolver.getType(uri) }.getOrNull()
    if (mime == DocumentsContract.Document.MIME_TYPE_DIR) return FormatoJogo.PASTA
    val nome = runCatching {
      contentResolver.query(uri, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)
        ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
    }.getOrNull()
    if (nome != null && GameScanner.ehDefaultXbe(nome, mime)) return null
    return FormatoJogo.IMAGEM
  }

  private fun externalGame(): Uri? {
    intent?.data?.let { return it }
    val path = intent?.getStringExtra("rom_path") ?: return null
    val file = File(path)
    // Uma pasta (ou o default.xbe solto) também chega aqui: formatoExterno recusa com aviso.
    return if (file.exists()) Uri.fromFile(file) else null
  }

  /* Controllers' events to the controller settings first (InputCapture). */
  override fun dispatchKeyEvent(event: KeyEvent): Boolean =
    InputCapture.dispatch(event) || super.dispatchKeyEvent(event)

  override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean =
    InputCapture.dispatch(event) || super.dispatchGenericMotionEvent(event)

  companion object {
    private const val TAG = "RespawnX-library"
    /** The dark theme's background (ui/theme Theme.kt), behind Compose. */
    private const val DARK_WINDOW = 0xFF121212.toInt()
    /** Set when a frontend launched the game (no library to go back to). */
    const val EXTRA_LAUNCHED_EXTERNALLY = "launched_externally"
  }
}
