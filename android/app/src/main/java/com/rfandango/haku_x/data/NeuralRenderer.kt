package com.rfandango.haku_x.data

import ai.onnxruntime.NodeInfo
import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Color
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
import java.nio.FloatBuffer
import java.util.concurrent.Executors
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Neural rendering prototype (DLSS-5-style relighting, bring your own model).
 *
 * The network itself is never bundled with HakuX. The user imports an ONNX
 * model they are entitled to use; this code only runs it. Two input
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
  ) {
    val label: String get() = "${width}×$height · entrada $inChannels canais · saída $outChannels canais"
  }

  /** Parses [1,C,H,W] or [1,H,W,C] shapes; null when the contract is not ours. */
  fun contract(input: LongArray, output: LongArray): Contract? {
    if (input.size != 4 || output.size != 4) return null
    if (input[0] != 1L && input[0] != -1L) return null
    val inC: Long
    val h: Long
    val w: Long
    val nhwc: Boolean
    when {
      input[1] == 3L || input[1] == 16L -> { inC = input[1]; h = input[2]; w = input[3]; nhwc = false }
      input[3] == 3L || input[3] == 16L -> { inC = input[3]; h = input[1]; w = input[2]; nhwc = true }
      else -> return null
    }
    if (h !in 64..1024 || w !in 64..1024) return null
    val outC = if (nhwc) output[3] else output[1]
    val outH = if (nhwc) output[1] else output[2]
    val outW = if (nhwc) output[2] else output[3]
    if (outC != 3L && outC != 4L) return null
    if (outH != h || outW != w) return null
    return Contract(inC.toInt(), outC.toInt(), w.toInt(), h.toInt(), nhwc)
  }

  /** Deterministic gaussian-ish noise lane value for a pixel/frame (Box-Muller on a hash). */
  fun noise(x: Int, y: Int, seed: Int, lane: Int): Float {
    var hash = (x * 374761393 + y * 668265263 + seed * 974634211 + lane * 1442695041).toLong()
    hash = (hash xor (hash shr 13)) * 1274126177L
    val u1 = ((hash ushr 8) and 0xFFFF) / 65536.0 + 1e-6
    val u2 = ((hash ushr 24) and 0xFFFF) / 65536.0
    return (sqrt(-2.0 * ln(u1)) * kotlin.math.cos(2.0 * Math.PI * u2)).toFloat() * 0.25f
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
}

/** One loaded model + session. Not thread-safe: one executor owns it. */
class NeuralEngine private constructor(
  private val env: OrtEnvironment,
  private val session: OrtSession,
  private val options: OrtSession.SessionOptions,
  val contract: NeuralMath.Contract,
  val backend: String,
  private val inputName: String,
  private val outputName: String,
) {
  private var history: FloatArray? = null
  private var frameSeed = 0

  data class FrameResult(val bitmap: Bitmap, val inferenceMs: Double, val backend: String)

  fun run(source: Bitmap): FrameResult {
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
    val hist = history?.takeIf { it.size == proxy.size } ?: proxy

    val input = FloatBuffer.allocate(contract.inChannels * w * h)
    frameSeed++
    fun put(channel: Int, x: Int, y: Int, value: Float) {
      val index = if (contract.nhwc) (y * w + x) * contract.inChannels + channel
        else channel * w * h + y * w + x
      input.put(index, value)
    }
    for (y in 0 until h) {
      for (x in 0 until w) {
        val p = y * w + x
        if (contract.inChannels == 3) {
          for (c in 0..2) put(c, x, y, proxy[p * 3 + c])
        } else {
          // DLSS neural-rendering lanes (HexEn/OpenDLSS-NR documentation).
          for (lane in 0..2) put(lane, x, y, NeuralMath.noise(x, y, frameSeed, lane))
          put(3, x, y, 1f)
          for (c in 0..2) put(4 + c, x, y, (proxy[p * 3 + c] - 0.5f) * 0.125f)
          for (c in 0..2) put(7 + c, x, y, (hist[p * 3 + c] - 0.5f) * 0.125f)
          put(10, x, y, 0f) // style id / 128
          put(11, x, y, 0f) // local tone
          put(12, x, y, 0f) // structure
          put(13, x, y, 0f) // skin
          put(14, x, y, 0f) // auto mask
          put(15, x, y, 0f)
        }
      }
    }
    input.rewind()

    val shape = if (contract.nhwc) longArrayOf(1, h.toLong(), w.toLong(), contract.inChannels.toLong())
      else longArrayOf(1, contract.inChannels.toLong(), h.toLong(), w.toLong())
    val enhanced: FloatArray
    OnnxTensor.createTensor(env, input, shape).use { tensor ->
      session.run(mapOf(inputName to tensor)).use { result ->
        val outTensor = result.get(0) as? OnnxTensor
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
    }
    history = enhanced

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
    return FrameResult(bitmap, ms, backend)
  }

  fun endProfiling(): String? = runCatching { session.endProfiling() }.getOrNull()

  fun close() {
    runCatching { session.close() }
    runCatching { options.close() }
  }

  companion object {
    private const val TAG = "HakuXNeural"

    private fun contractOf(session: OrtSession): Triple<NeuralMath.Contract, String, String> {
      val inputEntry = session.inputInfo.entries.firstOrNull()
        ?: throw IllegalStateException("O modelo não declara entrada.")
      val outputEntry = session.outputInfo.entries.firstOrNull()
        ?: throw IllegalStateException("O modelo não declara saída.")
      val inInfo = (inputEntry.value as NodeInfo).info as? TensorInfo
        ?: throw IllegalStateException("A entrada do modelo não é um tensor.")
      val outInfo = (outputEntry.value as NodeInfo).info as? TensorInfo
        ?: throw IllegalStateException("A saída do modelo não é um tensor.")
      if (inInfo.type != OnnxJavaType.FLOAT || outInfo.type != OnnxJavaType.FLOAT) {
        throw IllegalStateException(
          "O modelo precisa de entrada e saída float32 (o arquivo usa ${inInfo.type} → ${outInfo.type}). " +
            "Modelos quantizados QDQ com entrada/saída float são aceitos."
        )
      }
      val contract = NeuralMath.contract(inInfo.shape, outInfo.shape)
        ?: throw IllegalStateException(
          "Formato não suportado: entrada ${inInfo.shape.contentToString()} → saída " +
            "${outInfo.shape.contentToString()}. Esperado [1,3,H,W], [1,16,H,W] ou NHWC equivalente, " +
            "saída de 3 ou 4 canais no mesmo tamanho."
        )
      return Triple(contract, inputEntry.key, outputEntry.key)
    }

    /**
     * Loads [model], preferring the Hexagon NPU (QNN HTP, CPU fallback
     * disabled so a silent CPU partition can never masquerade as NPU).
     * Falls back to a plain CPU session, named as such in [backend].
     */
    fun load(model: File, cacheDir: File, profiling: Boolean = false): NeuralEngine {
      val env = OrtEnvironment.getEnvironment()
      val qnnError: String
      try {
        val options = OrtSession.SessionOptions()
        options.setIntraOpNumThreads(1)
        options.setInterOpNumThreads(1)
        runCatching {
          cacheDir.mkdirs()
          options.addConfigEntry("ep.context_enable", "1")
          options.addConfigEntry(
            "ep.context_file_path",
            File(cacheDir, "neural-context-${model.length()}-${model.lastModified()}.onnx").absolutePath,
          )
        }
        options.addConfigEntry("session.disable_cpu_ep_fallback", "1")
        if (profiling) {
          runCatching { options.enableProfiling(File(cacheDir, "neural-profile").absolutePath) }
        }
        options.addQnn(
          mapOf(
            "backend_path" to "libQnnHtp.so",
            "enable_htp_fp16_precision" to "1",
            "htp_performance_mode" to "burst",
          )
        )
        val session = env.createSession(model.absolutePath, options)
        val (contract, inputName, outputName) = contractOf(session)
        Log.i(TAG, "NEURAL sessao criada backend=NPU (QNN HTP) contrato=${contract.label}")
        return NeuralEngine(env, session, options, contract, "NPU (QNN HTP)", inputName, outputName)
      } catch (error: Throwable) {
        qnnError = error.message ?: error.javaClass.simpleName
        Log.w(TAG, "NEURAL QNN indisponivel, caindo para CPU: $qnnError")
      }
      val options = OrtSession.SessionOptions()
      options.setIntraOpNumThreads(4)
      if (profiling) {
        runCatching { options.enableProfiling(File(cacheDir, "neural-profile").absolutePath) }
      }
      val session = env.createSession(model.absolutePath, options)
      val (contract, inputName, outputName) = contractOf(session)
      Log.i(TAG, "NEURAL sessao criada backend=CPU (fallback; QNN: $qnnError) contrato=${contract.label}")
      return NeuralEngine(
        env, session, options, contract,
        "CPU (fallback — QNN recusou: ${qnnError.take(90)})", inputName, outputName,
      )
    }

    /** Contract check without keeping a session (import validation). */
    fun probe(model: File, cacheDir: File): NeuralMath.Contract {
      val engine = load(model, cacheDir)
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

  fun run(context: android.content.Context, model: File): Outcome {
    val cacheDir = File(context.cacheDir, "neural")
    val engine = NeuralEngine.load(model, cacheDir, profiling = true)
    try {
      val w = engine.contract.width
      val h = engine.contract.height
      val frame = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
      val pixels = IntArray(w * h)
      for (y in 0 until h) {
        for (x in 0 until w) {
          pixels[y * w + x] = Color.rgb(x * 255 / max(1, w - 1), y * 255 / max(1, h - 1), 128)
        }
      }
      frame.setPixels(pixels, 0, w, 0, 0, w, h)
      val times = mutableListOf<Double>()
      repeat(6) { index ->
        val result = engine.run(frame)
        result.bitmap.recycle()
        if (index > 0) times += result.inferenceMs // first run is warmup/compile
      }
      frame.recycle()
      val median = NeuralMath.median(times)
      var partition = ""
      engine.endProfiling()?.let { path ->
        runCatching {
          val text = File(path).readText()
          val qnn = Regex("QNNExecutionProvider").findAll(text).count()
          val cpu = Regex("CPUExecutionProvider").findAll(text).count()
          if (qnn + cpu > 0) partition = " · nós QNN $qnn / CPU $cpu"
        }
      }
      val status = "Benchmark: ${"%.1f".format(median)} ms/quadro · ${engine.backend} · " +
        "${engine.contract.label}$partition"
      Log.i("HakuXNeural", "NEURAL $status tempos=${times.joinToString { "%.1f".format(it) }}")
      return Outcome(status, median, engine.backend)
    } finally {
      engine.close()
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
  private val intensityPercent: Int,
  private var gridWidth: Int,
  private val performanceMode: Boolean,
) {
  private val handler = Handler(Looper.getMainLooper())
  private val executor = Executors.newSingleThreadExecutor { r -> Thread(r, "hakux-neural") }
  @Volatile private var running = false
  private var engine: NeuralEngine? = null
  private var view: ImageView? = null
  private var shown: Bitmap? = null
  private val times = ArrayDeque<Double>()
  private var completions = 0
  private var windowStart = 0L
  private var lastStatusAt = 0L

  fun start() {
    val prefs = AppPrefs(activity)
    val modelPath = prefs.neuralModelPath
    val model = File(modelPath)
    if (modelPath.isBlank() || !model.isFile) {
      val status = "Renderização neural ligada, mas nenhum modelo importado — importe em Configurações → Gráficos."
      prefs.neuralStatus = status
      Log.w(TAG, "NEURAL $status")
      return
    }
    if (model.extension.equals("zip", true)) {
      val status = "Bundle QNN importado, mas o runtime direto de bundle ainda não está ligado — " +
        "importe o modelo em .onnx para executar neste protótipo."
      prefs.neuralStatus = status
      Log.w(TAG, "NEURAL $status")
      return
    }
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
        val loaded = NeuralEngine.load(model, File(activity.cacheDir, "neural"))
        engine = loaded
        AppPrefs(activity).neuralStatus =
          "Modelo carregado · ${loaded.backend} · ${loaded.contract.label} · intensidade $intensityPercent%"
        Log.i(TAG, "NEURAL modelo carregado backend=${loaded.backend} contrato=${loaded.contract.label}")
        handler.post { capture() }
      } catch (error: Throwable) {
        fail("Falha ao carregar o modelo neural: ${error.message ?: error.javaClass.simpleName}")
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
    AppPrefs(activity).neuralStatus = "Fallback (imagem normal): $reason"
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
    val gridH = max(64, (gridWidth.toFloat() * surf.height / surf.width).toInt() / 2 * 2)
    val frame = Bitmap.createBitmap(gridWidth, gridH, Bitmap.Config.ARGB_8888)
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
        runCatching { executor.execute { infer(frame) } }.onFailure { frame.recycle() }
      }, handler)
    } catch (error: IllegalArgumentException) {
      frame.recycle()
      handler.postDelayed({ capture() }, 250)
    }
  }

  private fun infer(frame: Bitmap) {
    val eng = engine ?: run { frame.recycle(); return }
    try {
      val result = eng.run(frame)
      frame.recycle()
      times.addLast(result.inferenceMs)
      while (times.size > 30) times.removeFirst()
      completions++
      val median = NeuralMath.median(times.toList())
      val now = SystemClock.elapsedRealtime()
      val fps = if (now > windowStart) completions * 1000.0 / (now - windowStart) else 0.0
      if (now - lastStatusAt > 2000) {
        lastStatusAt = now
        val status = "Ativo · ${eng.backend} · ${"%.1f".format(median)} ms/quadro · " +
          "${"%.1f".format(fps)} correções/s · grade ${gridWidth}px · intensidade $intensityPercent%"
        AppPrefs(activity).neuralStatus = status
        Log.i(TAG, "NEURAL $status")
      }
      // Sustained over-budget: shrink the grid, or give up cleanly.
      if (times.size >= 30) {
        val next = NeuralMath.adaptiveGrid(gridWidth, median)
        if (next == -1) {
          result.bitmap.recycle()
          fail("inferência lenta demais (${"%.0f".format(median)} ms/quadro) — desativado para não travar o jogo")
          return
        } else if (next != gridWidth) {
          Log.w(TAG, "NEURAL grade reduzida $gridWidth -> $next (mediana ${"%.1f".format(median)} ms)")
          gridWidth = next
          times.clear()
        }
      }
      handler.post {
        if (!running) {
          result.bitmap.recycle()
          return@post
        }
        val old = shown
        shown = result.bitmap
        view?.apply {
          setImageBitmap(result.bitmap)
          visibility = View.VISIBLE
        }
        old?.recycle()
        val delay = if (performanceMode) 33L else 16L
        handler.postDelayed({ capture() }, delay)
      }
    } catch (error: Throwable) {
      frame.recycle()
      fail("erro de inferência: ${error.message ?: error.javaClass.simpleName}")
    }
  }

  companion object {
    private const val TAG = "HakuXNeural"
  }
}
