package com.rfandango.haku_x

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Rect
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.PointF
import android.graphics.RectF
import android.graphics.RenderNode
import android.os.Build
import android.os.SystemClock
import android.util.AttributeSet
import android.util.Log
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import androidx.annotation.RequiresApi
import com.rfandango.haku_x.overlay.ControlId
import com.rfandango.haku_x.overlay.ControlKind
import com.rfandango.haku_x.overlay.ControlPainter
import com.rfandango.haku_x.overlay.ControlSpec
import com.rfandango.haku_x.overlay.GenreHud
import com.rfandango.haku_x.overlay.GenreHudPainter
import com.rfandango.haku_x.overlay.GenrePlacement
import com.rfandango.haku_x.overlay.HudConfig
import com.rfandango.haku_x.overlay.HudFunction
import com.rfandango.haku_x.overlay.HudIcon
import com.rfandango.haku_x.overlay.OverlayLayout
import com.rfandango.haku_x.overlay.OverlayStore
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * How the touch sticks turn a finger into an axis, for Settings/AppPrefs to
 * wire up: read the saved values into these vars at startup and assign again
 * whenever the user changes one (the PREF_* names are the suggested keys;
 * nothing here reads or writes prefs itself). Values are clamped where used,
 * so an out-of-range saved value cannot break the sticks. Changes apply to
 * the next touch sample, except [floatingCenter], which is taken when a
 * finger lands and held for that grab.
 *
 * Suggested wiring (coordinator, in AppPrefs/Settings):
 * ```
 * TouchStickOptions.floatingCenter =
 *   prefs.getBoolean(TouchStickOptions.PREF_FLOATING_CENTER, false)
 * TouchStickOptions.deadZone =
 *   prefs.getFloat(TouchStickOptions.PREF_DEAD_ZONE, TouchStickOptions.DEFAULT_DEAD_ZONE)
 * TouchStickOptions.responseExponent =
 *   prefs.getFloat(TouchStickOptions.PREF_RESPONSE_EXPONENT, TouchStickOptions.DEFAULT_RESPONSE_EXPONENT)
 * TouchStickOptions.sensitivityLeft =
 *   prefs.getFloat(TouchStickOptions.PREF_SENSITIVITY_LEFT, 1f)
 * TouchStickOptions.sensitivityRight =
 *   prefs.getFloat(TouchStickOptions.PREF_SENSITIVITY_RIGHT, 1f)
 * TouchStickOptions.smoothingMs =
 *   prefs.getFloat(TouchStickOptions.PREF_SMOOTHING_MS, TouchStickOptions.DEFAULT_SMOOTHING_MS)
 * ```
 */
object TouchStickOptions {
  const val PREF_FLOATING_CENTER = "touch_stick_floating_center"
  const val PREF_DEAD_ZONE = "touch_stick_dead_zone"
  const val PREF_RESPONSE_EXPONENT = "touch_stick_response_exponent"
  const val PREF_SENSITIVITY_LEFT = "touch_stick_sensitivity_left"
  const val PREF_SENSITIVITY_RIGHT = "touch_stick_sensitivity_right"
  const val PREF_SMOOTHING_MS = "touch_stick_smoothing_ms"

  const val DEFAULT_DEAD_ZONE = 0.09f
  const val DEFAULT_RESPONSE_EXPONENT = 1.5f
  const val DEFAULT_SMOOTHING_MS = 12f

  /**
   * True (opt-in; default is fixed): the stick's origin is where the finger lands, so landing
   * off-centre sends no deflection at all, and the drawn base sits under the
   * finger for that grab. False: the old fixed centre.
   */
  @Volatile var floatingCenter = false

  /** Radial dead zone, 0..0.45 of the radius, rescaled past it (no step). */
  @Volatile var deadZone = DEFAULT_DEAD_ZONE

  /**
   * Response curve exponent, 0.5..3: output magnitude is the rescaled
   * deflection to this power, direction preserved. 1 is linear; the default
   * 1.5 gives fine aim in the inner travel and full throw at the edge.
   */
  @Volatile var responseExponent = DEFAULT_RESPONSE_EXPONENT

  /** Per-stick output multiplier after the curve, clamped to full throw. */
  @Volatile var sensitivityLeft = 1f
  @Volatile var sensitivityRight = 1f

  /**
   * Light exponential smoothing time constant in ms, 0..60; 0 turns it off.
   * The default 12 ms takes the tremor out without a felt delay, and a
   * per-frame ticker finishes the approach if the finger stops moving.
   */
  @Volatile var smoothingMs = DEFAULT_SMOOTHING_MS

  fun resetDefaults() {
    floatingCenter = false
    deadZone = DEFAULT_DEAD_ZONE
    responseExponent = DEFAULT_RESPONSE_EXPONENT
    sensitivityLeft = 1f
    sensitivityRight = 1f
    smoothingMs = DEFAULT_SMOOTHING_MS
  }
}

/**
 * The on-screen controller, drawn like the original Xbox controller, each
 * control where and as large as the user put it (OverlayStore).
 *
 * Playing, touches drive the controls (ControllerListener). Editing, a
 * control is dragged to move it and resized by its corner handle or a pinch;
 * the editor bar (OverlayEditorBar) sizes, hides and resets, and saves.
 */
class OnScreenController @JvmOverloads constructor(
  context: Context,
  attrs: AttributeSet? = null,
  defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

  enum class Button {
    A, B, X, Y,
    DPAD_UP, DPAD_DOWN, DPAD_LEFT, DPAD_RIGHT,
    LEFT_TRIGGER, RIGHT_TRIGGER,
    START, BACK,
    LEFT_STICK_BUTTON, RIGHT_STICK_BUTTON,
    BLACK, WHITE,
  }

  enum class Stick { LEFT, RIGHT }

  interface ControllerListener {
    fun onButtonPressed(button: Button)
    fun onButtonReleased(button: Button)
    fun onStickMoved(stick: Stick, x: Float, y: Float)
    fun onStickPressed(stick: Stick)
    fun onStickReleased(stick: Stick)
  }

  /** The jewel was tapped, or the swipe up from the lower screen. */
  var onMenuButtonTapped: (() -> Unit)? = null
  /** Segunda etapa: HUD por gênero + barra rápida (Start/pausa/salvar/carregar). */
  var hudConfig: HudConfig = HudConfig()
    set(value) { field = value; resetAllInputs(); invalidate() }
  var onQuickSave: (() -> Unit)? = null
  var onQuickLoad: (() -> Unit)? = null
  /** Editing: the selected control changed (null: none). */
  var onSelectionChanged: ((ControlId?) -> Unit)? = null
  /** Editing: a size, visibility or the opacity changed. */
  var onLayoutChanged: (() -> Unit)? = null
  /**
   * Playing: whether the controls may redraw now, wanted since the given
   * uptime (ms); else they look as they did a while longer, the input already
   * sent (OverlayPacer). Null: at once.
   */
  var drawGate: ((Long) -> Boolean)? = null

  /** Theme changed in the quick menu: redraw every control in the new finish. */

  /* The theme's real image art (sprite atlas), decoded once per theme. */
  private fun themedPainter(): ControlPainter {
    val pal = com.rfandango.haku_x.ui.theme.AppTheme.palette(context)
    val res = com.rfandango.haku_x.ui.theme.ThemeArt.atlasRes(pal.id)
    val atlas = if (res != 0) BitmapFactory.decodeResource(resources, res) else null
    return ControlPainter(pal, atlas)
  }

  fun refreshTheme() {
    painter = themedPainter()
    looks.clear()
    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
      nodes.values.forEach { it.discardDisplayList() }
    }
    invalidate()
  }

  private var listener: ControllerListener? = null
  private var painter = themedPainter()
  private var layout: OverlayLayout? = null
  private var defaults: OverlayLayout? = null
  private val density = resources.displayMetrics.density

  // ---------------------------------------------------------------- playing
  private val held = HashMap<ControlId, Int>()          /* button controls: the pointer holding each */
  private val stickPointer = intArrayOf(-1, -1)
  /* A stick's cap as drawn: the finger's raw displacement from its origin,
   * clamped to the radius — not the curved/smoothed axis sent to the game,
   * so the cap stays under the finger. */
  private val stickPos = arrayOf(PointF(), PointF())
  /* Where a held stick measures from: where the finger landed (floating) or
   * the layout centre (fixed); the drawn base sits there while held. */
  private val stickOrigin = arrayOf(PointF(), PointF())
  private val stickFloating = BooleanArray(2)
  /* The axis: where it is heading (dead zone, curve, sensitivity applied)
   * and the smoothed value last sent. */
  private val stickTarget = arrayOf(PointF(), PointF())
  private val stickOut = arrayOf(PointF(), PointF())
  private val stickSampleMs = LongArray(2)
  private var dpadPointer = -1
  private var dpadBits = 0
  private var menuPointer = -1
  private var menuPressed = false
  // HUD de gênero: função segurada por ponteiro, barra rápida e deslize de câmera.
  private val heldGenre = HashMap<String, Int>()
  private var quickPointer = -1
  private var quickAction: String? = null
  private var cameraPointer = -1
  private var cameraLastX = 0f
  private var cameraLastY = 0f
  private var cameraLastMs = 0L
  private val cameraAxis = PointF()
  // Velocidade suavizada do dedo (px/ms), vetorial: a direção do deslize
  // é preservada em qualquer ângulo, sem travar nos eixos cardeais.
  private var cameraVelX = 0f
  private var cameraLoggedSens = -1f
  private var cameraVelY = 0f

  /** Only the jewel shows (a gamepad is attached, or the user hid the controls). */
  var minimal = false
    set(value) {
      if (field != value) {
        field = value
        resetAllInputs()
      }
    }

  /** Minimal, not even the jewel (a gamepad is attached): the swipe up and back open the menu. */
  var jewelHidden = false
    set(value) {
      if (field != value) {
        field = value
        resetAllInputs()
      }
    }

  /** Not drawn and not touchable while playing. */
  private fun off(s: ControlSpec): Boolean {
    if (!s.visible || (minimal && (s.id != ControlId.MENU || jewelHidden))) return true
    if (hudConfig.active) {
      // O HUD de gênero substitui face/gemas/gatilhos/direcional/menu/back/start
      // jogando E editando (o editor mostra o estilo selecionado, não o
      // tradicional); ficam o analógico esquerdo e (se ligado) o direito.
      return when (s.id) {
        ControlId.LEFT_STICK, ControlId.LEFT_STICK_CLICK -> false
        ControlId.RIGHT_STICK, ControlId.RIGHT_STICK_CLICK -> !hudConfig.rightStick
        else -> true
      }
    }
    return false
  }

  private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
  private val swipeUp = SwipeUpGestureRecognizer(
    minDistancePx = { max(height * 0.14f, touchSlop * 8f) },
    touchSlopPx = { touchSlop },
    canStartAt = { x, y -> y >= height * 0.35f && hit(x, y) == null && genreHit(x, y) == null && !genreDpadHit(x, y) && !(hudConfig.cameraSwipe && !minimal) },
    onTriggered = {
      releaseAll()
      onMenuButtonTapped?.invoke()
      invalidate()
    },
  )

  // ---------------------------------------------------------------- editing
  /** Editing the layout instead of playing: touches move and size the controls. */
  var editing = false
    set(value) {
      if (field == value) return
      field = value
      resetAllInputs()
      select(null)
      selectGenre(null)
      invalidate()
    }
  private var selected: ControlId? = null
  /** Editing a genre-HUD item instead: its "genre:item" key (see genreItems). */
  private var selectedGenre: String? = null
  /** Where the editor put the genre-HUD items, by "genre:item" key. */
  private var genrePlacements: MutableMap<String, GenrePlacement> = LinkedHashMap()
  private var dragPointer = -1
  private var dragMode = Drag.NONE
  private val dragOffset = PointF()
  private var pinchStart = 0f
  private var pinchStartRadius = 0f

  private enum class Drag { NONE, MOVE, RESIZE, PINCH }

  private val editPaint = Paint(Paint.ANTI_ALIAS_FLAG)
  private val dash = DashPathEffect(floatArrayOf(10f * density, 6f * density), 0f)
  private val box = RectF()

  init {
    setBackgroundColor(Color.TRANSPARENT)
  }

  fun setControllerListener(listener: ControllerListener) {
    this.listener = listener
  }

  override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
    super.onSizeChanged(w, h, oldw, oldh)
    if (w == 0 || h == 0) return
    val current = layout
    if (current == null || oldw == 0 || oldh == 0) {
      layout = OverlayStore.load(context, w.toFloat(), h.toFloat())
      genrePlacements = OverlayStore.loadGenre(context)
    } else {
      // Keep (unsaved) edits through a size change: everything scales with the view.
      val sx = w.toFloat() / oldw
      val sy = h.toFloat() / oldh
      for (s in current.controls.values) {
        s.cx *= sx
        s.cy *= sy
        s.radius *= sy
      }
      for (origin in stickOrigin) {
        origin.x *= sx
        origin.y *= sy
      }
    }
    defaults = OverlayStore.defaults(w.toFloat(), h.toFloat())
  }

  // =========================================================== drawing

  override fun onDraw(canvas: Canvas) {
    super.onDraw(canvas)
    val l = layout ?: return
    if (editing) {
      drawEditBackdrop(canvas)
    }
    val cached = !editing && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && canvas.isHardwareAccelerated
    for (s in l.controls.values) {
      // Editing shows the selected style: with a genre HUD on, the
      // traditional buttons it replaces stay out of the editor too (a
      // hidden stick still shows faint, so it can be shown again).
      if ((!editing && off(s)) ||
        (editing && hudConfig.active && s.id !in genreSticks())
      ) {
        continue
      }
      // Each control at its own opacity; editing, a hidden one stays faint
      // where it is, so it can be selected and shown again.
      val opacity = if (s.visible) s.opacity else 0.25f
      if (cached) {
        drawCached(canvas, s, opacity)
        continue
      }
      // A held stick is drawn around its origin (where the finger landed),
      // which can sit a radius away from its layout centre.
      val cx = if (s.id.kind == ControlKind.STICK) stickBaseX(stickIndex(s.id), s) else s.cx
      val cy = if (s.id.kind == ControlKind.STICK) stickBaseY(stickIndex(s.id), s) else s.cy
      val b = s.radius * ControlPainter.reach(s.id.kind) * 1.3f
      canvas.saveLayerAlpha(cx - b, cy - b, cx + b, cy + b, (opacity * 255).roundToInt())
      drawControl(canvas, s)
      canvas.restore()
    }
    // The genre HUD (its D-Pad included) draws while editing exactly as
    // while playing, so what is edited is what stays on screen after.
    if (hudConfig.active && !minimal) drawGenreHud(canvas)
    if (editing) {
      val sel = selected
      val selGenre = selectedGenre?.let { genreItem(it) }
      if (sel != null) {
        drawSelection(canvas, l[sel])
      } else if (selGenre != null) {
        val (cx, cy, r) = genreGeo(selGenre)
        drawSelectionBox(canvas, cx, cy, r, selGenre.title, genrePlacement(selGenre)?.visible != false)
      } else {
        editPaint.style = Paint.Style.FILL
        editPaint.textSize = 15f * density
        editPaint.textAlign = Paint.Align.CENTER
        editPaint.color = Color.argb(220, 255, 255, 255)
        editPaint.setShadowLayer(3f * density, 0f, 1f * density, Color.BLACK)
        canvas.drawText(hint, width / 2f, height * 0.42f, editPaint)
        editPaint.clearShadowLayer()
      }
    }
  }

  private val hint by lazy { context.getString(R.string.overlay_editor_hint) }

  /*
   * Playing: each control in its own display list and GPU layer, recorded
   * again only when it looks different (its state, its place), its opacity
   * applied as the layer is composited. Drawn whole at every touch event,
   * each through an offscreen layer with its gradients made anew, the
   * controls took the Galaxy Tab S9's render thread ~80% of a core while a
   * stick was held.
   */
  private data class Look(
    val cx: Float, val cy: Float, val r: Float,
    val pressed: Boolean, val kx: Float, val ky: Float, val dpad: Int,
  )

  private val nodes = HashMap<ControlId, RenderNode>()
  private val looks = HashMap<ControlId, Look>()

  private fun look(s: ControlSpec): Look = when (s.id.kind) {
    ControlKind.STICK -> {
      val i = stickIndex(s.id)
      Look(stickBaseX(i, s), stickBaseY(i, s), s.radius, stickPointer[i] != -1, stickPos[i].x, stickPos[i].y, 0)
    }
    ControlKind.DPAD -> Look(s.cx, s.cy, s.radius, dpadBits != 0, 0f, 0f, dpadBits)
    ControlKind.MENU -> Look(s.cx, s.cy, s.radius, menuPressed, 0f, 0f, 0)
    else -> Look(s.cx, s.cy, s.radius, s.id in held, 0f, 0f, 0)
  }

  @RequiresApi(Build.VERSION_CODES.Q)
  private fun drawCached(canvas: Canvas, s: ControlSpec, opacity: Float) {
    val node = nodes.getOrPut(s.id) { RenderNode(s.id.name).apply { setUseCompositingLayer(true, null) } }
    val look = look(s)
    if (looks[s.id] != look || !node.hasDisplayList()) {
      looks[s.id] = look
      val b = s.radius * ControlPainter.reach(s.id.kind) * 1.3f
      val left = floor(look.cx - b).toInt()
      val top = floor(look.cy - b).toInt()
      node.setPosition(left, top, ceil(look.cx + b).toInt(), ceil(look.cy + b).toInt())
      val c = node.beginRecording()
      c.translate(-left.toFloat(), -top.toFloat())
      drawControl(c, s)
      node.endRecording()
    }
    node.setAlpha(opacity)
    canvas.drawRenderNode(node)
  }

  /* What the controls show while playing: a touch that changes none of it draws nothing. */
  private fun shown(): Int {
    var h = held.keys.hashCode()
    h = 31 * h + heldGenre.keys.hashCode()
    h = 31 * h + (quickAction?.hashCode() ?: 0)
    h = 31 * h + dpadBits
    h = 31 * h + if (menuPressed) 1 else 0
    for (i in 0..1) {
      h = 31 * h + if (stickPointer[i] != -1) 1 else 0
      h = 31 * h + stickPos[i].x.toRawBits()
      h = 31 * h + stickPos[i].y.toRawBits()
      // Pushing past the edge drags the floating base along with the same
      // cap deflection; that move must redraw too.
      if (stickPointer[i] != -1) {
        h = 31 * h + stickOrigin[i].x.toRawBits()
        h = 31 * h + stickOrigin[i].y.toRawBits()
      }
    }
    return h
  }

  private fun drawControl(canvas: Canvas, s: ControlSpec) {
    when (s.id.kind) {
      ControlKind.STICK -> {
        val i = stickIndex(s.id)
        painter.draw(
          canvas, s, stickPointer[i] != -1, stickPos[i].x, stickPos[i].y,
          baseCx = stickBaseX(i, s), baseCy = stickBaseY(i, s),
        )
      }
      ControlKind.DPAD -> painter.draw(canvas, s, dpadBits != 0, dpad = dpadBits)
      ControlKind.MENU -> painter.draw(canvas, s, menuPressed)
      else -> painter.draw(canvas, s, s.id in held)
    }
  }

  /* A stick's drawn base centre: its origin while held, its layout centre else. */
  private fun stickBaseX(i: Int, s: ControlSpec) = if (stickPointer[i] != -1) stickOrigin[i].x else s.cx
  private fun stickBaseY(i: Int, s: ControlSpec) = if (stickPointer[i] != -1) stickOrigin[i].y else s.cy

  private fun drawEditBackdrop(canvas: Canvas) {
    canvas.drawColor(Color.argb(110, 0, 0, 0))
    editPaint.style = Paint.Style.STROKE
    editPaint.pathEffect = null
    editPaint.strokeWidth = 1f
    editPaint.color = Color.argb(30, 255, 255, 255)
    val step = height / 10f
    var x = width / 2f % step
    while (x < width) {
      canvas.drawLine(x, 0f, x, height.toFloat(), editPaint)
      x += step
    }
    var y = step
    while (y < height) {
      canvas.drawLine(0f, y, width.toFloat(), y, editPaint)
      y += step
    }
  }

  private fun drawSelection(canvas: Canvas, s: ControlSpec) {
    val b = s.radius * ControlPainter.reach(s.id.kind)
    drawSelectionBox(canvas, s.cx, s.cy, b, s.id.title, s.visible)
  }

  private fun drawSelectionBox(
    canvas: Canvas, cx: Float, cy: Float, b: Float, name: String, visible: Boolean,
  ) {
    box.set(cx - b, cy - b, cx + b, cy + b)
    editPaint.style = Paint.Style.STROKE
    editPaint.strokeWidth = 2f * density
    editPaint.pathEffect = dash
    editPaint.color = ACCENT
    canvas.drawRoundRect(box, 8f * density, 8f * density, editPaint)
    editPaint.pathEffect = null

    // The resize handle on the bottom-right corner, with a diagonal double arrow.
    val hr = handleRadius()
    editPaint.style = Paint.Style.FILL
    editPaint.color = ACCENT
    canvas.drawCircle(box.right, box.bottom, hr, editPaint)
    editPaint.style = Paint.Style.STROKE
    editPaint.strokeWidth = 2f * density
    editPaint.color = Color.WHITE
    canvas.drawCircle(box.right, box.bottom, hr, editPaint)
    val a = hr * 0.45f
    val hx = box.right
    val hy = box.bottom
    canvas.drawLine(hx - a, hy - a, hx + a, hy + a, editPaint)
    canvas.drawLine(hx + a, hy + a, hx + a * 0.1f, hy + a, editPaint)
    canvas.drawLine(hx + a, hy + a, hx + a, hy + a * 0.1f, editPaint)
    canvas.drawLine(hx - a, hy - a, hx - a * 0.1f, hy - a, editPaint)
    canvas.drawLine(hx - a, hy - a, hx - a, hy - a * 0.1f, editPaint)

    editPaint.style = Paint.Style.FILL
    editPaint.textSize = 14f * density
    editPaint.textAlign = Paint.Align.CENTER
    editPaint.color = Color.WHITE
    editPaint.setShadowLayer(3f * density, 0f, 1f * density, Color.BLACK)
    val title = if (visible) name else "$name (oculto)"
    val ty = if (box.top - 8f * density > 20f * density) box.top - 8f * density else box.bottom + 22f * density
    canvas.drawText(title, cx, ty, editPaint)
    editPaint.clearShadowLayer()
  }

  private fun handleRadius() = max(14f * density, height * 0.03f)

  // =========================================================== touches

  override fun onTouchEvent(event: MotionEvent): Boolean {
    if (layout == null) return false
    if (editing) {
      editTouch(event)
      invalidate()
    } else {
      val before = shown()
      playTouch(event)
      if (shown() != before) {
        redrawWanted()
      }
    }
    return true
  }

  /* Playing: a look changed, drawn once the gate lets it (drawGate), tried
   * again each display frame till then. */
  private var wantedSince = 0L

  private fun redrawWanted() {
    if (wantedSince == 0L) {
      wantedSince = SystemClock.uptimeMillis()
    }
    tryRedraw()
  }

  private val retryRedraw = Runnable { tryRedraw() }

  private fun tryRedraw() {
    if (wantedSince == 0L) {
      return
    }
    removeCallbacks(retryRedraw)
    // While a stick is held the cap must follow the finger: the gate may
    // hold a redraw back far longer (OverlayPacer) than aiming tolerates,
    // so a stick redraw waits STICK_REDRAW_CAP_MS at most. Other controls
    // keep the gate's own cap.
    val stickHeld = stickPointer[0] != -1 || stickPointer[1] != -1
    val waited = SystemClock.uptimeMillis() - wantedSince
    if (drawGate?.invoke(wantedSince) == false && !(stickHeld && waited >= STICK_REDRAW_CAP_MS)) {
      postOnAnimation(retryRedraw)
      return
    }
    wantedSince = 0L
    invalidate()
  }

  // ---------------------------------------------------------------- playing

  private fun playTouch(event: MotionEvent) {
    if (swipeUp.onTouchEvent(event)) {
      return
    }
    val index = event.actionIndex
    val pointer = event.getPointerId(index)
    when (event.actionMasked) {
      MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
        // Sticks want every sample as it happens, not batched per frame.
        requestUnbufferedDispatch(event)
        down(event.getX(index), event.getY(index), pointer, event.eventTime)
      }
      MotionEvent.ACTION_MOVE -> {
        requestUnbufferedDispatch(event)
        // The samples batched into this event, oldest first: the sticks
        // consume them all (origin following and smoothing see the real
        // path, not frame-sized jumps), sending only the newest. Buttons
        // and the D-pad act on the current position alone, as before.
        for (h in 0 until event.historySize) {
          val t = event.getHistoricalEventTime(h)
          for (i in 0 until event.pointerCount) {
            val p = event.getPointerId(i)
            val stick = stickPointer.indexOf(p)
            if (stick >= 0) {
              moveStick(stick, event.getHistoricalX(i, h), event.getHistoricalY(i, h), t, emit = false)
            }
            // A câmera também consome o caminho real do dedo, não só a
            // amostra mais recente de cada evento (senão o deslize anda
            // aos saltos do tamanho do frame).
            if (p == cameraPointer) {
              cameraMove(event.getHistoricalX(i, h), event.getHistoricalY(i, h), t, emit = false)
            }
          }
        }
        for (i in 0 until event.pointerCount) {
          move(event.getX(i), event.getY(i), event.getPointerId(i), event.eventTime)
        }
      }
      MotionEvent.ACTION_POINTER_UP -> up(pointer)
      MotionEvent.ACTION_UP -> {
        up(pointer)
        releaseAll() // the last finger: nothing can still be held
      }
      MotionEvent.ACTION_CANCEL -> releaseAll()
    }
  }

  /** The control a touch at (x, y) lands on: the nearest in reach, by the share of its reach. */
  private fun hit(x: Float, y: Float): ControlId? {
    val l = layout ?: return null
    var best: ControlId? = null
    var bestScore = Float.MAX_VALUE
    for (s in l.controls.values) {
      if (off(s)) continue
      val reach = s.radius * ControlPainter.reach(s.id.kind)
      val score = hypot(x - s.cx, y - s.cy) / reach
      if (score <= 1f && score < bestScore) {
        best = s.id
        bestScore = score
      }
    }
    return best
  }

  private fun down(x: Float, y: Float, pointer: Int, timeMs: Long) {
    if (hudConfig.active && !minimal) {
      quickHit(x, y)?.let { q ->
        if (quickPointer == -1) { quickPointer = pointer; quickAction = q.id }
        return
      }
      if (genreDpadHit(x, y) && dpadPointer == -1) {
        dpadPointer = pointer
        moveDpad(x, y)
        return
      }
      genreHit(x, y)?.let { f ->
        if (f.id !in heldGenre) pressGenre(f, pointer)
        return
      }
    }
    val id = hit(x, y)
    if (id == null) {
      // Deslize de câmera: dedo em área livre (metade direita) controla a mira.
      if (hudConfig.cameraSwipe && !minimal &&
        cameraPointer == -1 && x > width * 0.32f
      ) {
        cameraPointer = pointer
        cameraLastX = x; cameraLastY = y; cameraLastMs = timeMs
        cameraVelX = 0f; cameraVelY = 0f
        removeCallbacks(cameraDecay)
        removeCallbacks(cameraIdle)
      }
      return
    }
    when (id.kind) {
      ControlKind.MENU -> if (menuPointer == -1) {
        menuPointer = pointer
        menuPressed = true
      }
      ControlKind.STICK -> {
        val i = stickIndex(id)
        if (stickPointer[i] == -1) {
          val s = layout?.get(id) ?: return
          stickPointer[i] = pointer
          // Floating: the origin is where the finger landed, so this first
          // sample deflects nothing however off-centre the landing was.
          // Fixed: the layout centre, snapped to at once as before.
          stickFloating[i] = TouchStickOptions.floatingCenter
          if (stickFloating[i]) stickOrigin[i].set(x, y) else stickOrigin[i].set(s.cx, s.cy)
          stickTarget[i].set(0f, 0f)
          stickOut[i].set(0f, 0f)
          stickSampleMs[i] = timeMs
          moveStick(i, x, y, timeMs, snap = !stickFloating[i])
        }
      }
      ControlKind.DPAD -> if (dpadPointer == -1) {
        dpadPointer = pointer
        moveDpad(x, y)
      }
      else -> if (id !in held) press(id, pointer)
    }
  }

  private fun move(x: Float, y: Float, pointer: Int, timeMs: Long) {
    if (pointer == cameraPointer) {
      cameraMove(x, y, timeMs)
      return
    }
    if (pointer == quickPointer) {
      quickAction = quickHit(x, y)?.id
      return
    }
    heldGenre.entries.firstOrNull { it.value == pointer }?.let { (fid, _) ->
      // Mesma geometria do toque e do desenho: posição/tamanho EDITADOS.
      // Antes comparava com a posição de fábrica, então botão movido no
      // editor soltava com qualquer micro-movimento do dedo — segurar
      // Mira+Atirar juntos falhava, às vezes até um botão só.
      val geo = genreGeoOf(fid)
      if (geo != null) {
        val (cx, cy, r) = geo
        // Histerese larga (1,6x o raio): tremida do dedo segurando o
        // botão não solta; deslizar para outro botão livre continua trocando.
        if (hypot(x - cx, y - cy) > r * 1.6f) {
          releaseGenre(fid)
          genreHit(x, y)?.let { if (it.id !in heldGenre) pressGenre(it, pointer) }
        }
      }
      return
    }
    val l = layout ?: return
    if (pointer == menuPointer) {
      val s = l[ControlId.MENU]
      menuPressed = hypot(x - s.cx, y - s.cy) <= s.radius * ControlPainter.reach(ControlKind.MENU)
      return
    }
    for (i in 0..1) {
      if (stickPointer[i] == pointer) {
        moveStick(i, x, y, timeMs)
        return
      }
    }
    if (pointer == dpadPointer) {
      moveDpad(x, y)
      return
    }
    val id = held.entries.firstOrNull { it.value == pointer }?.key ?: return
    val s = l[id]
    if (hypot(x - s.cx, y - s.cy) <= s.radius * ControlPainter.reach(id.kind)) {
      return
    }
    // Sliding off a button releases it; onto another free one presses that (A to B and so on).
    release(id)
    val next = hit(x, y) ?: return
    if (next.kind != ControlKind.STICK && next.kind != ControlKind.DPAD && next.kind != ControlKind.MENU &&
      next !in held
    ) {
      press(next, pointer)
    }
  }

  private fun up(pointer: Int) {
    if (pointer == cameraPointer) {
      cameraPointer = -1
      removeCallbacks(cameraDecay)
      removeCallbacks(cameraIdle)
      postOnAnimation(cameraDecay)
    }
    if (pointer == quickPointer) {
      quickAction?.let { fireQuick(it) }
      quickAction = null
      quickPointer = -1
    }
    heldGenre.entries.filter { it.value == pointer }.map { it.key }.forEach(::releaseGenre)
    if (pointer == menuPointer) {
      if (menuPressed) {
        onMenuButtonTapped?.invoke()
      }
      menuPressed = false
      menuPointer = -1
    }
    for (i in 0..1) {
      if (stickPointer[i] == pointer) {
        releaseStick(i)
      }
    }
    if (pointer == dpadPointer) {
      dpadPointer = -1
      setDpad(0)
    }
    held.entries.filter { it.value == pointer }.map { it.key }.forEach(::release)
  }

  private fun releaseAll() {
    cameraPointer = -1
    cameraVelX = 0f; cameraVelY = 0f
    if (cameraAxis.x != 0f || cameraAxis.y != 0f) {
      cameraAxis.set(0f, 0f)
      listener?.onStickMoved(Stick.RIGHT, 0f, 0f)
    }
    removeCallbacks(cameraDecay)
    removeCallbacks(cameraIdle)
    quickAction = null
    quickPointer = -1
    heldGenre.keys.toList().forEach(::releaseGenre)
    swipeUp.reset()
    menuPressed = false
    menuPointer = -1
    for (i in 0..1) {
      if (stickPointer[i] != -1) releaseStick(i)
    }
    dpadPointer = -1
    setDpad(0)
    held.keys.toList().forEach(::release)
  }

  fun resetAllInputs() {
    releaseAll()
    invalidate()
  }

  override fun onDetachedFromWindow() {
    removeCallbacks(retryRedraw)
    removeCallbacks(stickTicker)
    stickTickerRunning = false
    wantedSince = 0L
    resetAllInputs()
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      nodes.values.forEach { it.discardDisplayList() }
    }
    nodes.clear()
    looks.clear()
    super.onDetachedFromWindow()
  }

  override fun onVisibilityChanged(changedView: View, visibility: Int) {
    super.onVisibilityChanged(changedView, visibility)
    if (changedView === this && visibility != VISIBLE) {
      resetAllInputs()
    }
  }

  private fun press(id: ControlId, pointer: Int) {
    held[id] = pointer
    buttonOf(id)?.let { listener?.onButtonPressed(it) }
  }

  private fun release(id: ControlId) {
    if (held.remove(id) != null) {
      buttonOf(id)?.let { listener?.onButtonReleased(it) }
    }
  }

  /*
   * One stick sample at (x, y). The cap follows the finger's raw displacement
   * from the origin (stickPos, for drawing); the axis sent is that
   * displacement through the rescaled dead zone, the response curve and the
   * per-stick sensitivity, lightly smoothed (TouchStickOptions). emit=false
   * for historical samples: they advance the origin and the smoothing, the
   * event's newest sample sends. snap: no smoothing ramp (fixed-centre
   * landing, as before).
   */
  private fun moveStick(i: Int, x: Float, y: Float, timeMs: Long, emit: Boolean = true, snap: Boolean = false) {
    val s = layout?.get(if (i == 0) ControlId.LEFT_STICK else ControlId.RIGHT_STICK) ?: return
    if (s.radius <= 0f) return
    var dx = (x - stickOrigin[i].x) / s.radius
    var dy = (y - stickOrigin[i].y) / s.radius
    var m = hypot(dx, dy)
    if (m > 1f) {
      if (stickFloating[i]) {
        // Pushed past the edge: the origin follows, staying one radius
        // behind the finger, so reversing answers at once instead of
        // first travelling back through the overshoot.
        stickOrigin[i].set(x - dx / m * s.radius, y - dy / m * s.radius)
      }
      dx /= m
      dy /= m
      m = 1f
    }
    stickPos[i].set(dx, dy)

    val deadZone = TouchStickOptions.deadZone.coerceIn(0f, 0.45f)
    val targetMag = if (m <= deadZone || m == 0f) {
      0f
    } else {
      // Rescaled, so the axis leaves the dead zone from 0, not from a step
      // of deadZone; then the curve, direction preserved throughout.
      val rescaled = (m - deadZone) / (1f - deadZone)
      val curved = rescaled.pow(TouchStickOptions.responseExponent.coerceIn(0.5f, 3f))
      val sensitivity = if (i == 0) TouchStickOptions.sensitivityLeft else TouchStickOptions.sensitivityRight
      (curved * sensitivity.coerceIn(0f, 3f)).coerceAtMost(1f)
    }
    if (targetMag == 0f) {
      stickTarget[i].set(0f, 0f)
    } else {
      stickTarget[i].set(dx / m * targetMag, dy / m * targetMag)
    }

    val tauMs = TouchStickOptions.smoothingMs.coerceIn(0f, 60f)
    if (snap || tauMs <= 0f) {
      stickOut[i].set(stickTarget[i].x, stickTarget[i].y)
    } else {
      val dtMs = (timeMs - stickSampleMs[i]).coerceIn(0L, 100L).toFloat()
      val alpha = 1f - exp(-dtMs / tauMs)
      stickOut[i].set(
        stickOut[i].x + (stickTarget[i].x - stickOut[i].x) * alpha,
        stickOut[i].y + (stickTarget[i].y - stickOut[i].y) * alpha,
      )
      if (hypot(stickTarget[i].x - stickOut[i].x, stickTarget[i].y - stickOut[i].y) < STICK_SETTLE) {
        stickOut[i].set(stickTarget[i].x, stickTarget[i].y)
      }
    }
    stickSampleMs[i] = timeMs
    if (emit) {
      listener?.onStickMoved(if (i == 0) Stick.LEFT else Stick.RIGHT, stickOut[i].x, stickOut[i].y)
    }
    // A finger that stops moving sends no more samples; the ticker finishes
    // the smoothing approach so a held stick reaches its target.
    if (stickOut[i].x != stickTarget[i].x || stickOut[i].y != stickTarget[i].y) {
      scheduleStickTicker()
    }
  }

  private var stickTickerRunning = false

  private val stickTicker = Runnable {
    stickTickerRunning = false
    val now = SystemClock.uptimeMillis()
    var again = false
    for (i in 0..1) {
      if (stickPointer[i] == -1) continue
      if (stickOut[i].x == stickTarget[i].x && stickOut[i].y == stickTarget[i].y) continue
      val tauMs = TouchStickOptions.smoothingMs.coerceIn(0f, 60f)
      if (tauMs <= 0f) {
        stickOut[i].set(stickTarget[i].x, stickTarget[i].y)
      } else {
        val dtMs = (now - stickSampleMs[i]).coerceIn(0L, 100L).toFloat()
        val alpha = 1f - exp(-dtMs / tauMs)
        stickOut[i].set(
          stickOut[i].x + (stickTarget[i].x - stickOut[i].x) * alpha,
          stickOut[i].y + (stickTarget[i].y - stickOut[i].y) * alpha,
        )
        if (hypot(stickTarget[i].x - stickOut[i].x, stickTarget[i].y - stickOut[i].y) < STICK_SETTLE) {
          stickOut[i].set(stickTarget[i].x, stickTarget[i].y)
        } else {
          again = true
        }
      }
      stickSampleMs[i] = now
      listener?.onStickMoved(if (i == 0) Stick.LEFT else Stick.RIGHT, stickOut[i].x, stickOut[i].y)
    }
    if (again) {
      scheduleStickTicker()
    }
  }

  private fun scheduleStickTicker() {
    if (!stickTickerRunning) {
      stickTickerRunning = true
      postOnAnimation(stickTicker)
    }
  }

  private fun releaseStick(i: Int) {
    stickPointer[i] = -1
    stickPos[i].set(0f, 0f)
    stickTarget[i].set(0f, 0f)
    stickOut[i].set(0f, 0f)
    listener?.onStickMoved(if (i == 0) Stick.LEFT else Stick.RIGHT, 0f, 0f)
  }

  /* Eight ways: 45-degree sectors around the axes; the middle is neutral. */
  private fun moveDpad(x: Float, y: Float) {
    val geo = if (hudConfig.active && hudConfig.dpad && !minimal) genreDpadGeo() else null
    val s = layout?.get(ControlId.DPAD)
    val cx = geo?.first ?: s?.cx ?: return
    val cy = geo?.second ?: s?.cy ?: return
    val radius = geo?.third ?: s?.radius ?: return
    val dx = x - cx
    val dy = y - cy
    var bits = 0
    if (hypot(dx, dy) > radius * 0.22f) {
      val deg = Math.toDegrees(atan2(dy, dx).toDouble()).toFloat() // 0 right, 90 down
      val sector = (((deg + 360f + 22.5f) % 360f) / 45f).toInt()
      bits = when (sector) {
        0 -> ControlPainter.DPAD_RIGHT
        1 -> ControlPainter.DPAD_RIGHT or ControlPainter.DPAD_DOWN
        2 -> ControlPainter.DPAD_DOWN
        3 -> ControlPainter.DPAD_DOWN or ControlPainter.DPAD_LEFT
        4 -> ControlPainter.DPAD_LEFT
        5 -> ControlPainter.DPAD_LEFT or ControlPainter.DPAD_UP
        6 -> ControlPainter.DPAD_UP
        else -> ControlPainter.DPAD_UP or ControlPainter.DPAD_RIGHT
      }
    }
    setDpad(bits)
  }

  private fun setDpad(bits: Int) {
    val changed = bits xor dpadBits
    if (changed == 0) return
    for ((bit, button) in DPAD_BUTTONS) {
      if (changed and bit != 0) {
        if (bits and bit != 0) listener?.onButtonPressed(button) else listener?.onButtonReleased(button)
      }
    }
    dpadBits = bits
  }

  private fun stickIndex(id: ControlId) = if (id == ControlId.LEFT_STICK) 0 else 1

  private fun buttonOf(id: ControlId): Button? = when (id) {
    ControlId.A -> Button.A
    ControlId.B -> Button.B
    ControlId.X -> Button.X
    ControlId.Y -> Button.Y
    ControlId.WHITE -> Button.WHITE
    ControlId.BLACK -> Button.BLACK
    ControlId.BACK -> Button.BACK
    ControlId.START -> Button.START
    ControlId.LEFT_TRIGGER -> Button.LEFT_TRIGGER
    ControlId.RIGHT_TRIGGER -> Button.RIGHT_TRIGGER
    ControlId.LEFT_STICK_CLICK -> Button.LEFT_STICK_BUTTON
    ControlId.RIGHT_STICK_CLICK -> Button.RIGHT_STICK_BUTTON
    else -> null
  }

  // ---------------------------------------------------------- HUD de gênero

  private data class QuickItem(val id: String, val label: String, val icon: HudIcon, val cx: Float, val r: Float)

  /**
   * One editable genre-HUD item: a function button, a quick-bar button or
   * the genre D-Pad, at its default place. The editor may move/resize/hide
   * it (GenrePlacement, keyed "genre:item"); playing and editing both draw
   * and hit it at the placed geometry, so the D-Pad edited is the D-Pad
   * that stays in the game.
   */
  private data class GenreItem(
    val key: String, val title: String,
    val defCx: Float, val defCy: Float, val defR: Float,
  )

  private fun genreKey(item: String) = "${hudConfig.genre.id}:$item"

  private fun genreItems(): List<GenreItem> {
    if (!hudConfig.active || width == 0) return emptyList()
    val size = hudConfig.size.coerceIn(0.6f, 1.6f)
    val items = ArrayList<GenreItem>()
    for (f in GenreHud.functions(hudConfig.genre)) {
      items += GenreItem(
        genreKey(f.id), f.label,
        f.xFrac * width, f.yFrac * height, f.rFrac * height * size,
      )
    }
    for (q in quickItems()) {
      items += GenreItem(genreKey("quick:${q.id}"), q.label, q.cx, quickBarY(), q.r)
    }
    genreDpadDefaultGeo()?.let { (cx, cy, r) ->
      items += GenreItem(genreKey("dpad"), "D-Pad", cx, cy, r)
    }
    return items
  }

  private fun genreItem(key: String): GenreItem? = genreItems().firstOrNull { it.key == key }

  private fun genrePlacement(item: GenreItem): GenrePlacement? = genrePlacements[item.key]

  /** The placement to edit: created at the item's current geometry on first touch. */
  private fun genrePlacementForEdit(item: GenreItem): GenrePlacement =
    genrePlacements.getOrPut(item.key) {
      GenrePlacement(item.defCx / width, item.defCy / height)
    }

  private fun genreGeo(item: GenreItem): Triple<Float, Float, Float> {
    val pl = genrePlacement(item)
    return if (pl == null) {
      Triple(item.defCx, item.defCy, item.defR)
    } else {
      Triple(pl.x * width, pl.y * height, item.defR * pl.scale)
    }
  }

  private fun genreGeoOf(itemId: String): Triple<Float, Float, Float>? =
    genreItem(genreKey(itemId))?.let { genreGeo(it) }

  /** Drawn/hittable now: hidden items only show faint while editing. */
  private fun genreItemShown(item: GenreItem): Boolean =
    editing || genrePlacement(item)?.visible != false

  private fun genreItemOpacity(item: GenreItem): Float {
    val pl = genrePlacement(item) ?: return 1f
    return if (pl.visible) pl.opacity else 0.25f
  }

  /** The traditional controls a genre HUD keeps: the sticks (and clicks). */
  private fun genreSticks(): Set<ControlId> =
    if (!hudConfig.active) emptySet()
    else if (hudConfig.rightStick) {
      setOf(
        ControlId.LEFT_STICK, ControlId.LEFT_STICK_CLICK,
        ControlId.RIGHT_STICK, ControlId.RIGHT_STICK_CLICK,
      )
    } else {
      setOf(ControlId.LEFT_STICK, ControlId.LEFT_STICK_CLICK)
    }

  private fun quickItems(): List<QuickItem> {
    if (!hudConfig.quickBar || width == 0) return emptyList()
    val h = height.toFloat()
    // Barra superior da arte aprovada: botões redondos com nome embaixo,
    // só "Salvar" e "Carregar" (sem "rápido", sem vazar da caixa).
    val items = listOf(
      Triple("start", "START", HudIcon.START),
      Triple("pausa", "Pausa", HudIcon.PAUSA),
      Triple("salvar", "Salvar", HudIcon.SALVAR),
      Triple("carregar", "Carregar", HudIcon.CARREGAR),
    )
    val r = h * 0.052f * hudConfig.size.coerceIn(0.6f, 1.6f)
    val gap = r * 1.15f
    var x = width * 0.575f
    return items.map { (id, label, icon) ->
      val cx = x + r
      x += r * 2f + gap
      QuickItem(id, label, icon, cx, r)
    }
  }

  private fun quickBarY() = height * 0.075f

  private var genreAtlasRes = 0
  private var genreAtlas: Bitmap? = null
  private val genrePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
  private val genreSrc = Rect()
  private val genreDst = RectF()

  private fun genreAtlasBitmap(): Bitmap? {
    val res = GenreHud.atlasRes(context, hudConfig.colorId)
    if (res != genreAtlasRes) {
      genreAtlasRes = res
      genreAtlas = if (res != 0) BitmapFactory.decodeResource(resources, res) else null
    }
    return genreAtlas
  }

  private fun drawGenreSprite(
    canvas: Canvas, cell: Int, cx: Float, cy: Float, r: Float, pressed: Boolean,
    opacityMul: Float = 1f,
  ): Boolean {
    val atlas = genreAtlasBitmap() ?: return false
    if (cell < 0) return false
    val col = cell % 5
    val row = cell / 5
    genreSrc.set(col * 256, row * 256, col * 256 + 256, row * 256 + 256)
    val rr = r * if (pressed) 0.93f else 1f
    genreDst.set(cx - rr, cy - rr, cx + rr, cy + rr)
    genrePaint.alpha = (((0.30f + 0.70f * hudConfig.opacity.coerceIn(0.1f, 1f) +
      if (pressed) 0.15f else 0f).coerceAtMost(1f)) * opacityMul * 255).toInt()
    canvas.drawBitmap(atlas, genreSrc, genreDst, genrePaint)
    genrePaint.alpha = 255
    return true
  }

  private fun drawGenreHud(canvas: Canvas) {
    val cfg = hudConfig
    val color = GenreHud.resolveColor(context, cfg.colorId)
    val size = cfg.size.coerceIn(0.6f, 1.6f)
    val opacity = cfg.opacity.coerceIn(0.1f, 1f)
    for (f in GenreHud.functions(cfg.genre)) {
      val item = genreItem(genreKey(f.id)) ?: continue
      if (!genreItemShown(item)) continue
      val (cx, cy, r) = genreGeo(item)
      val op = opacity * genreItemOpacity(item)
      // Arte fiel aprovada (disco preenche a célula); vetor só se o atlas faltar.
      if (!drawGenreSprite(
          canvas, GenreHud.cellFor(cfg.genre, f.id), cx, cy, r, f.id in heldGenre,
          genreItemOpacity(item),
        )
      ) {
        GenreHudPainter.drawButton(
          canvas, cx, cy, r,
          pressed = f.id in heldGenre, opacity = op,
          color = color, icon = f.icon, label = "",
        )
      }
      GenreHudPainter.drawLabelBelow(canvas, cx, cy, r, f.label, op)
      // Selinho do botão do Xbox atual da função (acompanha remapeamento).
      GenreHudPainter.drawSeal(canvas, cx, cy, r, cfg.buttonFor(f), op)
    }
    for (q in quickItems()) {
      val item = genreItem(genreKey("quick:${q.id}")) ?: continue
      if (!genreItemShown(item)) continue
      val (cx, cy, r) = genreGeo(item)
      val op = opacity * genreItemOpacity(item)
      if (!drawGenreSprite(
          canvas, GenreHud.quickCell(q.id), cx, cy, r, quickAction == q.id,
          genreItemOpacity(item),
        )
      ) {
        GenreHudPainter.drawButton(
          canvas, cx, cy, r,
          pressed = quickAction == q.id, opacity = op,
          color = color, icon = q.icon, label = "",
        )
      }
      GenreHudPainter.drawLabelBelow(canvas, cx, cy, r, q.label, op)
    }
    // D-Pad direcional em todos os gêneros, mesma cor/design dos botões,
    // na posição editada — presente editando e jogando.
    genreItem(genreKey("dpad"))?.takeIf { genreItemShown(it) }?.let { item ->
      val (cx, cy, r) = genreGeo(item)
      GenreHudPainter.drawDpad(canvas, cx, cy, r, dpadBits, opacity * genreItemOpacity(item), color)
    }
  }

  /** Centro e raio do D-Pad do HUD de gênero já na posição editada. */
  private fun genreDpadGeo(): Triple<Float, Float, Float>? =
    genreGeoOf("dpad")?.takeIf {
      genreItem(genreKey("dpad"))?.let { item -> genreItemShown(item) } == true
    }

  /** Centro e raio padrão do D-Pad do HUD de gênero, ou null se desligado. */
  private fun genreDpadDefaultGeo(): Triple<Float, Float, Float>? {
    if (!hudConfig.active || !hudConfig.dpad || minimal || width == 0) return null
    val r = height * 0.105f * hudConfig.size.coerceIn(0.6f, 1.6f) *
      hudConfig.dpadSize.coerceIn(0.7f, 1.5f)
    return when (hudConfig.dpadPosition) {
      "baixo" -> Triple(r * 1.25f, height - r * 1.45f, r)
      "cima" -> Triple(r * 1.25f, height * 0.42f, r)
      else -> {
        val stick = layout?.get(ControlId.LEFT_STICK)
        if (stick != null) {
          Triple(
            (stick.cx + stick.radius + r * 0.92f).coerceAtMost(width * 0.42f),
            (stick.cy + stick.radius * 0.85f).coerceAtMost(height - r * 1.45f),
            r,
          )
        } else {
          Triple(r * 1.25f, height - r * 1.45f, r)
        }
      }
    }
  }

  private fun genreDpadHit(x: Float, y: Float): Boolean {
    val (cx, cy, r) = genreDpadGeo() ?: return false
    return hypot(x - cx, y - cy) <= r * 1.25f
  }

  private fun genreHit(x: Float, y: Float): HudFunction? {
    if (!hudConfig.active) return null
    return GenreHud.functions(hudConfig.genre)
      .mapNotNull { f ->
        val item = genreItem(genreKey(f.id)) ?: return@mapNotNull null
        if (!genreItemShown(item)) return@mapNotNull null
        val (cx, cy, r) = genreGeo(item)
        val d = hypot(x - cx, y - cy)
        if (d <= r * 1.25f) f to d else null
      }
      .minByOrNull { it.second }?.first
  }

  private fun quickHit(x: Float, y: Float): QuickItem? {
    if (!hudConfig.active) return null
    return quickItems().firstOrNull { q ->
      val item = genreItem(genreKey("quick:${q.id}")) ?: return@firstOrNull false
      if (!genreItemShown(item)) return@firstOrNull false
      val (cx, cy, r) = genreGeo(item)
      hypot(x - cx, y - cy) <= r * 1.35f
    }
  }

  private fun pressGenre(f: HudFunction, pointer: Int) {
    heldGenre[f.id] = pointer
    listener?.onButtonPressed(hudConfig.buttonFor(f))
  }

  private fun releaseGenre(id: String) {
    if (heldGenre.remove(id) != null) {
      val f = GenreHud.functions(hudConfig.genre).firstOrNull { it.id == id } ?: return
      listener?.onButtonReleased(hudConfig.buttonFor(f))
    }
  }

  private fun fireQuick(id: String) {
    when (id) {
      "start" -> {
        listener?.onButtonPressed(Button.START)
        postDelayed({ listener?.onButtonReleased(Button.START) }, 120)
      }
      "pausa" -> onMenuButtonTapped?.invoke()
      "salvar" -> onQuickSave?.invoke()
      "carregar" -> onQuickLoad?.invoke()
    }
  }

  /* Deslize de toque = analógico direito, como jogo mobile original: a
   * câmera acompanha o dedo de forma suave e contínua, em qualquer
   * direção. A velocidade do dedo vira eixo por uma curva que já vence a
   * zona morta do jogo num deslize lento (antes o eixo era proporcional e
   * ficava em 0,09-0,26 num deslize normal: só mexia arrastando rápido ou
   * com a sensibilidade em 300%, e ainda aos trancos). */
  private val cameraDecay = object : Runnable {
    override fun run() {
      cameraAxis.x *= 0.78f
      cameraAxis.y *= 0.78f
      cameraVelX *= 0.78f
      cameraVelY *= 0.78f
      if (hypot(cameraAxis.x, cameraAxis.y) < 0.02f) {
        cameraAxis.set(0f, 0f)
        cameraVelX = 0f; cameraVelY = 0f
        listener?.onStickMoved(Stick.RIGHT, 0f, 0f)
        return
      }
      listener?.onStickMoved(Stick.RIGHT, cameraAxis.x, cameraAxis.y)
      postOnAnimation(this)
    }
  }

  // Dedo parado na tela: a câmera para. Mas o decaimento só assume depois
  // de 140 ms sem amostra — deslize lento gera eventos esparsos e, com os
  // 60 ms de antes, o eixo colapsava entre um evento e outro com o dedo
  // ainda deslizando (câmera aos trancos, sensação de travado).
  private val cameraIdle = Runnable {
    if (cameraPointer != -1) postOnAnimation(cameraDecay)
  }

  private fun cameraMove(x: Float, y: Float, timeMs: Long, emit: Boolean = true) {
    removeCallbacks(cameraDecay)
    removeCallbacks(cameraIdle)
    postDelayed(cameraIdle, 140L)
    val dt = (timeMs - cameraLastMs).coerceIn(1L, 100L).toFloat()
    // Velocidade instantânea do dedo (px/ms), suavizada de leve no tempo
    // e vetorial: direção preservada em qualquer ângulo, sem clamp por
    // eixo empurrando o movimento para cima/baixo/esquerda/direita.
    // A escala vai a 600%: em sensibilidade alta a suavização encurta
    // (tau 35 ms até 100%, ~12 ms em 600% — cerca de dois quadros numa
    // tela de 144 Hz), para aproveitar a taxa de amostragem alta do
    // toque em vez de atrasar a resposta atrás da média.
    val sens = hudConfig.cameraSensitivity.coerceIn(0.5f, 6f)
    val tauMs = (35f / sens).coerceIn(12f, 35f)
    val alpha = 1f - exp(-dt / tauMs)
    cameraVelX += ((x - cameraLastX) / dt - cameraVelX) * alpha
    cameraVelY += ((y - cameraLastY) / dt - cameraVelY) * alpha
    cameraLastX = x; cameraLastY = y; cameraLastMs = timeMs
    // Velocidade em alturas de tela por segundo -> magnitude do eixo.
    // Curva saturante com expoente < 1: deslize lento já sai da zona
    // morta e gira devagar, normal gira bem, rápido satura perto de 1.
    // A 100%: ~300 px/s -> ~0,44; ~800 px/s -> ~0,75; ~2000 px/s -> ~0,96
    // (numa tela de 1080 de altura). O slider 50-600% escala a curva.
    val speed = hypot(cameraVelX, cameraVelY) * 1000f / height.coerceAtLeast(1)
    if (sens != cameraLoggedSens) {
      cameraLoggedSens = sens
      Log.i("RespawnX", "SWIPE sens=${(sens * 100).toInt()}% tauMs=${tauMs.toInt()} dtMs=${dt.toInt()}")
    }
    val mag = (1f - exp(-speed * 1.6f * sens)).pow(0.8f)
    val velMag = hypot(cameraVelX, cameraVelY)
    if (velMag > 0.001f && mag > 0.01f) {
      cameraAxis.x = cameraVelX / velMag * mag
      cameraAxis.y = cameraVelY / velMag * mag
    } else {
      cameraAxis.set(0f, 0f)
    }
    if (emit && stickPointer[1] == -1) {
      listener?.onStickMoved(Stick.RIGHT, cameraAxis.x, cameraAxis.y)
    }
  }


  // ---------------------------------------------------------------- editing

  private fun editTouch(event: MotionEvent) {
    val l = layout ?: return
    val index = event.actionIndex
    when (event.actionMasked) {
      MotionEvent.ACTION_DOWN -> {
        val x = event.getX(index)
        val y = event.getY(index)
        dragPointer = event.getPointerId(index)
        val sel = selected
        if (sel != null && onHandle(l[sel], x, y)) {
          dragMode = Drag.RESIZE
          return
        }
        val selGenre = selectedGenre?.let { genreItem(it) }
        if (selGenre != null) {
          val (cx, cy, r) = genreGeo(selGenre)
          if (hypot(x - (cx + r), y - (cy + r)) <= handleRadius() * 1.6f) {
            dragMode = Drag.RESIZE
            return
          }
        }
        // O estilo selecionado é o que se edita: com HUD de gênero, os
        // botões dele (funções, barra rápida e D-Pad) vêm primeiro.
        val item = genreEditHit(x, y)
        if (item != null) {
          select(null)
          selectGenre(item.key)
          val (cx, cy, _) = genreGeo(item)
          dragMode = Drag.MOVE
          dragOffset.set(cx - x, cy - y)
          return
        }
        val id = editHit(x, y)
        selectGenre(null)
        select(id)
        if (id != null) {
          dragMode = Drag.MOVE
          dragOffset.set(l[id].cx - x, l[id].cy - y)
        } else {
          dragMode = Drag.NONE
        }
      }
      MotionEvent.ACTION_POINTER_DOWN -> {
        if (event.pointerCount == 2) {
          pinchStart = hypot(event.getX(0) - event.getX(1), event.getY(0) - event.getY(1))
          val sel = selected
          val selGenre = selectedGenre?.let { genreItem(it) }
          pinchStartRadius = when {
            sel != null -> l[sel].radius
            selGenre != null -> genreGeo(selGenre).third
            else -> return
          }
          dragMode = Drag.PINCH
        }
      }
      MotionEvent.ACTION_MOVE -> {
        val selGenre = selectedGenre?.let { genreItem(it) }
        if (selGenre != null) {
          val pl = genrePlacementForEdit(selGenre)
          when (dragMode) {
            Drag.MOVE -> {
              val i = event.findPointerIndex(dragPointer)
              if (i < 0) return
              pl.x = ((event.getX(i) + dragOffset.x) / width).coerceIn(0f, 1f)
              pl.y = ((event.getY(i) + dragOffset.y) / height).coerceIn(0f, 1f)
              onLayoutChanged?.invoke()
            }
            Drag.RESIZE -> {
              val i = event.findPointerIndex(dragPointer)
              if (i < 0) return
              val (cx, cy, _) = genreGeo(selGenre)
              val b = max(abs(event.getX(i) - cx), abs(event.getY(i) - cy))
              setGenreScale(selGenre, b / selGenre.defR)
            }
            Drag.PINCH -> if (event.pointerCount >= 2 && pinchStart > 0f) {
              val d = hypot(event.getX(0) - event.getX(1), event.getY(0) - event.getY(1))
              setGenreScale(selGenre, pinchStartRadius * d / pinchStart / selGenre.defR)
            }
            Drag.NONE -> {}
          }
          return
        }
        val sel = selected ?: return
        val s = l[sel]
        when (dragMode) {
          Drag.MOVE -> {
            val i = event.findPointerIndex(dragPointer)
            if (i < 0) return
            s.cx = (event.getX(i) + dragOffset.x).coerceIn(0f, width.toFloat())
            s.cy = (event.getY(i) + dragOffset.y).coerceIn(0f, height.toFloat())
            onLayoutChanged?.invoke()
          }
          Drag.RESIZE -> {
            val i = event.findPointerIndex(dragPointer)
            if (i < 0) return
            val b = max(abs(event.getX(i) - s.cx), abs(event.getY(i) - s.cy))
            setRadius(s, b / ControlPainter.reach(s.id.kind))
          }
          Drag.PINCH -> if (event.pointerCount >= 2 && pinchStart > 0f) {
            val d = hypot(event.getX(0) - event.getX(1), event.getY(0) - event.getY(1))
            setRadius(s, pinchStartRadius * d / pinchStart)
          }
          Drag.NONE -> {}
        }
      }
      MotionEvent.ACTION_POINTER_UP -> if (dragMode == Drag.PINCH) {
        dragMode = Drag.NONE
      }
      MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
        dragMode = Drag.NONE
        dragPointer = -1
      }
    }
  }

  /* Editing reaches hidden controls too, so they can be shown again; with
   * a genre HUD on, only the sticks it keeps are traditional controls. */
  private fun editHit(x: Float, y: Float): ControlId? {
    val l = layout ?: return null
    var best: ControlId? = null
    var bestScore = Float.MAX_VALUE
    for (s in l.controls.values) {
      if (hudConfig.active && s.id !in genreSticks()) continue
      val reach = s.radius * ControlPainter.reach(s.id.kind)
      val score = max(abs(x - s.cx), abs(y - s.cy)) / reach
      if (score <= 1f && score < bestScore) {
        best = s.id
        bestScore = score
      }
    }
    return best
  }

  /** The genre-HUD item a touch lands on while editing (hidden ones too). */
  private fun genreEditHit(x: Float, y: Float): GenreItem? =
    genreItems()
      .map { item ->
        val (cx, cy, r) = genreGeo(item)
        item to (max(abs(x - cx), abs(y - cy)) / r)
      }
      .filter { it.second <= 1f }
      .minByOrNull { it.second }?.first

  private fun setGenreScale(item: GenreItem, scale: Float) {
    val r = (item.defR * scale).coerceIn(
      OverlayStore.minRadius(height.toFloat()), OverlayStore.maxRadius(height.toFloat()),
    )
    genrePlacementForEdit(item).scale = r / item.defR
    onLayoutChanged?.invoke()
  }

  private fun onHandle(s: ControlSpec, x: Float, y: Float): Boolean {
    val b = s.radius * ControlPainter.reach(s.id.kind)
    return hypot(x - (s.cx + b), y - (s.cy + b)) <= handleRadius() * 1.6f
  }

  private fun setRadius(s: ControlSpec, r: Float) {
    s.radius = r.coerceIn(OverlayStore.minRadius(height.toFloat()), OverlayStore.maxRadius(height.toFloat()))
    onLayoutChanged?.invoke()
  }

  private fun select(id: ControlId?) {
    if (selected != id) {
      selected = id
      onSelectionChanged?.invoke(id)
    }
  }

  private fun selectGenre(key: String?) {
    if (selectedGenre != key) {
      selectedGenre = key
      onSelectionChanged?.invoke(null)
    }
  }

  /** The control being edited, or null. */
  fun selectedControl(): ControlId? = selected

  /** Anything selected in the editor (traditional control or genre item). */
  fun hasSelection(): Boolean = selected != null || selectedGenre != null

  /** The selected item's name for the editor bar, or null. */
  fun selectedTitle(): String? =
    selected?.title ?: selectedGenre?.let { genreItem(it)?.title }

  /**
   * The selected control's size against its default, in percent; none
   * selected, every control's if they share one, else null (they differ).
   */
  fun scalePercent(): Int? {
    val l = layout ?: return null
    val d = defaults ?: return null
    fun percent(id: ControlId) = (l[id].radius / d[id].radius * 100f).roundToInt()
    selectedGenre?.let { key ->
      val item = genreItem(key) ?: return null
      return ((genrePlacement(item)?.scale ?: 1f) * 100f).roundToInt()
    }
    val id = selected
    if (id != null) {
      return percent(id)
    }
    if (hudConfig.active) {
      return genreItems()
        .map { ((genrePlacement(it)?.scale ?: 1f) * 100f).roundToInt() }
        .distinct().singleOrNull()
    }
    return l.controls.keys.map(::percent).distinct().singleOrNull()
  }

  fun isSelectedVisible(): Boolean =
    selected?.let { layout?.get(it)?.visible }
      ?: selectedGenre?.let { genreItem(it)?.let { item -> genrePlacement(item)?.visible } }
      ?: true

  /** Grows or shrinks the selected control (none selected: every control of
   *  the selected style, each in place). */
  fun resize(factor: Float) {
    val l = layout ?: return
    selectedGenre?.let { key ->
      genreItem(key)?.let { setGenreScale(it, (genrePlacement(it)?.scale ?: 1f) * factor) }
      invalidate()
      return
    }
    if (selected == null && hudConfig.active) {
      for (item in genreItems()) {
        setGenreScale(item, (genrePlacement(item)?.scale ?: 1f) * factor)
      }
      for (id in genreSticks()) setRadius(l[id], l[id].radius * factor)
      invalidate()
      return
    }
    val targets = selected?.let { listOf(l[it]) } ?: l.controls.values
    for (s in targets) {
      setRadius(s, s.radius * factor)
    }
    invalidate()
  }

  /** Hides the selected control, or shows it again (the jewel always stays: it opens the menu). */
  fun toggleSelectedVisible() {
    val l = layout ?: return
    selectedGenre?.let { key ->
      genreItem(key)?.let { item ->
        val pl = genrePlacementForEdit(item)
        pl.visible = !pl.visible
      }
      onLayoutChanged?.invoke()
      invalidate()
      return
    }
    val id = selected ?: return
    if (id == ControlId.MENU) return
    l[id].visible = !l[id].visible
    onLayoutChanged?.invoke()
    invalidate()
  }

  /**
   * The selected control's opacity in percent; none selected, every
   * control's if they share one, else null (they differ).
   */
  fun opacityPercent(): Int? {
    val l = layout ?: return null
    selectedGenre?.let { key ->
      val item = genreItem(key) ?: return null
      return ((genrePlacement(item)?.opacity ?: 1f) * 100f).roundToInt()
    }
    val id = selected
    if (id != null) {
      return (l[id].opacity * 100f).roundToInt()
    }
    if (hudConfig.active) {
      return genreItems()
        .map { ((genrePlacement(it)?.opacity ?: 1f) * 100f).roundToInt() }
        .distinct().singleOrNull()
    }
    val all = l.controls.values.map { (it.opacity * 100f).roundToInt() }.distinct()
    return all.singleOrNull()
  }

  /** Makes the selected control (none selected: every control of the
   *  selected style) more or less see-through. */
  fun changeOpacity(delta: Float) {
    val l = layout ?: return
    fun stepped(v: Float) =
      (((v + delta) * 10f).roundToInt() / 10f).coerceIn(OverlayStore.MIN_OPACITY, 1f)
    selectedGenre?.let { key ->
      genreItem(key)?.let { item ->
        val pl = genrePlacementForEdit(item)
        pl.opacity = stepped(pl.opacity)
      }
      onLayoutChanged?.invoke()
      invalidate()
      return
    }
    if (selected == null && hudConfig.active) {
      for (item in genreItems()) {
        val pl = genrePlacementForEdit(item)
        pl.opacity = stepped(pl.opacity)
      }
      for (id in genreSticks()) l[id].opacity = stepped(l[id].opacity)
      onLayoutChanged?.invoke()
      invalidate()
      return
    }
    val targets = selected?.let { listOf(l[it]) } ?: l.controls.values
    for (s in targets) {
      // In whole steps, so the controls changed together stay equal.
      s.opacity = stepped(s.opacity)
    }
    onLayoutChanged?.invoke()
    invalidate()
  }

  /** Keeps the layout (traditional and genre placements) for the next game. */
  fun saveLayout() {
    val l = layout ?: return
    OverlayStore.save(context, l, width.toFloat(), height.toFloat(), genrePlacements)
  }

  /** The default layout of the selected style (kept once saved). */
  fun resetLayout() {
    if (width == 0 || height == 0) return
    if (hudConfig.active) {
      // Só o estilo em edição: itens do gênero atual e os analógicos que
      // ele mantém voltam ao padrão; o layout tradicional fica como está.
      val prefix = "${hudConfig.genre.id}:"
      genrePlacements.keys.removeAll { it.startsWith(prefix) }
      val d = OverlayStore.defaults(width.toFloat(), height.toFloat())
      val l = layout
      if (l != null) {
        for (id in genreSticks()) {
          val from = d[id]
          val to = l[id]
          to.cx = from.cx; to.cy = from.cy; to.radius = from.radius
          to.visible = from.visible; to.opacity = from.opacity
        }
      }
    } else {
      layout = OverlayStore.defaults(width.toFloat(), height.toFloat())
    }
    select(null)
    selectGenre(null)
    onLayoutChanged?.invoke()
    invalidate()
  }

  /** Drops unsaved edits (traditional and genre placements). */
  fun reloadLayout() {
    if (width == 0 || height == 0) return
    layout = OverlayStore.load(context, width.toFloat(), height.toFloat())
    genrePlacements = OverlayStore.loadGenre(context)
    select(null)
    selectGenre(null)
    onLayoutChanged?.invoke()
    invalidate()
  }

  private companion object {
    /** A held stick's redraw waits this long at most behind the draw gate. */
    const val STICK_REDRAW_CAP_MS = 50L
    /** Smoothing is done once the axis is this close to its target. */
    const val STICK_SETTLE = 0.002f
    val ACCENT = 0xFF8BC34A.toInt()
    val DPAD_BUTTONS = listOf(
      ControlPainter.DPAD_UP to Button.DPAD_UP,
      ControlPainter.DPAD_DOWN to Button.DPAD_DOWN,
      ControlPainter.DPAD_LEFT to Button.DPAD_LEFT,
      ControlPainter.DPAD_RIGHT to Button.DPAD_RIGHT,
    )
  }
}
