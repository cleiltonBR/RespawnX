package com.rfandango.haku_x.data

import android.app.ActivityManager
import android.content.Context
import android.content.pm.PackageManager
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES20
import android.os.Build
import android.util.Log
import android.view.WindowManager
import java.io.File
import kotlin.math.roundToInt

/**
 * What this phone is, for the GPU driver screen and the driver catalogue's badges
 * (DriverCatalog): maker and model, SoC, GPU, Android, RAM, screen, Vulkan and OpenGL ES
 * levels. Read once and kept; the screen shows it, the catalogue rules judge by it.
 *
 * How the GPU is found without any new native code:
 *  - a 1x1 off-screen EGL/GLES2 context asks the system driver its own name
 *    (GL_RENDERER / GL_VENDOR / GL_VERSION, e.g. "Adreno (TM) 830", "Mali-G715",
 *    "Xclipse 940", "PowerVR BXM-8-256") — the same strings the driver reports to games;
 *  - the kernel device nodes the app already trusts (/dev/kgsl-3d0 = Adreno,
 *    /dev/mali0 = Mali) confirm the family when the renderer string is missing or vague;
 *  - Build.SOC_MANUFACTURER / SOC_MODEL (API 31+), ro.board.platform and Build.HARDWARE
 *    name the SoC; PackageManager's FEATURE_VULKAN_HARDWARE_VERSION gives the system
 *    driver's Vulkan level; ActivityManager gives RAM and the GLES level; the default
 *    display gives resolution and refresh rate.
 *
 * What this cannot give without native Vulkan calls: the exact Vulkan deviceName,
 * driverVersion and extensions (the native core logs those at game start, vkdev.c).
 * The GLES renderer string names the same GPU, which is what the catalogue rules need;
 * when it cannot be read, gpuName is null and the catalogue falls back to family-only
 * verdicts (Experimental with the reason shown, never a silent guess).
 */
object DeviceSpecs {
  private const val TAG = "DeviceSpecs"

  enum class GpuVendor { ADRENO, MALI, XCLIPSE, POWERVR, UNKNOWN }

  data class Specs(
    val manufacturer: String,
    val model: String,
    /** "Qualcomm SM8750", "MediaTek MT6989"…: SoC maker and model as Android names them, or null. */
    val soc: String?,
    /** ro.board.platform (e.g. "sun", "mt6989", "pineapple"), or null. */
    val boardPlatform: String?,
    val androidRelease: String,
    val sdkInt: Int,
    val ramBytes: Long,
    val displayWidth: Int,
    val displayHeight: Int,
    /** The display's refresh rate in Hz, rounded (60, 90, 120, 144…); 0 when unknown. */
    val refreshHz: Int,
    val abis: List<String>,
    /** The system driver's Vulkan level ("1.3"), or null: no Vulkan feature declared. */
    val vulkanVersion: String?,
    /** The OpenGL ES level ("3.2"), or null. */
    val glesVersion: String?,
    val gpuVendor: GpuVendor,
    /** GL_RENDERER as the system driver reports it, or null when it could not be read. */
    val gpuName: String?,
    /** GL_VENDOR as reported, or null. */
    val gpuVendorName: String?,
    /** Adreno model number (830, 740, 650…), or null: not Adreno, or the name carried none. */
    val adrenoModel: Int?,
    /**
     * Mali model normalised ("G715", "G78AE", "G1-Ultra", "Immortalis-G925"), or null.
     * Catalogue support tables compare against this exact spelling.
     */
    val maliModel: String?,
    /** Samsung phone: the OneUI Turnip variant exists for its driver bug. */
    val isSamsung: Boolean,
    /** A custom driver package can be loaded at all (Adreno or Mali kernel node present). */
    val supportsCustomDriver: Boolean,
  ) {
    /** Adreno generation (6, 7, 8…), or null. */
    val adrenoGeneration: Int? get() = adrenoModel?.div(100)

    /** "Adreno 830", "Mali-G715", the raw renderer string, or null when nothing is known. */
    val gpuLabel: String?
      get() = when {
        adrenoModel != null -> "Adreno $adrenoModel"
        maliModel != null -> if (maliModel.startsWith("Immortalis")) maliModel else "Mali-$maliModel"
        else -> gpuName
      }
  }

  @Volatile private var cached: Specs? = null

  /** The specs, read on first call (EGL work: call off the main thread) and kept after. */
  fun get(context: Context): Specs = cached ?: synchronized(this) {
    cached ?: read(context.applicationContext).also { cached = it }
  }

  private fun read(context: Context): Specs {
    val gl = glStrings()
    val renderer = gl?.first
    val vendorName = gl?.second
    val hasKgsl = File("/dev/kgsl-3d0").exists()
    val hasMaliNode = File("/dev/mali0").exists()
    val vendor = gpuVendor(renderer, vendorName, hasKgsl, hasMaliNode)
    val am = context.getSystemService(ActivityManager::class.java)
    val mem = ActivityManager.MemoryInfo().also { am?.getMemoryInfo(it) }
    val (width, height, hz) = display(context)
    return Specs(
      manufacturer = Build.MANUFACTURER.orEmpty(),
      model = Build.MODEL.orEmpty(),
      soc = socName(),
      boardPlatform = systemProperty("ro.board.platform"),
      androidRelease = Build.VERSION.RELEASE.orEmpty(),
      sdkInt = Build.VERSION.SDK_INT,
      ramBytes = mem.totalMem,
      displayWidth = width,
      displayHeight = height,
      refreshHz = hz,
      abis = Build.SUPPORTED_ABIS?.toList().orEmpty(),
      vulkanVersion = vulkanVersion(context),
      glesVersion = am?.deviceConfigurationInfo?.glEsVersion,
      gpuVendor = vendor,
      gpuName = renderer,
      gpuVendorName = vendorName,
      adrenoModel = if (vendor == GpuVendor.ADRENO) adrenoModel(renderer) else null,
      maliModel = if (vendor == GpuVendor.MALI) maliModel(renderer) else null,
      isSamsung = Build.MANUFACTURER.equals("samsung", ignoreCase = true),
      supportsCustomDriver = hasKgsl || hasMaliNode,
    )
  }

  private fun socName(): String? {
    if (Build.VERSION.SDK_INT >= 31) {
      val maker = Build.SOC_MANUFACTURER?.takeIf { it.isNotBlank() && it != Build.UNKNOWN }
      val model = Build.SOC_MODEL?.takeIf { it.isNotBlank() && it != Build.UNKNOWN }
      if (maker != null || model != null) return listOfNotNull(maker, model).joinToString(" ")
    }
    return systemProperty("ro.soc.model") ?: Build.HARDWARE?.takeIf { it.isNotBlank() }
  }

  /** A system property by reflection (android.os.SystemProperties is not public API). */
  private fun systemProperty(name: String): String? = runCatching {
    val cls = Class.forName("android.os.SystemProperties")
    (cls.getMethod("get", String::class.java).invoke(null, name) as? String)?.takeIf { it.isNotBlank() }
  }.getOrNull()

  /** FEATURE_VULKAN_HARDWARE_VERSION's version (VK_MAKE_VERSION packed) as "major.minor". */
  private fun vulkanVersion(context: Context): String? {
    val pm = context.packageManager
    for (minor in 4 downTo 0) {
      // VK_API_VERSION_1_x packed the way the feature declares it (see GpuDriverHelper).
      if (pm.hasSystemFeature(PackageManager.FEATURE_VULKAN_HARDWARE_VERSION, 0x00400000 or (minor shl 12))) {
        return "1.$minor"
      }
    }
    return if (pm.hasSystemFeature(PackageManager.FEATURE_VULKAN_HARDWARE_LEVEL)) "1.0" else null
  }

  private fun display(context: Context): Triple<Int, Int, Int> {
    val wm = context.getSystemService(WindowManager::class.java) ?: return Triple(0, 0, 0)
    return if (Build.VERSION.SDK_INT >= 30) {
      val metrics = wm.currentWindowMetrics
      val mode = runCatching { context.display?.mode }.getOrNull()
      Triple(metrics.bounds.width(), metrics.bounds.height(), mode?.refreshRate?.roundToInt() ?: 0)
    } else {
      @Suppress("DEPRECATION")
      val d = wm.defaultDisplay
      val size = android.graphics.Point().also { @Suppress("DEPRECATION") d.getRealSize(it) }
      @Suppress("DEPRECATION")
      Triple(size.x, size.y, d.refreshRate.roundToInt())
    }
  }

  /**
   * GL_RENDERER and GL_VENDOR from a throwaway 1x1 pbuffer context on the calling thread,
   * or null when EGL cannot be brought up (the catalogue then judges by family only).
   */
  private fun glStrings(): Pair<String?, String?>? {
    var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
    var context: EGLContext = EGL14.EGL_NO_CONTEXT
    var surface: EGLSurface = EGL14.EGL_NO_SURFACE
    try {
      display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
      if (display == EGL14.EGL_NO_DISPLAY) return null
      val version = IntArray(2)
      if (!EGL14.eglInitialize(display, version, 0, version, 1)) return null
      val configAttribs = intArrayOf(
        EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
        EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
        EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8,
        EGL14.EGL_NONE,
      )
      val configs = arrayOfNulls<EGLConfig>(1)
      val count = IntArray(1)
      if (!EGL14.eglChooseConfig(display, configAttribs, 0, configs, 0, 1, count, 0) || count[0] == 0) return null
      val config = configs[0] ?: return null
      context = EGL14.eglCreateContext(
        display, config, EGL14.EGL_NO_CONTEXT,
        intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE), 0,
      )
      if (context == EGL14.EGL_NO_CONTEXT) return null
      surface = EGL14.eglCreatePbufferSurface(
        display, config, intArrayOf(EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE), 0,
      )
      if (surface == EGL14.EGL_NO_SURFACE) return null
      if (!EGL14.eglMakeCurrent(display, surface, surface, context)) return null
      val renderer = GLES20.glGetString(GLES20.GL_RENDERER)?.trim()?.takeIf { it.isNotEmpty() }
      val vendor = GLES20.glGetString(GLES20.GL_VENDOR)?.trim()?.takeIf { it.isNotEmpty() }
      return renderer to vendor
    } catch (e: Exception) {
      Log.w(TAG, "Could not read the GPU name through EGL", e)
      return null
    } finally {
      if (display != EGL14.EGL_NO_DISPLAY) {
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        if (surface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, surface)
        if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
        EGL14.eglTerminate(display)
      }
    }
  }

  /** The GPU family: the renderer/vendor strings first, the kernel nodes as confirmation. */
  private fun gpuVendor(renderer: String?, vendorName: String?, hasKgsl: Boolean, hasMaliNode: Boolean): GpuVendor {
    val text = listOfNotNull(renderer, vendorName).joinToString(" ").lowercase()
    return when {
      "adreno" in text -> GpuVendor.ADRENO
      "xclipse" in text -> GpuVendor.XCLIPSE
      "powervr" in text || "imagination" in text -> GpuVendor.POWERVR
      "mali" in text || "immortalis" in text -> GpuVendor.MALI
      hasKgsl -> GpuVendor.ADRENO
      hasMaliNode -> GpuVendor.MALI
      else -> GpuVendor.UNKNOWN
    }
  }

  /** "Adreno (TM) 830" → 830; "Adreno 740" → 740. Null when the name carries no model. */
  private fun adrenoModel(renderer: String?): Int? =
    renderer?.let { Regex("""(?i)adreno[^0-9]*(\d{3,4})""").find(it)?.groupValues?.get(1)?.toIntOrNull() }

  /**
   * "Mali-G715" → "G715", "Mali-G78AE" → "G78AE", "Immortalis-G925" → "Immortalis-G925",
   * "Mali-G1-Ultra" → "G1-Ultra". Null when the name carries no model.
   */
  private fun maliModel(renderer: String?): String? {
    val name = renderer ?: return null
    Regex("""(?i)immortalis[-\s]?(g\d+)""").find(name)?.let {
      return "Immortalis-" + it.groupValues[1].uppercase()
    }
    // Midgard models (Mali-T880…) parse too, so the catalogue can say "not listed"
    // instead of "unknown model": no catalogue driver covers them.
    Regex("""(?i)mali[-\s]?(t\d+)""").find(name)?.let { return it.groupValues[1].uppercase() }
    Regex("""(?i)mali[-\s]?(g\d+(?:ae|-ultra)?)""").find(name)?.let {
      val raw = it.groupValues[1]
      return when {
        raw.endsWith("-ultra", ignoreCase = true) -> raw.dropLast(6).uppercase() + "-Ultra"
        else -> raw.uppercase()
      }
    }
    return null
  }
}
