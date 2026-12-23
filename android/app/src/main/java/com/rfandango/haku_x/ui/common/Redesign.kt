package com.rfandango.haku_x.ui.common

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.rfandango.haku_x.R

/**
 * Redesign do zero (branch RespawnX-Redesign-Console-Futurista, 2026-12-23):
 * a estrutura visual das prévias aprovadas, reconstruída — fundo preto com a
 * arte de circuitos/esfera recortada da própria prévia, vidro escuro com
 * borda neon, cards grandes, chips preenchidos e títulos grandes. Nada da
 * estrutura antiga (banner, painéis azuis, quadrado com brilhos) é reusado;
 * só os dados e as ações reais do emulador entram nestas peças.
 */
val RedesignNeon = Color(0xFF39FF6A)
val RedesignNeonSoft = Color(0xFF9DFFB0)
val RedesignInk = Color(0xFF020604)

/** Fundo da prévia: arte de circuitos recortada no topo direito + preto. */
@Composable
fun RedesignBackground(modifier: Modifier = Modifier) {
  Box(modifier.fillMaxSize().background(RedesignInk)) {
    Image(
      painterResource(R.drawable.redesign_bg),
      contentDescription = null,
      contentScale = ContentScale.Crop,
      alignment = Alignment.TopEnd,
      modifier = Modifier.fillMaxWidth().height(220.dp),
    )
    Box(
      Modifier.fillMaxSize().background(
        Brush.verticalGradient(
          listOf(Color.Transparent, RedesignInk.copy(alpha = 0.55f), RedesignInk),
          startY = 60f,
          endY = 760f,
        ),
      ),
    )
    Box(
      Modifier.fillMaxSize().background(
        Brush.horizontalGradient(
          listOf(RedesignInk.copy(alpha = 0.88f), Color.Transparent, RedesignInk.copy(alpha = 0.35f)),
        ),
      ),
    )
  }
}

/** Vidro escuro translúcido com borda neon e brilho — os cards da prévia. */
@Composable
fun Modifier.redesignGlass(corner: Dp = 16.dp, selected: Boolean = false, alpha: Float = 0.72f): Modifier {
  val shape = RoundedCornerShape(corner)
  return this
    .shadow(if (selected) 18.dp else 6.dp, shape, ambientColor = RedesignNeon, spotColor = RedesignNeon)
    .clip(shape)
    .background(
      Brush.verticalGradient(
        listOf(
          Color(0xFF0A2412).copy(alpha = alpha),
          Color.Black.copy(alpha = alpha + 0.12f),
        ),
      ),
      shape,
    )
    .border(if (selected) 2.dp else 1.dp, RedesignNeon.copy(alpha = if (selected) 0.95f else 0.38f), shape)
}

/** Logo metálico recortado da prévia. */
@Composable
fun RedesignLogo(modifier: Modifier = Modifier, height: Dp = 54.dp) {
  Image(
    painterResource(R.drawable.redesign_logo),
    contentDescription = "RespawnX — Xbox Clássico",
    contentScale = ContentScale.Fit,
    alignment = Alignment.CenterStart,
    modifier = modifier.height(height),
  )
}

/** Esfera X recortada da prévia (tocável quando [onClick] é dado). */
@Composable
fun RedesignSphere(size: Dp = 120.dp, onClick: (() -> Unit)? = null) {
  var m = Modifier.size(size).clip(CircleShape)
  if (onClick != null) m = m.clickable { onClick() }
  Image(
    painterResource(R.drawable.redesign_sphere),
    contentDescription = "Esfera X do Xbox Clássico",
    contentScale = ContentScale.Crop,
    modifier = m,
  )
}

/** Chip da prévia: selecionado preenchido de verde neon com letra preta. */
@Composable
fun RedesignChip(label: String, selected: Boolean, onClick: () -> Unit) {
  val shape = RoundedCornerShape(50)
  Box(
    Modifier.clip(shape)
      .background(if (selected) RedesignNeon else Color.Black.copy(alpha = 0.55f), shape)
      .border(1.dp, RedesignNeon.copy(alpha = if (selected) 1f else 0.45f), shape)
      .clickable { onClick() }
      .padding(horizontal = 13.dp, vertical = 7.dp),
  ) {
    Text(
      label,
      color = if (selected) Color.Black else Color.White,
      fontWeight = FontWeight.Bold,
      fontSize = 13.sp,
      maxLines = 1,
      softWrap = false,
    )
  }
}

/** Título grande de tela, como "Biblioteca" / "Configurações Principais". */
@Composable
fun RedesignTitle(
  title: String,
  subtitle: String,
  accentWord: String? = null,
  titleSize: androidx.compose.ui.unit.TextUnit = 40.sp,
) {
  Column {
    // Responsivo (vídeo 2026-12-23): no retrato o título encolhe e nunca
    // é cortado pela esfera; subtítulo no máximo 2 linhas.
    Text(
      title, color = Color.White, fontSize = titleSize, lineHeight = titleSize,
      fontWeight = FontWeight.ExtraBold, maxLines = 1, softWrap = false,
      overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
    )
    if (accentWord != null) {
      Text(
        accentWord, color = RedesignNeon, fontSize = titleSize, lineHeight = titleSize,
        fontWeight = FontWeight.ExtraBold, maxLines = 1, softWrap = false,
      )
    }
    Spacer(Modifier.height(4.dp))
    Text(
      subtitle, color = Color(0xFFC9D6CC), fontSize = 13.sp, maxLines = 2,
      overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
    )
    Spacer(Modifier.height(6.dp))
    Box(
      Modifier.width(140.dp).height(2.dp).background(
        Brush.horizontalGradient(listOf(RedesignNeon, Color.Transparent)),
      ),
    )
  }
}

/** Linha de rodapé da prévia: botões A/B/X/Y + texto. */
@Composable
fun RedesignFooterHint(text: String) {
  Row(verticalAlignment = Alignment.CenterVertically) {
    listOf("A" to Color(0xFF39FF6A), "B" to Color(0xFFFF4B4B), "X" to Color(0xFF3FA9FF), "Y" to Color(0xFFFFD23F))
      .forEach { (letter, color) ->
        Box(
          Modifier.size(22.dp).clip(CircleShape).border(1.5.dp, color, CircleShape),
          contentAlignment = Alignment.Center,
        ) {
          Text(letter, color = color, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.width(6.dp))
      }
    Text(text, color = Color(0xFFC9D6CC), fontSize = 13.sp)
  }
}
