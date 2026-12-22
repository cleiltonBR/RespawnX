package com.rfandango.haku_x.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.Typeface
import com.rfandango.haku_x.OnScreenController
import com.rfandango.haku_x.R
import com.rfandango.haku_x.ui.theme.AppTheme
import com.rfandango.haku_x.ui.theme.RespawnPalettes
import com.rfandango.haku_x.ui.theme.respawnPalette
import kotlin.math.min

/** Segunda etapa (2026-12-21): HUD de botões por gênero/função. */
enum class HudGenre(val id: String, val label: String) {
  // AUTOMATICO = sem escolha do usuario: Medal of Honor/Call of Duty nascem
  // no HUD de tiro, os demais no tradicional. TEMA ("tema", id antigo salvo)
  // e a escolha explicita dos controles tradicionais/padrao do emulador
  // (botoes normais coloridos do tema, dois analogicos e D-Pad) e precisa
  // ser respeitada tambem no MOH -- antes ela era convertida em TIRO a
  // forca e nao havia como voltar ao tradicional dentro do jogo.
  AUTOMATICO("automatico", "Automático"),
  TEMA("tema", "Tradicional (padrão do emulador)"),
  TIRO("tiro", "Tiro"),
  LUTA("luta", "Luta"),
  CORRIDA("corrida", "Corrida");

  companion object {
    fun from(id: String?) = entries.firstOrNull { it.id == id } ?: AUTOMATICO
  }
}

enum class HudIcon {
  ATIRAR, MIRA, RECARREGAR, GRANADA, PULAR, AGACHAR,
  ACAO, TROCAR_ARMA, MEDKIT, ADRENALINA, CORONHADA, ORDEM,
  SOCO, CHUTE, DEFESA, ESPECIAL,
  ACELERAR, FREAR, NITRO, CAMERA, FREIO_MAO,
  START, PAUSA, SALVAR, CARREGAR,
}

data class HudFunction(
  val id: String,
  val label: String,
  val icon: HudIcon,
  val defaultButton: OnScreenController.Button,
  val xFrac: Float,
  val yFrac: Float,
  val rFrac: Float,
)

object GenreHud {
  private val B = OnScreenController.Button.entries

  fun functions(genre: HudGenre): List<HudFunction> = when (genre) {
    HudGenre.AUTOMATICO, HudGenre.TEMA -> emptyList()
    // Mapeamento verdadeiro do Medal of Honor: European Assault (Xbox),
    // conferido com o Cleilton em 2026-12-21: Y pular, X agachar,
    // A acao/recarregar/pegar item, B trocar de arma, White medkit,
    // Black adrenalina, RS coronhada, LS ordem ao esquadrao e granada
    // equipada no D-Pad para cima (joga no RT). Os ids novos (acao,
    // pular_y, agachar_x...) nao herdam remapeamento salvo do lote
    // invertido anterior; remapear continua valendo a partir daqui.
    HudGenre.TIRO -> listOf(
      HudFunction("atirar", "Atirar", HudIcon.ATIRAR, OnScreenController.Button.RIGHT_TRIGGER, 0.875f, 0.720f, 0.135f),
      HudFunction("mira", "Mira", HudIcon.MIRA, OnScreenController.Button.LEFT_TRIGGER, 0.685f, 0.500f, 0.072f),
      HudFunction("acao", "Ação", HudIcon.ACAO, OnScreenController.Button.A, 0.795f, 0.470f, 0.070f),
      HudFunction("trocar_arma", "Trocar arma", HudIcon.TROCAR_ARMA, OnScreenController.Button.B, 0.905f, 0.470f, 0.068f),
      HudFunction("pular_y", "Pular", HudIcon.PULAR, OnScreenController.Button.Y, 0.605f, 0.680f, 0.068f),
      HudFunction("agachar_x", "Agachar", HudIcon.AGACHAR, OnScreenController.Button.X, 0.685f, 0.840f, 0.072f),
      HudFunction("granada_equipar", "Granada", HudIcon.GRANADA, OnScreenController.Button.DPAD_UP, 0.685f, 0.270f, 0.062f),
      HudFunction("medkit", "Medkit", HudIcon.MEDKIT, OnScreenController.Button.WHITE, 0.795f, 0.270f, 0.062f),
      HudFunction("adrenalina", "Adrenalina", HudIcon.ADRENALINA, OnScreenController.Button.BLACK, 0.905f, 0.270f, 0.062f),
      HudFunction("coronhada", "Coronhada", HudIcon.CORONHADA, OnScreenController.Button.RIGHT_STICK_BUTTON, 0.545f, 0.840f, 0.062f),
      HudFunction("ordem", "Ordem", HudIcon.ORDEM, OnScreenController.Button.LEFT_STICK_BUTTON, 0.470f, 0.840f, 0.060f),
    )
    HudGenre.LUTA -> listOf(
      HudFunction("soco", "Soco", HudIcon.SOCO, OnScreenController.Button.X, 0.810f, 0.53f, 0.100f),
      HudFunction("chute", "Chute", HudIcon.CHUTE, OnScreenController.Button.A, 0.915f, 0.68f, 0.100f),
      HudFunction("defesa", "Defesa", HudIcon.DEFESA, OnScreenController.Button.LEFT_TRIGGER, 0.770f, 0.36f, 0.082f),
      HudFunction("especial", "Especial", HudIcon.ESPECIAL, OnScreenController.Button.Y, 0.905f, 0.35f, 0.088f),
      HudFunction("pular", "Pular", HudIcon.PULAR, OnScreenController.Button.B, 0.700f, 0.77f, 0.078f),
    )
    HudGenre.CORRIDA -> listOf(
      HudFunction("acelerar", "Acelerar", HudIcon.ACELERAR, OnScreenController.Button.RIGHT_TRIGGER, 0.895f, 0.62f, 0.120f),
      HudFunction("frear", "Frear", HudIcon.FREAR, OnScreenController.Button.LEFT_TRIGGER, 0.765f, 0.68f, 0.094f),
      HudFunction("nitro", "Nitro", HudIcon.NITRO, OnScreenController.Button.A, 0.905f, 0.36f, 0.088f),
      HudFunction("camera", "Câmera", HudIcon.CAMERA, OnScreenController.Button.Y, 0.760f, 0.42f, 0.076f),
      HudFunction("freio_mao", "Freio de mão", HudIcon.FREIO_MAO, OnScreenController.Button.B, 0.670f, 0.84f, 0.074f),
    )
  }

  /** Botões que uma função pode assumir no remapeamento. */
  val remappable: List<OnScreenController.Button> = listOf(
    OnScreenController.Button.A, OnScreenController.Button.B,
    OnScreenController.Button.X, OnScreenController.Button.Y,
    OnScreenController.Button.WHITE, OnScreenController.Button.BLACK,
    OnScreenController.Button.LEFT_TRIGGER, OnScreenController.Button.RIGHT_TRIGGER,
    OnScreenController.Button.LEFT_STICK_BUTTON, OnScreenController.Button.RIGHT_STICK_BUTTON,
    OnScreenController.Button.START, OnScreenController.Button.BACK,
    OnScreenController.Button.DPAD_UP, OnScreenController.Button.DPAD_DOWN,
    OnScreenController.Button.DPAD_LEFT, OnScreenController.Button.DPAD_RIGHT,
  )

  fun buttonLabel(b: OnScreenController.Button): String = when (b) {
    OnScreenController.Button.LEFT_TRIGGER -> "LT"
    OnScreenController.Button.RIGHT_TRIGGER -> "RT"
    OnScreenController.Button.LEFT_STICK_BUTTON -> "LS"
    OnScreenController.Button.RIGHT_STICK_BUTTON -> "RS"
    OnScreenController.Button.DPAD_UP -> "D↑"
    OnScreenController.Button.DPAD_DOWN -> "D↓"
    OnScreenController.Button.DPAD_LEFT -> "D←"
    OnScreenController.Button.DPAD_RIGHT -> "D→"
    else -> b.name
  }

  /** "atirar=RIGHT_TRIGGER;mira=LEFT_TRIGGER" <-> mapa função->botão. */
  fun parseMap(raw: String?): Map<String, OnScreenController.Button> {
    if (raw.isNullOrBlank()) return emptyMap()
    return raw.split(';').mapNotNull { part ->
      val k = part.substringBefore('=', "").trim()
      val v = part.substringAfter('=', "").trim()
      val btn = B.firstOrNull { it.name == v } ?: return@mapNotNull null
      if (k.isEmpty()) null else k to btn
    }.toMap()
  }

  fun encodeMap(map: Map<String, OnScreenController.Button>): String =
    map.entries.joinToString(";") { "${it.key}=${it.value.name}" }

  /** Cores do HUD: verde militar (tiro), cor do tema atual, ou cada tema. */
  val colorChoices: List<Pair<String, String>> =
    listOf("militar" to "Verde militar", "tema" to "Cor do tema") +
      RespawnPalettes.map { it.id to it.label }

  fun colorLabel(id: String): String =
    colorChoices.firstOrNull { it.first == id }?.second ?: "Verde militar"

  fun resolveColor(context: Context, colorId: String): Int = when {
    colorId == "tema" -> AppTheme.palette(context).primaryInt
    colorId == "militar" -> MILITAR
    else -> respawnPalette(colorId)?.primaryInt ?: MILITAR
  }

  const val MILITAR = 0xFF69C24A.toInt()

  /** Atlas de sprites reais do HUD (1280x1024, grade 5x4 de 256) por cor. */
  fun atlasRes(context: Context, colorId: String): Int {
    val id = if (colorId == "tema") AppTheme.palette(context).id else colorId
    return when (id) {
      "militar" -> R.drawable.genero_atlas_verde_militar
      "tema-cristal" -> R.drawable.genero_atlas_cristal
      "tema-esmeralda" -> R.drawable.genero_atlas_esmeralda
      "tema-dourado" -> R.drawable.genero_atlas_dourado
      "tema-rubi" -> R.drawable.genero_atlas_rubi
      "tema-safira" -> R.drawable.genero_atlas_safira
      "tema-ametista" -> R.drawable.genero_atlas_ametista
      "tema-prata-platina" -> R.drawable.genero_atlas_prata_platina
      "tema-carbono" -> R.drawable.genero_atlas_carbono
      "tema-militar" -> R.drawable.genero_atlas_militar
      "tema-retro-arcade" -> R.drawable.genero_atlas_retro_arcade
      "tema-oceano" -> R.drawable.genero_atlas_oceano
      else -> R.drawable.genero_atlas_verde_militar
    }
  }

  /** Célula do atlas de uma função (ordem do manifest das artes). */
  fun cellFor(genre: HudGenre, functionId: String): Int = when (genre) {
    // Arte aprovada: atirar/mira/granada/pular/agachar.
    // Funcoes novas do MOH (trocar arma, medkit, adrenalina, coronhada,
    // ordem) desenham em vetor no mesmo design ate terem arte propria.
    HudGenre.TIRO -> when (functionId) {
      "atirar" -> 0; "mira" -> 1; "granada_equipar" -> 3
      "pular_y" -> 4; "agachar_x" -> 5; else -> -1
    }
    HudGenre.LUTA -> 6 + listOf("soco", "chute", "defesa", "especial", "pular").indexOf(functionId)
    HudGenre.CORRIDA -> 11 + listOf("acelerar", "frear", "nitro", "camera", "freio_mao").indexOf(functionId)
    HudGenre.AUTOMATICO, HudGenre.TEMA -> -1
  }

  fun quickCell(id: String): Int = when (id) {
    "start" -> 16; "pausa" -> 17; "salvar" -> 18; "carregar" -> 19; else -> -1
  }
}

/** Configuração viva do HUD de gênero (por jogo sobre o global). */
class HudConfig {
  var genre: HudGenre = HudGenre.TEMA
  var colorId: String = "militar"
  var opacity: Float = 0.65f
  var size: Float = 1f
  var rightStick: Boolean = false
  var cameraSwipe: Boolean = true
  var cameraSensitivity: Float = 1f
  var quickBar: Boolean = true
  var dpad: Boolean = true
  var dpadPosition: String = "lado"
  var dpadSize: Float = 1f
  var map: Map<String, OnScreenController.Button> = emptyMap()

  fun buttonFor(f: HudFunction): OnScreenController.Button = map[f.id] ?: f.defaultButton
  val active: Boolean get() = genre != HudGenre.TEMA && genre != HudGenre.AUTOMATICO
}

/**
 * Desenho dos botões de função no estilo das imagens aprovadas: círculo de
 * vidro translúcido (o jogo aparece por baixo), aro metálico brilhante na
 * cor escolhida, brilho especular, ícone da função e rótulo embaixo.
 */
object GenreHudPainter {
  private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
  private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
  private val iconPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    style = Paint.Style.STROKE
    strokeCap = Paint.Cap.ROUND
    strokeJoin = Paint.Join.ROUND
  }
  private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    textAlign = Paint.Align.CENTER
    typeface = Typeface.create("sans-serif-medium", Typeface.BOLD)
    setShadowLayer(4f, 0f, 1f, Color.BLACK)
  }
  private val rect = RectF()
  private val path = Path()

  private fun mix(a: Int, b: Int, t: Float): Int {
    fun ch(shift: Int): Int {
      val x = (a shr shift) and 0xFF
      val y = (b shr shift) and 0xFF
      return (x + (y - x) * t).toInt().coerceIn(0, 255)
    }
    return Color.argb(255, ch(16), ch(8), ch(0))
  }

  private fun withAlpha(color: Int, alpha: Float): Int =
    Color.argb((alpha.coerceIn(0f, 1f) * 255).toInt(), Color.red(color), Color.green(color), Color.blue(color))

  fun drawButton(
    canvas: Canvas, cx: Float, cy: Float, r: Float,
    pressed: Boolean, opacity: Float, color: Int,
    icon: HudIcon, label: String,
  ) {
    val dark = mix(color, Color.BLACK, 0.72f)
    val light = mix(color, Color.WHITE, 0.55f)
    val bodyAlpha = (if (pressed) 0.62f else 0.40f) * opacity
    // Corpo de vidro translúcido.
    fill.shader = RadialGradient(
      cx - r * 0.35f, cy - r * 0.4f, r * 1.5f,
      intArrayOf(withAlpha(light, bodyAlpha), withAlpha(color, bodyAlpha * 0.8f), withAlpha(dark, bodyAlpha)),
      floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP,
    )
    canvas.drawCircle(cx, cy, r, fill)
    fill.shader = null
    // Aro metalico prateado grosso, igual ao da arte aprovada e do D-Pad.
    val silver = 0xFFD8D8D8.toInt()
    stroke.shader = SweepGradient(
      cx, cy,
      intArrayOf(silver, 0xFF7A7A7A.toInt(), silver, 0xFF9A9A9A.toInt(), silver),
      floatArrayOf(0f, 0.25f, 0.5f, 0.75f, 1f),
    )
    stroke.strokeWidth = r * 0.10f
    stroke.alpha = (opacity * 255).toInt().coerceIn(0, 255)
    canvas.drawCircle(cx, cy, r - stroke.strokeWidth / 2f, stroke)
    stroke.shader = null
    stroke.alpha = 255
    // Brilho especular.
    fill.shader = LinearGradient(
      cx, cy - r, cx, cy + r * 0.2f,
      intArrayOf(withAlpha(Color.WHITE, 0.38f * opacity), withAlpha(Color.WHITE, 0f)),
      null, Shader.TileMode.CLAMP,
    )
    rect.set(cx - r * 0.82f, cy - r * 0.88f, cx + r * 0.82f, cy + r * 0.1f)
    canvas.drawOval(rect, fill)
    fill.shader = null
    // Ícone + rótulo.
    iconPaint.color = withAlpha(if (pressed) Color.WHITE else light, min(1f, opacity + 0.25f))
    iconPaint.strokeWidth = r * 0.11f
    drawIcon(canvas, cx, cy - r * 0.08f, r * 0.52f, icon)
    if (label.isNotEmpty()) {
      labelPaint.color = withAlpha(Color.WHITE, min(1f, opacity + 0.3f))
      labelPaint.textSize = r * 0.30f
      canvas.drawText(label, cx, cy + r * 1.32f, labelPaint)
    }
  }


  private val sealFill = Paint(Paint.ANTI_ALIAS_FLAG)
  private val sealText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    textAlign = Paint.Align.CENTER
    typeface = Typeface.create("sans-serif", Typeface.BOLD)
  }

  /** Nome da função embaixo do botão, como na arte aprovada. */
  fun drawLabelBelow(canvas: Canvas, cx: Float, cy: Float, r: Float, label: String, opacity: Float) {
    if (label.isEmpty()) return
    labelPaint.color = withAlpha(Color.WHITE, min(1f, opacity + 0.35f))
    labelPaint.textSize = (r * 0.30f).coerceIn(11f, 38f)
    labelPaint.textAlign = Paint.Align.CENTER
    canvas.drawText(label, cx, cy + r * 1.34f, labelPaint)
  }

  /**
   * Selinho pequeno no canto superior do botão com o botão do Xbox que a
   * função aciona agora (RT, LT, A, B, X, Y, WHITE...). Acompanha o
   * remapeamento: quem chama passa cfg.buttonFor(f), nunca o padrão fixo.
   */
  fun drawSeal(canvas: Canvas, cx: Float, cy: Float, r: Float, button: OnScreenController.Button, opacity: Float) {
    val text = GenreHud.buttonLabel(button)
    val bg = when (button) {
      OnScreenController.Button.A -> 0xFF18B13C.toInt()
      OnScreenController.Button.B -> 0xFFD81F26.toInt()
      OnScreenController.Button.X -> 0xFF1663D9.toInt()
      OnScreenController.Button.Y -> 0xFFE8A812.toInt()
      OnScreenController.Button.WHITE -> 0xFFF2F2F2.toInt()
      OnScreenController.Button.BLACK -> 0xFF171717.toInt()
      else -> 0xFF243028.toInt()
    }
    val fg = if (button == OnScreenController.Button.WHITE || button == OnScreenController.Button.Y) Color.BLACK else Color.WHITE
    val sr = (r * 0.30f).coerceIn(13f, 34f)
    sealText.textSize = sr * if (text.length > 2) 0.62f else 0.92f
    val tw = sealText.measureText(text)
    val w = maxOf(sr * 2f, tw + sr * 0.9f)
    val h = sr * 1.55f
    val sx = cx + r * 0.58f
    val sy = cy - r * 0.58f
    val a = min(1f, opacity + 0.35f)
    rect.set(sx - w / 2f, sy - h / 2f, sx + w / 2f, sy + h / 2f)
    sealFill.color = withAlpha(bg, a)
    canvas.drawRoundRect(rect, h / 2f, h / 2f, sealFill)
    stroke.shader = null
    stroke.color = withAlpha(Color.WHITE, a)
    stroke.strokeWidth = (sr * 0.10f).coerceAtLeast(1.5f)
    canvas.drawRoundRect(rect, h / 2f, h / 2f, stroke)
    sealText.color = withAlpha(fg, a)
    val fm = sealText.fontMetrics
    canvas.drawText(text, sx, sy - (fm.ascent + fm.descent) / 2f, sealText)
  }

  /**
   * D-Pad do HUD de gênero, no mesmo design/cor dos outros botões: disco
   * escuro translúcido na cor escolhida, aro metálico prateado, cruz com
   * contorno prateado, setas brancas e nome embaixo (prévia aprovada).
   * bits: 1 cima, 2 baixo, 4 esquerda, 8 direita.
   */
  fun drawDpad(canvas: Canvas, cx: Float, cy: Float, r: Float, bits: Int, opacity: Float, color: Int) {
    val dark = mix(color, Color.BLACK, 0.78f)
    val mid = mix(color, Color.BLACK, 0.55f)
    val silver = 0xFFD8D8D8.toInt()
    val a = (0.42f + if (bits != 0) 0.18f else 0f) * opacity
    fill.shader = RadialGradient(
      cx - r * 0.35f, cy - r * 0.4f, r * 1.5f,
      intArrayOf(withAlpha(mid, a), withAlpha(dark, a), withAlpha(mix(color, Color.BLACK, 0.88f), a)),
      floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP,
    )
    canvas.drawCircle(cx, cy, r, fill)
    fill.shader = null
    // Aro metálico prateado, igual ao dos botões da arte.
    stroke.shader = SweepGradient(
      cx, cy,
      intArrayOf(silver, 0xFF7A7A7A.toInt(), silver, 0xFF9A9A9A.toInt(), silver),
      floatArrayOf(0f, 0.25f, 0.5f, 0.75f, 1f),
    )
    stroke.strokeWidth = r * 0.07f
    stroke.alpha = (min(1f, opacity + 0.3f) * 255).toInt()
    canvas.drawCircle(cx, cy, r - stroke.strokeWidth / 2f, stroke)
    stroke.shader = null
    stroke.alpha = 255
    // Brilho especular.
    fill.shader = LinearGradient(
      cx, cy - r, cx, cy + r * 0.2f,
      intArrayOf(withAlpha(Color.WHITE, 0.30f * opacity), withAlpha(Color.WHITE, 0f)),
      null, Shader.TileMode.CLAMP,
    )
    rect.set(cx - r * 0.82f, cy - r * 0.88f, cx + r * 0.82f, cy + r * 0.1f)
    canvas.drawOval(rect, fill)
    fill.shader = null
    // Cruz.
    val arm = r * 0.30f
    val ext = r * 0.78f
    path.reset()
    path.moveTo(cx - arm, cy - ext); path.lineTo(cx + arm, cy - ext)
    path.lineTo(cx + arm, cy - arm); path.lineTo(cx + ext, cy - arm)
    path.lineTo(cx + ext, cy + arm); path.lineTo(cx + arm, cy + arm)
    path.lineTo(cx + arm, cy + ext); path.lineTo(cx - arm, cy + ext)
    path.lineTo(cx - arm, cy + arm); path.lineTo(cx - ext, cy + arm)
    path.lineTo(cx - ext, cy - arm); path.lineTo(cx - arm, cy - arm)
    path.close()
    fill.color = withAlpha(dark, min(1f, opacity + 0.25f))
    canvas.drawPath(path, fill)
    stroke.color = withAlpha(silver, min(1f, opacity + 0.35f))
    stroke.strokeWidth = (r * 0.035f).coerceAtLeast(1.5f)
    canvas.drawPath(path, stroke)
    // Direção apertada acende na cor do HUD.
    fill.color = withAlpha(color, min(1f, opacity + 0.3f))
    if (bits and 1 != 0) { rect.set(cx - arm, cy - ext, cx + arm, cy - arm); canvas.drawRect(rect, fill) }
    if (bits and 2 != 0) { rect.set(cx - arm, cy + arm, cx + arm, cy + ext); canvas.drawRect(rect, fill) }
    if (bits and 4 != 0) { rect.set(cx - ext, cy - arm, cx - arm, cy + arm); canvas.drawRect(rect, fill) }
    if (bits and 8 != 0) { rect.set(cx + arm, cy - arm, cx + ext, cy + arm); canvas.drawRect(rect, fill) }
    // Centro e setas brancas.
    stroke.color = withAlpha(silver, min(1f, opacity + 0.35f))
    canvas.drawCircle(cx, cy, arm * 0.72f, stroke)
    fill.color = withAlpha(Color.WHITE, min(1f, opacity + 0.4f))
    fun arrow(dx: Float, dy: Float) {
      val ax = cx + dx * r * 0.56f; val ay = cy + dy * r * 0.56f
      val s = r * 0.13f
      path.reset()
      path.moveTo(ax + dx * s, ay + dy * s)
      path.lineTo(ax - dy * s - dx * s * 0.7f, ay + dx * s - dy * s * 0.7f)
      path.lineTo(ax + dy * s - dx * s * 0.7f, ay - dx * s - dy * s * 0.7f)
      path.close(); canvas.drawPath(path, fill)
    }
    arrow(0f, -1f); arrow(0f, 1f); arrow(-1f, 0f); arrow(1f, 0f)
    drawLabelBelow(canvas, cx, cy, r, "D-Pad", opacity)
  }

  /** Pílula da barra rápida (START / Pausa / Salvar / Carregar). */
  fun drawPill(
    canvas: Canvas, cx: Float, cy: Float, w: Float, h: Float,
    pressed: Boolean, opacity: Float, color: Int, icon: HudIcon, label: String,
  ) {
    val dark = mix(color, Color.BLACK, 0.7f)
    val light = mix(color, Color.WHITE, 0.5f)
    val a = (if (pressed) 0.66f else 0.45f) * opacity
    rect.set(cx - w / 2f, cy - h / 2f, cx + w / 2f, cy + h / 2f)
    fill.shader = LinearGradient(
      cx, cy - h / 2f, cx, cy + h / 2f,
      intArrayOf(withAlpha(light, a), withAlpha(dark, a)), null, Shader.TileMode.CLAMP,
    )
    canvas.drawRoundRect(rect, h / 2f, h / 2f, fill)
    fill.shader = null
    stroke.shader = null
    stroke.color = withAlpha(light, min(1f, opacity + 0.2f))
    stroke.strokeWidth = h * 0.045f
    canvas.drawRoundRect(rect, h / 2f, h / 2f, stroke)
    iconPaint.color = withAlpha(Color.WHITE, min(1f, opacity + 0.3f))
    iconPaint.strokeWidth = h * 0.09f
    drawIcon(canvas, cx - w / 2f + h * 0.52f, cy, h * 0.30f, icon)
    labelPaint.color = withAlpha(Color.WHITE, min(1f, opacity + 0.3f))
    labelPaint.textSize = h * 0.36f
    labelPaint.textAlign = Paint.Align.LEFT
    canvas.drawText(label, cx - w / 2f + h * 0.92f, cy + h * 0.13f, labelPaint)
    labelPaint.textAlign = Paint.Align.CENTER
  }

  private fun drawIcon(canvas: Canvas, cx: Float, cy: Float, s: Float, icon: HudIcon) {
    fun line(x1: Float, y1: Float, x2: Float, y2: Float) =
      canvas.drawLine(cx + x1 * s, cy + y1 * s, cx + x2 * s, cy + y2 * s, iconPaint)
    fun circle(x: Float, y: Float, r: Float, filled: Boolean = false) {
      val old = iconPaint.style
      if (filled) iconPaint.style = Paint.Style.FILL
      canvas.drawCircle(cx + x * s, cy + y * s, r * s, iconPaint)
      iconPaint.style = old
    }
    fun arc(x: Float, y: Float, r: Float, start: Float, sweep: Float) {
      rect.set(cx + (x - r) * s, cy + (y - r) * s, cx + (x + r) * s, cy + (y + r) * s)
      canvas.drawArc(rect, start, sweep, false, iconPaint)
    }
    path.reset()
    when (icon) {
      HudIcon.ATIRAR -> { // bala com clarão
        path.moveTo(cx, cy - s); path.lineTo(cx + 0.34f * s, cy - 0.25f * s)
        path.lineTo(cx + 0.34f * s, cy + 0.75f * s); path.lineTo(cx - 0.34f * s, cy + 0.75f * s)
        path.lineTo(cx - 0.34f * s, cy - 0.25f * s); path.close()
        canvas.drawPath(path, iconPaint)
        line(-0.34f, 0.35f, 0.34f, 0.35f)
        line(-0.85f, -0.85f, -0.55f, -0.55f); line(0.85f, -0.85f, 0.55f, -0.55f)
        line(0f, -1.15f, 0f, -1.0f)
      }
      HudIcon.MIRA -> {
        circle(0f, 0f, 0.72f); circle(0f, 0f, 0.10f, filled = true)
        line(0f, -1.05f, 0f, -0.45f); line(0f, 0.45f, 0f, 1.05f)
        line(-1.05f, 0f, -0.45f, 0f); line(0.45f, 0f, 1.05f, 0f)
      }
      HudIcon.RECARREGAR -> {
        arc(0f, 0f, 0.72f, -40f, 290f)
        line(0.72f, -0.55f, 0.95f, -0.95f); line(0.72f, -0.55f, 0.30f, -0.62f)
        rect.set(cx - 0.16f * s, cy - 0.42f * s, cx + 0.16f * s, cy + 0.55f * s)
        canvas.drawRoundRect(rect, 0.08f * s, 0.08f * s, iconPaint)
      }
      HudIcon.GRANADA -> {
        circle(0f, 0.28f, 0.62f)
        line(-0.3f, -0.25f, 0.3f, -0.25f); line(0f, -0.25f, 0f, -0.55f)
        circle(0.42f, -0.72f, 0.28f)
        arc(0f, 0.28f, 0.62f, 200f, 140f)
      }
      HudIcon.PULAR -> { // bota + seta para cima
        path.moveTo(cx - 0.55f * s, cy - 0.1f * s); path.lineTo(cx - 0.05f * s, cy - 0.1f * s)
        path.lineTo(cx - 0.05f * s, cy + 0.45f * s); path.lineTo(cx + 0.65f * s, cy + 0.72f * s)
        path.lineTo(cx + 0.65f * s, cy + 0.95f * s); path.lineTo(cx - 0.55f * s, cy + 0.95f * s)
        path.close(); canvas.drawPath(path, iconPaint)
        line(0.35f, -0.35f, 0.35f, -0.95f); line(0.08f, -0.68f, 0.35f, -0.98f); line(0.62f, -0.68f, 0.35f, -0.98f)
      }
      HudIcon.AGACHAR -> { // soldado agachado (silhueta simples)
        circle(-0.35f, -0.62f, 0.30f)
        line(-0.35f, -0.32f, 0.05f, 0.25f); line(0.05f, 0.25f, 0.55f, 0.25f)
        line(0.55f, 0.25f, 0.55f, 0.85f); line(0.05f, 0.25f, -0.25f, 0.85f)
        line(-0.2f, -0.1f, 0.45f, -0.25f)
        line(-0.8f, 0.95f, 0.85f, 0.95f)
      }
      HudIcon.ACAO -> { // mao aberta: acao / pegar item
        rect.set(cx - 0.48f * s, cy - 0.05f * s, cx + 0.48f * s, cy + 0.92f * s)
        canvas.drawRoundRect(rect, 0.22f * s, 0.22f * s, iconPaint)
        line(-0.36f, -0.05f, -0.36f, -0.78f); line(-0.12f, -0.05f, -0.12f, -0.95f)
        line(0.12f, -0.05f, 0.12f, -0.88f); line(0.36f, -0.05f, 0.36f, -0.68f)
        line(-0.48f, 0.35f, -0.85f, 0.02f)
      }
      HudIcon.TROCAR_ARMA -> { // duas setas opostas: alternar arma
        line(-0.85f, -0.38f, 0.62f, -0.38f)
        line(0.34f, -0.66f, 0.66f, -0.38f); line(0.34f, -0.10f, 0.66f, -0.38f)
        line(0.85f, 0.38f, -0.62f, 0.38f)
        line(-0.34f, 0.10f, -0.66f, 0.38f); line(-0.34f, 0.66f, -0.66f, 0.38f)
      }
      HudIcon.MEDKIT -> { // maleta com cruz
        rect.set(cx - 0.85f * s, cy - 0.45f * s, cx + 0.85f * s, cy + 0.82f * s)
        canvas.drawRoundRect(rect, 0.16f * s, 0.16f * s, iconPaint)
        line(-0.32f, -0.45f, -0.32f, -0.78f); line(0.32f, -0.45f, 0.32f, -0.78f)
        line(-0.32f, -0.78f, 0.32f, -0.78f)
        line(0f, -0.12f, 0f, 0.52f); line(-0.32f, 0.20f, 0.32f, 0.20f)
      }
      HudIcon.ADRENALINA -> { // raio de energia
        path.moveTo(cx + 0.18f * s, cy - 1.0f * s)
        path.lineTo(cx - 0.52f * s, cy + 0.12f * s)
        path.lineTo(cx - 0.02f * s, cy + 0.12f * s)
        path.lineTo(cx - 0.18f * s, cy + 1.0f * s)
        path.lineTo(cx + 0.55f * s, cy - 0.16f * s)
        path.lineTo(cx + 0.04f * s, cy - 0.16f * s)
        path.close(); canvas.drawPath(path, iconPaint)
      }
      HudIcon.CORONHADA -> { // maozinha de soco (RS)
        rect.set(cx - 0.62f * s, cy - 0.55f * s, cx + 0.62f * s, cy + 0.35f * s)
        canvas.drawRoundRect(rect, 0.28f * s, 0.28f * s, iconPaint)
        line(-0.3f, -0.55f, -0.3f, 0.1f); line(0.02f, -0.55f, 0.02f, 0.1f); line(0.34f, -0.55f, 0.34f, 0.1f)
        line(-0.35f, 0.35f, -0.35f, 0.9f); line(0.35f, 0.35f, 0.35f, 0.9f); line(-0.35f, 0.9f, 0.35f, 0.9f)
        line(0.78f, -0.85f, 0.95f, -1.02f); line(0.95f, -0.55f, 1.12f, -0.62f)
      }
      HudIcon.ORDEM -> { // esquadrao: dois soldados + seta de avanco
        circle(-0.42f, -0.48f, 0.30f); circle(0.38f, -0.48f, 0.30f)
        arc(-0.42f, 0.55f, 0.42f, 180f, 180f); arc(0.38f, 0.55f, 0.42f, 180f, 180f)
        line(-0.85f, 0.92f, 0.55f, 0.92f)
        line(0.55f, 0.92f, 0.95f, 0.92f); line(0.72f, 0.68f, 0.98f, 0.92f); line(0.72f, 1.16f, 0.98f, 0.92f)
      }
      HudIcon.SOCO -> { // punho
        rect.set(cx - 0.62f * s, cy - 0.55f * s, cx + 0.62f * s, cy + 0.35f * s)
        canvas.drawRoundRect(rect, 0.28f * s, 0.28f * s, iconPaint)
        line(-0.3f, -0.55f, -0.3f, 0.1f); line(0.02f, -0.55f, 0.02f, 0.1f); line(0.34f, -0.55f, 0.34f, 0.1f)
        line(-0.35f, 0.35f, -0.35f, 0.9f); line(0.35f, 0.35f, 0.35f, 0.9f); line(-0.35f, 0.9f, 0.35f, 0.9f)
      }
      HudIcon.CHUTE -> { // perna chutando
        line(-0.7f, -0.8f, -0.1f, -0.05f); line(-0.1f, -0.05f, 0.55f, -0.35f)
        line(0.55f, -0.35f, 0.95f, -0.15f); line(0.55f, -0.35f, 0.5f, 0.15f)
        arc(0.1f, 0.35f, 0.75f, 15f, 80f)
        line(-0.85f, 0.85f, 0.85f, 0.85f)
      }
      HudIcon.DEFESA -> { // escudo
        path.moveTo(cx, cy - 0.95f * s)
        path.lineTo(cx + 0.72f * s, cy - 0.62f * s); path.lineTo(cx + 0.72f * s, cy + 0.15f * s)
        path.quadTo(cx + 0.72f * s, cy + 0.75f * s, cx, cy + 1.0f * s)
        path.quadTo(cx - 0.72f * s, cy + 0.75f * s, cx - 0.72f * s, cy + 0.15f * s)
        path.lineTo(cx - 0.72f * s, cy - 0.62f * s); path.close()
        canvas.drawPath(path, iconPaint)
        line(0f, -0.55f, 0f, 0.55f)
      }
      HudIcon.ESPECIAL -> { // estrela de energia
        for (i in 0 until 5) {
          val a1 = Math.toRadians(-90.0 + i * 72.0)
          val a2 = Math.toRadians(-90.0 + i * 72.0 + 36.0)
          val x1 = cx + (kotlin.math.cos(a1) * 0.95f * s).toFloat()
          val y1 = cy + (kotlin.math.sin(a1) * 0.95f * s).toFloat()
          val x2 = cx + (kotlin.math.cos(a2) * 0.42f * s).toFloat()
          val y2 = cy + (kotlin.math.sin(a2) * 0.42f * s).toFloat()
          if (i == 0) path.moveTo(x1, y1) else path.lineTo(x1, y1)
          path.lineTo(x2, y2)
        }
        path.close(); canvas.drawPath(path, iconPaint)
      }
      HudIcon.ACELERAR -> { // pedal + velocímetro
        arc(0f, 0.25f, 0.85f, 180f, 180f)
        line(0f, 0.25f, 0.55f, -0.35f); circle(0f, 0.25f, 0.12f, filled = true)
        line(-0.7f, 0.75f, 0.7f, 0.75f)
      }
      HudIcon.FREAR -> { // disco de freio
        circle(0f, 0f, 0.85f); circle(0f, 0f, 0.32f)
        for (i in 0 until 6) {
          val a = Math.toRadians(i * 60.0)
          circle((kotlin.math.cos(a) * 0.58f).toFloat(), (kotlin.math.sin(a) * 0.58f).toFloat(), 0.09f, filled = true)
        }
      }
      HudIcon.NITRO -> { // chama
        path.moveTo(cx, cy - 1.0f * s)
        path.quadTo(cx + 0.75f * s, cy - 0.1f * s, cx + 0.45f * s, cy + 0.55f * s)
        path.quadTo(cx + 0.25f * s, cy + 0.95f * s, cx, cy + 0.95f * s)
        path.quadTo(cx - 0.25f * s, cy + 0.95f * s, cx - 0.45f * s, cy + 0.55f * s)
        path.quadTo(cx - 0.75f * s, cy - 0.1f * s, cx, cy - 1.0f * s)
        canvas.drawPath(path, iconPaint)
        circle(0f, 0.45f, 0.22f)
      }
      HudIcon.CAMERA -> {
        rect.set(cx - 0.85f * s, cy - 0.5f * s, cx + 0.85f * s, cy + 0.62f * s)
        canvas.drawRoundRect(rect, 0.16f * s, 0.16f * s, iconPaint)
        circle(0f, 0.06f, 0.34f); circle(0.58f, -0.28f, 0.08f, filled = true)
        line(-0.35f, -0.5f, -0.2f, -0.78f); line(0.2f, -0.5f, 0.35f, -0.78f)
      }
      HudIcon.FREIO_MAO -> { // alavanca
        line(-0.55f, 0.85f, 0.35f, -0.45f)
        circle(0.48f, -0.62f, 0.30f)
        line(-0.85f, 0.9f, 0.55f, 0.9f)
        arc(-0.55f, 0.85f, 0.4f, 270f, 90f)
      }
      HudIcon.START -> {
        path.moveTo(cx - 0.45f * s, cy - 0.75f * s)
        path.lineTo(cx + 0.75f * s, cy); path.lineTo(cx - 0.45f * s, cy + 0.75f * s)
        path.close(); canvas.drawPath(path, iconPaint)
      }
      HudIcon.PAUSA -> {
        line(-0.35f, -0.75f, -0.35f, 0.75f); line(0.35f, -0.75f, 0.35f, 0.75f)
      }
      HudIcon.SALVAR -> { // disquete + seta para baixo
        rect.set(cx - 0.72f * s, cy - 0.8f * s, cx + 0.72f * s, cy + 0.8f * s)
        canvas.drawRect(rect, iconPaint)
        rect.set(cx - 0.4f * s, cy - 0.8f * s, cx + 0.4f * s, cy - 0.25f * s)
        canvas.drawRect(rect, iconPaint)
        line(0f, 0.05f, 0f, 0.55f); line(-0.25f, 0.32f, 0f, 0.58f); line(0.25f, 0.32f, 0f, 0.58f)
      }
      HudIcon.CARREGAR -> { // relógio + seta para cima
        circle(0f, 0f, 0.85f)
        line(0f, 0f, 0f, -0.55f); line(0f, 0f, 0.42f, 0.2f)
      }
    }
  }
}
