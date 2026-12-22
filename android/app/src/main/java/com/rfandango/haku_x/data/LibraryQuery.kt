package com.rfandango.haku_x.data

import java.text.Normalizer
import java.util.Locale

/**
 * Busca, filtros e ordenação da biblioteca — lógica pura, sem Android, no
 * mesmo padrão de CandidatoCard/escolherUmCardPorDisco: a tela (quando a
 * prévia for aprovada) só liga os controles ao LibraryViewModel, que monta
 * os ItemBiblioteca a partir de Game + DiscInfo + favoritos/histórico/tempo.
 *
 * O que os dados de hoje permitem filtrar: nome/caminho (busca), favoritos,
 * região (bits do certificado: DiscInfo.REGION_*) e formato/extensão.
 * Gênero NÃO existe nos dados do disco nem do scanner — nenhum filtro de
 * gênero é oferecido aqui para não prometer o que não dá para cumprir;
 * quando houver uma fonte de gênero, entra como mais um campo do item.
 */
enum class OrdenacaoBiblioteca {
  NOME_AZ,
  NOME_ZA,
  /** Na ordem do histórico (mais recente primeiro); nunca jogado vai pro fim. */
  RECENTES,
  MAIS_JOGADOS,
  /** Última vez jogado, mais recente primeiro; nunca registrado vai pro fim. */
  ULTIMA_VEZ,
  FAVORITOS_PRIMEIRO,
}

/** Um jogo como a busca/filtro/ordenação enxerga. */
data class ItemBiblioteca(
  /** Identidade do card (a URI do jogo): pasta e imagem do mesmo disco são cards diferentes. */
  val chave: String,
  /** A chave de favoritos/histórico/tempo (GameOverrides.gameKey), igual nas cópias do mesmo disco. */
  val chaveJogo: String,
  val titulo: String,
  val caminhoRelativo: String,
  /** "pasta", "xiso", "iso", "cso", "cci", "chd" ou "" (extensaoDoJogo). */
  val extensao: String,
  /** Bits de região do certificado (DiscInfo.REGION_*); 0 = desconhecida. */
  val regioes: Int,
  val favorito: Boolean,
  /** Posição no histórico de recentes (0 = último jogado); -1 = fora dele. */
  val posicaoRecente: Int,
  val segundosJogados: Long,
  val ultimaVezMs: Long,
)

data class FiltroBiblioteca(
  val consulta: String = "",
  val somenteFavoritos: Boolean = false,
  /** Bits de região aceitos; vazio = todas. Jogo sem região conhecida sai quando há filtro. */
  val regioes: Set<Int> = emptySet(),
  /** Extensões aceitas (extensaoDoJogo); vazio = todas. */
  val extensoes: Set<String> = emptySet(),
  val ordenacao: OrdenacaoBiblioteca = OrdenacaoBiblioteca.NOME_AZ,
)

/** O formato do jogo como texto de filtro: pasta, ou a extensão da imagem. */
fun extensaoDoJogo(caminhoRelativo: String, formato: FormatoJogo): String {
  if (formato == FormatoJogo.PASTA) return "pasta"
  val nome = caminhoRelativo.substringAfterLast('/').lowercase(Locale.ROOT)
  if (nome.endsWith(".xiso.iso")) return "xiso"
  return nome.substringAfterLast('.', "")
}

/** Minúsculas sem acento: "acao" acha "Ação", "medal" acha "Medal of Honor". */
fun normalizarBusca(texto: String): String =
  Normalizer.normalize(texto.lowercase(Locale.ROOT), Normalizer.Form.NFD)
    .replace(Regex("\\p{Mn}+"), "")

/**
 * Aplica consulta + filtros e ordena. A consulta casa por palavras: cada
 * palavra precisa aparecer no título ou no caminho ("medal assault" acha
 * "Medal of Honor: European Assault"). Empates sempre caem para o nome A-Z,
 * para a grade não pular de ordem entre aberturas.
 */
fun filtrarOrdenarBiblioteca(itens: List<ItemBiblioteca>, filtro: FiltroBiblioteca): List<ItemBiblioteca> {
  val palavras = normalizarBusca(filtro.consulta).split(Regex("\\s+")).filter { it.isNotEmpty() }
  val filtrados = itens.filter { item ->
    (!filtro.somenteFavoritos || item.favorito) &&
      (filtro.regioes.isEmpty() || filtro.regioes.any { bit -> item.regioes and bit != 0 }) &&
      (filtro.extensoes.isEmpty() || item.extensao in filtro.extensoes) &&
      palavras.all { palavra ->
        palavra in normalizarBusca(item.titulo) || palavra in normalizarBusca(item.caminhoRelativo)
      }
  }
  val porNome = compareBy<ItemBiblioteca> { it.titulo.lowercase(Locale.ROOT) }
  return when (filtro.ordenacao) {
    OrdenacaoBiblioteca.NOME_AZ -> filtrados.sortedWith(porNome)
    OrdenacaoBiblioteca.NOME_ZA -> filtrados.sortedWith(porNome.reversed())
    OrdenacaoBiblioteca.RECENTES -> filtrados.sortedWith(
      compareBy<ItemBiblioteca> { if (it.posicaoRecente < 0) Int.MAX_VALUE else it.posicaoRecente }.then(porNome)
    )
    OrdenacaoBiblioteca.MAIS_JOGADOS -> filtrados.sortedWith(
      compareByDescending<ItemBiblioteca> { it.segundosJogados }.then(porNome)
    )
    OrdenacaoBiblioteca.ULTIMA_VEZ -> filtrados.sortedWith(
      compareByDescending<ItemBiblioteca> { it.ultimaVezMs }.then(porNome)
    )
    OrdenacaoBiblioteca.FAVORITOS_PRIMEIRO -> filtrados.sortedWith(
      compareByDescending<ItemBiblioteca> { it.favorito }.then(porNome)
    )
  }
}
