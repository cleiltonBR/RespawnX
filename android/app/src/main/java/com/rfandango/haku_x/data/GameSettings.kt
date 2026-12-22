package com.rfandango.haku_x.data

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.os.Build
import android.util.Log
import androidx.core.content.edit
import com.rfandango.haku_x.BuildConfig
import com.rfandango.haku_x.GpuDriverHelper
import java.io.File
import java.util.Locale

/** The settings a game can override; the rest are the app's for every game. */
enum class GameSetting(val key: String) {
  UNCAPPED("uncapped"),
  RENDER_SCALE("render_scale"), // legacy whole-number override; read for migration
  RENDER_SCALE_HALF("render_scale_half"),
  ASYNC_SHADERS("async_shaders"),
  PREBUILD_SHADERS("prebuild_shaders"),
  CONSOLE_TIMING("console_timing"),
  ASPECT("aspect"),
  FXAA("fxaa"),
  UPSCALE("upscale"),
  CAS("cas"),
  CAS_SHARPNESS("cas_sharpness"),
  NIS("nis"),
  NIS_SHARPNESS("nis_sharpness"),
  POSTFX("postfx"),
  POSTFX_BLOOM("postfx_bloom"),
  POSTFX_BLOOM_STRENGTH("postfx_bloom_strength"),
  POSTFX_VIBRANCE("postfx_vibrance"),
  POSTFX_VIBRANCE_STRENGTH("postfx_vibrance_strength"),
  POSTFX_COLOR("postfx_color"),
  POSTFX_SATURATION("postfx_saturation"),
  POSTFX_VIGNETTE("postfx_vignette"),
  LANGUAGE("language"),
  SCREEN_FORMAT("screen_format"),
  VIDEO_480P("480p"),
  VIDEO_720P("720p"),
  VIDEO_1080I("1080i"),
  PAL60("pal60"),
  AV_PACK("av_pack"),
  TEXTURE_DUMP("texture_dump"),
  CUSTOM_TEXTURES_ENABLED("custom_textures_enabled"),
  CUSTOM_TEXTURES_FOLDER("custom_textures_folder"),
  CUSTOM_3D_COVER("custom_3d_cover"),
  // Item 6 (2026-12-20): what used to be global-only, now per game too.
  /** "system", or the stored driver package's file name (PerGameDriver). */
  GPU_DRIVER("gpu_driver"),
  ANISOTROPY("anisotropy"),
  ANISOTROPY_LEVEL("anisotropy_level"),
  LSFG("lsfg"),
  LSFG_MULTIPLIER("lsfg_multiplier"),
  LSFG_PERFORMANCE("lsfg_performance"),
  LSFG_FLOW_SCALE("lsfg_flow_scale"),
  POSTFX_BLOOM_THRESHOLD("postfx_bloom_threshold"),
  POSTFX_CONTRAST("postfx_contrast"),
  POSTFX_TEMPERATURE("postfx_temperature"),
  TEXTURE_DUMP_FORMAT("texture_dump_format"),
  SHOW_FPS("show_fps"),
  CONTROLLER_VIBRATION("controller_vibration"),
  // Segunda etapa: HUD por gênero deste jogo.
  HUD_GENRE("hud_genre"),
  HUD_COLOR("hud_color"),
  HUD_OPACITY("hud_opacity"),
  HUD_SIZE("hud_size"),
  HUD_RIGHT_STICK("hud_right_stick"),
  HUD_CAMERA_SWIPE("hud_camera_swipe"),
  HUD_CAMERA_SENSITIVITY("hud_camera_sensitivity"),
  HUD_QUICK_BAR("hud_quick_bar"),
  HUD_MAP("hud_map"),
  HUD_DPAD("hud_dpad"),
  HUD_DPAD_POSITION("hud_dpad_position"),
  HUD_DPAD_SIZE("hud_dpad_size"),
}

/**
 * One game's overrides, in per_game_settings as "<game>/<setting>" -> value;
 * a setting without one follows the app's. A game is its disc's title ID and
 * certificate version (gameKey), so an image converted or moved keeps them;
 * its path when the disc has no ID.
 */
class GameOverrides(context: Context, val game: String) {
  private val sp = context.getSharedPreferences(NAME, Context.MODE_PRIVATE)
  /** The bare title ID the overrides were kept under before the version joined the key. */
  private val legacy = if (!game.startsWith(PATH) && '.' in game) game.substringBefore('.') else null

  init {
    // Overrides from before the version joined the key were the bare title
    // ID's: the first of its discs to open takes them. In the main process
    // only: one written by the game's (its own process) is overwritten by
    // the settings' cached copy; the game's reads them where they are (get).
    if (legacy != null && Application.getProcessName() == context.packageName) {
      val old = GameSetting.entries.mapNotNull { s -> sp.getString("$legacy/${s.key}", null)?.let { s to it } }
      if (old.isNotEmpty()) {
        sp.edit {
          for ((s, value) in old) {
            if (!sp.contains(key(s))) putString(key(s), value)
            remove("$legacy/${s.key}")
          }
        }
      }
    }
  }

  operator fun get(setting: GameSetting): String? {
    val stored = sp.getString(key(setting), null) ?: legacy?.let { sp.getString("$it/${setting.key}", null) }
    if (stored != null || setting != GameSetting.RENDER_SCALE_HALF) return stored
    // Older per-game whole-number choices map exactly to the new half-step scale.
    val whole = sp.getString(key(GameSetting.RENDER_SCALE), null)
      ?: legacy?.let { sp.getString("$it/${GameSetting.RENDER_SCALE.key}", null) }
    return whole?.toIntOrNull()?.coerceIn(1, 8)?.times(2)?.toString()
  }

  operator fun set(setting: GameSetting, value: String?) = sp.edit {
    if (value == null) remove(key(setting)) else putString(key(setting), value)
  }

  /** Several overrides at once, in one edit (the recommended profile). */
  fun setAll(values: Map<GameSetting, String>) = sp.edit {
    for ((setting, value) in values) putString(key(setting), value)
  }

  fun clear() = sp.edit { GameSetting.entries.forEach { remove(key(it)) } }

  val isEmpty: Boolean get() = GameSetting.entries.none { sp.contains(key(it)) }

  private fun key(setting: GameSetting) = "$game/${setting.key}"

  companion object {
    const val NAME = "per_game_settings"
    private const val PATH = "path:"

    /**
     * A disc's game: "<title ID>.<version>" (54430006.5 and 54430006.6 are
     * Dead or Alive Ultimate's two discs); its path when the disc has no ID.
     */
    fun gameKey(titleId: Long, version: Long, relativePath: String?): String =
      if (titleId != 0L) "%08X.%d".format(Locale.ROOT, titleId, version) else PATH + relativePath.orEmpty()
  }
}

/** What a run uses: the app's settings with the game's overrides on top. */
class RunSettings(private val app: AppPrefs, private val game: GameOverrides?) {
  private fun bool(s: GameSetting, global: Boolean) = game?.get(s)?.toBooleanStrictOrNull() ?: global
  private fun text(s: GameSetting, global: String) = game?.get(s) ?: global

  val uncapped get() = bool(GameSetting.UNCAPPED, app.uncapped)
  val renderScaleHalfSteps get() =
    game?.get(GameSetting.RENDER_SCALE_HALF)?.toIntOrNull()?.coerceIn(1, 16)
      ?: game?.get(GameSetting.RENDER_SCALE)?.toIntOrNull()?.coerceIn(1, 8)?.times(2)
      ?: app.renderScaleHalfSteps
  val renderScale get() = ((renderScaleHalfSteps + 1) / 2).coerceIn(1, 8)
  val asyncShaders get() = bool(GameSetting.ASYNC_SHADERS, app.asyncShaders)
  val prebuildShaders get() = bool(GameSetting.PREBUILD_SHADERS, app.prebuildShaders)
  /** A debug build's setting (off for A/B); always on in the others. */
  val consoleTiming get() = !BuildConfig.DEBUG || bool(GameSetting.CONSOLE_TIMING, app.consoleTiming)
  val aspectRatio get() = text(GameSetting.ASPECT, app.aspectRatio)
  val fxaa get() = bool(GameSetting.FXAA, app.fxaa)
  val upscaleFilter get() = text(GameSetting.UPSCALE, app.upscaleFilter)
  val cas get() = bool(GameSetting.CAS, app.cas)
  val casSharpness get() = game?.get(GameSetting.CAS_SHARPNESS)?.toFloatOrNull()?.coerceIn(0.0f, 2.0f) ?: app.casSharpness
  val nis get() = bool(GameSetting.NIS, app.nis)
  val nisSharpness get() = game?.get(GameSetting.NIS_SHARPNESS)?.toFloatOrNull()?.coerceIn(0.0f, 1.0f) ?: app.nisSharpness
  val postfxEnabled get() = bool(GameSetting.POSTFX, app.postfxEnabled)
  val postfxBloom get() = bool(GameSetting.POSTFX_BLOOM, app.postfxBloom)
  val postfxBloomThreshold get() = game?.get(GameSetting.POSTFX_BLOOM_THRESHOLD)?.toFloatOrNull()?.coerceIn(0.0f, 1.0f) ?: app.postfxBloomThreshold
  val postfxBloomStrength get() = game?.get(GameSetting.POSTFX_BLOOM_STRENGTH)?.toFloatOrNull()?.coerceIn(0.0f, 2.0f) ?: app.postfxBloomStrength
  val postfxVibrance get() = bool(GameSetting.POSTFX_VIBRANCE, app.postfxVibrance)
  val postfxVibranceStrength get() = game?.get(GameSetting.POSTFX_VIBRANCE_STRENGTH)?.toFloatOrNull()?.coerceIn(0.0f, 2.0f) ?: app.postfxVibranceStrength
  val postfxColor get() = bool(GameSetting.POSTFX_COLOR, app.postfxColor)
  val postfxSaturation get() = game?.get(GameSetting.POSTFX_SATURATION)?.toFloatOrNull()?.coerceIn(0.0f, 2.0f) ?: app.postfxSaturation
  val postfxContrast get() = game?.get(GameSetting.POSTFX_CONTRAST)?.toFloatOrNull()?.coerceIn(0.0f, 2.0f) ?: app.postfxContrast
  val postfxTemperature get() = game?.get(GameSetting.POSTFX_TEMPERATURE)?.toFloatOrNull()?.coerceIn(-1.0f, 1.0f) ?: app.postfxTemperature
  val postfxVignette get() = game?.get(GameSetting.POSTFX_VIGNETTE)?.toFloatOrNull()?.coerceIn(0.0f, 1.0f) ?: app.postfxVignette
  val language get() = text(GameSetting.LANGUAGE, app.language)
  val screenFormat get() = text(GameSetting.SCREEN_FORMAT, app.screenFormat)
  val video480p get() = bool(GameSetting.VIDEO_480P, app.video480p)
  val video720p get() = bool(GameSetting.VIDEO_720P, app.video720p)
  val video1080i get() = bool(GameSetting.VIDEO_1080I, app.video1080i)
  val pal60 get() = bool(GameSetting.PAL60, app.pal60)
  val avPack get() = text(GameSetting.AV_PACK, app.avPack)
  val textureDumpEnabled get() = bool(GameSetting.TEXTURE_DUMP, app.textureDumpEnabled)
  val customTexturesEnabled get() = bool(GameSetting.CUSTOM_TEXTURES_ENABLED, app.customTexturesEnabled)
  val customTexturesFolderUri: String? get() = game?.get(GameSetting.CUSTOM_TEXTURES_FOLDER)?.takeIf { it.isNotBlank() } ?: app.customTexturesFolderUri?.toString()

  /** "system" or a stored package's file name; null follows the app's driver. */
  val gpuDriver: String? get() = game?.get(GameSetting.GPU_DRIVER)?.takeIf { it.isNotBlank() }
  val anisotropyEnabled get() = bool(GameSetting.ANISOTROPY, app.anisotropyEnabled)
  val anisotropyLevel get() =
    game?.get(GameSetting.ANISOTROPY_LEVEL)?.toIntOrNull()
      ?.let { level -> listOf(1, 2, 4, 8, 16).minByOrNull { kotlin.math.abs(it - level) } }
      ?: app.anisotropyLevel
  val lsfgEnabled get() = bool(GameSetting.LSFG, app.lsfgEnabled)
  val lsfgMultiplier get() = game?.get(GameSetting.LSFG_MULTIPLIER)?.toIntOrNull()?.coerceIn(2, 4) ?: app.lsfgMultiplier
  val lsfgPerformanceMode get() = bool(GameSetting.LSFG_PERFORMANCE, app.lsfgPerformanceMode)
  val lsfgFlowScalePercent get() =
    game?.get(GameSetting.LSFG_FLOW_SCALE)?.toIntOrNull()
      ?.let { (((it.coerceIn(25, 100) + 12) / 25) * 25).coerceIn(25, 100) }
      ?: app.lsfgFlowScalePercent
  val textureDumpFormat get() =
    game?.get(GameSetting.TEXTURE_DUMP_FORMAT)?.takeIf { it in AppPrefs.TEXTURE_DUMP_FORMATS }
      ?: app.textureDumpFormat
  val showFps get() = bool(GameSetting.SHOW_FPS, app.showFps)
  val controllerVibration get() = bool(GameSetting.CONTROLLER_VIBRATION, app.controllerVibration)
  val hudGenre get() = text(GameSetting.HUD_GENRE, app.hudGenre)
  val hudColor get() = text(GameSetting.HUD_COLOR, app.hudColor)
  val hudOpacity get() = game?.get(GameSetting.HUD_OPACITY)?.toFloatOrNull()?.coerceIn(0.1f, 1f) ?: app.hudOpacity
  val hudSize get() = game?.get(GameSetting.HUD_SIZE)?.toFloatOrNull()?.coerceIn(0.6f, 1.6f) ?: app.hudSize
  val hudRightStick get() = bool(GameSetting.HUD_RIGHT_STICK, app.hudRightStick)
  val hudCameraSwipe get() = bool(GameSetting.HUD_CAMERA_SWIPE, app.hudCameraSwipe)
  val hudCameraSensitivity get() = game?.get(GameSetting.HUD_CAMERA_SENSITIVITY)?.toFloatOrNull()?.coerceIn(0.5f, 3f) ?: app.hudCameraSensitivity
  val hudQuickBar get() = bool(GameSetting.HUD_QUICK_BAR, app.hudQuickBar)
  val hudMap get() = text(GameSetting.HUD_MAP, app.hudMap)
  val hudDpad get() = bool(GameSetting.HUD_DPAD, app.hudDpad)
  val hudDpadPosition get() = text(GameSetting.HUD_DPAD_POSITION, app.hudDpadPosition)
  val hudDpadSize get() = game?.get(GameSetting.HUD_DPAD_SIZE)?.toFloatOrNull()?.coerceIn(0.7f, 1.5f) ?: app.hudDpadSize

  fun videoFlags(): Int = AppPrefs.videoFlags(screenFormat, video480p, video720p, video1080i, pal60)
  fun xboxLanguage(): Int = AppPrefs.xboxLanguage(language)
}

/**
 * The quick menu's view of the running game's settings (item 6, 2026-12-20):
 * reads are the effective values (the game's profile over the app's, via
 * RunSettings) and writes go to the game's profile, never the global one.
 * With no game (the dashboard) it is the app's settings, as before. Property
 * names mirror AppPrefs so the panel's rows keep working unchanged.
 */
class GameProfileSettings(private val app: AppPrefs, private val game: GameOverrides?) {
  private val run get() = RunSettings(app, game)
  private fun write(setting: GameSetting, value: Any, global: () -> Unit) {
    if (game == null) global() else game[setting] = value.toString()
  }

  var renderScaleHalfSteps: Int
    get() = run.renderScaleHalfSteps
    set(v) = write(GameSetting.RENDER_SCALE_HALF, v.coerceIn(1, 16)) { app.renderScaleHalfSteps = v }
  var upscaleFilter: String
    get() = run.upscaleFilter
    set(v) = write(GameSetting.UPSCALE, v) { app.upscaleFilter = v }
  var cas: Boolean
    get() = run.cas
    set(v) = write(GameSetting.CAS, v) { app.cas = v }
  var casSharpness: Float
    get() = run.casSharpness
    set(v) = write(GameSetting.CAS_SHARPNESS, v) { app.casSharpness = v }
  var nis: Boolean
    get() = run.nis
    set(v) = write(GameSetting.NIS, v) { app.nis = v }
  var nisSharpness: Float
    get() = run.nisSharpness
    set(v) = write(GameSetting.NIS_SHARPNESS, v) { app.nisSharpness = v }
  var anisotropyEnabled: Boolean
    get() = run.anisotropyEnabled
    set(v) = write(GameSetting.ANISOTROPY, v) { app.anisotropyEnabled = v }
  var anisotropyLevel: Int
    get() = run.anisotropyLevel
    set(v) = write(GameSetting.ANISOTROPY_LEVEL, v) { app.anisotropyLevel = v }
  var lsfgEnabled: Boolean
    get() = run.lsfgEnabled
    set(v) = write(GameSetting.LSFG, v) { app.lsfgEnabled = v }
  var lsfgMultiplier: Int
    get() = run.lsfgMultiplier
    set(v) = write(GameSetting.LSFG_MULTIPLIER, v) { app.lsfgMultiplier = v }
  var lsfgPerformanceMode: Boolean
    get() = run.lsfgPerformanceMode
    set(v) = write(GameSetting.LSFG_PERFORMANCE, v) { app.lsfgPerformanceMode = v }
  var lsfgFlowScalePercent: Int
    get() = run.lsfgFlowScalePercent
    set(v) = write(GameSetting.LSFG_FLOW_SCALE, v) { app.lsfgFlowScalePercent = v }
  var postfxEnabled: Boolean
    get() = run.postfxEnabled
    set(v) = write(GameSetting.POSTFX, v) { app.postfxEnabled = v }
  var postfxBloom: Boolean
    get() = run.postfxBloom
    set(v) = write(GameSetting.POSTFX_BLOOM, v) { app.postfxBloom = v }
  var postfxBloomThreshold: Float
    get() = run.postfxBloomThreshold
    set(v) = write(GameSetting.POSTFX_BLOOM_THRESHOLD, v) { app.postfxBloomThreshold = v }
  var postfxBloomStrength: Float
    get() = run.postfxBloomStrength
    set(v) = write(GameSetting.POSTFX_BLOOM_STRENGTH, v) { app.postfxBloomStrength = v }
  var postfxVibrance: Boolean
    get() = run.postfxVibrance
    set(v) = write(GameSetting.POSTFX_VIBRANCE, v) { app.postfxVibrance = v }
  var postfxVibranceStrength: Float
    get() = run.postfxVibranceStrength
    set(v) = write(GameSetting.POSTFX_VIBRANCE_STRENGTH, v) { app.postfxVibranceStrength = v }
  var postfxColor: Boolean
    get() = run.postfxColor
    set(v) = write(GameSetting.POSTFX_COLOR, v) { app.postfxColor = v }
  var postfxSaturation: Float
    get() = run.postfxSaturation
    set(v) = write(GameSetting.POSTFX_SATURATION, v) { app.postfxSaturation = v }
  var postfxContrast: Float
    get() = run.postfxContrast
    set(v) = write(GameSetting.POSTFX_CONTRAST, v) { app.postfxContrast = v }
  var postfxTemperature: Float
    get() = run.postfxTemperature
    set(v) = write(GameSetting.POSTFX_TEMPERATURE, v) { app.postfxTemperature = v }
  var postfxVignette: Float
    get() = run.postfxVignette
    set(v) = write(GameSetting.POSTFX_VIGNETTE, v) { app.postfxVignette = v }
  var customTexturesEnabled: Boolean
    get() = run.customTexturesEnabled
    set(v) = write(GameSetting.CUSTOM_TEXTURES_ENABLED, v) { app.customTexturesEnabled = v }
  var textureDumpEnabled: Boolean
    get() = run.textureDumpEnabled
    set(v) = write(GameSetting.TEXTURE_DUMP, v) { app.textureDumpEnabled = v }
  var showFps: Boolean
    get() = run.showFps
    set(v) = write(GameSetting.SHOW_FPS, v) { app.showFps = v }
  var aspectRatio: String
    get() = run.aspectRatio
    set(v) = write(GameSetting.ASPECT, v) { app.aspectRatio = v }
  var hudGenre: String
    get() = run.hudGenre
    set(v) = write(GameSetting.HUD_GENRE, v) { app.hudGenre = v }
  var hudColor: String
    get() = run.hudColor
    set(v) = write(GameSetting.HUD_COLOR, v) { app.hudColor = v }
  var hudOpacity: Float
    get() = run.hudOpacity
    set(v) = write(GameSetting.HUD_OPACITY, v.coerceIn(0.1f, 1f)) { app.hudOpacity = v }
  var hudSize: Float
    get() = run.hudSize
    set(v) = write(GameSetting.HUD_SIZE, v.coerceIn(0.6f, 1.6f)) { app.hudSize = v }
  var hudRightStick: Boolean
    get() = run.hudRightStick
    set(v) = write(GameSetting.HUD_RIGHT_STICK, v) { app.hudRightStick = v }
  var hudCameraSwipe: Boolean
    get() = run.hudCameraSwipe
    set(v) = write(GameSetting.HUD_CAMERA_SWIPE, v) { app.hudCameraSwipe = v }
  var hudCameraSensitivity: Float
    get() = run.hudCameraSensitivity
    set(v) = write(GameSetting.HUD_CAMERA_SENSITIVITY, v.coerceIn(0.5f, 3f)) { app.hudCameraSensitivity = v }
  var hudQuickBar: Boolean
    get() = run.hudQuickBar
    set(v) = write(GameSetting.HUD_QUICK_BAR, v) { app.hudQuickBar = v }
  var hudMap: String
    get() = run.hudMap
    set(v) = write(GameSetting.HUD_MAP, v) { app.hudMap = v }
  var hudDpad: Boolean
    get() = run.hudDpad
    set(v) = write(GameSetting.HUD_DPAD, v) { app.hudDpad = v }
  var hudDpadPosition: String
    get() = run.hudDpadPosition
    set(v) = write(GameSetting.HUD_DPAD_POSITION, v) { app.hudDpadPosition = v }
  var hudDpadSize: Float
    get() = run.hudDpadSize
    set(v) = write(GameSetting.HUD_DPAD_SIZE, v.coerceIn(0.7f, 1.5f)) { app.hudDpadSize = v }
}

/**
 * The GPU driver per game (item 6): a game may name "system" or one of the
 * stored driver packages; at launch that package is put in use through
 * GpuDriverHelper's own API (its files are another front's: untouched here).
 * The app's own driver is remembered before the first per-game switch and
 * put back when a game without a driver choice launches, so a per-game
 * driver never silently becomes the global one. A driver in use without its
 * stored package (brought over from the previous release) is backed up
 * whole before a switch and restored from the backup. Runs on the SDL
 * thread at launch (getArguments), like the custom-texture import.
 */

object PerGameDriver {
  const val SYSTEM = "system"
  private const val TAG = "PerGameDriver"
  private const val KEY_GLOBAL = "__driver_global__"
  private const val KEY_APPLIED = "__driver_applied__"
  private const val ORPHAN_PREFIX = "orphan:"

  /** The driver in use now, as an id: SYSTEM, a package file name, or "orphan:<name>". */
  fun currentId(context: Context): String {
    GpuDriverHelper.init(context)
    val inUsePath = GpuDriverHelper.getAvailableDrivers()
      .firstOrNull { d -> d.path?.let { GpuDriverHelper.isInUse(File(it)) } == true }?.path
    if (inUsePath != null) return File(inUsePath).name
    return GpuDriverHelper.getActiveDriver()?.let { ORPHAN_PREFIX + (it.name ?: "?") } ?: SYSTEM
  }

  /** Put [desired] (a game's GPU_DRIVER override, null = the app's) in use. */
  fun applyForLaunch(context: Context, desired: String?) {
    runCatching {
      GpuDriverHelper.init(context)
      val sp = context.getSharedPreferences(GameOverrides.NAME, Context.MODE_PRIVATE)
      val applied = sp.getString(KEY_APPLIED, null)
      val current = currentId(context)
      if (desired == null) {
        // Back to the app's driver, unless the user changed it meanwhile
        // (then what is in use already is the app's choice: keep it).
        if (applied != null && current == applied) {
          val global = sp.getString(KEY_GLOBAL, null) ?: SYSTEM
          if (!install(context, global)) {
            Log.w(TAG, "global driver $global unavailable; system driver instead")
            GpuDriverHelper.useSystemDriver()
          }
        }
        sp.edit { remove(KEY_APPLIED); remove(KEY_GLOBAL) }
        return
      }
      if (current == desired) {
        if (applied == null) {
          // Already the app's driver: remember it, nothing to switch.
          sp.edit { putString(KEY_GLOBAL, current); putString(KEY_APPLIED, desired) }
        }
        return
      }
      if (applied == null || current != applied) {
        // What is in use is the app's driver: remember it before switching.
        backupOrphanIfNeeded(context, current)
        sp.edit { putString(KEY_GLOBAL, current) }
      }
      if (install(context, desired)) {
        sp.edit { putString(KEY_APPLIED, desired) }
        Log.i(TAG, "per-game driver in use: $desired")
      } else {
        // The named package is gone: keep the app's driver, say so in the log.
        Log.w(TAG, "per-game driver $desired unavailable; keeping $current")
        sp.edit { remove(KEY_APPLIED); remove(KEY_GLOBAL) }
      }
    }.onFailure { Log.e(TAG, "per-game driver switch failed; keeping the driver in use", it) }
  }

  private fun install(context: Context, id: String): Boolean = when {
    id == SYSTEM -> { GpuDriverHelper.useSystemDriver(); true }
    id.startsWith(ORPHAN_PREFIX) -> restoreOrphan(context)
    else -> {
      val pkg = File(GpuDriverHelper.driverStorageDir, File(id).name)
      pkg.isFile && GpuDriverHelper.useDriver(pkg)
    }
  }

  private fun backupDir(context: Context) = File(context.filesDir, "gpu_driver_global_backup")

  private fun backupOrphanIfNeeded(context: Context, current: String) {
    if (!current.startsWith(ORPHAN_PREFIX)) return
    val backup = backupDir(context)
    backup.deleteRecursively()
    File(GpuDriverHelper.driverInstallDir).copyRecursively(backup, overwrite = true)
  }

  private fun restoreOrphan(context: Context): Boolean {
    val backup = backupDir(context)
    if (!backup.isDirectory) return false
    val install = File(GpuDriverHelper.driverInstallDir)
    install.deleteRecursively()
    install.mkdirs()
    return runCatching { backup.copyRecursively(install, overwrite = true) }.getOrDefault(false)
  }
}

/**
 * "Usar configurações recomendadas" (item 7): a real profile for this phone,
 * from its RAM, core count and GPU family, written into the game's own
 * overrides. Little RAM/processing balances towards performance (native
 * resolution, no LSFG/postfx); strong phones get resolution and quality.
 * Local on purpose: the full device-specs front (items 1-4) is separate,
 * and this must not depend on it. The driver choice is left alone (which
 * driver to recommend/download is items 2-3); aesthetic choices (aspect,
 * language, video modes, cover) are not touched either.
 */
object RecommendedSettings {
  data class Profile(val tier: String, val summary: String, val values: Map<GameSetting, String>)

  fun profileFor(context: Context): Profile {
    val memory = ActivityManager.MemoryInfo()
    (context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(memory)
    val ramGb = memory.totalMem / (1024.0 * 1024.0 * 1024.0)
    val cores = Runtime.getRuntime().availableProcessors()
    val adreno = File("/dev/kgsl-3d0").exists()
    val mali = File("/dev/mali0").exists()
    val soc = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
      "${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}".trim()
    } else {
      Build.HARDWARE
    }
    val gpu = when { adreno -> "Adreno"; mali -> "Mali"; else -> "GPU do sistema" }
    val device = "%.0f GB de RAM · %d núcleos · %s (%s)".format(Locale.ROOT, ramGb, cores, soc, gpu)

    // Score: RAM carries most, cores and a discrete-class GPU help.
    val score = ramGb + cores * 0.5 + if (adreno || mali) 1.0 else 0.0
    val (tier, values) = when {
      score < 7.0 -> "Desempenho" to mapOf(
        GameSetting.RENDER_SCALE_HALF to "2", // 1x nativa
        GameSetting.UPSCALE to "sgsr",
        GameSetting.CAS to "false",
        GameSetting.NIS to "false",
        GameSetting.FXAA to "false",
        GameSetting.ANISOTROPY to "true",
        GameSetting.ANISOTROPY_LEVEL to "4",
        GameSetting.ASYNC_SHADERS to "true",
        GameSetting.PREBUILD_SHADERS to "true",
        GameSetting.UNCAPPED to "false",
        GameSetting.POSTFX to "false",
        GameSetting.LSFG to "false",
        GameSetting.TEXTURE_DUMP to "false",
      )
      score < 13.0 -> "Equilibrado" to mapOf(
        GameSetting.RENDER_SCALE_HALF to "4", // 2x
        GameSetting.UPSCALE to "fsr",
        GameSetting.CAS to "true",
        GameSetting.CAS_SHARPNESS to "1.2",
        GameSetting.NIS to "false",
        GameSetting.FXAA to "false",
        GameSetting.ANISOTROPY to "true",
        GameSetting.ANISOTROPY_LEVEL to "8",
        GameSetting.ASYNC_SHADERS to "true",
        GameSetting.PREBUILD_SHADERS to "true",
        GameSetting.UNCAPPED to "false",
        GameSetting.POSTFX to "false",
        GameSetting.LSFG to "true",
        GameSetting.LSFG_MULTIPLIER to "2",
        GameSetting.LSFG_PERFORMANCE to "true",
        GameSetting.LSFG_FLOW_SCALE to "50",
        GameSetting.TEXTURE_DUMP to "false",
      )
      else -> "Qualidade" to mapOf(
        GameSetting.RENDER_SCALE_HALF to "6", // 3x
        GameSetting.UPSCALE to "fsr",
        GameSetting.CAS to "true",
        GameSetting.CAS_SHARPNESS to "1.4",
        GameSetting.NIS to "false",
        GameSetting.FXAA to "false",
        GameSetting.ANISOTROPY to "true",
        GameSetting.ANISOTROPY_LEVEL to "16",
        GameSetting.ASYNC_SHADERS to "true",
        GameSetting.PREBUILD_SHADERS to "true",
        GameSetting.UNCAPPED to "false",
        GameSetting.POSTFX to "false",
        GameSetting.LSFG to "true",
        GameSetting.LSFG_MULTIPLIER to "2",
        GameSetting.LSFG_PERFORMANCE to "false",
        GameSetting.LSFG_FLOW_SCALE to "100",
        GameSetting.TEXTURE_DUMP to "false",
      )
    }
    val scale = (values.getValue(GameSetting.RENDER_SCALE_HALF).toInt() / 2.0)
    val summary = "$tier para este celular ($device): resolução ${scale}x, " +
      "anisotrópico ${values.getValue(GameSetting.ANISOTROPY_LEVEL)}x, " +
      if (values[GameSetting.LSFG] == "true") {
        "LSFG ${values.getValue(GameSetting.LSFG_MULTIPLIER)}x " +
          "(${if (values[GameSetting.LSFG_PERFORMANCE] == "true") "desempenho" else "qualidade"}, " +
          "Flow ${values.getValue(GameSetting.LSFG_FLOW_SCALE)}%), shaders assíncronos ligados."
      } else {
        "sem LSFG nem pós-processamento, shaders assíncronos ligados."
      }
    return Profile(tier, summary, values)
  }

  /** The recommended values written into this game's profile; the profile applied. */
  fun apply(context: Context, game: GameOverrides): Profile {
    val profile = profileFor(context)
    game.setAll(profile.values)
    return profile
  }
}
