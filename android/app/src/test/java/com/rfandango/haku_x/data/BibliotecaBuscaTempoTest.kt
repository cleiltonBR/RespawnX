package com.rfandango.haku_x.data

import org.junit.Assert.assertEquals
import org.junit.Test

class BibliotecaBuscaTempoTest {

  private fun item(
    titulo: String,
    extensao: String = "xiso",
    regioes: Int = DiscInfo.REGION_NA,
    favorito: Boolean = false,
    posicaoRecente: Int = -1,
    segundos: Long = 0,
    ultimaVez: Long = 0,
  ) = ItemBiblioteca(
    chave = titulo,
    chaveJogo = titulo,
    titulo = titulo,
    caminhoRelativo = "$titulo.$extensao",
    extensao = extensao,
    regioes = regioes,
    favorito = favorito,
    posicaoRecente = posicaoRecente,
    segundosJogados = segundos,
    ultimaVezMs = ultimaVez,
  )

  private val jogos = listOf(
    item("Medal of Honor: European Assault", segundos = 45_240, ultimaVez = 300, posicaoRecente = 0, favorito = true),
    item("Halo: Combat Evolved", extensao = "iso", segundos = 28_800, ultimaVez = 200, posicaoRecente = 1),
    item("Ninja Gaiden", extensao = "chd", regioes = DiscInfo.REGION_JAPAN, segundos = 0),
    item("Forza Motorsport", extensao = "pasta", regioes = DiscInfo.REGION_REST_OF_WORLD, segundos = 11_520, ultimaVez = 100),
    item("Ação Máxima", extensao = "cso", regioes = 0),
  )

  private fun titulos(filtro: FiltroBiblioteca) =
    filtrarOrdenarBiblioteca(jogos, filtro).map { it.titulo }

  @Test
  fun buscaPorPalavrasSemAcento() {
    assertEquals(listOf("Medal of Honor: European Assault"), titulos(FiltroBiblioteca(consulta = "medal assault")))
    assertEquals(listOf("Ação Máxima"), titulos(FiltroBiblioteca(consulta = "acao maxima")))
    assertEquals(emptyList<String>(), titulos(FiltroBiblioteca(consulta = "medal halo")))
  }

  @Test
  fun filtrosDeFavoritoRegiaoEFormato() {
    assertEquals(
      listOf("Medal of Honor: European Assault"),
      titulos(FiltroBiblioteca(somenteFavoritos = true)),
    )
    assertEquals(
      listOf("Forza Motorsport"),
      titulos(FiltroBiblioteca(regioes = setOf(DiscInfo.REGION_REST_OF_WORLD))),
    )
    assertEquals(listOf("Ninja Gaiden"), titulos(FiltroBiblioteca(extensoes = setOf("chd"))))
    // Sem região conhecida sai quando há filtro de região.
    assertEquals(
      listOf("Halo: Combat Evolved", "Medal of Honor: European Assault"),
      titulos(FiltroBiblioteca(regioes = setOf(DiscInfo.REGION_NA))),
    )
  }

  @Test
  fun ordenacoes() {
    assertEquals("Ação Máxima", titulos(FiltroBiblioteca()).first())
    assertEquals("Ninja Gaiden", titulos(FiltroBiblioteca(ordenacao = OrdenacaoBiblioteca.NOME_ZA)).first())
    assertEquals(
      listOf("Medal of Honor: European Assault", "Halo: Combat Evolved", "Forza Motorsport"),
      titulos(FiltroBiblioteca(ordenacao = OrdenacaoBiblioteca.MAIS_JOGADOS)).take(3),
    )
    assertEquals(
      listOf("Medal of Honor: European Assault", "Halo: Combat Evolved"),
      titulos(FiltroBiblioteca(ordenacao = OrdenacaoBiblioteca.RECENTES)).take(2),
    )
    assertEquals(
      "Medal of Honor: European Assault",
      titulos(FiltroBiblioteca(ordenacao = OrdenacaoBiblioteca.ULTIMA_VEZ)).first(),
    )
    assertEquals(
      "Medal of Honor: European Assault",
      titulos(FiltroBiblioteca(ordenacao = OrdenacaoBiblioteca.FAVORITOS_PRIMEIRO)).first(),
    )
  }

  @Test
  fun extensaoDoJogoReconheceFormatos() {
    assertEquals("xiso", extensaoDoJogo("Halo.xiso.iso", FormatoJogo.IMAGEM))
    assertEquals("chd", extensaoDoJogo("Ninja Gaiden.CHD", FormatoJogo.IMAGEM))
    assertEquals("cso", extensaoDoJogo("pasta/Jogo.cso", FormatoJogo.IMAGEM))
    assertEquals("cci", extensaoDoJogo("Jogo.cci", FormatoJogo.IMAGEM))
    assertEquals("pasta", extensaoDoJogo("Fable", FormatoJogo.PASTA))
  }

  @Test
  fun tempoJogadoIdaEVolta() {
    val tempos = mapOf(
      "4541000D.1" to TempoJogo(45_240, 1_700_000_000_000, 12),
      "path:Jogos/Ação\tMáxima.iso" to TempoJogo(60, 1_700_000_100_000, 1),
    )
    assertEquals(tempos, TempoJogoCodec.decodificar(TempoJogoCodec.codificar(tempos)))
    // Linha truncada/ilegível é ignorada, o resto sobrevive.
    val comLixo = TempoJogoCodec.codificar(tempos) + "quebrado\tsem\tcampos\noutro\t-5\t0\t0\n"
    assertEquals(tempos, TempoJogoCodec.decodificar(comLixo))
  }

  @Test
  fun tempoJogadoAcumulaSemInflarSessoes() {
    var t = TempoJogoCodec.acumular(null, 600, fimMs = 1_000, novaSessao = true)
    t = TempoJogoCodec.acumular(t, 300, fimMs = 2_000, novaSessao = false) // checkpoint
    t = TempoJogoCodec.acumular(t, 60, fimMs = 3_000, novaSessao = true)
    assertEquals(TempoJogo(960, 3_000, 2), t)
  }

  @Test
  fun tempoJogadoFormatosDeCard() {
    assertEquals("42min", TempoJogoCodec.formatarDuracao(42 * 60))
    assertEquals("1h58", TempoJogoCodec.formatarDuracao(118 * 60))
    assertEquals("12h34", TempoJogoCodec.formatarDuracao(754 * 60))
    val agora = 1_700_000_000_000L
    val dia = 86_400_000L
    assertEquals("hoje", TempoJogoCodec.ultimaVezTexto(agora - 3_600_000, agora))
    assertEquals("ontem", TempoJogoCodec.ultimaVezTexto(agora - dia - 3_600_000, agora))
    assertEquals("há 3 dias", TempoJogoCodec.ultimaVezTexto(agora - 3 * dia, agora))
    assertEquals("há 2 sem", TempoJogoCodec.ultimaVezTexto(agora - 15 * dia, agora))
    assertEquals("", TempoJogoCodec.ultimaVezTexto(0, agora))
  }
}
