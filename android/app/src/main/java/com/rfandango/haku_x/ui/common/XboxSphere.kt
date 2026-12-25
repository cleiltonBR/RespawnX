package com.rfandango.haku_x.ui.common

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.ui.draw.drawBehind
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * The bluish tone of the reference sidebar / bottom navigation: dark blue
 * translucent, with a blue glow on its edge. Used by the home navigation
 * (sidebar in landscape, bottom bar in portrait) and by the settings
 * category column.
 */
val BluishNavBackground: Color @Composable get() = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f)
val BluishNavBorder: Color @Composable get() = MaterialTheme.colorScheme.outline
val BluishNavGlow: Color @Composable get() = MaterialTheme.colorScheme.primary
val BluishNavSelectedBackground: Color @Composable get() = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f)

/** Xbox green accent used by the redesign (logo, Jogar button, selection). */
val HakuXGreen: Color @Composable get() = MaterialTheme.colorScheme.primary
val HakuXNeon: Color @Composable get() = MaterialTheme.colorScheme.secondary

/**
 * The glowing green X sphere from the HakuX identity: a silver ball with a
 * green X, drawn with Canvas so no raster asset is needed. The X is two
 * rounded bars rotated ±45° over a metallic radial gradient, with a green
 * outer glow.
 */
@Composable
fun XboxSphere(modifier: Modifier = Modifier, size: Dp = 36.dp) {
  val primary = MaterialTheme.colorScheme.primary
  val secondary = MaterialTheme.colorScheme.secondary
  val tertiary = MaterialTheme.colorScheme.tertiary
  val onSurface = MaterialTheme.colorScheme.onSurface
  val onSurfaceVariant = MaterialTheme.colorScheme.onSurfaceVariant
  val surfaceVariant = MaterialTheme.colorScheme.surfaceVariant
  Canvas(modifier = modifier.size(size)) {
    val radius = size.toPx() / 2f
    val center = Offset(size.toPx() / 2f, size.toPx() / 2f)
    // Green outer glow.
    drawCircle(
      brush = Brush.radialGradient(
        colors = listOf(primary.copy(alpha = 0.5f), Color.Transparent),
        center = center,
        radius = radius * 1.15f,
      ),
      center = center,
      radius = radius * 1.15f,
    )
    // Silver ball.
    drawCircle(
      brush = Brush.radialGradient(
        colors = listOf(
          onSurface,
          onSurfaceVariant,
          onSurfaceVariant.copy(alpha = 0.75f),
          surfaceVariant,
        ),
        center = Offset(center.x - radius * 0.35f, center.y - radius * 0.4f),
        radius = radius * 1.25f,
      ),
      center = center,
      radius = radius * 0.92f,
    )
    // Green X: two rounded bars rotated ±45°.
    val barWidth = radius * 0.34f
    val barLength = radius * 1.28f
    val barColor = Brush.linearGradient(
      colors = listOf(secondary, primary, tertiary),
      start = Offset(center.x - barLength / 2f, center.y - barLength / 2f),
      end = Offset(center.x + barLength / 2f, center.y + barLength / 2f),
    )
    rotate(degrees = 45f, pivot = center) {
      drawRoundRect(
        brush = barColor,
        topLeft = Offset(center.x - barWidth / 2f, center.y - barLength / 2f),
        size = androidx.compose.ui.geometry.Size(barWidth, barLength),
        cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f),
      )
    }
    rotate(degrees = -45f, pivot = center) {
      drawRoundRect(
        brush = barColor,
        topLeft = Offset(center.x - barWidth / 2f, center.y - barLength / 2f),
        size = androidx.compose.ui.geometry.Size(barWidth, barLength),
        cornerRadius = CornerRadius(barWidth / 2f, barWidth / 2f),
      )
    }
    // Thin rim.
    drawCircle(
      color = primary,
      center = center,
      radius = radius * 0.92f,
      style = Stroke(width = radius * 0.05f),
    )
    // Highlight dot, top-left.
    drawCircle(
      color = Color.White.copy(alpha = 0.55f),
      center = Offset(center.x - radius * 0.42f, center.y - radius * 0.48f),
      radius = radius * 0.18f,
    )
  }
}

/** Radial green glow (the Earth's glow behind the hero) for a Box background. */
@Composable
fun earthGlowBrush(): Brush = Brush.radialGradient(
  colors = listOf(
    MaterialTheme.colorScheme.primary.copy(alpha = 0.2f),
    MaterialTheme.colorScheme.tertiary.copy(alpha = 0.07f),
    Color.Transparent,
  ),
  radius = 900f,
)

/**
 * Panel background (owner 2026-12-25): subtle circuit traces instead of the
 * old starry atlas panel texture. Traces/nodes use the current theme's
 * primary/tertiary colours, so all eleven themes (and the classic look)
 * recolour the veins automatically. Deterministic layout: same drawing
 * every frame, no sparkles.
 */
@androidx.compose.runtime.Composable
fun Modifier.themePanel(fallback: Color): Modifier {
  val primary = MaterialTheme.colorScheme.primary
  val tertiary = MaterialTheme.colorScheme.tertiary
  val veil = MaterialTheme.colorScheme.surface.copy(alpha = 0.55f)
  return this.background(fallback).drawBehind {
    val step = 56.dp.toPx()
    val trace = 1.5.dp.toPx()
    val node = 2.2.dp.toPx()
    var row = 0
    var y = step * 0.5f
    while (y < size.height + step) {
      var col = 0
      var x = step * 0.5f
      while (x < size.width + step) {
        // Deterministic pseudo-variation from grid position only.
        val seed = (row * 31 + col * 17) % 5
        val color = if (seed == 0) tertiary.copy(alpha = 0.10f) else primary.copy(alpha = 0.16f)
        val bend = step * (0.35f + seed * 0.08f)
        // Orthogonal trace: right, then down (circuit-board vein).
        drawLine(color, Offset(x, y), Offset(x + bend, y), trace)
        drawLine(color, Offset(x + bend, y), Offset(x + bend, y + step * 0.6f), trace)
        drawCircle(primary.copy(alpha = 0.35f), node, Offset(x, y))
        drawCircle(primary.copy(alpha = 0.28f), node * 0.8f, Offset(x + bend, y + step * 0.6f))
        x += step; col++
      }
      y += step; row++
    }
    drawRect(veil)
  }
}
