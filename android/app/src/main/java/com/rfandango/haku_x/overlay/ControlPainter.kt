package com.rfandango.haku_x.overlay

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.Typeface
import com.rfandango.haku_x.ui.theme.DefaultPalette
import com.rfandango.haku_x.ui.theme.RespawnPalette
import com.rfandango.haku_x.ui.theme.ThemeArt
import com.rfandango.haku_x.ui.theme.ThemeFinish
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Draws the controls the way the original Xbox controller looks: face buttons
 * as glossy coloured jewels with the letter set in, white and black jewels,
 * concave dark thumbsticks with their cross grooves, the black D-pad disc with
 * its raised cross, the small black back and start buttons, and the jewel with
 * the green X in the middle.
 */
class ControlPainter(private val pal: RespawnPalette = DefaultPalette, private val atlas: Bitmap? = null) {
  private val p = Paint(Paint.ANTI_ALIAS_FLAG)
  private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
    textAlign = Paint.Align.CENTER
    typeface = Typeface.create(pal.viewFont, Typeface.BOLD)
  }
  private val rect = RectF()
  private val path = Path()
  private val bar = Path()

  private class Jewel(val light: Int, val base: Int, val dark: Int)

  /* The theme's jewels: face buttons in the palette's colours, glossy and
   * translucent over the game (the control's own opacity still applies). */
  private fun jewelOf(base: Int) = Jewel(mix(base, 0xFFFFFFFF.toInt(), 0.55f), base, mix(base, 0xFF000000.toInt(), 0.55f))

  private val jewels = mapOf(
    ControlId.A to jewelOf(pal.primaryInt),
    ControlId.B to jewelOf(pal.tertiaryInt),
    ControlId.X to jewelOf(mix(pal.primaryInt, pal.tertiaryInt, 0.5f)),
    ControlId.Y to jewelOf(mix(pal.secondaryInt, pal.primaryInt, 0.45f)),
    ControlId.WHITE to jewelOf(pal.onSurfaceInt),
    ControlId.BLACK to jewelOf(pal.surfaceInt),
  )
  private val clickJewel = jewelOf(pal.containerInt)

  /**
   * One control. pressed: held; kx, ky: a stick's deflection (-1..1);
   * dpad: the D-pad's held directions (DPAD_* bits). baseCx/baseCy: where a
   * stick's base is drawn — its layout centre, or where the finger landed
   * while it is held with a floating centre (OnScreenController).
   */
  fun draw(
    c: Canvas, s: ControlSpec, pressed: Boolean, kx: Float = 0f, ky: Float = 0f, dpad: Int = 0,
    baseCx: Float = s.cx, baseCy: Float = s.cy,
  ) {
    if (pal.themed && atlas != null) { spriteDraw(c, s, pressed, kx, ky, dpad, baseCx, baseCy); return }
    if (pal.themed) { themedDraw(c, s, pressed, kx, ky, dpad, baseCx, baseCy); return }
    when (s.id.kind) {
      ControlKind.FACE -> face(c, s, pressed)
      ControlKind.GEM -> gem(c, s, pressed)
      ControlKind.PILL -> pill(c, s, pressed)
      ControlKind.STICK -> stick(c, s, kx, ky, baseCx, baseCy)
      ControlKind.DPAD -> dpad(c, s, dpad)
      ControlKind.TRIGGER -> trigger(c, s, pressed)
      ControlKind.CLICK -> click(c, s, pressed)
      ControlKind.MENU -> menu(c, s, pressed)
    }
  }

  /*
   * The dark recess the control sits in, with a faint edge to read on any
   * picture. The sticks' and the D-pad's are large, so they're only a tint
   * (fill): the game shows through them.
   */
  private fun socket(c: Canvas, cx: Float, cy: Float, r: Float, fill: Int = 150) {
    p.shader = null
    p.style = Paint.Style.FILL
    p.color = withAlpha(pal.backgroundInt, fill)
    c.drawCircle(cx, cy, r, p)
    p.style = Paint.Style.STROKE
    p.strokeWidth = maxOf(2f, r * 0.03f)
    p.color = withAlpha(pal.primaryInt, 150)
    c.drawCircle(cx, cy, r, p)
  }

  private fun jewel(c: Canvas, cx: Float, cy: Float, r0: Float, j: Jewel, pressed: Boolean) {
    val r = if (pressed) r0 * 0.94f else r0
    p.style = Paint.Style.FILL
    shade(RadialGradient(
      cx - r * 0.35f, cy - r * 0.4f, r * 1.45f,
      intArrayOf(if (pressed) j.base else j.light, j.base, j.dark),
      floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP,
    ))
    c.drawCircle(cx, cy, r, p)
    p.shader = null
    p.style = Paint.Style.STROKE
    p.strokeWidth = r * 0.06f
    p.color = withAlpha(j.dark, 200)
    c.drawCircle(cx, cy, r * 0.97f, p)
    // The glossy highlight across the top.
    rect.set(cx - r * 0.55f, cy - r * 0.84f, cx + r * 0.55f, cy - r * 0.16f)
    p.style = Paint.Style.FILL
    shade(LinearGradient(
      0f, rect.top, 0f, rect.bottom,
      Color.argb(if (pressed) 60 else 150, 255, 255, 255), Color.argb(0, 255, 255, 255), Shader.TileMode.CLAMP,
    ))
    c.drawOval(rect, p)
    p.shader = null
  }

  private fun face(c: Canvas, s: ControlSpec, pressed: Boolean) {
    val j = jewels.getValue(s.id)
    socket(c, s.cx, s.cy, s.radius * 1.13f)
    jewel(c, s.cx, s.cy, s.radius, j, pressed)
    // The letter set into the jewel: a light edge under a darker cut.
    text.textSize = s.radius * 0.95f
    val base = s.cy + text.textSize * 0.35f
    text.color = Color.argb(90, 255, 255, 255)
    c.drawText(s.id.label, s.cx, base + s.radius * 0.05f, text)
    text.color = withAlpha(j.dark, 215)
    c.drawText(s.id.label, s.cx, base, text)
  }

  private fun gem(c: Canvas, s: ControlSpec, pressed: Boolean) {
    socket(c, s.cx, s.cy, s.radius * 1.15f)
    jewel(c, s.cx, s.cy, s.radius, jewels.getValue(s.id), pressed)
  }

  private fun click(c: Canvas, s: ControlSpec, pressed: Boolean) {
    socket(c, s.cx, s.cy, s.radius * 1.15f)
    jewel(c, s.cx, s.cy, s.radius, clickJewel, pressed)
    text.textSize = s.radius * 0.7f
    text.color = withAlpha(pal.onSurfaceInt, 230)
    c.drawText(s.id.label, s.cx, s.cy + text.textSize * 0.35f, text)
  }

  /* Back and start: small black ovals with their name on them. */
  private fun pill(c: Canvas, s: ControlSpec, pressed: Boolean) {
    val r = s.radius
    val hw = r * 1.5f
    val hh = r * 0.68f
    rect.set(s.cx - hw - r * 0.15f, s.cy - hh - r * 0.15f, s.cx + hw + r * 0.15f, s.cy + hh + r * 0.15f)
    p.shader = null
    p.style = Paint.Style.FILL
    p.color = withAlpha(pal.backgroundInt, 150)
    c.drawRoundRect(rect, hh + r * 0.15f, hh + r * 0.15f, p)
    p.style = Paint.Style.STROKE
    p.strokeWidth = maxOf(2f, r * 0.04f)
    p.color = withAlpha(pal.primaryInt, 150)
    c.drawRoundRect(rect, hh + r * 0.15f, hh + r * 0.15f, p)

    rect.set(s.cx - hw, s.cy - hh, s.cx + hw, s.cy + hh)
    p.style = Paint.Style.FILL
    shade(LinearGradient(
      0f, rect.top, 0f, rect.bottom,
      if (pressed) pal.surfaceInt else pal.containerInt, pal.backgroundInt, Shader.TileMode.CLAMP,
    ))
    c.drawRoundRect(rect, hh, hh, p)
    rect.set(s.cx - hw * 0.7f, s.cy - hh * 0.85f, s.cx + hw * 0.7f, s.cy - hh * 0.1f)
    shade(LinearGradient(
      0f, rect.top, 0f, rect.bottom,
      Color.argb(if (pressed) 30 else 90, 255, 255, 255), Color.argb(0, 255, 255, 255), Shader.TileMode.CLAMP,
    ))
    c.drawOval(rect, p)
    p.shader = null

    text.textSize = r * 0.5f
    text.letterSpacing = 0.08f
    text.color = if (pressed) withAlpha(pal.onSurfaceVariantInt, 200) else withAlpha(pal.onSurfaceInt, 230)
    c.drawText(s.id.label, s.cx, s.cy + text.textSize * 0.36f, text)
    text.letterSpacing = 0f
  }

  /* A thumbstick: the dark base, the cap moved by the deflection, concave with the cross grooves. */
  private fun stick(c: Canvas, s: ControlSpec, kx: Float, ky: Float, baseCx: Float, baseCy: Float) {
    val r = s.radius
    socket(c, baseCx, baseCy, r, fill = WELL_FILL)
    val kr = r * 0.58f
    val travel = r - kr * 0.75f
    val x = baseCx + kx * travel
    val y = baseCy + ky * travel

    // Everything concentric, lit straight from above: a soft shadow all round
    // the cap, the cap brighter at the top, the dish darker at the top (concave).
    p.style = Paint.Style.FILL
    shade(RadialGradient(
      x, y, kr * 1.2f,
      intArrayOf(Color.argb(110, 0, 0, 0), Color.argb(110, 0, 0, 0), Color.argb(0, 0, 0, 0)),
      floatArrayOf(0f, 0.8f, 1f), Shader.TileMode.CLAMP,
    ))
    c.drawCircle(x, y, kr * 1.2f, p)
    shade(LinearGradient(
      0f, y - kr, 0f, y + kr,
      intArrayOf(pal.containerInt, pal.surfaceInt, pal.backgroundInt),
      floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP,
    ))
    c.drawCircle(x, y, kr, p)
    val dish = kr * 0.74f
    shade(LinearGradient(
      0f, y - dish, 0f, y + dish,
      pal.backgroundInt, pal.containerInt, Shader.TileMode.CLAMP,
    ))
    c.drawCircle(x, y, dish, p)
    p.shader = null
    p.style = Paint.Style.STROKE
    p.strokeCap = Paint.Cap.ROUND
    p.strokeWidth = kr * 0.07f
    p.color = withAlpha(pal.primaryInt, 190)
    for ((dx, dy) in AXES) {
      c.drawLine(x + dx * kr * 0.2f, y + dy * kr * 0.2f, x + dx * kr * 0.6f, y + dy * kr * 0.6f, p)
    }
    p.strokeCap = Paint.Cap.BUTT
  }

  /*
   * The D-pad, as on the Duke S: a black cross with round-ended arms and a
   * dished centre, in a round recess. It rocks on its centre: a held arm
   * sinks (darker towards its end) and the opposite one rises (catches the
   * light); the cross itself stays put.
   */
  private fun dpad(c: Canvas, s: ControlSpec, bits: Int) {
    val r = s.radius
    socket(c, s.cx, s.cy, r, fill = WELL_FILL)

    val cx = s.cx
    val cy = s.cy
    val aw = r * 0.29f
    val al = r * 0.84f
    // One outline for the cross (two overlapping bars would stroke a seam in the middle).
    path.reset()
    path.addRoundRect(cx - aw, cy - al, cx + aw, cy + al, aw * 0.85f, aw * 0.85f, Path.Direction.CW)
    bar.reset()
    bar.addRoundRect(cx - al, cy - aw, cx + al, cy + aw, aw * 0.85f, aw * 0.85f, Path.Direction.CW)
    path.op(bar, Path.Op.UNION)

    // Its shadow in the recess (light from above), then the cross.
    p.style = Paint.Style.FILL
    p.shader = null
    p.color = Color.argb(140, 0, 0, 0)
    c.save()
    c.translate(0f, r * 0.05f)
    c.drawPath(path, p)
    c.restore()
    shade(LinearGradient(
      0f, cy - al, 0f, cy + al, pal.containerInt, pal.backgroundInt, Shader.TileMode.CLAMP,
    ))
    c.drawPath(path, p)

    // The tilt: one gradient over the whole cross along the held direction
    // (a diagonal for two), down into the recess on the held side, clear at
    // the centre, up into the light on the other. The side arms take the
    // same slope across their width, so nothing ends in an edge.
    var tx = 0f
    var ty = 0f
    for ((bit, dx, dy) in DIRS) {
      if (bits and bit != 0) {
        tx += dx
        ty += dy
      }
    }
    val tl = hypot(tx, ty)
    if (tl > 0f) {
      val ux = tx / tl
      val uy = ty / tl
      c.save()
      c.clipPath(path)
      shade(LinearGradient(
        cx + ux * al, cy + uy * al, cx - ux * al, cy - uy * al,
        intArrayOf(Color.argb(200, 0, 0, 0), Color.argb(0, 0, 0, 0), Color.argb(0, 255, 255, 255), Color.argb(70, 255, 255, 255)),
        floatArrayOf(0f, 0.5f, 0.5f, 1f),
        Shader.TileMode.CLAMP,
      ))
      c.drawRect(cx - al, cy - al, cx + al, cy + al, p)
      c.restore()
    }
    p.shader = null
    p.style = Paint.Style.STROKE
    p.strokeWidth = maxOf(1.5f, r * 0.02f)
    p.color = Color.argb(150, 0, 0, 0)
    c.drawPath(path, p)

    // The dish in the middle, darker at the top (concave under light from above).
    val dish = aw * 0.75f
    p.style = Paint.Style.FILL
    shade(LinearGradient(
      0f, cy - dish, 0f, cy + dish, pal.backgroundInt, pal.containerInt, Shader.TileMode.CLAMP,
    ))
    c.drawCircle(cx, cy, dish, p)
    p.shader = null
  }

  /* A trigger: the rounded grip shape of the Duke's L and R, its outer top corner swept. */
  private fun trigger(c: Canvas, s: ControlSpec, pressed: Boolean) {
    val r = s.radius
    val right = s.id == ControlId.RIGHT_TRIGGER
    val hw = r * 1.05f
    val hh = r * 0.82f
    rect.set(s.cx - hw, s.cy - hh, s.cx + hw, s.cy + hh)
    val big = r * 0.95f
    val small = r * 0.32f
    // Corner radii: top-left, top-right, bottom-right, bottom-left (x, y pairs).
    val radii = if (right) {
      floatArrayOf(small, small, big, big, small, small, small, small)
    } else {
      floatArrayOf(big, big, small, small, small, small, small, small)
    }
    path.reset()
    path.addRoundRect(rect, radii, Path.Direction.CW)
    p.shader = null
    p.style = Paint.Style.FILL
    p.color = withAlpha(pal.backgroundInt, 150)
    c.save()
    c.translate(0f, r * 0.08f)
    c.drawPath(path, p)
    c.restore()
    shade(LinearGradient(
      0f, rect.top, 0f, rect.bottom,
      if (pressed) pal.outlineInt else pal.containerInt,
      if (pressed) pal.surfaceInt else pal.backgroundInt,
      Shader.TileMode.CLAMP,
    ))
    c.drawPath(path, p)
    p.shader = null
    p.style = Paint.Style.STROKE
    p.strokeWidth = maxOf(2f, r * 0.03f)
    p.color = withAlpha(pal.primaryInt, 160)
    c.drawPath(path, p)

    text.textSize = r * 0.8f
    text.color = withAlpha(pal.onSurfaceInt, 235)
    c.drawText(s.id.label, s.cx, s.cy + text.textSize * 0.35f, text)
  }

  /* The jewel in the middle of the controller: black glass with a green dot. Opens the menu. */
  private fun menu(c: Canvas, s: ControlSpec, pressed: Boolean) {
    val r = s.radius
    socket(c, s.cx, s.cy, r * 1.1f)
    p.style = Paint.Style.FILL
    shade(RadialGradient(
      s.cx - r * 0.3f, s.cy - r * 0.35f, r * 1.4f,
      intArrayOf(pal.containerInt, pal.surfaceInt, pal.backgroundInt),
      floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP,
    ))
    c.drawCircle(s.cx, s.cy, r, p)
    val d = r * 0.38f
    shade(LinearGradient(
      s.cx - d, s.cy - d, s.cx + d, s.cy + d,
      pal.secondaryInt, pal.primaryInt, Shader.TileMode.CLAMP,
    ))
    c.drawCircle(s.cx, s.cy, d, p)
    p.shader = null
    rect.set(s.cx - r * 0.6f, s.cy - r * 0.88f, s.cx + r * 0.6f, s.cy - r * 0.2f)
    shade(LinearGradient(
      0f, rect.top, 0f, rect.bottom,
      Color.argb(110, 255, 255, 255), Color.argb(0, 255, 255, 255), Shader.TileMode.CLAMP,
    ))
    c.drawOval(rect, p)
    p.shader = null
    if (pressed) {
      p.color = Color.argb(70, 255, 255, 255)
      c.drawCircle(s.cx, s.cy, r, p)
    }
  }


  /* ---- real image art (Parte 1): the theme's sprite atlas, drawn as
   * bitmaps so the controls look like the concept images. Opacity is
   * applied outside (RenderNode / layer alpha). ---- */
  private val srcRect = Rect()
  private val dstRect = RectF()
  private val bmpPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

  private fun sprite(c: Canvas, cell: Int, cx: Float, cy: Float, w: Float, h: Float, pressed: Boolean = false) {
    val bmp = atlas ?: return
    val scale = if (pressed) 0.94f else 1f
    val cw = bmp.width / ThemeArt.COLS
    val ch = bmp.height / 4
    srcRect.set((cell % ThemeArt.COLS) * cw, (cell / ThemeArt.COLS) * ch,
      (cell % ThemeArt.COLS + 1) * cw, (cell / ThemeArt.COLS + 1) * ch)
    dstRect.set(cx - w * scale / 2, cy - h * scale / 2, cx + w * scale / 2, cy + h * scale / 2)
    c.drawBitmap(bmp, srcRect, dstRect, bmpPaint)
    if (pressed) {
      p.shader = null; p.style = Paint.Style.FILL; p.color = Color.argb(48, 255, 255, 255)
      c.drawOval(dstRect, p)
    }
  }

  private fun spriteDraw(c: Canvas, s: ControlSpec, pressed: Boolean, kx: Float, ky: Float, dpad: Int, baseCx: Float, baseCy: Float) {
    val r = s.radius
    when (s.id.kind) {
      ControlKind.FACE, ControlKind.GEM, ControlKind.CLICK, ControlKind.MENU -> {
        val cell = when (s.id) {
          ControlId.A -> ThemeArt.A; ControlId.B -> ThemeArt.B
          ControlId.X -> ThemeArt.X; ControlId.Y -> ThemeArt.Y
          ControlId.WHITE -> ThemeArt.WHITE; ControlId.BLACK -> ThemeArt.BLACK
          ControlId.LEFT_STICK_CLICK -> ThemeArt.CLICK_LS
          ControlId.RIGHT_STICK_CLICK -> ThemeArt.CLICK_RS
          else -> ThemeArt.MENU_X
        }
        sprite(c, cell, s.cx, s.cy, r * 2.2f, r * 2.2f, pressed)
      }
      ControlKind.PILL -> sprite(c, if (s.id == ControlId.BACK) ThemeArt.PILL_BACK else ThemeArt.PILL_START,
        s.cx, s.cy, r * 3.5f, r * 1.75f, pressed)
      ControlKind.TRIGGER -> sprite(c, if (s.id == ControlId.LEFT_TRIGGER) ThemeArt.TRIGGER_L else ThemeArt.TRIGGER_R,
        s.cx, s.cy, r * 2.5f, r * 1.95f, pressed)
      ControlKind.STICK -> {
        sprite(c, ThemeArt.STICK_BASE, baseCx, baseCy, r * 2.15f, r * 2.15f)
        val kr = r * 0.56f
        val travel = r - kr * 0.78f
        sprite(c, ThemeArt.STICK_KNOB, baseCx + kx * travel, baseCy + ky * travel, kr * 2.15f, kr * 2.15f)
      }
      ControlKind.DPAD -> {
        sprite(c, ThemeArt.DPAD, s.cx, s.cy, r * 2.15f, r * 2.15f, dpad != 0)
        p.shader = null; p.style = Paint.Style.FILL; p.color = withAlpha(pal.primaryInt, 165)
        for ((bit, dx, dy) in DIRS) if (dpad and bit != 0) c.drawCircle(s.cx + dx * r * 0.62f, s.cy + dy * r * 0.62f, r * 0.16f, p)
      }
    }
  }

  /* ---- themed finish (Parte 1 correction): the buttons are redrawn in the
   * theme's own finish, as in its concept image — a metallic ring (chrome,
   * gold, platinum), a translucent faceted jewel core the game shows
   * through, a specular highlight and embossed metallic lettering; carbon
   * weave, military rivets, retro neon double ring and ocean wave arcs are
   * their own geometry, not a recolour of the classic buttons. ---- */
  private fun themedDraw(c: Canvas, s: ControlSpec, pressed: Boolean, kx: Float, ky: Float, dpad: Int, baseCx: Float, baseCy: Float) {
    when (s.id.kind) {
      ControlKind.FACE, ControlKind.GEM, ControlKind.CLICK -> {
        val base = when (s.id) {
          ControlId.B -> pal.tertiaryInt
          ControlId.X -> mix(pal.primaryInt, pal.tertiaryInt, 0.5f)
          ControlId.Y -> mix(pal.secondaryInt, pal.primaryInt, 0.45f)
          ControlId.WHITE -> pal.onSurfaceInt
          ControlId.BLACK -> pal.surfaceInt
          else -> pal.primaryInt
        }
        jewelButton(c, s.cx, s.cy, s.radius, base, pressed)
        if (s.id.kind != ControlKind.GEM) embossed(c, s.id.label, s.cx, s.cy, s.radius * (if (s.id.kind == ControlKind.CLICK) 0.62f else 0.92f))
      }
      ControlKind.PILL -> themedPill(c, s, pressed)
      ControlKind.STICK -> themedStick(c, s, kx, ky, baseCx, baseCy)
      ControlKind.DPAD -> themedDpad(c, s, dpad)
      ControlKind.TRIGGER -> themedTrigger(c, s, pressed)
      ControlKind.MENU -> {
        jewelButton(c, s.cx, s.cy, s.radius, pal.primaryInt, pressed)
        // The glowing X of the sphere, in the theme's primary.
        p.shader = null; p.style = Paint.Style.STROKE; p.strokeCap = Paint.Cap.ROUND
        p.strokeWidth = s.radius * 0.16f; p.color = withAlpha(pal.secondaryInt, 235)
        val d = s.radius * 0.42f
        c.drawLine(s.cx - d, s.cy - d, s.cx + d, s.cy + d, p)
        c.drawLine(s.cx + d, s.cy - d, s.cx - d, s.cy + d, p)
        p.strokeCap = Paint.Cap.BUTT
      }
    }
  }

  /** Metallic ring + finish marks around a translucent jewel core. */
  private fun jewelButton(c: Canvas, cx: Float, cy: Float, r0: Float, base: Int, pressed: Boolean) {
    val r = if (pressed) r0 * 0.95f else r0
    // Soft glow in the theme colour.
    p.style = Paint.Style.FILL
    shade(RadialGradient(cx, cy, r * 1.35f,
      intArrayOf(withAlpha(pal.primaryInt, if (pressed) 90 else 55), withAlpha(pal.primaryInt, 0)),
      floatArrayOf(0.72f, 1f), Shader.TileMode.CLAMP))
    c.drawCircle(cx, cy, r * 1.35f, p)
    // Translucent jewel core: the game shows through it.
    val light = mix(base, 0xFFFFFFFF.toInt(), 0.6f)
    val dark = mix(base, 0xFF000000.toInt(), 0.6f)
    shade(RadialGradient(cx - r * 0.35f, cy - r * 0.42f, r * 1.5f,
      intArrayOf(withAlpha(light, 205), withAlpha(base, 165), withAlpha(dark, 200)),
      floatArrayOf(0f, 0.52f, 1f), Shader.TileMode.CLAMP))
    c.drawCircle(cx, cy, r * 0.88f, p)
    // Facets: cut lines from the centre to the rim (crystal/jewel/gold).
    if (pal.finish != ThemeFinish.CARBON && pal.finish != ThemeFinish.MILITARY) {
      p.shader = null; p.style = Paint.Style.STROKE; p.strokeWidth = maxOf(1f, r * 0.018f)
      val facets = if (pal.finish == ThemeFinish.CRYSTAL) 12 else 8
      for (i in 0 until facets) {
        val a = (i * 2.0 * Math.PI / facets).toFloat()
        p.color = withAlpha(if (i % 2 == 0) 0xFFFFFFFF.toInt() else dark, 70)
        c.drawLine(cx, cy, cx + cos(a) * r * 0.86f, cy + sin(a) * r * 0.86f, p)
      }
      p.color = withAlpha(0xFFFFFFFF.toInt(), 80)
      c.drawCircle(cx, cy, r * 0.55f, p)
    }
    if (pal.finish == ThemeFinish.CARBON) {
      // Carbon weave inside the core.
      c.save(); path.reset(); path.addCircle(cx, cy, r * 0.86f, Path.Direction.CW); c.clipPath(path)
      p.shader = null; p.style = Paint.Style.STROKE; p.strokeWidth = r * 0.09f
      var k = -6
      while (k <= 6) {
        p.color = withAlpha(if (k % 2 == 0) 0xFFFFFFFF.toInt() else 0xFF000000.toInt(), 42)
        c.drawLine(cx - r, cy + k * r * 0.16f, cx + r, cy + k * r * 0.16f - r * 0.5f, p)
        c.drawLine(cx + k * r * 0.16f, cy - r, cx + k * r * 0.16f + r * 0.5f, cy + r, p)
        k++
      }
      c.restore()
    }
    if (pal.finish == ThemeFinish.OCEAN) {
      p.shader = null; p.style = Paint.Style.STROKE; p.strokeWidth = r * 0.045f
      for (i in 0..2) {
        p.color = withAlpha(pal.secondaryInt, 130 - i * 35)
        rect.set(cx - r * (0.78f - i * 0.2f), cy - r * (0.78f - i * 0.2f), cx + r * (0.78f - i * 0.2f), cy + r * (0.78f - i * 0.2f))
        c.drawArc(rect, 25f + i * 40f, 130f, false, p)
        c.drawArc(rect, 205f + i * 40f, 130f, false, p)
      }
    }
    metalRing(c, cx, cy, r, pressed)
    // Specular highlight.
    rect.set(cx - r * 0.52f, cy - r * 0.8f, cx + r * 0.52f, cy - r * 0.18f)
    p.style = Paint.Style.FILL
    shade(LinearGradient(0f, rect.top, 0f, rect.bottom,
      Color.argb(if (pressed) 70 else 165, 255, 255, 255), Color.argb(0, 255, 255, 255), Shader.TileMode.CLAMP))
    c.drawOval(rect, p)
    p.shader = null
  }

  /** The ring itself: swept metal, with the finish's own marks on it. */
  private fun metalRing(c: Canvas, cx: Float, cy: Float, r: Float, pressed: Boolean) {
    p.style = Paint.Style.STROKE
    if (pal.finish == ThemeFinish.RETRO) {
      // Neon double ring, no metal.
      p.strokeWidth = r * 0.07f; p.color = withAlpha(pal.primaryInt, 245)
      c.drawCircle(cx, cy, r * 0.97f, p)
      p.strokeWidth = r * 0.035f; p.color = withAlpha(pal.tertiaryInt, 235)
      c.drawCircle(cx, cy, r * 0.86f, p)
      return
    }
    p.strokeWidth = r * 0.17f
    p.shader = SweepGradient(cx, cy,
      intArrayOf(pal.metalDarkInt, pal.metalLightInt, pal.primaryInt, pal.metalLightInt, pal.metalDarkInt, pal.metalLightInt, pal.metalDarkInt),
      floatArrayOf(0f, 0.18f, 0.38f, 0.55f, 0.72f, 0.88f, 1f))
    p.color = Color.WHITE
    c.drawCircle(cx, cy, r * 0.915f, p)
    p.shader = null
    // Inner glow line + outer edge.
    p.strokeWidth = maxOf(1.5f, r * 0.03f); p.color = withAlpha(pal.primaryInt, 230)
    c.drawCircle(cx, cy, r * 0.825f, p)
    p.color = withAlpha(pal.metalDarkInt, 220)
    c.drawCircle(cx, cy, r * 0.995f, p)
    // Rivets / tick marks on the ring (military, carbon, platinum, gold).
    if (pal.finish == ThemeFinish.MILITARY || pal.finish == ThemeFinish.CARBON ||
        pal.finish == ThemeFinish.PLATINUM || pal.finish == ThemeFinish.GOLD) {
      p.style = Paint.Style.FILL
      val n = if (pal.finish == ThemeFinish.MILITARY) 8 else 12
      for (i in 0 until n) {
        val a = (i * 2.0 * Math.PI / n).toFloat()
        val x = cx + cos(a) * r * 0.915f; val y = cy + sin(a) * r * 0.915f
        p.color = withAlpha(pal.metalDarkInt, 235); c.drawCircle(x, y, r * 0.045f, p)
        p.color = withAlpha(0xFFFFFFFF.toInt(), 170); c.drawCircle(x - r * 0.015f, y - r * 0.015f, r * 0.018f, p)
      }
    }
    if (pressed) {
      p.style = Paint.Style.FILL; p.color = Color.argb(55, 255, 255, 255)
      c.drawCircle(cx, cy, r * 0.86f, p)
    }
  }

  /** Lettering in the theme's font, metallic gradient over a dark cut. */
  private fun embossed(c: Canvas, label: String, cx: Float, cy: Float, size: Float) {
    text.textSize = size
    text.letterSpacing = pal.letterSpacing
    val base = cy + size * 0.36f
    text.shader = null; text.color = Color.argb(190, 0, 0, 0)
    c.drawText(label, cx, base + size * 0.045f, text)
    text.shader = LinearGradient(0f, cy - size * 0.5f, 0f, cy + size * 0.5f,
      intArrayOf(pal.metalLightInt, pal.secondaryInt, pal.primaryInt, pal.metalDarkInt),
      floatArrayOf(0f, 0.42f, 0.72f, 1f), Shader.TileMode.CLAMP)
    text.color = Color.WHITE
    c.drawText(label, cx, base, text)
    text.shader = null; text.letterSpacing = 0f
  }

  private fun themedStick(c: Canvas, s: ControlSpec, kx: Float, ky: Float, baseCx: Float, baseCy: Float) {
    val r = s.radius
    // Translucent well with the theme ring.
    p.style = Paint.Style.FILL
    shade(RadialGradient(baseCx, baseCy, r,
      intArrayOf(withAlpha(pal.containerInt, 60), withAlpha(pal.backgroundInt, 120)),
      floatArrayOf(0f, 1f), Shader.TileMode.CLAMP))
    c.drawCircle(baseCx, baseCy, r * 0.94f, p)
    metalRing(c, baseCx, baseCy, r, false)
    val kr = r * 0.56f
    val travel = r - kr * 0.78f
    val x = baseCx + kx * travel; val y = baseCy + ky * travel
    jewelButton(c, x, y, kr, pal.containerInt, false)
    // Glowing cross grooves on the cap.
    p.shader = null; p.style = Paint.Style.STROKE; p.strokeCap = Paint.Cap.ROUND
    p.strokeWidth = kr * 0.09f; p.color = withAlpha(pal.primaryInt, 225)
    for ((dx, dy) in AXES) c.drawLine(x + dx * kr * 0.22f, y + dy * kr * 0.22f, x + dx * kr * 0.58f, y + dy * kr * 0.58f, p)
    p.strokeCap = Paint.Cap.BUTT
  }

  private fun themedDpad(c: Canvas, s: ControlSpec, bits: Int) {
    val r = s.radius; val cx = s.cx; val cy = s.cy
    p.style = Paint.Style.FILL
    shade(RadialGradient(cx, cy, r, intArrayOf(withAlpha(pal.containerInt, 55), withAlpha(pal.backgroundInt, 115)),
      floatArrayOf(0f, 1f), Shader.TileMode.CLAMP))
    c.drawCircle(cx, cy, r * 0.94f, p)
    metalRing(c, cx, cy, r, false)
    val aw = r * 0.27f; val al = r * 0.72f
    path.reset(); path.addRoundRect(cx - aw, cy - al, cx + aw, cy + al, aw * 0.8f, aw * 0.8f, Path.Direction.CW)
    bar.reset(); bar.addRoundRect(cx - al, cy - aw, cx + al, cy + aw, aw * 0.8f, aw * 0.8f, Path.Direction.CW)
    path.op(bar, Path.Op.UNION)
    p.style = Paint.Style.FILL
    shade(LinearGradient(0f, cy - al, 0f, cy + al,
      intArrayOf(withAlpha(pal.metalLightInt, 215), withAlpha(pal.containerInt, 200), withAlpha(pal.metalDarkInt, 225)),
      floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP))
    c.drawPath(path, p)
    p.shader = null; p.style = Paint.Style.STROKE; p.strokeWidth = maxOf(1.5f, r * 0.025f)
    p.color = withAlpha(pal.primaryInt, 220); c.drawPath(path, p)
    // Held arm glows.
    p.style = Paint.Style.FILL; p.color = withAlpha(pal.primaryInt, 150)
    for ((bit, dx, dy) in DIRS) if (bits and bit != 0) c.drawCircle(cx + dx * al * 0.72f, cy + dy * al * 0.72f, aw * 0.55f, p)
    jewelButton(c, cx, cy, aw * 0.95f, pal.primaryInt, bits != 0)
  }

  private fun themedTrigger(c: Canvas, s: ControlSpec, pressed: Boolean) {
    val r = s.radius; val right = s.id == ControlId.RIGHT_TRIGGER
    val hw = r * 1.05f; val hh = r * 0.82f
    rect.set(s.cx - hw, s.cy - hh, s.cx + hw, s.cy + hh)
    val big = r * 0.95f; val small = r * 0.32f
    val radii = if (right) floatArrayOf(small, small, big, big, small, small, small, small)
      else floatArrayOf(big, big, small, small, small, small, small, small)
    path.reset(); path.addRoundRect(rect, radii, Path.Direction.CW)
    // Metallic plate.
    p.style = Paint.Style.FILL
    shade(LinearGradient(rect.left, rect.top, rect.right, rect.bottom,
      intArrayOf(withAlpha(pal.metalLightInt, 225), withAlpha(pal.containerInt, 205), withAlpha(pal.metalDarkInt, 235)),
      floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP))
    c.drawPath(path, p)
    // Jewel inset.
    rect.set(s.cx - hw * 0.78f, s.cy - hh * 0.72f, s.cx + hw * 0.78f, s.cy + hh * 0.72f)
    shade(RadialGradient(s.cx - r * 0.3f, s.cy - r * 0.35f, r * 1.5f,
      intArrayOf(withAlpha(mix(pal.primaryInt, 0xFFFFFFFF.toInt(), 0.55f), 190), withAlpha(pal.primaryInt, 150), withAlpha(pal.backgroundInt, 205)),
      floatArrayOf(0f, 0.55f, 1f), Shader.TileMode.CLAMP))
    c.drawRoundRect(rect, hh * 0.6f, hh * 0.6f, p)
    p.shader = null; p.style = Paint.Style.STROKE; p.strokeWidth = maxOf(2f, r * 0.035f)
    p.color = withAlpha(pal.primaryInt, 235)
    rect.set(s.cx - hw, s.cy - hh, s.cx + hw, s.cy + hh)
    path.reset(); path.addRoundRect(rect, radii, Path.Direction.CW); c.drawPath(path, p)
    embossed(c, s.id.label, s.cx, s.cy, r * 0.78f)
  }

  private fun themedPill(c: Canvas, s: ControlSpec, pressed: Boolean) {
    val r = s.radius; val hw = r * 1.5f; val hh = r * 0.68f
    rect.set(s.cx - hw, s.cy - hh, s.cx + hw, s.cy + hh)
    p.style = Paint.Style.FILL
    shade(LinearGradient(0f, rect.top, 0f, rect.bottom,
      intArrayOf(withAlpha(pal.metalLightInt, 230), withAlpha(pal.containerInt, 210), withAlpha(pal.metalDarkInt, 240)),
      floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP))
    c.drawRoundRect(rect, hh, hh, p)
    rect.set(s.cx - hw * 0.88f, s.cy - hh * 0.78f, s.cx + hw * 0.88f, s.cy + hh * 0.78f)
    shade(RadialGradient(s.cx, s.cy - hh * 0.4f, hw,
      intArrayOf(withAlpha(pal.primaryInt, 165), withAlpha(pal.backgroundInt, 215)),
      floatArrayOf(0f, 1f), Shader.TileMode.CLAMP))
    c.drawRoundRect(rect, hh * 0.78f, hh * 0.78f, p)
    p.shader = null; p.style = Paint.Style.STROKE; p.strokeWidth = maxOf(1.5f, r * 0.03f)
    p.color = withAlpha(pal.primaryInt, 235)
    rect.set(s.cx - hw, s.cy - hh, s.cx + hw, s.cy + hh)
    c.drawRoundRect(rect, hh, hh, p)
    embossed(c, s.id.label, s.cx, s.cy, r * 0.52f)
  }


  /*
   * A gradient fill. The paint's colour alpha multiplies a shader, so the
   * paint goes opaque first (it may still carry an outline's faint alpha).
   */
  private fun shade(shader: Shader) {
    p.style = Paint.Style.FILL
    p.color = Color.BLACK
    p.shader = shader
  }

  private fun withAlpha(color: Int, alpha: Int) = (color and 0x00FFFFFF) or (alpha shl 24)

  private fun mix(a: Int, b: Int, t: Float): Int {
    fun ch(shift: Int) = (((a shr shift) and 0xFF) + (((b shr shift) and 0xFF) - ((a shr shift) and 0xFF)) * t).toInt()
    return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
  }

  companion object {
    /** The tint inside the sticks' and the D-pad's outer circle (alpha). */
    private const val WELL_FILL = 45

    const val DPAD_UP = 1
    const val DPAD_DOWN = 2
    const val DPAD_LEFT = 4
    const val DPAD_RIGHT = 8

    private val AXES = listOf(0f to -1f, 0f to 1f, -1f to 0f, 1f to 0f)
    private val DIRS = listOf(
      Triple(DPAD_UP, 0f, -1f),
      Triple(DPAD_DOWN, 0f, 1f),
      Triple(DPAD_LEFT, -1f, 0f),
      Triple(DPAD_RIGHT, 1f, 0f),
    )

    /** How far from a control's centre its touches and its edit box reach, in radii. */
    fun reach(kind: ControlKind): Float = when (kind) {
      ControlKind.FACE -> 1.15f
      ControlKind.GEM -> 1.25f
      ControlKind.PILL -> 1.6f
      ControlKind.STICK -> 1.05f
      ControlKind.DPAD -> 1.1f
      ControlKind.TRIGGER -> 1.3f
      ControlKind.CLICK -> 1.3f
      ControlKind.MENU -> 1.2f
    }
  }
}
