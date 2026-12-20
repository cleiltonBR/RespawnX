package com.rfandango.haku_x.data

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtLoggingLevel
import ai.onnxruntime.OrtSession
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.os.SystemClock
import android.system.Os
import android.util.Base64
import android.util.Log
import java.io.File
import java.nio.FloatBuffer
import java.security.MessageDigest

/**
 * Embedded free neural models + the model selector.
 *
 * Two openly licensed models ship inside the APK so the neural option works
 * without any import:
 *
 *  - "Luz e cor": LUTwithBGrid (Kim & Cho, ECCV 2024), Apache-2.0, FiveK
 *    weights. The network predicts a bilateral grid + a 3D LUT from the
 *    frame; HakuX applies them with the original kernel semantics (the
 *    exported graph's own image output is broken upstream — a blue veil —
 *    so the embedded graph is cut to the lut/grid outputs and the slicing,
 *    1x1 conv and trilinear LUT application live here, validated against
 *    the authors' reference result).
 *  - "Detalhe": Real-ESRGAN general-x4v3 (Xintao Wang), BSD-3-Clause.
 *    Static-shape buckets (320x180 / 384x216) with FP16-stored weights,
 *    output 4x. On the Hexagon NPU this is a half-rate correction; on CPU
 *    fallback it will be slow and the overlay's adaptation turns it off
 *    cleanly instead of dragging the game.
 *  - "Combinado": light/colour first, then detail.
 *  - "Importado": the user's own .onnx (see NeuralModelStore). A DLL or
 *    bundle import is recognised and kept, never executed or extracted.
 *
 * Models are stored in the APK as base64 text assets and decoded once into
 * private storage, SHA-256 verified, because the session loader needs a
 * real file path. Licences and credits: assets/neural/NOTICES.txt.
 */
enum class NeuralModelChoice(val key: String, val label: String) {
  LUZ_COR("luz-cor", "Luz e cor (embutido)"),
  DETALHE("detalhe", "Detalhe (embutido)"),
  COMBINADO("combinado", "Combinado (embutido)"),
  IMPORTADO("importado", "Importado (.onnx)");

  companion object {
    fun fromKey(key: String?): NeuralModelChoice =
      entries.firstOrNull { it.key == key } ?: LUZ_COR
  }
}

/** The chosen model cannot run right now; [message] is the honest PT-BR state. */
class NeuralUnavailable(message: String) : IllegalStateException(message)

/** One runnable neural correction. Not thread-safe: one executor owns it. */
interface NeuralProcessor {
  val backend: String
  val label: String
  /** Recognised auxiliary graph inputs, when the model declares any. */
  val auxLabel: String get() = ""
  fun run(source: Bitmap): NeuralEngine.FrameResult
  fun endProfiling(): String?
  fun close()
}

object NeuralEmbedded {
  private const val TAG = "HakuXNeural"

  data class Asset(val name: String, val sha256: String)

  val LUT_ASSET = Asset(
    "lutwithbgrid-fivek.onnx",
    "8f1c3477b23af1e21f42fe562a6d891c815549b13f03f5d6d7b17662fc46c1ff",
  )
  // PRelu slope stays [64,1,1] (per-channel). A "hardened" variant with
  // slope flattened to [64] shipped briefly: CPU ORT refuses it (the
  // slope broadcasts against width) and QNN accepted it but returned a
  // black frame on device (overlay mean 0.000, 2026-12-20) — which is
  // why raising intensity darkened the screen. These are the original
  // buckets, equivalence-proven against the dynamic model.
  val DETAIL_320 = Asset(
    "realesr-general-x4v3-320x180.onnx",
    "2053b9699dee03f35ceceba0dc037f9a21b786db78082b11d7cf0db40a15b468",
  )
  val DETAIL_384 = Asset(
    "realesr-general-x4v3-384x216.onnx",
    "369bd46e1e30c0d30a750da0861e1fe05321620bab3c2509998cadf0de80ad50",
  )

  fun detailAsset(gridWidth: Int): Asset = if (gridWidth <= 320) DETAIL_320 else DETAIL_384
  fun detailSize(gridWidth: Int): Pair<Int, Int> =
    if (gridWidth <= 320) 320 to 180 else 384 to 216

  /** Decodes the base64 asset into private storage once, hash-verified. */
  fun materialize(context: Context, asset: Asset): File {
    val dir = File(context.filesDir, "neural/embedded").apply { mkdirs() }
    val target = File(dir, asset.name)
    if (target.isFile && sha256(target) == asset.sha256) return target
    val text = context.assets.open("neural/models/${asset.name}.b64")
      .bufferedReader().use { it.readText() }
    val bytes = Base64.decode(text, Base64.DEFAULT)
    val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
      .joinToString("") { "%02x".format(it) }
    if (digest != asset.sha256) {
      throw IllegalStateException("Modelo embutido ${asset.name} não confere (sha256).")
    }
    val tmp = File(dir, asset.name + ".tmp")
    tmp.writeBytes(bytes)
    if (!tmp.renameTo(target)) {
      tmp.delete()
      throw IllegalStateException("Não foi possível guardar o modelo embutido ${asset.name}.")
    }
    Log.i(TAG, "NEURAL modelo embutido extraido ${asset.name} ${bytes.size} bytes sha256 ok")
    return target
  }

  fun sha256(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    file.inputStream().use { stream ->
      val buffer = ByteArray(256 * 1024)
      while (true) {
        val read = stream.read(buffer)
        if (read < 0) break
        digest.update(buffer, 0, read)
      }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
  }
}

/**
 * LUTwithBGrid application math, pure and unit-testable.
 *
 * Original kernel semantics (the model was trained with them): the
 * bilateral grid is sliced at (channel intensity, y=0, x=0) — integer
 * division in the upstream kernel fixes the spatial coordinates at 0, so
 * the grid acts as 6 intensity curves. The 6 sliced values concat with
 * RGB (9 channels), a 1x1 conv mixes to 3, clamp 0..1, then the predicted
 * 17^3 LUT applies trilinearly with tensor axes [channel, b, g, r].
 */
object LutMath {
  const val VERTICES = 17

  // slice.conv_1d weight [3][9] + bias [3], FiveK weights (Apache-2.0).
  val CONV_WEIGHT = floatArrayOf(
    -0.3195746839046478f, 0.06367846578359604f, 0.6202676892280579f,
    0.12925611436367035f, 0.29521650075912476f, 0.06714191287755966f,
    0.011224798858165741f, 0.4270329773426056f, -0.2008805274963379f,
    0.6500154137611389f, 0.08628107607364655f, -0.03622870892286301f,
    -0.1030246913433075f, -0.4957723319530487f, 0.3850865960121155f,
    0.22417424619197845f, -0.23404650390148163f, 0.14289990067481995f,
    -0.29784879088401794f, 0.37731868028640747f, -0.475191205739975f,
    -0.19689393043518066f, 0.3911159634590149f, -0.3291078209877014f,
    0.39920544624328613f, 0.5185802578926086f, 0.8716278672218323f,
  )
  val CONV_BIAS = floatArrayOf(0.08970702439546585f, 0.1975286304950714f, 0.2662171423435211f)

  /** Curve tables [6][256]: sliced grid value per 8-bit intensity. */
  fun curveTables(grid: FloatArray): Array<FloatArray> {
    // grid layout [6][17][17][17], axes [channel, intensity, y, x]; y=x=0.
    val tables = Array(6) { FloatArray(256) }
    for (ch in 0 until 6) {
      val base = ch * VERTICES * VERTICES * VERTICES
      for (v in 0 until 256) {
        val pos = v / 255f * (VERTICES - 1)
        val lo = pos.toInt().coerceIn(0, VERTICES - 2)
        val frac = pos - lo
        val a = grid[base + lo * VERTICES * VERTICES]
        val b = grid[base + (lo + 1) * VERTICES * VERTICES]
        tables[ch][v] = a + (b - a) * frac
      }
    }
    return tables
  }

  /**
   * Applies curves+conv+LUT to interleaved 8-bit RGB [pixels] (ARGB ints).
   * [lut] layout [3][17][17][17], axes [channel, b, g, r].
   * Returns interleaved RGB floats 0..1.
   */
  fun apply(
    pixels: IntArray,
    lut: FloatArray,
    curves: Array<FloatArray>,
    convWeight: FloatArray = CONV_WEIGHT,
    convBias: FloatArray = CONV_BIAS,
  ): FloatArray {
    val out = FloatArray(pixels.size * 3)
    val nine = FloatArray(9)
    val mixed = FloatArray(3)
    for (i in pixels.indices) {
      val px = pixels[i]
      val r = (px shr 16) and 0xFF
      val g = (px shr 8) and 0xFF
      val b = px and 0xFF
      nine[0] = curves[0][r]; nine[1] = curves[1][r]
      nine[2] = curves[2][g]; nine[3] = curves[3][g]
      nine[4] = curves[4][b]; nine[5] = curves[5][b]
      nine[6] = r / 255f; nine[7] = g / 255f; nine[8] = b / 255f
      for (c in 0..2) {
        var sum = convBias[c]
        val row = c * 9
        for (k in 0..8) sum += convWeight[row + k] * nine[k]
        mixed[c] = sum.coerceIn(0f, 1f)
      }
      // Trilinear LUT sample.
      val pr = mixed[0] * (VERTICES - 1)
      val pg = mixed[1] * (VERTICES - 1)
      val pb = mixed[2] * (VERTICES - 1)
      val r0 = pr.toInt().coerceIn(0, VERTICES - 2)
      val g0 = pg.toInt().coerceIn(0, VERTICES - 2)
      val b0 = pb.toInt().coerceIn(0, VERTICES - 2)
      val fr = pr - r0
      val fg = pg - g0
      val fb = pb - b0
      for (c in 0..2) {
        val base = c * VERTICES * VERTICES * VERTICES
        var sum = 0f
        for (db in 0..1) {
          val wb = if (db == 1) fb else 1f - fb
          for (dg in 0..1) {
            val wg = wb * (if (dg == 1) fg else 1f - fg)
            val rowBase = base + (b0 + db) * VERTICES * VERTICES + (g0 + dg) * VERTICES + r0
            sum += wg * ((1f - fr) * lut[rowBase] + fr * lut[rowBase + 1])
          }
        }
        // Correction limiter: the FiveK LUT alone posterizes bright,
        // high-contrast game scenes (crushed shadows, saturated orange
        // edges) even at 70% blend, because alpha cannot protect a shadow
        // the LUT already drove to black. Hybrid floor per channel
        // (measured 2026-12-20: shadow crush 5.05% -> 0.00% on the
        // extreme scene at 100%, no white cost) and cap the lift.
        val orig = when (c) {
          0 -> r / 255f
          1 -> g / 255f
          else -> b / 255f
        }
        out[i * 3 + c] = sum.coerceIn(limiterFloor(orig), orig + (1f - orig) * 0.55f)
          .coerceIn(0f, 1f)
      }
    }
    return out
  }

  /** Hybrid shadow floor: 75% of the original, near-black lifted to 0.05. */
  fun limiterFloor(orig: Float): Float =
    maxOf(orig * 0.75f, minOf(orig * 0.92f, 0.050f))

  /** Vertices per channel in the colour cube (33^3, trilinear). */
  const val CUBE_STEPS = 33

  /**
   * The correction is pointwise (curves + 1x1 conv + LUT + limiter depend
   * only on the pixel's own RGB), so it can be baked into a 33^3 colour
   * cube once per correction and then applied by trilinear lookup to a
   * much larger capture than the neural grid. That is what removes the
   * pixelation: applying at grid size (320px) and stretching the result
   * over the screen turned every grid pixel into a visible colour cell,
   * however smooth the upscale filter. Harness (visual-harness.py):
   * grid-320 stretched MAE 0.0254 vs exact full-res correction; cube at
   * 960px trilinear MAE 0.0013. Entries are interleaved RGB floats
   * sampled through the exact [apply] path.
   */
  fun colorCube(
    lut: FloatArray,
    curves: Array<FloatArray>,
    convWeight: FloatArray = CONV_WEIGHT,
    convBias: FloatArray = CONV_BIAS,
  ): FloatArray {
    val centers = IntArray(CUBE_STEPS * CUBE_STEPS * CUBE_STEPS)
    var index = 0
    for (r in 0 until CUBE_STEPS) for (g in 0 until CUBE_STEPS) {
      for (b in 0 until CUBE_STEPS) {
        centers[index++] = (255 shl 24) or ((r * 255 / (CUBE_STEPS - 1)) shl 16) or
          ((g * 255 / (CUBE_STEPS - 1)) shl 8) or (b * 255 / (CUBE_STEPS - 1))
      }
    }
    return apply(centers, lut, curves, convWeight, convBias)
  }

  /** Trilinear cube sample for 8-bit RGB; returns packed RGB bytes. */
  fun cubeSample(cube: FloatArray, r: Int, g: Int, b: Int): Int {
    val steps = CUBE_STEPS - 1
    val rs = r * steps
    val gs = g * steps
    val bs = b * steps
    val r0 = minOf(rs / 255, steps - 1)
    val g0 = minOf(gs / 255, steps - 1)
    val b0 = minOf(bs / 255, steps - 1)
    val fr = (rs - r0 * 255) / 255f
    val fg = (gs - g0 * 255) / 255f
    val fb = (bs - b0 * 255) / 255f
    val base = ((r0 * CUBE_STEPS + g0) * CUBE_STEPS + b0) * 3
    val dr = CUBE_STEPS * CUBE_STEPS * 3
    val dg = CUBE_STEPS * 3
    var sr = 0f
    var sg = 0f
    var sb = 0f
    for (corner in 0..7) {
      val wr = if (corner and 4 != 0) fr else 1f - fr
      val wg = if (corner and 2 != 0) fg else 1f - fg
      val wb = if (corner and 1 != 0) fb else 1f - fb
      val weight = wr * wg * wb
      val i = base + (if (corner and 4 != 0) dr else 0) +
        (if (corner and 2 != 0) dg else 0) + (if (corner and 1 != 0) 3 else 0)
      sr += weight * cube[i]
      sg += weight * cube[i + 1]
      sb += weight * cube[i + 2]
    }
    return (((sr * 255f).toInt().coerceIn(0, 255)) shl 16) or
      (((sg * 255f).toInt().coerceIn(0, 255)) shl 8) or
      ((sb * 255f).toInt().coerceIn(0, 255))
  }

  /** Applies [cube] to ARGB [pixels]; returns ARGB ints. */
  fun applyCube(pixels: IntArray, cube: FloatArray): IntArray {
    val out = IntArray(pixels.size)
    for (i in pixels.indices) {
      val px = pixels[i]
      out[i] = (255 shl 24) or cubeSample(
        cube, (px shr 16) and 0xFF, (px shr 8) and 0xFF, px and 0xFF,
      )
    }
    return out
  }

  /**
   * Mean-preservation gain: intensity must read as "how much of the
   * effect", never as a brightness knob. The gain nudges the corrected
   * mean back toward the captured mean, clamped so the model's intended
   * lift of a dark scene (device log: capture 0.115 -> overlay 0.230)
   * is only softened, not cancelled, and a darker correction cannot
   * drag the whole screen down as intensity rises.
   */
  fun meanGain(originalMean: Float, correctedMean: Float): Float {
    if (originalMean <= 0.001f || correctedMean <= 0.001f) return 1f
    return (originalMean / correctedMean).coerceIn(0.85f, 1.30f)
  }

  /**
   * Scales every cube entry by [gain], in place, then reapplies the
   * limiter against the vertex's own original colour: a gain below 1
   * would otherwise re-crush shadows the limiter just protected, and a
   * gain above 1 gets a soft knee at 0.80 so highlights do not blow
   * out (measured 2026-12-20: white pixels 46% -> 0% on a very bright
   * scene, mean still preserved within ~2.5%).
   */
  fun scaleCube(cube: FloatArray, gain: Float) {
    if (gain == 1f) return
    val steps = CUBE_STEPS - 1
    for (i in cube.indices) {
      var value = cube[i] * gain
      if (gain > 1f && value > 0.80f) {
        value = 0.80f + 0.20f * (1f - kotlin.math.exp(-(value - 0.80f) / 0.20f))
      }
      val vertex = i / 3
      val orig = when (i % 3) {
        0 -> (vertex / (CUBE_STEPS * CUBE_STEPS)) / steps.toFloat()
        1 -> ((vertex / CUBE_STEPS) % CUBE_STEPS) / steps.toFloat()
        else -> (vertex % CUBE_STEPS) / steps.toFloat()
      }
      cube[i] = value.coerceIn(limiterFloor(orig), orig + (1f - orig) * 0.55f)
        .coerceIn(0f, 1f)
    }
  }

  /**
   * EMA weight for a real interval between corrections. A fixed alpha
   * tuned for 30-60 fps becomes seconds of stale LUT when a correction
   * takes over a second (CPU fallback), so alpha follows elapsed time:
   * ~0.35 at 33 ms, ~1 (no lag) at 1.8 s.
   */
  fun emaAlpha(dtMs: Long): Float {
    val dt = dtMs.coerceIn(0, 10_000) / 1000.0
    return (1.0 - kotlin.math.exp(-dt / 0.08)).toFloat().coerceIn(0.05f, 1f)
  }
}

/**
 * Shared ORT session loading: QNN HTP first, named CPU fallback.
 *
 * Two modes. Embedded models are small graphs the HTP accepts whole, so
 * they load strict (`session.disable_cpu_ep_fallback=1`): a silent CPU
 * partition can never masquerade as NPU. Imported models load hybrid:
 * CPU fallback stays enabled, so nodes the HTP refuses (device log
 * 2026-12-20: 426 Reshape/Cast/Tile of rank 5/6 around the transformer
 * Einsums, backendValidateOpConfig 3110) run on CPU while the QNN
 * partitions run on the NPU, named "Híbrido NPU+CPU" with node counts
 * read from profiling after the first run. If graph finalization still
 * fails, session creation throws and the caller keeps the named PT-BR
 * refusal for large models.
 *
 * QNN context cache (`ep.context_enable` + `ep.context_file_path`,
 * embed mode): the first session compiles the graph (~104 s measured
 * for the 284 MB imported graph) and dumps a context model under
 * filesDir/neural/qnn-context, keyed by model SHA-256 + grid + mode;
 * later sessions load the context directly. Any cache failure deletes
 * the partial context and retries without it — the cache can only
 * speed loading, never break it.
 *
 * Finalize experiment (device evidence 2026-12-20): hybrid sessions
 * use `htp_graph_finalization_optimization_mode=3` + `vtcm_mb=8`
 * (modes 0 and 1 already failed with QNN 1002 on the device) and do
 * NOT use or generate the context cache until a first finalization
 * is proven by profiling (QNN nodes > 0); that proof writes a
 * `.finalizado` marker beside the context file and only then does
 * the cache come back for later sessions. If context generation
 * itself fails afterwards, a `.sem-cache` marker keeps it off.
 * Embedded strict sessions are untouched.
 */
object NeuralSessionLoader {
  private const val TAG = "HakuXNeural"

  class Loaded(
    val session: OrtSession,
    val options: OrtSession.SessionOptions,
    val backend: String,
    val hybrid: Boolean = false,
    /**
     * Set only for a hybrid session created from the original model
     * before any proven finalization. The marker is written later, by
     * [confirmHybridFinalized], once profiling proves QNN nodes ran —
     * session creation alone can succeed with zero QNN nodes (CPU
     * fallback is on by design), and the import probe never runs.
     */
    val finalizedMarker: File? = null,
  ) {
    fun close() {
      runCatching { session.close() }
      runCatching { options.close() }
    }
  }

  @Volatile private var qnnPrepared = false

  /**
   * Android plumbing the HTP backend needs before any QNN session: the DSP
   * looks for libQnnHtpV79Skel.so through ADSP_LIBRARY_PATH, and the stub
   * links the vendor libcdsprpc.so (declared in the manifest). Without
   * this the backend never starts, the EP claims zero nodes and every
   * model falls back to CPU with the same generic ORT error — exactly
   * what the first device test showed. The skel is also copied to private
   * storage (readable) in case the DSP cannot read the APK library dir.
   */
  fun prepareQnn(context: Context) {
    if (qnnPrepared) return
    qnnPrepared = true
    runCatching {
      val nativeDir = context.applicationInfo.nativeLibraryDir
      val skelDir = File(context.filesDir, "neural/qnn").apply { mkdirs() }
      val skel = File(nativeDir, "libQnnHtpV79Skel.so")
      if (skel.isFile) {
        val copy = File(skelDir, skel.name)
        if (!copy.isFile || copy.length() != skel.length()) {
          skel.copyTo(copy, overwrite = true)
        }
        copy.setReadable(true, false)
      }
      val path = listOf(skelDir.absolutePath, nativeDir).joinToString(";")
      Os.setenv("ADSP_LIBRARY_PATH", path, true)
      Log.i(TAG, "NEURAL QNN preparado ADSP_LIBRARY_PATH=$path skel=${skel.isFile}")
    }.onFailure {
      Log.w(TAG, "NEURAL falha ao preparar QNN: ${it.message}")
    }
  }

  fun load(
    context: Context,
    model: File,
    cacheDir: File,
    profiling: Boolean = false,
    hybrid: Boolean = false,
    gridWidth: Int = 320,
    allowCpuFallback: Boolean = true,
  ): Loaded {
    prepareQnn(context)
    val env = OrtEnvironment.getEnvironment()
    // Hybrid sessions always profile: node counts (QNN vs CPU) come from
    // the first run's profiling, so the backend label is measured, and a
    // session where QNN claimed zero nodes is named CPU, never hybrid.
    val profile = profiling || hybrid
    val contextFile = runCatching { contextCacheFile(context, model, gridWidth, hybrid) }
      .onFailure { Log.w(TAG, "NEURAL cache de contexto indisponivel: ${it.message}") }
      .getOrNull()
    // Hybrid cache gate: no context use/generation until a first
    // finalization succeeds (marker beside the context file, same
    // hash+grid keying; removing imported files wipes the whole dir).
    val finalizedMarker = contextFile?.let {
      File(it.parentFile, NeuralMath.finalizedMarkerName(it.name))
    }
    val hybridFinalized = finalizedMarker?.isFile == true
    val cacheFailedMarker = contextFile?.let {
      File(it.parentFile, NeuralMath.cacheFailedMarkerName(it.name))
    }
    val cacheGenerationFailed = cacheFailedMarker?.isFile == true
    val cacheAllowed = NeuralMath.contextCacheAllowed(
      hybrid, hybridFinalized, cacheGenerationFailed,
    )
    val effectiveContextFile = if (cacheAllowed) contextFile else null
    if (hybrid && !cacheAllowed) {
      // A stale context from an earlier attempt would skip the very
      // finalization this experiment must prove; drop it.
      if (contextFile != null && contextFile.isFile) {
        runCatching { contextFile.delete() }
      }
      Log.i(
        TAG,
        "NEURAL hibrido sem cache de contexto nesta tentativa " +
          "(${if (cacheGenerationFailed) "geracao de cache falhou antes" else "aguardando primeira finalizacao"}) " +
          "modelo=${model.name} grade=$gridWidth " +
          "opcoes=${NeuralMath.hybridFinalizeOptions(hybrid)}",
      )
    }

    fun attempt(modelFile: File, generateContextTo: File?): Loaded {
      val started = SystemClock.elapsedRealtime()
      val options = OrtSession.SessionOptions()
      // Hybrid CPU nodes (Reshape/Cast/Tile between partitions) benefit
      // from threads; strict embedded graphs are single-partition NPU.
      options.setIntraOpNumThreads(if (hybrid) 4 else 1)
      options.setInterOpNumThreads(1)
      // Verbose ORT log on the QNN attempt: the EP logs whether the
      // backend failed to start or which nodes it refused. The short
      // PT-BR status never carries this; it lives in the log only.
      runCatching {
        options.setSessionLogLevel(OrtLoggingLevel.ORT_LOGGING_LEVEL_VERBOSE)
      }
      if (!hybrid) {
        options.addConfigEntry("session.disable_cpu_ep_fallback", "1")
      }
      if (generateContextTo != null) {
        options.addConfigEntry("ep.context_enable", "1")
        options.addConfigEntry("ep.context_file_path", generateContextTo.absolutePath)
        options.addConfigEntry("ep.context_embed_mode", "1")
      }
      if (profile) {
        runCatching {
          options.enableProfiling(
            File(cacheDir, "neural-profile-${SystemClock.elapsedRealtimeNanos()}").absolutePath
          )
        }
      }
      val qnnOptions = mutableMapOf(
        "backend_path" to "libQnnHtp.so",
        "enable_htp_fp16_precision" to "1",
        "htp_performance_mode" to "burst",
      )
      // Hybrid only: finalize mode 3 + vtcm_mb=8 (modes 0 and 1
      // already failed with QNN 1002 on the device; see
      // NeuralMath.hybridFinalizeOptions). Embedded keeps defaults.
      qnnOptions.putAll(NeuralMath.hybridFinalizeOptions(hybrid))
      Log.i(
        TAG,
        "NEURAL tentativa QNN modelo=${model.name} arquivo=${modelFile.name} " +
          "hibrido=$hybrid grade=$gridWidth opcoesQnn=$qnnOptions " +
          "gerandoCacheContexto=${generateContextTo != null} " +
          "cachePermitido=$cacheAllowed finalizacaoAnterior=$hybridFinalized",
      )
      val session = try {
        options.addQnn(qnnOptions)
        env.createSession(modelFile.absolutePath, options)
      } catch (error: Throwable) {
        runCatching { options.close() }
        throw error
      }
      val backend = if (hybrid) "Híbrido NPU+CPU" else "NPU"
      Log.i(
        TAG,
        "NEURAL sessao criada backend=$backend modelo=${model.name} " +
          "arquivo=${modelFile.name} cacheContexto=${when {
            modelFile == contextFile -> "hit"
            generateContextTo != null -> "gerando"
            else -> "sem"
          }} criacaoMs=${SystemClock.elapsedRealtime() - started}",
      )
      // No marker here: creation can succeed with zero QNN nodes.
      // confirmHybridFinalized writes it after profiling proves nodes.
      return Loaded(
        session, options, backend, hybrid,
        finalizedMarker = if (hybrid && !hybridFinalized && modelFile == model) {
          finalizedMarker
        } else {
          null
        },
      )
    }

    var qnnError = ""
    var qnnErrorFull = ""
    // 1) Cached context, when a previous session already compiled it.
    //    Hybrid sessions only reach here after a first finalization.
    if (effectiveContextFile != null && effectiveContextFile.isFile &&
      effectiveContextFile.length() > 0
    ) {
      try {
        return attempt(effectiveContextFile, null)
      } catch (error: Throwable) {
        qnnError = error.message ?: error.javaClass.simpleName
        qnnErrorFull = NeuralMath.fullErrorText(error)
        Log.w(
          TAG,
          "NEURAL cache de contexto recusado, apagando, erro interno completo: $qnnErrorFull",
          error,
        )
        runCatching { effectiveContextFile.delete() }
      }
    }
    // 2) Original model, generating the context cache for next time.
    if (effectiveContextFile != null) {
      try {
        val loaded = attempt(model, effectiveContextFile)
        Log.i(
          TAG,
          "NEURAL cache de contexto ${if (effectiveContextFile.isFile) "gravado ${effectiveContextFile.length()} bytes" else "nao gravado"}",
        )
        // Keep the newest few contexts (embedded pair + imported);
        // replaced models must not leave model-sized contexts forever.
        runCatching {
          effectiveContextFile.parentFile?.listFiles { f -> f.name.endsWith(".ctx.onnx") }
            ?.sortedByDescending { it.lastModified() }
            ?.drop(6)
            ?.forEach { it.delete() }
        }
        return loaded
      } catch (error: Throwable) {
        qnnError = error.message ?: error.javaClass.simpleName
        qnnErrorFull = NeuralMath.fullErrorText(error)
        Log.w(
          TAG,
          "NEURAL QNN com cache falhou modelo=${model.name} " +
            "opcoes=${NeuralMath.hybridFinalizeOptions(hybrid)} " +
            "erro interno completo: $qnnErrorFull",
          error,
        )
        runCatching { effectiveContextFile.delete() }
        if (hybrid && cacheFailedMarker != null) {
          // Generation failed after a proven finalization: keep the
          // cache off for this model+grid instead of paying a failed
          // generation compile plus a no-cache compile every opening.
          runCatching { cacheFailedMarker.writeText("geracao de cache falhou") }
          Log.w(
            TAG,
            "NEURAL geracao de cache hibrido falhou; cache desligado " +
              "para este modelo/grade nas proximas aberturas",
          )
        }
      }
    }
    // 3) Original model without cache. This is the hybrid finalize
    // experiment path (cache gated until first success) and, when the
    // cache was allowed, only runs if the failure plausibly came from
    // the cache itself: retrying a graph-finalization failure would
    // pay the ~104 s compile twice per opening for the same verdict.
    // The suspect check uses the short message only — the full error
    // text may mention "context" in class names and force a retry.
    val cacheSuspect = effectiveContextFile == null ||
      listOf("context", "cache", "ep.context").any { qnnError.lowercase().contains(it) }
    if (cacheSuspect) {
      try {
        return attempt(model, null)
      } catch (error: Throwable) {
        qnnError = error.message ?: error.javaClass.simpleName
        qnnErrorFull = NeuralMath.fullErrorText(error)
        Log.w(
          TAG,
          "NEURAL QNN indisponivel modelo=${model.name} hibrido=$hybrid " +
            "grade=$gridWidth opcoes=${NeuralMath.hybridFinalizeOptions(hybrid)} " +
            "cachePermitido=$cacheAllowed erro interno completo: $qnnErrorFull",
          error,
        )
      }
    }
    if (!allowCpuFallback) {
      // Large imported graph: creating the plain-CPU session just to
      // refuse it would pay the full CPU load (and its memory) first.
      throw NeuralUnavailable(
        "O modelo importado é grande (${model.length() / (1024 * 1024)} MB) e " +
          "a NPU não aceitou o grafo, nem no modo híbrido NPU+CPU — na CPU ele " +
          "levaria segundos por correção. Use um modelo embutido ou um .onnx menor."
      )
    }
    val options = OrtSession.SessionOptions()
    options.setIntraOpNumThreads(4)
    if (profile) {
      runCatching {
        options.enableProfiling(
          File(cacheDir, "neural-profile-${SystemClock.elapsedRealtimeNanos()}").absolutePath
        )
      }
    }
    val session = env.createSession(model.absolutePath, options)
    Log.i(TAG, "NEURAL sessao criada backend=CPU modelo=${model.name} (QNN: $qnnErrorFull)")
    return Loaded(session, options, "CPU (sem NPU)", hybrid)
  }

  /**
   * Records a proven hybrid finalization: called only after profiling
   * shows QNN nodes actually ran. From the next session on, the context
   * cache is allowed again (generate, then hit), unless generation
   * itself failed before (`.sem-cache` marker).
   */
  fun confirmHybridFinalized(loaded: Loaded, qnnNodes: Int) {
    val marker = loaded.finalizedMarker ?: return
    if (!loaded.hybrid || qnnNodes <= 0 || marker.isFile) return
    runCatching {
      marker.writeText(
        "finalizado nosQnn=$qnnNodes opcoes=${NeuralMath.hybridFinalizeOptions(true)}"
      )
    }.onSuccess {
      Log.i(
        TAG,
        "NEURAL primeira finalizacao hibrida provada nosQnn=$qnnNodes; " +
          "cache de contexto liberado para as proximas sessoes",
      )
    }.onFailure {
      Log.w(TAG, "NEURAL nao gravou marcador de finalizacao: ${it.message}")
    }
  }

  /**
   * Context-cache file for [model]: filesDir/neural/qnn-context, named by
   * model SHA-256 + grid + mode, so replacing the model (or changing
   * grid/mode) invalidates by construction. The hash is memoised in a
   * sidecar keyed by size+mtime so a 284 MB model is not rehashed on
   * every session.
   */
  private fun contextCacheFile(
    context: Context,
    model: File,
    gridWidth: Int,
    hybrid: Boolean,
  ): File {
    val dir = File(context.filesDir, "neural/qnn-context").apply { mkdirs() }
    val memo = File(dir, "hash-${model.name}-${model.absolutePath.hashCode()}.txt")
    val stamp = "${model.length()}|${model.lastModified()}"
    val memoText = runCatching { memo.readText() }.getOrNull()
    val hash = if (memoText != null && memoText.startsWith("$stamp|")) {
      memoText.substringAfterLast('|').trim()
    } else {
      NeuralEmbedded.sha256(model).also { computed ->
        runCatching { memo.writeText("$stamp|$computed") }
      }
    }
    return File(dir, NeuralMath.contextCacheName(hash, gridWidth, hybrid))
  }
}

private fun bitmapToNchw(source: Bitmap, w: Int, h: Int): FloatBuffer {
  val scaled = if (source.width == w && source.height == h) source
    else Bitmap.createScaledBitmap(source, w, h, true)
  val pixels = IntArray(w * h)
  scaled.getPixels(pixels, 0, w, 0, 0, w, h)
  if (scaled !== source) scaled.recycle()
  val input = FloatBuffer.allocate(3 * w * h)
  for (i in pixels.indices) {
    val px = pixels[i]
    input.put(i, Color.red(px) / 255f)
    input.put(w * h + i, Color.green(px) / 255f)
    input.put(2 * w * h + i, Color.blue(px) / 255f)
  }
  input.rewind()
  return input
}

/** LUTwithBGrid light/colour processor (embedded, Apache-2.0). */
class LutProcessor(
  context: Context,
  cacheDir: File,
  profiling: Boolean = false,
  gridWidth: Int = 320,
) : NeuralProcessor {
  private val loaded = NeuralSessionLoader.load(
    context, NeuralEmbedded.materialize(context, NeuralEmbedded.LUT_ASSET), cacheDir,
    profiling, hybrid = false, gridWidth,
  )
  override val backend: String get() = loaded.backend
  override val label: String = "Luz e cor (embutido)"
  private var emaLut: FloatArray? = null
  private var emaGrid: FloatArray? = null
  private var lastRunAt = 0L
  private var lastMean = -1f

  override fun run(source: Bitmap): NeuralEngine.FrameResult {
    val started = SystemClock.elapsedRealtimeNanos()
    val env = OrtEnvironment.getEnvironment()
    val input = bitmapToNchw(source, 256, 256)
    val preMs = (SystemClock.elapsedRealtimeNanos() - started) / 1_000_000.0
    var lut: FloatArray? = null
    var grid: FloatArray? = null
    val inferenceStarted = SystemClock.elapsedRealtimeNanos()
    OnnxTensor.createTensor(env, input, longArrayOf(1, 3, 256, 256)).use { tensor ->
      loaded.session.run(mapOf("input" to tensor)).use { result ->
        for (entry in result) {
          val out = entry.value as? OnnxTensor ?: continue
          val buffer = out.floatBuffer
          val values = FloatArray(buffer.remaining())
          buffer.rewind()
          buffer.get(values)
          when (entry.key) {
            "lut" -> lut = values
            "grid" -> grid = values
          }
        }
      }
    }
    val inferenceMs = (SystemClock.elapsedRealtimeNanos() - inferenceStarted) / 1_000_000.0
    val rawLut = lut ?: throw IllegalStateException("Modelo de luz/cor sem saída lut.")
    val rawGrid = grid ?: throw IllegalStateException("Modelo de luz/cor sem saída grid.")
    val pixels = IntArray(source.width * source.height)
    source.getPixels(pixels, 0, source.width, 0, 0, source.width, source.height)
    // EMA smoothing against flicker, weighted by the real interval: at
    // 0.6 corrections/s a fixed alpha carried the previous scene's LUT
    // for ~14 s and posterized the new one. A large brightness jump
    // resets the EMA outright (new scene, fresh LUT).
    var mean = 0f
    var sampled = 0
    var i = 0
    while (i < pixels.size) {
      val px = pixels[i]
      mean += (Color.red(px) + Color.green(px) + Color.blue(px)) / 765f
      sampled++
      i += 97
    }
    mean /= maxOf(1, sampled)
    val now = SystemClock.elapsedRealtime()
    if (lastMean >= 0f && kotlin.math.abs(mean - lastMean) > 0.18f) {
      emaLut = null
      emaGrid = null
      Log.i("HakuXNeural", "NEURAL EMA resetada (mudanca de cena media $lastMean -> $mean)")
    }
    lastMean = mean
    val alpha = if (lastRunAt == 0L) 1f else LutMath.emaAlpha(now - lastRunAt)
    lastRunAt = now
    val smoothLut = ema(emaLut, rawLut, alpha).also { emaLut = it }
    val smoothGrid = ema(emaGrid, rawGrid, alpha).also { emaGrid = it }
    val curves = LutMath.curveTables(smoothGrid)
    // Pointwise correction baked into a colour cube and applied by
    // lookup at capture resolution (the overlay captures wider than the
    // neural grid for this model): colour edges follow the real image
    // instead of 320px cells stretched over the screen.
    val cube = LutMath.colorCube(smoothLut, curves)
    // Mean-preservation gain from the same sampled pixels: intensity
    // blends toward a correction with (nearly) the captured brightness,
    // so raising it strengthens colour/light without darkening.
    var correctedMean = 0f
    var sampledCorrected = 0
    var j = 0
    while (j < pixels.size) {
      val px = pixels[j]
      val packed = LutMath.cubeSample(
        cube, (px shr 16) and 0xFF, (px shr 8) and 0xFF, px and 0xFF,
      )
      correctedMean += (((packed shr 16) and 0xFF) + ((packed shr 8) and 0xFF) +
        (packed and 0xFF)) / 765f
      sampledCorrected++
      j += 97
    }
    correctedMean /= maxOf(1, sampledCorrected)
    val gain = LutMath.meanGain(mean, correctedMean)
    LutMath.scaleCube(cube, gain)
    val outPixels = LutMath.applyCube(pixels, cube)
    val bitmap = Bitmap.createBitmap(outPixels, source.width, source.height, Bitmap.Config.ARGB_8888)
    val ms = (SystemClock.elapsedRealtimeNanos() - started) / 1_000_000.0
    return NeuralEngine.FrameResult(
      bitmap, ms, backend,
      NeuralStageTimes(preMs, inferenceMs, ms - preMs - inferenceMs),
      note = "captura=${source.width}x${source.height} ganhoMedia=${"%.3f".format(gain)}",
    )
  }

  private fun ema(previous: FloatArray?, next: FloatArray, alpha: Float): FloatArray {
    if (previous == null || previous.size != next.size || alpha >= 1f) return next
    return FloatArray(next.size) { previous[it] + (next[it] - previous[it]) * alpha }
  }

  override fun endProfiling(): String? =
    runCatching { loaded.session.endProfiling() }.getOrNull()

  override fun close() = loaded.close()
}

/** Real-ESRGAN detail processor (embedded, BSD-3-Clause), output 4x. */
class DetailProcessor(
  context: Context,
  cacheDir: File,
  gridWidth: Int,
  profiling: Boolean = false,
) : NeuralProcessor {
  private val size = NeuralEmbedded.detailSize(gridWidth)
  private val loaded = NeuralSessionLoader.load(
    context, NeuralEmbedded.materialize(context, NeuralEmbedded.detailAsset(gridWidth)),
    cacheDir, profiling, hybrid = false, gridWidth,
  )
  override val backend: String get() = loaded.backend
  override val label: String = "Detalhe (embutido)"

  override fun run(source: Bitmap): NeuralEngine.FrameResult {
    val started = SystemClock.elapsedRealtimeNanos()
    val (w, h) = size
    val env = OrtEnvironment.getEnvironment()
    val input = bitmapToNchw(source, w, h)
    val preMs = (SystemClock.elapsedRealtimeNanos() - started) / 1_000_000.0
    val outW = w * 4
    val outH = h * 4
    // The overlay is composed at 2x the detail bucket (640px at grid
    // 320, 768px above) and the GPU (ImageView FIT_XY) does the final
    // scale to the screen. Converting the full 4x output pixel by pixel
    // in Kotlin was the post-stage waste the 297 ms device measurement
    // pointed at; a 2x2 box average with absolute buffer reads cuts
    // that work 4x and skips the 4x planar copy, while keeping detail
    // above grid resolution (returning grid size would discard the
    // reconstruction this model exists for).
    val targetW = w * 2
    val targetH = h * 2
    val pixels = IntArray(targetW * targetH)
    val inferenceStarted = SystemClock.elapsedRealtimeNanos()
    var inferenceMs = 0.0
    OnnxTensor.createTensor(env, input, longArrayOf(1, 3, h.toLong(), w.toLong())).use { tensor ->
      loaded.session.run(mapOf("input" to tensor)).use { result ->
        inferenceMs = (SystemClock.elapsedRealtimeNanos() - inferenceStarted) / 1_000_000.0
        val outTensor = result.get(0) as? OnnxTensor
          ?: throw IllegalStateException("A saída do modelo de detalhe não é um tensor.")
        val buffer = outTensor.floatBuffer
        if (buffer.remaining() != outW * outH * 3) {
          throw IllegalStateException("Saída de detalhe inesperada: ${buffer.remaining()} valores.")
        }
        // Bulk-copy once, then plain array reads. Absolute FloatBuffer
        // gets cost 134 ms of post-stage on device (2026-12-20 log:
        // inference 8.5 ms, post 134-138 ms) — the whole detail budget
        // was conversion, not the model.
        val values = FloatArray(buffer.remaining())
        buffer.rewind()
        buffer.get(values)
        val plane = outW * outH
        for (y in 0 until targetH) {
          val row0 = (2 * y) * outW
          val row1 = row0 + outW
          for (x in 0 until targetW) {
            val i0 = row0 + 2 * x
            val i1 = row1 + 2 * x
            fun channel(c: Int): Int {
              val base = c * plane
              val avg = (values[base + i0] + values[base + i0 + 1] +
                values[base + i1] + values[base + i1 + 1]) * 0.25f
              return (avg * 255f).toInt().coerceIn(0, 255)
            }
            pixels[y * targetW + x] = Color.rgb(channel(0), channel(1), channel(2))
          }
        }
      }
    }
    val bitmap = Bitmap.createBitmap(pixels, targetW, targetH, Bitmap.Config.ARGB_8888)
    val ms = (SystemClock.elapsedRealtimeNanos() - started) / 1_000_000.0
    return NeuralEngine.FrameResult(
      bitmap, ms, backend,
      NeuralStageTimes(preMs, inferenceMs, ms - preMs - inferenceMs),
    )
  }

  override fun endProfiling(): String? =
    runCatching { loaded.session.endProfiling() }.getOrNull()

  override fun close() = loaded.close()
}

/** Light/colour then detail, sequentially on the same executor. */
class CombinedProcessor(
  context: Context,
  cacheDir: File,
  gridWidth: Int,
  profiling: Boolean = false,
) : NeuralProcessor {
  private val lut = LutProcessor(context, cacheDir, profiling, gridWidth)
  private val detail = DetailProcessor(context, cacheDir, gridWidth, profiling)
  override val backend: String
    get() = if (lut.backend == detail.backend) lut.backend
      else "luz/cor ${lut.backend} · detalhe ${detail.backend}"
  override val label: String = "Combinado (embutido)"

  override fun run(source: Bitmap): NeuralEngine.FrameResult {
    val started = SystemClock.elapsedRealtimeNanos()
    val lit = lut.run(source)
    try {
      val result = detail.run(lit.bitmap)
      val ms = (SystemClock.elapsedRealtimeNanos() - started) / 1_000_000.0
      return NeuralEngine.FrameResult(
        result.bitmap, ms, backend, lit.stages + result.stages, note = lit.note,
      )
    } finally {
      lit.bitmap.recycle()
    }
  }

  override fun endProfiling(): String? = detail.endProfiling() ?: lut.endProfiling()

  override fun close() {
    lut.close()
    detail.close()
  }
}

/** Builds the processor for a selector choice, or throws [NeuralUnavailable]. */
object NeuralProcessors {
  fun create(
    context: Context,
    choice: NeuralModelChoice,
    gridWidth: Int,
    profiling: Boolean = false,
  ): NeuralProcessor {
    val cacheDir = File(context.cacheDir, "neural")
    // Detail on CPU measured 1779 ms/frame on device: never run it (or
    // Combined) without the NPU. Light/colour on CPU is small enough to
    // stay under the overlay's hard ceiling, so it may fall back.
    fun requireNpu(processor: NeuralProcessor): NeuralProcessor {
      if (processor.backend.contains("CPU")) {
        val label = processor.label
        processor.close()
        throw NeuralUnavailable(
          "$label precisa da NPU e ela não respondeu neste aparelho — " +
            "use Luz e cor ou desligue a renderização neural."
        )
      }
      return processor
    }
    return when (choice) {
      NeuralModelChoice.LUZ_COR -> LutProcessor(context, cacheDir, profiling, gridWidth)
      NeuralModelChoice.DETALHE ->
        requireNpu(DetailProcessor(context, cacheDir, gridWidth, profiling))
      NeuralModelChoice.COMBINADO ->
        requireNpu(CombinedProcessor(context, cacheDir, gridWidth, profiling))
      NeuralModelChoice.IMPORTADO -> {
        val prefs = AppPrefs(context)
        val model = File(prefs.neuralModelPath)
        when {
          prefs.neuralModelPath.isNotBlank() && model.isFile &&
            model.extension.equals("onnx", true) -> {
            val engine = NeuralEngine.load(context, model, cacheDir, profiling, gridWidth)
            // Hybrid load: QNN partitions on NPU, refused nodes on CPU.
            // Only a plain-CPU session (finalization failed even hybrid)
            // refuses a large graph by name — seconds per correction on
            // CPU (284 MB measured on device). "Híbrido NPU+CPU" contains
            // "CPU", so the check is on the plain-CPU label prefix; the
            // zero-QNN-node case is refused after the first run, when
            // profiling proves it. Small models may fall back, named.
            if (engine.backend.startsWith("CPU") && model.length() > 64L * 1024 * 1024) {
              engine.close()
              throw NeuralUnavailable(
                "O modelo importado é grande (${model.length() / (1024 * 1024)} MB) e " +
                  "a NPU não aceitou o grafo, nem no modo híbrido NPU+CPU — na CPU ele " +
                  "levaria segundos por correção. Use um modelo embutido ou um .onnx menor."
              )
            }
            engine
          }
          prefs.neuralDllPath.isNotBlank() && File(prefs.neuralDllPath).isFile ->
            throw NeuralUnavailable(
              "DLL do DLSS 5 reconhecida e guardada (${prefs.neuralDllInfo}), mas a conversão " +
                "para execução ainda não está ligada — use um modelo embutido ou importe um .onnx."
            )
          prefs.neuralModelPath.isNotBlank() && model.isFile ->
            throw NeuralUnavailable(
              "Bundle importado, mas o runtime direto de bundle ainda não está ligado — " +
                "use um modelo embutido ou importe um .onnx."
            )
          else -> throw NeuralUnavailable(
            "Nenhum modelo importado — importe um .onnx em Configurações → Gráficos " +
              "ou escolha um modelo embutido."
          )
        }
      }
    }
  }
}
