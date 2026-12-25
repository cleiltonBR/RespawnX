package com.rfandango.haku_x.data

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import android.widget.Toast
import androidx.core.content.IntentCompat
import com.rfandango.haku_x.BuildConfig
import com.rfandango.haku_x.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.atomic.AtomicBoolean

/**
 * RespawnX's releases on GitHub (cleiltonBR/RespawnX): the latest one, when it is newer than this app, with
 * its notes and its APK. A check runs once as the app's screens start, and on demand in the settings;
 * the APK is downloaded into the cache, checked to be this app signed as this app, and handed to the
 * system installer, which asks the user (UpdateInstallReceiver).
 */
object Updates {
  private const val TAG = "RespawnX-update"
  private const val REPO = "cleiltonBR/RespawnX"
  /** The RespawnX-FSR1-LosslessScaling releases page (the settings card opens it). */
  const val RELEASES_URL = "https://github.com/cleiltonBR/RespawnX/releases"
  /** The release builds' application id (a debug build's has ".debug"): what the APK must be. */
  private const val RELEASE_PACKAGE = "com.cleiltonbr.respawnx"
  private const val TIMEOUT_MS = 15_000

  class Release(
    /** "1.1.0" (the tag without its "v"). */
    val version: String,
    val title: String,
    /** The release notes, Markdown. */
    val notes: String,
    val apkUrl: String,
    val apkSize: Long,
  )

  /** Where an install stands, for the dialog to show instead of vanishing after commit. */
  sealed interface InstallState {
    data object Idle : InstallState
    data object Installing : InstallState
    data class Failed(val why: String) : InstallState
  }

  private val _installState = MutableStateFlow<InstallState>(InstallState.Idle)
  val installState: StateFlow<InstallState> = _installState

  internal fun setInstallState(state: InstallState) { _installState.value = state }

  private val _available = MutableStateFlow<Release?>(null)

  /** The newer release a check found (the library's update button), or null. */
  val available: StateFlow<Release?> = _available

  /** When the last automatic (on-open) check ran: reopening checks again, but not in a burst. */
  @Volatile private var lastAutoCheckMs = 0L
  private val autoChecking = AtomicBoolean(false)

  /**
   * The version this app is: its versionName. Debug builds take the one in files/debug_update_version
   * instead, when there is one (to try the update path against an older version).
   */
  /**
   * The online updater replaces this app with the definitive release APK, so it only applies
   * to the definitive package. A debug build is a different app (".debug" suffix): offering it
   * the release installed that other app alongside (or failed silently when it was already
   * there) and the debug stayed old, so the update notice kept coming back.
   */
  fun updaterApplies(packageName: String, debug: Boolean): Boolean =
    !debug && packageName == RELEASE_PACKAGE

  fun updaterApplies(context: Context): Boolean =
    updaterApplies(context.packageName, BuildConfig.DEBUG)

  /** The downloaded APK must be a real upgrade: a higher versionCode than the installed app. */
  fun isUpgrade(downloadedVersionCode: Long, installedVersionCode: Long): Boolean =
    downloadedVersionCode > installedVersionCode

  /** Version as shown to the user: the debug build says so ("1.4.3 · RespawnX debug"). */
  fun displayVersion(context: Context): String =
    if (updaterApplies(context)) installedVersion(context)
    else "${installedVersion(context)} · RespawnX debug"

  fun installedVersion(context: Context): String {
    if (BuildConfig.DEBUG) {
      runCatching { File(context.filesDir, "debug_update_version").readText().trim() }.getOrNull()
        ?.takeIf { it.isNotEmpty() }?.let { return it }
    }
    return BuildConfig.VERSION_NAME
  }

  /**
   * The latest release, when newer than this app (null: none newer, or no release with an APK).
   * Network and format failures throw.
   */
  suspend fun check(context: Context): Release? = withContext(Dispatchers.IO) {
    if (!updaterApplies(context)) {
      Log.i(TAG, "debug build (${context.packageName}): release updater off, " +
        "the definitive APK is a different app and would not replace this one")
      return@withContext null
    }
    val conn = open("https://api.github.com/repos/$REPO/releases/latest")
    conn.setRequestProperty("Accept", "application/vnd.github+json")
    try {
      when (conn.responseCode) {
        HttpURLConnection.HTTP_OK -> Unit
        HttpURLConnection.HTTP_NOT_FOUND -> return@withContext null    // no release yet
        else -> throw IOException("O GitHub respondeu ${conn.responseCode}")
      }
      val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
      val version = json.getString("tag_name").trim().removePrefix("v").removePrefix("V")
      val assets = json.optJSONArray("assets")
      val apk = (0 until (assets?.length() ?: 0)).map { assets!!.getJSONObject(it) }
        .firstOrNull { it.optString("name").endsWith(".apk", ignoreCase = true) }
      val newer = compareVersions(version, installedVersion(context)) > 0
      Log.i(TAG, "latest release $version (this app ${installedVersion(context)}): " +
        if (apk == null) "no APK" else if (newer) "newer" else "not newer")
      if (apk == null || !newer) return@withContext null
      Release(
        version = version,
        title = json.optString("name").ifBlank { "RespawnX $version" },
        notes = json.optString("body"),
        apkUrl = apk.getString("browser_download_url"),
        apkSize = apk.optLong("size"),
      )
    } finally {
      conn.disconnect()
    }
  }.also { _available.value = it }

  /**
   * The automatic check, every time the app is opened / comes back to the front (not only
   * once a process: reopening a still-running app must notice a release published meanwhile),
   * quietly (a failure is only logged). Throttled so quick app-switching does not hammer
   * GitHub; a manual check in the settings always runs. The release found, or null.
   */
  suspend fun checkAtStart(context: Context): Release? {
    val now = System.currentTimeMillis()
    if (now - lastAutoCheckMs < 60_000) return _available.value
    if (!autoChecking.compareAndSet(false, true)) return _available.value
    return try {
      lastAutoCheckMs = now
      withContext(Dispatchers.IO) { File(context.cacheDir, "updates").deleteRecursively() }
      runCatching { check(context) }
        .onFailure { Log.w(TAG, "automatic check on open: ${it.message}") }
        .getOrNull()
    } finally {
      autoChecking.set(false)
    }
  }

  /** a < b: negative; numeric parts compared in turn ("1.10" after "1.9"), a missing one as 0. */
  fun compareVersions(a: String, b: String): Int {
    fun parts(v: String) = v.split('.', '-', '+').map { p -> p.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
    val x = parts(a)
    val y = parts(b)
    for (i in 0 until maxOf(x.size, y.size)) {
      val c = x.getOrElse(i) { 0 }.compareTo(y.getOrElse(i) { 0 })
      if (c != 0) return c
    }
    return 0
  }

  /**
   * The release's APK, downloaded into the cache (progress: bytes so far, the total or 0), and
   * checked: this app's package, signed as this app is (a release build; a debug build's key is
   * not the release's). Cancelled with its coroutine.
   */
  suspend fun download(context: Context, release: Release, progress: (Long, Long) -> Unit): File =
    withContext(Dispatchers.IO) {
      val dir = File(context.cacheDir, "updates").apply { deleteRecursively(); mkdirs() }
      val apk = File(dir, "RespawnX-${release.version}.apk")
      val part = File(dir, apk.name + ".part")
      val conn = open(release.apkUrl)
      try {
        if (conn.responseCode != HttpURLConnection.HTTP_OK) throw IOException("o download respondeu ${conn.responseCode}")
        val total = conn.contentLengthLong.takeIf { it > 0 } ?: release.apkSize
        var done = 0L
        conn.inputStream.use { input ->
          part.outputStream().use { out ->
            val buf = ByteArray(1 shl 16)
            while (true) {
              currentCoroutineContext().ensureActive()
              val n = input.read(buf)
              if (n < 0) break
              out.write(buf, 0, n)
              done += n
              progress(done, total)
            }
          }
        }
        if (total > 0 && done != total) throw IOException("o download parou em $done de $total bytes")
      } finally {
        conn.disconnect()
      }
      if (!part.renameTo(apk)) throw IOException("não foi possível guardar o download")
      verify(context, apk)
      apk
    }

  /** The APK is this very app (same package), a higher versionCode, signed with this app's key. */
  private fun verify(context: Context, apk: File) {
    val pm = context.packageManager
    val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else 0
    val info = pm.getPackageArchiveInfo(apk.path, flags) ?: throw IOException("o download não é um aplicativo")
    if (info.packageName != context.packageName) {
      throw IOException("o download é ${info.packageName}, não este aplicativo (${context.packageName})")
    }
    val installed = pm.getPackageInfo(context.packageName, 0)
    val downloadedCode = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else @Suppress("DEPRECATION") info.versionCode.toLong()
    val installedCode = if (Build.VERSION.SDK_INT >= 28) installed.longVersionCode else @Suppress("DEPRECATION") installed.versionCode.toLong()
    if (!isUpgrade(downloadedCode, installedCode)) {
      throw IOException("a versão baixada ($downloadedCode) não é mais nova que a instalada ($installedCode)")
    }
    val ours = pm.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
      .signingInfo?.apkContentsSigners.orEmpty().map { it.toCharsString() }.toSet()
    val theirs = info.signingInfo?.apkContentsSigners.orEmpty().map { it.toCharsString() }.toSet()
    if (ours.isEmpty() || ours != theirs) throw IOException("o download não está assinado como este aplicativo")
    Log.i(TAG, "verified ${info.packageName} versionCode $downloadedCode over $installedCode, same signature")
  }

  /**
   * The APK to the system installer (a PackageInstaller session): it asks the user, then replaces
   * this app (UpdateInstallReceiver takes its answers).
   */
  suspend fun install(context: Context, apk: File) = withContext(Dispatchers.IO) {
    if (!context.packageManager.canRequestPackageInstalls()) {
      setInstallState(InstallState.Failed("sem permissão para instalar aplicativos"))
      throw IOException("o Android ainda não autorizou o RespawnX a instalar aplicativos")
    }
    setInstallState(InstallState.Installing)
    Log.i(TAG, "install session for ${context.packageName}, ${apk.length()} bytes")
    val installer = context.packageManager.packageInstaller
    val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
    params.setAppPackageName(context.packageName)
    params.setSize(apk.length())
    val id = installer.createSession(params)
    installer.openSession(id).use { session ->
      session.openWrite("RespawnX.apk", 0, apk.length()).use { out ->
        apk.inputStream().use { it.copyTo(out, 1 shl 16) }
        session.fsync(out)
      }
      val flags = PendingIntent.FLAG_UPDATE_CURRENT or
        (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
      val status = PendingIntent.getBroadcast(
        context, id, Intent(context, UpdateInstallReceiver::class.java).setPackage(context.packageName), flags,
      )
      session.commit(status.intentSender)
      Log.i(TAG, "install committed, waiting for the system installer")
    }
  }

  private fun open(url: String): HttpURLConnection =
    (URL(url).openConnection() as HttpURLConnection).apply {
      connectTimeout = TIMEOUT_MS
      readTimeout = TIMEOUT_MS
      instanceFollowRedirects = true      // a release asset redirects to GitHub's file host
      setRequestProperty("User-Agent", "RespawnX/${BuildConfig.VERSION_NAME} (Android)")
    }
}

/**
 * The system installer's answers about an update (Updates.install): its confirmation to show (the
 * user's), or why it failed. On success this app is replaced, its process gone.
 */
class UpdateInstallReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent) {
    val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
    when (status) {
      PackageInstaller.STATUS_PENDING_USER_ACTION -> {
        Log.i("RespawnX-update", "waiting for the user's confirmation")
        Updates.setInstallState(Updates.InstallState.Installing)
        IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)?.let {
          context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
      }
      PackageInstaller.STATUS_SUCCESS -> {
        Log.i("RespawnX-update", "installed")
        Updates.setInstallState(Updates.InstallState.Idle)
      }
      PackageInstaller.STATUS_FAILURE_ABORTED -> {
        Log.i("RespawnX-update", "install cancelled")
        Updates.setInstallState(Updates.InstallState.Failed("instalação cancelada"))
      }
      else -> {
        val why = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "status $status"
        Log.w("RespawnX-update", "install failed: $why")
        Updates.setInstallState(Updates.InstallState.Failed(why))
        Toast.makeText(context, context.getString(R.string.update_install_failed, why), Toast.LENGTH_LONG).show()
      }
    }
  }
}
