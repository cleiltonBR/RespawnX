package com.rfandango.haku_x.ui.common

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Redesign "Console Futurista" (branch RespawnX-Redesign-Console-Futurista):
 * o fundo de circuitos do Xbox clássico das prévias aprovadas — preto
 * profundo, trilhas de circuito na cor do tema, brilho radial atrás da
 * esfera X e vinheta. Desenhado em Canvas (sem imagem pesada), então segue
 * a cor de qualquer tema escolhido.
 */
@Composable
fun ConsoleCircuitBackground(modifier: Modifier = Modifier) {
  val primary = MaterialTheme.colorScheme.primary
  val background = MaterialTheme.colorScheme.background
  Box(
    modifier.fillMaxSize().background(
      Brush.radialGradient(
        colors = listOf(primary.copy(alpha = 0.16f), background, Color.Black),
        center = Offset(0.82f, 0.10f),
        radius = 1400f,
      ),
    ),
  ) {
    Canvas(Modifier.fillMaxSize()) {
      val trace = primary.copy(alpha = 0.20f)
      val faint = primary.copy(alpha = 0.08f)
      val w = size.width
      val h = size.height
      // Trilhas de circuito: linhas em ângulo reto com nós, como na prévia.
      val rows = 7
      for (i in 0 until rows) {
        val y = h * (0.08f + i * 0.14f)
        val x0 = w * (0.45f + (i % 3) * 0.12f)
        val path = Path().apply {
          moveTo(x0, y)
          lineTo(x0 + w * 0.16f, y)
          lineTo(x0 + w * 0.16f, y + h * 0.07f)
          lineTo(w * 0.98f, y + h * 0.07f)
        }
        drawPath(path, if (i % 2 == 0) trace else faint, style = Stroke(width = 1.6f))
        drawCircle(trace, radius = 4f, center = Offset(x0, y))
        drawCircle(faint, radius = 3f, center = Offset(x0 + w * 0.16f, y + h * 0.07f))
      }
      for (i in 0 until 5) {
        val x = w * (0.55f + i * 0.10f)
        val path = Path().apply {
          moveTo(x, h * 0.02f)
          lineTo(x, h * (0.18f + (i % 3) * 0.10f))
          lineTo(x + w * 0.07f, h * (0.18f + (i % 3) * 0.10f))
        }
        drawPath(path, faint, style = Stroke(width = 1.4f))
        drawCircle(trace, radius = 3.5f, center = Offset(x, h * 0.02f))
      }
      // Arco luminoso atrás da esfera, canto superior direito.
      drawArc(
        color = primary.copy(alpha = 0.35f),
        startAngle = 100f, sweepAngle = 200f, useCenter = false,
        topLeft = Offset(w * 0.62f, -h * 0.35f),
        size = androidx.compose.ui.geometry.Size(w * 0.55f, h * 0.9f),
        style = Stroke(width = 2.5f),
      )
      // Linha de horizonte luminosa no pé, como na prévia.
      drawLine(
        brush = Brush.horizontalGradient(
          listOf(Color.Transparent, primary.copy(alpha = 0.55f), Color.Transparent),
        ),
        start = Offset(0f, h * 0.96f), end = Offset(w, h * 0.96f), strokeWidth = 2f,
      )
    }
  }
}

/** Vidro escuro translúcido com borda neon fina — os cards das prévias. */
@Composable
fun Modifier.consoleGlass(corner: Dp = 16.dp, alpha: Float = 0.55f): Modifier {
  val shape = RoundedCornerShape(corner)
  return this
    .clip(shape)
    .background(
      Brush.verticalGradient(
        listOf(
          MaterialTheme.colorScheme.surface.copy(alpha = alpha + 0.18f),
          Color.Black.copy(alpha = alpha),
        ),
      ),
      shape,
    )
    .border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.45f), shape)
}
