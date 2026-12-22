package com.rfandango.haku_x.data

import android.content.Context
import java.io.File

/**
 * O tempo de um jogo na biblioteca: segundos jogados acumulados, quando foi
 * jogado pela última vez (epoch ms, 0 = nunca registrado) e quantas sessões
 * foram registradas. A chave é a mesma dos favoritos/histórico
 * (GameOverrides.gameKey: "<title ID>.<versão>" ou "path:<caminho>").
 */
data class TempoJogo(
  val segundosTotais: Long = 0,
  val ultimaVezMs: Long = 0,
  val sessoes: Int = 0,
)

/**
 * O formato guardado, uma linha por jogo:
 * "<chave escapada>\t<segundos>\t<ultimaVezMs>\t<sessoes>".
 * A chave pode ser um caminho (jogo sem title ID), então barra, tab e quebra
 * de linha são escapados. Linha ilegível é ignorada na leitura: um arquivo
 * truncado por um kill no meio da escrita nunca derruba a biblioteca.
 */
object TempoJogoCodec {
  fun codificar(tempos: Map<String, TempoJogo>): String =
    tempos.entries.sortedBy { it.key }.joinToString("\n") { (chave, t) ->
      "${escapar(chave)}\t${t.segundosTotais}\t${t.ultimaVezMs}\t${t.sessoes}"
    }.let { if (it.isEmpty()) it else it + "\n" }

  fun decodificar(texto: String): Map<String, TempoJogo> {
    val out = LinkedHashMap<String, TempoJogo>()
    for (linha in texto.lineSequence()) {
      if (linha.isBlank()) continue
      val partes = linha.split('\t')
      if (partes.size != 4) continue
      val segundos = partes[1].toLongOrNull()?.takeIf { it >= 0 } ?: continue
      val ultimaVez = partes[2].toLongOrNull()?.takeIf { it >= 0 } ?: continue
      val sessoes = partes[3].toIntOrNull()?.takeIf { it >= 0 } ?: continue
      out[desescapar(partes[0])] = TempoJogo(segundos, ultimaVez, sessoes)
    }
    return out
  }

  /** Uma sessão (ou um trecho dela, no checkpoint) somada ao acumulado. */
  fun acumular(atual: TempoJogo?, segundosSessao: Long, fimMs: Long, novaSessao: Boolean): TempoJogo {
    val base = atual ?: TempoJogo()
    return TempoJogo(
      segundosTotais = base.segundosTotais + segundosSessao.coerceAtLeast(0),
      ultimaVezMs = maxOf(base.ultimaVezMs, fimMs),
      sessoes = base.sessoes + if (novaSessao) 1 else 0,
    )
  }

  /** "42min", "1h58", "12h34" — o formato curto do card da biblioteca. */
  fun formatarDuracao(segundos: Long): String {
    val minutos = segundos.coerceAtLeast(0) / 60
    return if (minutos < 60) "${minutos}min"
    else "${minutos / 60}h${(minutos % 60).toString().padStart(2, '0')}"
  }

  /** "hoje", "ontem", "há 3 dias", "há 2 sem", "há 2 meses", "há 1 ano"; "" se nunca. */
  fun ultimaVezTexto(ultimaVezMs: Long, agoraMs: Long): String {
    if (ultimaVezMs <= 0) return ""
    val dias = ((agoraMs - ultimaVezMs).coerceAtLeast(0)) / 86_400_000L
    return when {
      dias == 0L -> "hoje"
      dias == 1L -> "ontem"
      dias < 7 -> "há $dias dias"
      dias < 30 -> "há ${dias / 7} sem"
      dias < 365 -> "há ${dias / 30} ${if (dias / 30 == 1L) "mês" else "meses"}"
      else -> "há ${dias / 365} ${if (dias / 365 == 1L) "ano" else "anos"}"
    }
  }

  private fun escapar(chave: String): String =
    chave.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n").replace("\r", "\\r")

  private fun desescapar(texto: String): String {
    val out = StringBuilder(texto.length)
    var i = 0
    while (i < texto.length) {
      val c = texto[i]
      if (c == '\\' && i + 1 < texto.length) {
        when (texto[i + 1]) {
          't' -> { out.append('\t'); i += 2 }
          'n' -> { out.append('\n'); i += 2 }
          'r' -> { out.append('\r'); i += 2 }
          '\\' -> { out.append('\\'); i += 2 }
          else -> { out.append(c); i++ }
        }
      } else {
        out.append(c); i++
      }
    }
    return out.toString()
  }
}

/**
 * Os tempos jogados, num arquivo próprio (filesDir/tempo_jogado.tsv) e não
 * nas SharedPreferences: quem escreve é o processo do jogo (":native", ao
 * pausar/fechar e em checkpoints) e quem lê é a biblioteca no processo
 * principal — SharedPreferences tem cache por processo e a biblioteca veria
 * o valor velho (o mesmo motivo do cuidado em GameOverrides). O arquivo é
 * relido a cada leitura e escrito via temporário + rename, então um kill no
 * meio nunca deixa o arquivo pela metade.
 */
class TempoJogoStore(context: Context) {
  private val arquivo = File(context.applicationContext.filesDir, "tempo_jogado.tsv")

  fun todos(): Map<String, TempoJogo> = synchronized(TRAVA) {
    runCatching { TempoJogoCodec.decodificar(arquivo.readText()) }.getOrDefault(emptyMap())
  }

  /**
   * Soma um trecho jogado ao jogo. [novaSessao] só no primeiro trecho de uma
   * abertura do jogo; os checkpoints seguintes somam tempo sem inflar a
   * contagem de sessões. Chave vazia ou "path:" (lançamento externo sem
   * caminho nem title ID) não registra nada.
   */
  fun registrarTrecho(chave: String, segundos: Long, fimMs: Long, novaSessao: Boolean) {
    if (chave.isBlank() || chave == "path:" || segundos <= 0) return
    synchronized(TRAVA) {
      val tempos = todos().toMutableMap()
      tempos[chave] = TempoJogoCodec.acumular(tempos[chave], segundos, fimMs, novaSessao)
      gravar(tempos)
    }
  }

  /** O jogo foi excluído da biblioteca (sem outra cópia): o tempo vai junto. */
  fun remover(chave: String) {
    synchronized(TRAVA) {
      val tempos = todos().toMutableMap()
      if (tempos.remove(chave) != null) gravar(tempos)
    }
  }

  private fun gravar(tempos: Map<String, TempoJogo>) {
    runCatching {
      arquivo.parentFile?.mkdirs()
      val tmp = File(arquivo.parentFile, arquivo.name + ".tmp")
      tmp.writeText(TempoJogoCodec.codificar(tempos))
      if (!tmp.renameTo(arquivo)) {
        arquivo.writeText(TempoJogoCodec.codificar(tempos))
        tmp.delete()
      }
    }
  }

  private companion object {
    /** Uma trava por processo; entre processos vale o rename atômico. */
    val TRAVA = Any()
  }
}
