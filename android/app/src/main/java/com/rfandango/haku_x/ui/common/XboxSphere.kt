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
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.res.painterResource
import com.rfandango.haku_x.R
import kotlin.math.max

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
 * Panel background (owner 2026-12-25, corrected): the dense circuit-board
 * art from the approved preview itself (real crop, alpha mask), tinted with
 * the current theme's primary colour — green theme green veins, blue blue,
 * red red, all eleven themes. Not a simplified redraw.
 */
@androidx.compose.runtime.Composable
fun Modifier.themePanel(fallback: Color): Modifier {
  val primary = MaterialTheme.colorScheme.primary
  val veil = MaterialTheme.colorScheme.surface.copy(alpha = 0.35f)
  val painter = painterResource(R.drawable.circuito_mascara)
  return this.background(fallback).drawBehind {
    // Fill panel with the approved art, centre-cropped, theme-tinted.
    val scale = max(size.width / painter.intrinsicSize.width, size.height / painter.intrinsicSize.height)
    val w = painter.intrinsicSize.width * scale
    val h = painter.intrinsicSize.height * scale
    translate(left = (size.width - w) / 2f, top = (size.height - h) / 2f) {
      with(painter) {
        draw(
          size = androidx.compose.ui.geometry.Size(w, h),
          alpha = 0.9f,
          colorFilter = ColorFilter.tint(primary),
        )
      }
    }
    drawRect(veil)
  }
}
