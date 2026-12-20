package com.rfandango.haku_x.data

import ai.onnxruntime.NodeInfo
import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import ai.onnxruntime.platform.Fp16Conversions
import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import java.io.File
import java.nio.ByteBuffer
import java.nio.FloatBuffer
import java.nio.IntBuffer
import java.nio.LongBuffer
import java.util.concurrent.Executors
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Per-stage cost of one correction, logged so the next device log decides
 * where the milliseconds go instead of guessing: pre (capture bitmap ->
 * input tensors), inference (session.run), post (output -> overlay
 * bitmap). Capture and composition are measured by the overlay.
 */
data class NeuralStageTimes(
  val preMs: Double = 0.0,
  val inferenceMs: Double = 0.0,
  val postMs: Double = 0.0,
) {
  operator fun plus(other: NeuralStageTimes) = NeuralStageTimes(
    preMs + other.preMs, inferenceMs + other.inferenceMs, postMs + other.postMs,
  )

  fun label(): String =
    "pré=${"%.1f".format(preMs)} inferência=${"%.1f".format(inferenceMs)} " +
      "pós=${"%.1f".format(postMs)}"
}

/**
 * Neural rendering prototype (DLSS-5-style relighting, bring your own model).
 *
 * Embedded free models live in NeuralEmbedded.kt; this file holds the
 * imported-model engine, benchmark and overlay. For an imported ONNX model
 * two input
 * contracts are accepted, both float32, batch 1, static shape:
 *
 *  - 3 channels: the frame as RGB 0..1 (NCHW or NHWC);
 *  - 16 channels: the DLSS neural-rendering lane layout documented by the
 *    open HexEn/OpenDLSS-NR projects (noise, constant, centered proxy,
 *    reprojected history, conditioning scalars).
 *
 * Output is 3 channels (enhanced RGB 0..1) or 4 channels (RGB residual +
 * temporal-blend logit, composed exactly as those projects document:
 * neural = clamp(proxy + rgb/4), then lerp toward history by sigmoid).
 *
 * Graphs may declare auxiliary inputs beside the image (noise, history,
 * mask, conditioning scalars): every declared input is enumerated,
 * classified by name and fed deterministically in its declared dtype
 * (float32/float16/int64/int32/bool). An auxiliary we cannot feed
 * refuses the model at import, naming the input in PT-BR.
 *
 * Feeder defaults follow the input contract documented by HexEn
 * (Wildbiftek, MIT — see assets/neural/NOTICES.txt): gaussian noise
 * sigma 1 from a fixed seed (stable field, same every frame), masks
 * off at -1, style 0, tone 1, structure 1, and history duplicating
 * the current frame duplicated (T0) until reprojected history exists.
 *
 * Inference runs off the game thread on the Hexagon NPU through ONNX
 * Runtime's QNN execution provider, with an explicit CPU fallback that is
 * always named in the status/log — never silent. The result is composited
 * as a translucent overlay above the game surface and below the touch
 * controls, so any failure simply leaves the normal picture untouched:
 * no black screen, no freeze, no change at all when the option is off.
 */
object NeuralMath {
  data class Contract(
    val inChannels: Int,
    val outChannels: Int,
    val width: Int,
    val height: Int,
    val nhwc: Boolean,
    val auxNames: List<String> = emptyList(),
  ) {
    val label: String
      get() = "${width}×$height · entrada $inChannels canais · saída $outChannels canais" +
        if (auxNames.isEmpty()) "" else " · auxiliares: ${auxNames.joinToString(", ")}"
  }

  /**
   * Parses [1,C,H,W] or [1,H,W,C] shapes; null when the contract is not
   * ours. Dynamic spatial dims (-1) resolve to the chosen grid
   * ([fallbackWidth]×[fallbackHeight]); dynamic batch resolves to 1.
   */
  fun contract(
    input: LongArray,
    output: LongArray,
    fallbackWidth: Int = 384,
    fallbackHeight: Int = 216,
  ): Contract? {
    if (input.size != 4 || output.size != 4) return null
    if (input[0] != 1L && input[0] != -1L) return null
    if (output[0] != 1L && output[0] != -1L) return null
    val inC: Long
    var h: Long
    var w: Long
    val nhwc: Boolean
    when {
      input[1] == 3L || input[1] == 16L -> { inC = input[1]; h = input[2]; w = input[3]; nhwc = false }
      input[3] == 3L || input[3] == 16L -> { inC = input[3]; h = input[1]; w = input[2]; nhwc = true }
      else -> return null
    }
    if (h == -1L) h = fallbackHeight.toLong()
    if (w == -1L) w = fallbackWidth.toLong()
    if (h !in 64..1024 || w !in 64..1024) return null
    val outC = if (nhwc) output[3] else output[1]
    var outH = if (nhwc) output[1] else output[2]
    var outW = if (nhwc) output[2] else output[3]
    if (outH == -1L) outH = h
    if (outW == -1L) outW = w
    if (outC != 3L && outC != 4L) return null
    if (outH != h || outW != w) return null
    return Contract(inC.toInt(), outC.toInt(), w.toInt(), h.toInt(), nhwc)
  }

  /** What an auxiliary (non-image) graph input is fed with. */
  enum class AuxKind(val label: String) {
    NOISE("ruído"),
    HISTORY("histórico"),
    MASK("máscara desligada"),
    SCALAR("condicionamento"),
  }

  enum class AuxLayout { NCHW, NHWC, PLANAR, VECTOR, SCALAR }

  /** One recognised auxiliary input, shape already resolved. */
  data class AuxSpec(
    val name: String,
    val kind: AuxKind,
    val shape: List<Long>,
    val layout: AuxLayout,
    val channels: Int,
    val width: Int,
    val height: Int,
    val scalar: Float = 0f,
  ) {
    val label: String get() = "$name (${kind.label})"
    val elementCount: Int get() = shape.fold(1L) { acc, dim -> acc * dim }.toInt()
  }

  /**
   * Classifies an auxiliary input by name (EN/PT synonyms). Null means
   * unknown: the caller refuses the model naming the input, instead of
   * feeding a guess into a graph we do not understand. Scalar defaults
   * are the neutral values documented in NEURAL-AUX-REPORT.md.
   */
  fun classifyAux(name: String): Pair<AuxKind, Float>? {
    val n = name.lowercase()
    fun has(vararg tokens: String) = tokens.any { n.contains(it) }
    return when {
      has("noise", "ruido", "ruído", "random", "aleatorio", "aleatório", "gaussian", "gaussiano") ->
        AuxKind.NOISE to 0f
      has(
        "history", "historico", "histórico", "previous", "prev_frame", "prevframe",
        "temporal", "reproject", "frame_anterior", "quadro_anterior",
      ) -> AuxKind.HISTORY to 0f
      // HexEn contract: skin/auto masks are OFF at -1 (not 0, not 1).
      has("mask", "mascara", "máscara", "skin", "pele") -> AuxKind.MASK to 0f
      has("intensity", "intensidade", "strength", "forca", "força", "amount", "alpha") ->
        AuxKind.SCALAR to 1f
      has("exposure", "exposicao", "exposição", "gamma", "saturation", "saturacao", "saturação",
        "contrast", "contraste") -> AuxKind.SCALAR to 1f
      // HexEn conditioning defaults: style 0, tone 1, structure 1,
      // constant lane 1, spare 0, noise seed 3108.
      has("tone", "tom", "structure", "estrutura", "constant", "constante") ->
        AuxKind.SCALAR to 1f
      has("seed", "semente") -> AuxKind.SCALAR to NOISE_SEED.toFloat()
      has("spare", "reserva") -> AuxKind.SCALAR to 0f
      has(
        "style", "estilo", "detail", "detalhe",
        "blend", "mix", "mistura", "temperature", "temperatura",
        "brightness", "brilho", "conditioning", "condicionamento", "scalar", "escalar",
        "params", "parametros", "parâmetros", "timestep", "step", "time", "tempo",
        "frame_index",
      ) -> AuxKind.SCALAR to 0f
      else -> null
    }
  }

  /**
   * Resolves an auxiliary shape against the contract grid. Dynamic batch
   * becomes 1 and dynamic spatial dims become the contract size; a
   * dynamic channel/vector length cannot be guessed and returns null.
   */
  fun resolveAux(
    name: String,
    shape: LongArray,
    contract: Contract,
  ): AuxSpec? {
    val (kind, scalar) = classifyAux(name) ?: return null
    val dims = shape.toList()
    fun spatial(dim: Long, fallback: Int): Int? = when {
      dim == -1L -> fallback
      dim in 1..2048 -> dim.toInt()
      else -> null
    }
    return when (dims.size) {
      0 -> AuxSpec(name, kind, emptyList(), AuxLayout.SCALAR, 1, 1, 1, scalar)
      1 -> {
        val length = dims[0]
        if (length !in 1..4096) null
        else AuxSpec(name, kind, listOf(length), AuxLayout.VECTOR, length.toInt(), 1, 1, scalar)
      }
      2 -> {
        // [1,C] conditioning vector or [H,W] single-channel plane.
        if (dims[0] == 1L && dims[1] in 1..64) {
          AuxSpec(name, kind, dims, AuxLayout.VECTOR, dims[1].toInt(), 1, 1, scalar)
        } else {
          val h = spatial(dims[0], contract.height) ?: return null
          val w = spatial(dims[1], contract.width) ?: return null
          AuxSpec(name, kind, listOf(h.toLong(), w.toLong()), AuxLayout.PLANAR, 1, w, h, scalar)
        }
      }
      3 -> {
        // [C,H,W] when the first dim is a plausible channel count and the
        // spatial dims fit, else [H,W,C].
        val nchw = dims[0] in 1..16 && spatial(dims[1], contract.height) != null &&
          spatial(dims[2], contract.width) != null &&
          !(dims[2] in 1..16 && dims[0] > 16)
        if (nchw) {
          val h = spatial(dims[1], contract.height)!!
          val w = spatial(dims[2], contract.width)!!
          AuxSpec(
            name, kind, listOf(dims[0], h.toLong(), w.toLong()),
            AuxLayout.NCHW, dims[0].toInt(), w, h, scalar,
          )
        } else if (dims[2] in 1..16) {
          val h = spatial(dims[0], contract.height) ?: return null
          val w = spatial(dims[1], contract.width) ?: return null
          AuxSpec(
            name, kind, listOf(h.toLong(), w.toLong(), dims[2]),
            AuxLayout.NHWC, dims[2].toInt(), w, h, scalar,
          )
        } else null
      }
      4 -> {
        if (dims[0] != 1L && dims[0] != -1L) return null
        when {
          dims[1] in 1..16 -> {
            val h = spatial(dims[2], contract.height) ?: return null
            val w = spatial(dims[3], contract.width) ?: return null
            AuxSpec(
              name, kind, listOf(1L, dims[1], h.toLong(), w.toLong()),
              AuxLayout.NCHW, dims[1].toInt(), w, h, scalar,
            )
          }
          dims[3] in 1..16 -> {
            val h = spatial(dims[1], contract.height) ?: return null
            val w = spatial(dims[2], contract.width) ?: return null
            AuxSpec(
              name, kind, listOf(1L, h.toLong(), w.toLong(), dims[3]),
              AuxLayout.NHWC, dims[3].toInt(), w, h, scalar,
            )
          }
          else -> null
        }
      }
      else -> null
    }
  }

  /**
   * Values for one auxiliary input, in tensor layout. [proxy] and
   * [history] are interleaved RGB 0..1 at contract size; the engine
   * passes the current frame duplicated (T0) until reprojected
   * history with confidence exists. Noise is the same stable gaussian field
   * (sigma 1, fixed seed) as the 16-channel lanes: identical every
   * frame, so it cannot flicker.
   */
  fun auxValues(
    spec: AuxSpec,
    proxy: FloatArray,
    history: FloatArray,
    contract: Contract,
  ): FloatArray {
    val values = FloatArray(spec.elementCount)
    fun channelValue(kind: AuxKind, channel: Int, x: Int, y: Int): Float = when (kind) {
      AuxKind.NOISE -> noise(x, y, channel)
      AuxKind.MASK -> -1f
      AuxKind.SCALAR -> spec.scalar
      AuxKind.HISTORY -> {
        val sx = (x * contract.width / max(1, spec.width)).coerceIn(0, contract.width - 1)
        val sy = (y * contract.height / max(1, spec.height)).coerceIn(0, contract.height - 1)
        val p = (sy * contract.width + sx) * 3
        when {
          spec.channels == 1 ->
            0.2126f * history[p] + 0.7152f * history[p + 1] + 0.0722f * history[p + 2]
          channel < 3 -> history[p + channel]
          channel == 3 -> 1f
          else -> 0f
        }
      }
    }
    when (spec.layout) {
      AuxLayout.SCALAR -> values[0] = channelValue(spec.kind, 0, 0, 0)
      AuxLayout.VECTOR -> for (i in values.indices) {
        values[i] = if (spec.kind == AuxKind.NOISE) noise(i, 0, 0)
          else channelValue(spec.kind, i, 0, 0)
      }
      AuxLayout.PLANAR -> for (y in 0 until spec.height) for (x in 0 until spec.width) {
        values[y * spec.width + x] = channelValue(spec.kind, 0, x, y)
      }
      AuxLayout.NCHW -> {
        val plane = spec.width * spec.height
        for (c in 0 until spec.channels) for (y in 0 until spec.height) {
          for (x in 0 until spec.width) {
            values[c * plane + y * spec.width + x] =
              channelValue(spec.kind, c, x, y)
          }
        }
      }
      AuxLayout.NHWC -> for (y in 0 until spec.height) for (x in 0 until spec.width) {
        for (c in 0 until spec.channels) {
          values[(y * spec.width + x) * spec.channels + c] =
            channelValue(spec.kind, c, x, y)
        }
      }
    }
    return values
  }

  /** Short PT-BR error for the screen; the raw ORT text stays in the log. */
  fun ptError(error: Throwable, fallback: String): String {
    val message = error.message ?: return fallback
    val looksPortuguese = message.any { it in "ãõçáéíóúâêôà" } ||
      message.startsWith("O modelo") || message.startsWith("A entrada") ||
      message.startsWith("A saída") || message.startsWith("Formato") ||
      message.startsWith("Entrada auxiliar") || message.startsWith("Nenhum") ||
      message.startsWith("DLL") || message.startsWith("Bundle") ||
      message.contains("precisa da NPU") || message.contains("não")
    return if (looksPortuguese) message else fallback
  }

  /** Fixed noise seed from the HexEn input contract. */
  const val NOISE_SEED = 3108

  /**
   * Stable gaussian noise field value (sigma 1, Box-Muller on a hash of
   * pixel + lane + [NOISE_SEED]). No frame input on purpose: the field
   * is identical every frame, per the HexEn contract — fresh noise per
   * frame reads as grain/flicker in the correction.
   */
  fun noise(x: Int, y: Int, lane: Int): Float {
    var hash = (x * 374761393 + y * 668265263 + NOISE_SEED * 974634211 +
      lane * 1442695041).toLong()
    hash = (hash xor (hash shr 13)) * 1274126177L
    val u1 = ((hash ushr 8) and 0xFFFF) / 65536.0 + 1e-6
    val u2 = ((hash ushr 24) and 0xFFFF) / 65536.0
    return (sqrt(-2.0 * ln(u1)) * kotlin.math.cos(2.0 * Math.PI * u2)).toFloat()
  }

  /**
   * The 16-lane input tensor, in the order documented by HexEn
   * (MIT): noise 0-2 (sigma 1, stable), constant 3 = 1, current RGB
   * 4-6 as (x-0.5)/8, history RGB 7-9 on the same scale (current
   * frame duplicated when no previous result exists), style 10 = 0,
   * tone 11 = 1, structure 12 = 1, masks 13-14 = -1 (off), spare
   * 15 = 0. [proxy]/[history] are interleaved RGB 0..1.
   */
  fun lanes16(
    proxy: FloatArray,
    history: FloatArray,
    width: Int,
    height: Int,
    nhwc: Boolean,
  ): FloatArray {
    val hist = if (history.size == proxy.size) history else proxy
    val values = FloatArray(16 * width * height)
    fun put(channel: Int, x: Int, y: Int, value: Float) {
      val index = if (nhwc) (y * width + x) * 16 + channel
        else channel * width * height + y * width + x
      values[index] = value
    }
    for (y in 0 until height) {
      for (x in 0 until width) {
        val p = y * width + x
        for (lane in 0..2) put(lane, x, y, noise(x, y, lane))
        put(3, x, y, 1f)
        for (c in 0..2) put(4 + c, x, y, (proxy[p * 3 + c] - 0.5f) / 8f)
        for (c in 0..2) put(7 + c, x, y, (hist[p * 3 + c] - 0.5f) / 8f)
        put(10, x, y, 0f) // style
        put(11, x, y, 1f) // tone
        put(12, x, y, 1f) // structure
        put(13, x, y, -1f) // skin mask off
        put(14, x, y, -1f) // auto mask off
        put(15, x, y, 0f) // spare
      }
    }
    return values
  }

  /**
   * Composes the enhanced frame from a 4-channel residual+logit output.
   * [proxy] and [history] are interleaved RGB 0..1, [out] is interleaved
   * RGBA residual/logit. Returns interleaved RGB 0..1.
   */
  fun composeResidual(proxy: FloatArray, history: FloatArray, out: FloatArray): FloatArray {
    val pixels = proxy.size / 3
    val result = FloatArray(proxy.size)
    for (p in 0 until pixels) {
      val logit = out[p * 4 + 3]
      val weight = (1.0 / (1.0 + exp(-logit.toDouble()))).toFloat().coerceIn(0f, 1f)
      for (c in 0..2) {
        val neural = (proxy[p * 3 + c] + out[p * 4 + c] / 4f).coerceIn(0f, 1f)
        result[p * 3 + c] = neural + (history[p * 3 + c] - neural) * weight
      }
    }
    return result
  }

  /**
   * Capture width for the overlay/benchmark. Light/colour is a pointwise
   * colour correction baked into a cube, so it captures wider than the
   * neural grid (up to 960px): at grid size the corrected image stretched
   * over the screen read as visible colour cells ("todo pixelado",
   * device test 2026-12-20). Detail/combined/imported reduce to their
   * bucket/contract anyway, so they capture at grid size.
   */
  fun captureWidth(choice: NeuralModelChoice, gridWidth: Int): Int =
    if (choice == NeuralModelChoice.LUZ_COR) {
      maxOf(gridWidth, minOf(960, gridWidth * 3))
    } else {
      gridWidth
    }

  /**
   * A correction that comes back (near-)black from a non-black capture
   * is a broken model/graph, never an effect: blending it in by alpha
   * just darkens the screen as intensity rises (device log 2026-12-20:
   * detail overlay mean 0.000 from capture mean 0.115). The overlay
   * refuses it by name instead of showing it.
   */
  fun blackOverlay(captureMean: Float, overlayMean: Float): Boolean =
    captureMean > 0.03f && overlayMean < 0.005f

  /** Next grid width under sustained load, or -1 to disable, or same to keep. */
  fun adaptiveGrid(currentWidth: Int, medianMs: Double): Int = when {
    medianMs > 80.0 -> -1
    medianMs > 40.0 && currentWidth > 320 -> when (currentWidth) {
      640 -> 512
      512 -> 384
      else -> 320
    }
    else -> currentWidth
  }

  fun median(values: List<Double>): Double {
    if (values.isEmpty()) return 0.0
    val sorted = values.sorted()
    return sorted[sorted.size / 2]
  }

  /**
   * QNN context-cache file name: keyed by model hash + grid + mode, so a
   * replaced model or a different grid/mode never reuses a stale context.
   */
  fun contextCacheName(modelSha256: String, gridWidth: Int, hybrid: Boolean): String =
    "${modelSha256.take(16)}-g$gridWidth-${if (hybrid) "hibrido" else "estrito"}.ctx.onnx"

  /**
   * Final EP options for the imported hybrid session (device evidence
   * 2026-12-20: finalization modes 0 and 1 both failed with QNN 1002
   * even with the refused nodes on CPU, so an accepted partition does
   * not finalize). Mode 3 gives the HTP compiler the longest
   * preparation / most optimal graph (TCM tiling included) and
   * vtcm_mb=8 requests the documented VTCM ceiling. Embedded strict
   * sessions get no extra options: they already finalize and run.
   */
  fun hybridFinalizeOptions(hybrid: Boolean): Map<String, String> =
    if (hybrid) linkedMapOf(
      "htp_graph_finalization_optimization_mode" to "3",
      "vtcm_mb" to "8",
    ) else emptyMap()

  /**
   * Context-cache gate: embedded sessions always may cache; the hybrid
   * imported session may only use/generate the context cache after a
   * first successful finalization (marker on disk), so cache generation
   * with 143 partitions is not a variable in the finalize experiment.
   */
  fun contextCacheAllowed(
    hybrid: Boolean,
    hybridFinalized: Boolean,
    cacheGenerationFailed: Boolean = false,
  ): Boolean = !hybrid || (hybridFinalized && !cacheGenerationFailed)

  /** Marker file name recording a successful hybrid finalization. */
  fun finalizedMarkerName(contextCacheName: String): String =
    "$contextCacheName.finalizado"

  /**
   * Marker recording that context generation failed after finalization:
   * the cache stays off for this model+grid instead of paying a failed
   * generation compile plus a no-cache compile on every opening.
   */
  fun cacheFailedMarkerName(contextCacheName: String): String =
    "$contextCacheName.sem-cache"

  /**
   * Full internal error text (class + message + cause chain) for the
   * log only. The PT-BR status shown to the user never carries this.
   */
  fun fullErrorText(error: Throwable): String {
    val parts = mutableListOf<String>()
    var current: Throwable? = error
    var depth = 0
    while (current != null && depth < 8) {
      val message = current.message?.takeIf { it.isNotBlank() } ?: "(sem mensagem)"
      parts += "${current.javaClass.name}: $message"
      current = current.cause?.takeIf { it !== current }
      depth++
    }
    return parts.joinToString(" <- causa: ")
  }

  /** Node counts per provider from an ORT profiling JSON text. */
  fun partitionCounts(profilingText: String): Pair<Int, Int> =
    Regex("QNNExecutionProvider").findAll(profilingText).count() to
      Regex("CPUExecutionProvider").findAll(profilingText).count()

  /**
   * Honest hybrid backend label from measured node counts: QNN claiming
   * zero nodes is CPU, never "hybrid".
   */
  fun hybridBackendLabel(qnnNodes: Int, cpuNodes: Int): String = when {
    qnnNodes > 0 && cpuNodes > 0 -> "Híbrido NPU+CPU · nós QNN $qnnNodes / CPU $cpuNodes"
    qnnNodes > 0 -> "NPU · nós QNN $qnnNodes / CPU 0"
    else -> "CPU (sem NPU)"
  }
}

/** One loaded model + session. Not thread-safe: one executor owns it. */
class NeuralEngine private constructor(
  private val env: OrtEnvironment,
  private val loaded: NeuralSessionLoader.Loaded,
  val contract: NeuralMath.Contract,
  private val inputName: String,
  private val inputType: OnnxJavaType,
  private val outputName: String,
  private val auxInputs: List<Pair<NeuralMath.AuxSpec, OnnxJavaType>>,
  private val modelBytes: Long = 0,
) : NeuralProcessor {
  private val session: OrtSession get() = loaded.session

  /**
   * Starts as the loader's label ("Híbrido NPU+CPU"); after the first
   * run it carries the measured node counts from profiling, or becomes
   * "CPU (sem NPU)" when QNN claimed zero nodes.
   */
  override var backend: String = loaded.backend
    private set
  private var partitionMeasured = false
  override val label: String = "Importado (.onnx)"
  override val auxLabel: String
    get() = if (auxInputs.isEmpty()) ""
      else "auxiliares: " + auxInputs.joinToString(", ") { it.first.label }

  data class FrameResult(
    val bitmap: Bitmap,
    val inferenceMs: Double,
    val backend: String,
    val stages: NeuralStageTimes = NeuralStageTimes(),
    /** Extra log detail (capture size, mean gain); never shown on screen. */
    val note: String = "",
  )

  override fun run(source: Bitmap): FrameResult {
    val started = SystemClock.elapsedRealtimeNanos()
    val w = contract.width
    val h = contract.height
    val scaled = if (source.width == w && source.height == h) source
      else Bitmap.createScaledBitmap(source, w, h, true)
    val pixels = IntArray(w * h)
    scaled.getPixels(pixels, 0, w, 0, 0, w, h)
    if (scaled !== source) scaled.recycle()

    val proxy = FloatArray(w * h * 3)
    for (i in pixels.indices) {
      val px = pixels[i]
      proxy[i * 3] = Color.red(px) / 255f
      proxy[i * 3 + 1] = Color.green(px) / 255f
      proxy[i * 3 + 2] = Color.blue(px) / 255f
    }
    // T0 history: without reprojection/confidence, feeding the previous
    // neural result back at 100% risks ghosting/feedback (HexEn keeps
    // real history opt-in). Duplicate the current frame instead.
    val hist = proxy

    // 3 channels: RGB 0..1 direct, no centering. 16 channels: the
    // HexEn lane contract (see NeuralMath.lanes16), history = T0.
    val inputValues = if (contract.inChannels == 3) {
      val values = FloatArray(3 * w * h)
      for (p in 0 until w * h) {
        for (c in 0..2) {
          val index = if (contract.nhwc) p * 3 + c else c * w * h + p
          values[index] = proxy[p * 3 + c]
        }
      }
      values
    } else {
      NeuralMath.lanes16(proxy, hist, w, h, contract.nhwc)
    }
    val input = FloatBuffer.wrap(inputValues)

    val shape = if (contract.nhwc) longArrayOf(1, h.toLong(), w.toLong(), contract.inChannels.toLong())
      else longArrayOf(1, contract.inChannels.toLong(), h.toLong(), w.toLong())
    val enhanced: FloatArray
    val tensors = mutableListOf<OnnxTensor>()
    var inferenceMs = 0.0
    var preMs = 0.0
    try {
      val feeds = mutableMapOf<String, OnnxTensor>()
      feeds[inputName] = createTensor(input, shape, inputType).also { tensors += it }
      // Every other declared input is fed deterministically (noise,
      // history, mask, conditioning scalar) — a graph that asks for
      // `noise` must never die with a raw "Missing Input" again.
      for ((spec, type) in auxInputs) {
        val values = NeuralMath.auxValues(spec, proxy, hist, contract)
        feeds[spec.name] = createTensor(
          FloatBuffer.wrap(values), spec.shape.toLongArray(), type,
        ).also { tensors += it }
      }
      val inferenceStarted = SystemClock.elapsedRealtimeNanos()
      preMs = (inferenceStarted - started) / 1_000_000.0
      session.run(feeds).use { result ->
        inferenceMs = (SystemClock.elapsedRealtimeNanos() - inferenceStarted) / 1_000_000.0
        val outTensor = result.get(outputName).orElse(null) as? OnnxTensor
          ?: result.get(0) as? OnnxTensor
          ?: throw IllegalStateException("A saída do modelo não é um tensor.")
        val outBuffer = outTensor.floatBuffer
        val out = FloatArray(contract.outChannels * w * h)
        outBuffer.rewind()
        outBuffer.get(out)
        // Deinterleave to per-pixel RGB(A) for composition.
        val perPixel = FloatArray(contract.outChannels * w * h)
        for (p in 0 until w * h) {
          for (c in 0 until contract.outChannels) {
            perPixel[p * contract.outChannels + c] =
              if (contract.nhwc) out[p * contract.outChannels + c] else out[c * w * h + p]
          }
        }
        enhanced = if (contract.outChannels == 4) {
          NeuralMath.composeResidual(proxy, hist, perPixel)
        } else {
          FloatArray(proxy.size) { perPixel[it].coerceIn(0f, 1f) }
        }
      }
    } catch (error: Throwable) {
      Log.e(TAG, "NEURAL erro de execucao do modelo importado: ${error.message}", error)
      throw IllegalStateException(
        NeuralMath.ptError(
          error,
          "O modelo importado falhou ao executar neste aparelho — " +
            "a imagem normal foi mantida e o detalhe ficou no log.",
        )
      )
    } finally {
      tensors.forEach { runCatching { it.close() } }
    }

    val outPixels = IntArray(w * h)
    for (i in outPixels.indices) {
      outPixels[i] = Color.rgb(
        (enhanced[i * 3] * 255f).toInt().coerceIn(0, 255),
        (enhanced[i * 3 + 1] * 255f).toInt().coerceIn(0, 255),
        (enhanced[i * 3 + 2] * 255f).toInt().coerceIn(0, 255),
      )
    }
    val bitmap = Bitmap.createBitmap(outPixels, w, h, Bitmap.Config.ARGB_8888)
    val ms = (SystemClock.elapsedRealtimeNanos() - started) / 1_000_000.0
    measurePartitionOnce(bitmap)
    return FrameResult(
      bitmap, ms, backend,
      NeuralStageTimes(preMs, inferenceMs, ms - preMs - inferenceMs),
    )
  }

  /**
   * After the first hybrid run, reads node counts from profiling and
   * names the backend honestly. QNN claiming zero nodes on a large
   * model keeps the named refusal instead of seconds-per-correction CPU.
   */
  private fun measurePartitionOnce(resultBitmap: Bitmap) {
    if (partitionMeasured || !loaded.hybrid) return
    partitionMeasured = true
    val path = runCatching { session.endProfiling() }.getOrNull()
    val (qnn, cpu) = if (path == null) 0 to 0 else runCatching {
      val file = File(path)
      val counts = NeuralMath.partitionCounts(file.readText())
      runCatching { file.delete() }
      counts
    }.getOrDefault(0 to 0)
    if (qnn + cpu == 0) {
      // Profiling gave no counts: say so instead of claiming measured.
      backend = "Híbrido NPU+CPU (contagem de nós indisponível)"
      Log.w(TAG, "NEURAL particao sem contagem do profiling")
      return
    }
    backend = NeuralMath.hybridBackendLabel(qnn, cpu)
    Log.i(TAG, "NEURAL particao medida backend=$backend")
    // Only measured QNN nodes prove the hybrid graph finalized on the
    // NPU; session creation alone can succeed with zero QNN nodes.
    if (qnn > 0) NeuralSessionLoader.confirmHybridFinalized(loaded, qnn)
    if (qnn == 0 && modelBytes > 64L * 1024 * 1024) {
      resultBitmap.recycle()
      throw NeuralUnavailable(
        "O modelo importado é grande (${modelBytes / (1024 * 1024)} MB) e a NPU não " +
          "aceitou nenhum nó dele, nem no modo híbrido NPU+CPU — na CPU ele levaria " +
          "segundos por correção. Use um modelo embutido ou um .onnx menor."
      )
    }
  }

  /** Tensor in the dtype the graph declared, from float values. */
  private fun createTensor(
    values: FloatBuffer,
    shape: LongArray,
    type: OnnxJavaType,
  ): OnnxTensor {
    values.rewind()
    return when (type) {
      OnnxJavaType.FLOAT -> OnnxTensor.createTensor(env, values, shape)
      OnnxJavaType.FLOAT16 -> OnnxTensor.createTensor(
        env, Fp16Conversions.convertFloatBufferToFp16Buffer(values), shape,
        OnnxJavaType.FLOAT16,
      )
      OnnxJavaType.INT64 -> {
        val longs = LongBuffer.allocate(values.remaining())
        while (values.hasRemaining()) longs.put(values.get().toLong())
        longs.rewind()
        OnnxTensor.createTensor(env, longs, shape)
      }
      OnnxJavaType.INT32 -> {
        val ints = IntBuffer.allocate(values.remaining())
        while (values.hasRemaining()) ints.put(values.get().toInt())
        ints.rewind()
        OnnxTensor.createTensor(env, ints, shape)
      }
      OnnxJavaType.BOOL -> {
        val bytes = ByteBuffer.allocate(values.remaining())
        while (values.hasRemaining()) bytes.put(if (values.get() != 0f) 1 else 0)
        bytes.rewind()
        OnnxTensor.createTensor(env, bytes, shape, OnnxJavaType.BOOL)
      }
      else -> throw IllegalStateException(
        "Tipo de entrada não suportado no modelo importado: $type."
      )
    }
  }

  override fun endProfiling(): String? = runCatching { session.endProfiling() }.getOrNull()

  override fun close() = loaded.close()

  companion object {
    private const val TAG = "HakuXNeural"

    private data class Parsed(
      val contract: NeuralMath.Contract,
      val inputName: String,
      val inputType: OnnxJavaType,
      val outputName: String,
      val auxInputs: List<Pair<NeuralMath.AuxSpec, OnnxJavaType>>,
    )

    private val supportedTypes = setOf(
      OnnxJavaType.FLOAT, OnnxJavaType.FLOAT16, OnnxJavaType.INT64,
      OnnxJavaType.INT32, OnnxJavaType.BOOL,
    )

    /**
     * Enumerates EVERY declared input: the image input (3/16 channels)
     * plus each auxiliary (noise, history, mask, conditioning scalar),
     * classified and shape-resolved by [NeuralMath.resolveAux]. An
     * auxiliary we cannot feed refuses the model here, naming the input
     * in PT-BR — never a raw ORT "Missing Input" at benchmark time.
     */
    private fun contractOf(session: OrtSession, gridWidth: Int): Parsed {
      val inputs = session.inputInfo.entries.map { entry ->
        val info = (entry.value as NodeInfo).info as? TensorInfo
          ?: throw IllegalStateException(
            "A entrada \"${entry.key}\" do modelo não é um tensor."
          )
        entry.key to info
      }
      if (inputs.isEmpty()) throw IllegalStateException("O modelo não declara entrada.")
      val outputs = session.outputInfo.entries.map { entry ->
        val info = (entry.value as NodeInfo).info as? TensorInfo
          ?: throw IllegalStateException(
            "A saída \"${entry.key}\" do modelo não é um tensor."
          )
        entry.key to info
      }
      if (outputs.isEmpty()) throw IllegalStateException("O modelo não declara saída.")

      val fallbackH = max(64, gridWidth * 9 / 16)
      // Image input: the one matching the 3/16-channel contract against
      // some output; prefer names that say image/input/frame/color.
      var chosen: Triple<String, TensorInfo, NeuralMath.Contract>? = null
      var chosenOutput: String? = null
      var chosenScore = -1
      for ((inName, inInfo) in inputs) {
        if (inInfo.type != OnnxJavaType.FLOAT && inInfo.type != OnnxJavaType.FLOAT16) continue
        for ((outName, outInfo) in outputs) {
          if (outInfo.type != OnnxJavaType.FLOAT && outInfo.type != OnnxJavaType.FLOAT16) continue
          val contract = NeuralMath.contract(inInfo.shape, outInfo.shape, gridWidth, fallbackH)
            ?: continue
          val lower = inName.lowercase()
          var score = 0
          if (listOf("image", "imagem", "input", "frame", "quadro", "color", "cor", "proxy", "rgb")
              .any { lower.contains(it) }) score += 2
          if (contract.inChannels == 3) score += 1
          if (score > chosenScore) {
            chosenScore = score
            chosen = Triple(inName, inInfo, contract)
            chosenOutput = outName
          }
        }
      }
      val (inputName, inputInfo, baseContract) = chosen ?: throw IllegalStateException(
        "Formato não suportado: entradas " +
          inputs.joinToString(", ") { "${it.first} ${it.second.shape.contentToString()}" } +
          " → saídas " +
          outputs.joinToString(", ") { "${it.first} ${it.second.shape.contentToString()}" } +
          ". Esperado imagem [1,3,H,W], [1,16,H,W] ou NHWC equivalente, " +
          "saída de 3 ou 4 canais no mesmo tamanho."
      )

      val auxInputs = mutableListOf<Pair<NeuralMath.AuxSpec, OnnxJavaType>>()
      for ((name, info) in inputs) {
        if (name == inputName) continue
        if (info.type !in supportedTypes) {
          throw IllegalStateException(
            "Entrada auxiliar \"$name\" usa o tipo ${info.type}, que o HakuX ainda " +
              "não alimenta (suportados: float32, float16, int64, int32 e bool)."
          )
        }
        val spec = NeuralMath.resolveAux(name, info.shape, baseContract)
          ?: throw IllegalStateException(
            "Entrada auxiliar \"$name\" (${info.shape.contentToString()}) não reconhecida: " +
              "o HakuX alimenta ruído (noise), histórico, máscara e escalares de " +
              "condicionamento conhecidos; esta entrada não se encaixa e o modelo foi recusado."
          )
        auxInputs += spec to info.type
      }
      val contract = baseContract.copy(auxNames = auxInputs.map { it.first.name })
      Log.i(
        TAG,
        "NEURAL entradas do modelo: imagem=$inputName ${inputInfo.shape.contentToString()} " +
          "auxiliares=${auxInputs.joinToString(", ") { "${it.first.name}:${it.second}:${it.first.shape}" }}",
      )
      return Parsed(contract, inputName, inputInfo.type, chosenOutput!!, auxInputs)
    }

    /**
     * Loads [model] hybrid: QNN partitions on the Hexagon NPU, nodes the
     * HTP refuses on CPU, named "Híbrido NPU+CPU" with measured counts.
     * If finalization still fails the loader falls back to a plain CPU
     * session and the caller refuses large models by name.
     */
    fun load(
      context: android.content.Context,
      model: File,
      cacheDir: File,
      profiling: Boolean = false,
      gridWidth: Int = 320,
    ): NeuralEngine {
      val env = OrtEnvironment.getEnvironment()
      val loaded = try {
        NeuralSessionLoader.load(
          context, model, cacheDir, profiling, hybrid = true, gridWidth,
          allowCpuFallback = model.length() <= 64L * 1024 * 1024,
        )
      } catch (error: Throwable) {
        Log.e(TAG, "NEURAL falha ao abrir o modelo importado: ${error.message}", error)
        throw IllegalStateException(
          NeuralMath.ptError(
            error,
            "Não foi possível abrir o modelo importado neste aparelho — o detalhe ficou no log.",
          )
        )
      }
      try {
        val parsed = contractOf(loaded.session, gridWidth)
        Log.i(
          TAG,
          "NEURAL modelo importado backend=${loaded.backend} contrato=${parsed.contract.label}",
        )
        return NeuralEngine(
          env, loaded, parsed.contract, parsed.inputName, parsed.inputType,
          parsed.outputName, parsed.auxInputs, model.length(),
        )
      } catch (error: Throwable) {
        loaded.close()
        throw error
      }
    }

    /** Contract check without keeping a session (import validation). */
    fun probe(context: android.content.Context, model: File, cacheDir: File): NeuralMath.Contract {
      val engine = load(context, model, cacheDir, gridWidth = AppPrefs(context).neuralGridWidth)
      try {
        return engine.contract
      } finally {
        engine.close()
      }
    }
  }
}

/** Synthetic-frame benchmark: the decisive ms/backend measurement. */
object NeuralBenchmark {
  data class Outcome(val status: String, val medianMs: Double, val backend: String)

  /** Benchmarks the currently selected model (embedded or imported). */
  fun run(context: android.content.Context, choice: NeuralModelChoice, gridWidth: Int): Outcome {
    val processor = NeuralProcessors.create(context, choice, gridWidth, profiling = true)
    try {
      // Same capture width as the game overlay, so the measured ms is
      // the real correction cost (light/colour captures wider).
      val w = NeuralMath.captureWidth(choice, gridWidth)
      val h = max(64, w * 9 / 16)
      val frame = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
      val pixels = IntArray(w * h)
      for (y in 0 until h) {
        for (x in 0 until w) {
          pixels[y * w + x] = Color.rgb(x * 255 / max(1, w - 1), y * 255 / max(1, h - 1), 128)
        }
      }
      frame.setPixels(pixels, 0, w, 0, 0, w, h)
      val times = mutableListOf<Double>()
      var lastStages = NeuralStageTimes()
      // Same feeder as the game path (auxiliary inputs included). A model
      // that takes seconds per correction is measured once, not six times.
      for (index in 0 until 6) {
        val result = processor.run(frame)
        lastStages = result.stages
        result.bitmap.recycle()
        if (index > 0) {
          times += result.inferenceMs // first run is warmup/compile
          if (result.inferenceMs > 2000.0) break
        }
      }
      frame.recycle()
      val median = NeuralMath.median(times)
      var partition = ""
      // Hybrid imported sessions already consumed profiling after the
      // first run and carry the counts in the backend label; embedded
      // sessions report them here.
      if (!processor.backend.contains("nós QNN")) {
        processor.endProfiling()?.let { path ->
          runCatching {
            val file = File(path)
            val (qnn, cpu) = NeuralMath.partitionCounts(file.readText())
            runCatching { file.delete() }
            if (qnn + cpu > 0) partition = " \u00b7 n\u00f3s QNN $qnn / CPU $cpu"
          }
        }
      }
      val verdict = if (median > 80.0) " \u00b7 lento demais para jogar" else ""
      val aux = if (processor.auxLabel.isBlank()) "" else " \u00b7 ${processor.auxLabel}"
      val gridLabel = if (w != gridWidth) "grade ${gridWidth}px \u00b7 captura ${w}px"
        else "grade ${w}px"
      val status = "Benchmark ${processor.label}: ${"%.1f".format(median)} ms/quadro \u00b7 " +
        "${processor.backend} \u00b7 $gridLabel$aux$partition$verdict"
      Log.i(
        "HakuXNeural",
        "NEURAL $status tempos=${times.joinToString { "%.1f".format(it) }} " +
          "estágios(ms) ${lastStages.label()}",
      )
      return Outcome(status, median, processor.backend)
    } finally {
      processor.close()
    }
  }
}

/**
 * Async overlay compositor: captures the game surface at neural-grid size,
 * runs inference on a single background thread and blends the result over
 * the game. Any failure removes the overlay and leaves the game untouched.
 */
class NeuralOverlay(
  private val activity: Activity,
  private val surface: () -> SurfaceView?,
  private val layout: () -> ViewGroup?,
  private var intensityPercent: Int,
  private var gridWidth: Int,
  private val performanceMode: Boolean,
  private val choice: NeuralModelChoice,
) {
  private val handler = Handler(Looper.getMainLooper())
  private val executor = Executors.newSingleThreadExecutor { r -> Thread(r, "hakux-neural") }
  @Volatile private var running = false
  private var engine: NeuralProcessor? = null
  // Light/colour captures wider than the grid (pointwise cube lookup);
  // stepped down before the hard ceiling disables the feature.
  private var captureWidth = NeuralMath.captureWidth(choice, gridWidth)
  private var view: ImageView? = null
  private var shown: Bitmap? = null
  private val times = ArrayDeque<Double>()
  private var completions = 0
  private var windowStart = 0L
  private var lastStatusAt = 0L
  @Volatile private var lastComposeMs = 0.0

  /** Live intensity from the quick menu: only the blend alpha changes. */
  fun setIntensity(percent: Int) {
    intensityPercent = percent.coerceIn(0, 100)
    handler.post { view?.alpha = intensityPercent / 100f }
  }

  fun start() {
    running = true
    windowStart = SystemClock.elapsedRealtime()
    val overlay = ImageView(activity).apply {
      scaleType = ImageView.ScaleType.FIT_XY
      alpha = intensityPercent.coerceIn(0, 100) / 100f
      isClickable = false
      isFocusable = false
      visibility = View.INVISIBLE
    }
    view = overlay
    layout()?.let { it.addView(overlay, minOf(1, it.childCount), ViewGroup.LayoutParams(
      ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)) }
    executor.execute {
      try {
        val loaded = NeuralProcessors.create(activity, choice, gridWidth)
        engine = loaded
        val aux = if (loaded.auxLabel.isBlank()) "" else " \u00b7 ${loaded.auxLabel}"
        AppPrefs(activity).neuralStatus =
          "Modelo ${loaded.label} carregado \u00b7 ${loaded.backend}$aux \u00b7 intensidade $intensityPercent%"
        Log.i(TAG, "NEURAL modelo carregado escolha=${choice.key} backend=${loaded.backend}")
        handler.post { capture() }
      } catch (error: NeuralUnavailable) {
        val status = error.message ?: "Modelo neural indispon\u00edvel."
        AppPrefs(activity).neuralStatus = status
        Log.w(TAG, "NEURAL $status")
        handler.post {
          view?.visibility = View.INVISIBLE
          running = false
        }
      } catch (error: Throwable) {
        Log.e(TAG, "NEURAL falha ao carregar: ${error.message}", error)
        fail(
          NeuralMath.ptError(
            error,
            "Falha ao carregar o modelo neural neste aparelho — imagem normal mantida.",
          )
        )
      }
    }
  }

  fun stop() {
    running = false
    handler.removeCallbacksAndMessages(null)
    view?.let { v -> layout()?.removeView(v) }
    view = null
    shown?.recycle()
    shown = null
    executor.execute {
      engine?.close()
      engine = null
    }
    executor.shutdown()
  }

  private fun fail(reason: String) {
    Log.e(TAG, "NEURAL fallback: $reason")
    AppPrefs(activity).neuralStatus = "Desligado: $reason"
    handler.post {
      view?.visibility = View.INVISIBLE
      running = false
    }
  }

  private fun capture() {
    if (!running) return
    val surf = surface()
    val eng = engine
    if (surf == null || eng == null || surf.width <= 0 || surf.height <= 0) {
      handler.postDelayed({ capture() }, 250)
      return
    }
    val gridH = max(64, (captureWidth.toFloat() * surf.height / surf.width).toInt() / 2 * 2)
    val frame = Bitmap.createBitmap(captureWidth, gridH, Bitmap.Config.ARGB_8888)
    val captureStarted = SystemClock.elapsedRealtimeNanos()
    try {
      PixelCopy.request(surf, frame, { result ->
        if (!running) {
          frame.recycle()
          return@request
        }
        if (result != PixelCopy.SUCCESS) {
          frame.recycle()
          handler.postDelayed({ capture() }, 100)
          return@request
        }
        val captureMs = (SystemClock.elapsedRealtimeNanos() - captureStarted) / 1_000_000.0
        runCatching { executor.execute { infer(frame, captureMs) } }.onFailure { frame.recycle() }
      }, handler)
    } catch (error: IllegalArgumentException) {
      frame.recycle()
      handler.postDelayed({ capture() }, 250)
    }
  }

  private fun infer(frame: Bitmap, captureMs: Double = 0.0) {
    val eng = engine ?: run { frame.recycle(); return }
    try {
      val captureMean = sampledMean(frame)
      val result = eng.run(frame)
      frame.recycle()
      // Feedback check: capture is the game surface only, so its mean
      // must track the raw game, never the corrected overlay mean.
      // Stage times ride along so the next log shows where ms go:
      // capture (PixelCopy), pre/inference/post (processor), compose
      // (previous overlay swap on the UI thread).
      val overlayMean = sampledMean(result.bitmap)
      Log.i(
        TAG,
        "NEURAL medias captura=${"%.3f".format(captureMean)} " +
          "overlay=${"%.3f".format(overlayMean)} " +
          "estágios(ms) captura=${"%.1f".format(captureMs)} ${result.stages.label()} " +
          "composição=${"%.1f".format(lastComposeMs)} total=${"%.1f".format(result.inferenceMs)}" +
          if (result.note.isBlank()) "" else " ${result.note}",
      )
      // Broken-graph guard: a black correction from a lit capture is
      // refused by name instead of darkening the screen by alpha.
      if (NeuralMath.blackOverlay(captureMean, overlayMean)) {
        result.bitmap.recycle()
        fail(
          "o modelo ${eng.label} devolveu uma imagem preta neste aparelho — " +
            "desligado, imagem normal"
        )
        return
      }
      times.addLast(result.inferenceMs)
      while (times.size > 30) times.removeFirst()
      completions++
      val median = NeuralMath.median(times.toList())
      val now = SystemClock.elapsedRealtime()
      val fps = if (now > windowStart) completions * 1000.0 / (now - windowStart) else 0.0
      if (now - lastStatusAt > 2000) {
        lastStatusAt = now
        val status = "Ativo · ${eng.label} · ${eng.backend} · ${"%.1f".format(median)} ms/quadro · " +
          "${"%.1f".format(fps)} correções/s · grade ${gridWidth}px · intensidade $intensityPercent%"
        AppPrefs(activity).neuralStatus = status
        Log.i(TAG, "NEURAL $status")
      }
      // Hard ceiling: 3 corrections over budget already disable. Waiting
      // for 30 samples at 1779 ms/frame meant ~53 s of stale, posterized
      // overlay on device before any reaction.
      if (times.size >= 3 && median > 80.0) {
        // Wide light/colour capture steps down (960 -> 640 -> grid)
        // before the feature disables itself.
        val stepped = when {
          captureWidth > 640 -> 640
          captureWidth > gridWidth -> gridWidth
          else -> captureWidth
        }
        if (stepped != captureWidth) {
          Log.w(
            TAG,
            "NEURAL captura reduzida $captureWidth -> $stepped " +
              "(mediana ${"%.1f".format(median)} ms)",
          )
          captureWidth = stepped
          times.clear()
        } else {
          result.bitmap.recycle()
          fail(
            "lento demais neste aparelho (${"%.0f".format(median)} ms por correção) — " +
              "desligado, imagem normal"
          )
          return
        }
      }
      if (times.size >= 30) {
        val next = NeuralMath.adaptiveGrid(gridWidth, median)
        if (next == -1) {
          result.bitmap.recycle()
          fail("lento demais neste aparelho — desligado, imagem normal")
          return
        } else if (next != gridWidth) {
          Log.w(TAG, "NEURAL grade reduzida $gridWidth -> $next (mediana ${"%.1f".format(median)} ms)")
          gridWidth = next
          captureWidth = minOf(captureWidth, NeuralMath.captureWidth(choice, gridWidth))
          times.clear()
        }
      }
      handler.post {
        if (!running) {
          result.bitmap.recycle()
          return@post
        }
        val composeStarted = SystemClock.elapsedRealtimeNanos()
        val old = shown
        shown = result.bitmap
        view?.apply {
          setImageBitmap(result.bitmap)
          // Explicit smooth (bilinear) upscale: each correction creates
          // a fresh BitmapDrawable, so the flag is set every time.
          (drawable as? BitmapDrawable)?.setFilterBitmap(true)
          visibility = View.VISIBLE
        }
        old?.recycle()
        lastComposeMs = (SystemClock.elapsedRealtimeNanos() - composeStarted) / 1_000_000.0
        val delay = if (performanceMode) 33L else 16L
        handler.postDelayed({ capture() }, delay)
      }
    } catch (error: Throwable) {
      frame.recycle()
      Log.e(TAG, "NEURAL erro de inferencia: ${error.message}", error)
      fail(
        NeuralMath.ptError(
          error,
          "O modelo neural falhou ao executar — desligado, imagem normal.",
        )
      )
    }
  }

  private fun sampledMean(bitmap: Bitmap): Float {
    val stepX = max(1, bitmap.width / 32)
    val stepY = max(1, bitmap.height / 32)
    var sum = 0f
    var count = 0
    var y = stepY / 2
    while (y < bitmap.height) {
      var x = stepX / 2
      while (x < bitmap.width) {
        val px = bitmap.getPixel(x, y)
        sum += (Color.red(px) + Color.green(px) + Color.blue(px)) / 765f
        count++
        x += stepX
      }
      y += stepY
    }
    return if (count == 0) 0f else sum / count
  }

  companion object {
    private const val TAG = "HakuXNeural"
  }
}
