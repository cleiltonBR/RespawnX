package com.rfandango.haku_x.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

class JogoEmPastaTest {

  // --- detecção do default.xbe ---

  @Test
  fun defaultXbePorNomeSemCaixaEMimeNulo() {
    assertTrue(GameScanner.ehDefaultXbe("default.xbe", "application/octet-stream"))
    assertTrue(GameScanner.ehDefaultXbe("DEFAULT.XBE", null))
    assertTrue(GameScanner.ehDefaultXbe("Default.Xbe", ""))
    assertFalse(GameScanner.ehDefaultXbe("default.xbe", GameScanner.MIME_PASTA))
    assertFalse(GameScanner.ehDefaultXbe("outro.xbe", null))
    assertFalse(GameScanner.ehDefaultXbe("default.xbe.bak", null))
  }

  @Test
  fun pastaComDefaultXbeEhJogoSemEleEhColecao() {
    val jogo = listOf(
      FilhoPasta("data", GameScanner.MIME_PASTA, 0),
      FilhoPasta("DEFAULT.XBE", null, 1234),
      FilhoPasta("jogo.iso", "application/octet-stream", 99),
    )
    assertEquals(1234L, GameScanner.pastaEhJogo(jogo)?.tamanho)

    val colecao = listOf(
      FilhoPasta("Halo", GameScanner.MIME_PASTA, 0),
      FilhoPasta("halo.iso", "application/octet-stream", 99),
    )
    assertNull(GameScanner.pastaEhJogo(colecao))
    assertNull(GameScanner.pastaEhJogo(emptyList()))
  }

  @Test
  fun tituloDaPastaLimpoSemTirarExtensao() {
    assertEquals("Halo", GameScanner.tituloPasta("Halo (USA)"))
    assertEquals("Meu.Jogo", GameScanner.tituloPasta("Meu.Jogo"))
    assertEquals("Halo (USA)", GameScanner.tituloPasta("Halo (USA)", brackets = true))
    assertEquals(
      "Halo",
      GameScanner.tituloDoCaminho("Colecao/Halo (USA)", FormatoJogo.PASTA),
    )
    assertEquals(
      "Halo",
      GameScanner.tituloDoCaminho("Colecao/Halo (USA).iso", FormatoJogo.IMAGEM),
    )
  }

  // --- manifesto ---

  @Test
  fun nomesInvalidosNaoEntramNoManifesto() {
    assertTrue(ManifestoPasta.nomeValido("default.xbe"))
    assertTrue(ManifestoPasta.nomeValido("pasta com espaço"))
    assertFalse(ManifestoPasta.nomeValido(""))
    assertFalse(ManifestoPasta.nomeValido("."))
    assertFalse(ManifestoPasta.nomeValido(".."))
    assertFalse(ManifestoPasta.nomeValido("a/b"))
    assertFalse(ManifestoPasta.nomeValido("a\\b"))
    assertFalse(ManifestoPasta.nomeValido("a\tb"))
    assertFalse(ManifestoPasta.nomeValido("a\nb"))
    assertFalse(ManifestoPasta.nomeValido("a\u0001b"))
  }

  @Test
  fun caminhoRelativoELinhasTsv() {
    assertEquals("default.xbe", ManifestoPasta.caminhoRelativo("", "default.xbe"))
    assertEquals("data/a.bin", ManifestoPasta.caminhoRelativo("data", "a.bin"))
    assertEquals(
      "F\tdata/a.bin\t42\tcontent://x/a",
      ManifestoPasta.linhaArquivo("data/a.bin", 42, "content://x/a"),
    )
    assertEquals("D\tdata/vazia\t0\t", ManifestoPasta.linhaPasta("data/vazia"))
  }

  @Test
  fun manifestoOrdenadoDeterministicoSemDuplicadoDeCaixa() {
    val entradas = listOf(
      EntradaManifestoPasta("data/b.bin", false, 2, "content://x/b"),
      EntradaManifestoPasta("default.xbe", false, 10, "content://x/xbe"),
      EntradaManifestoPasta("Data", true, 0, ""),
      EntradaManifestoPasta("DATA/A.bin", false, 1, "content://x/A"),
      EntradaManifestoPasta("data/a.bin", false, 1, "content://x/a"),
    )
    val (prontas, duplicadas) = ManifestoPasta.preparar(entradas)
    assertEquals(1, duplicadas)
    assertEquals(
      listOf("Data", "DATA/A.bin", "data/b.bin", "default.xbe"),
      prontas.map { it.relativo },
    )
    // A mesma entrada, outra ordem de varredura: o mesmo manifesto.
    val (deNovo, _) = ManifestoPasta.preparar(entradas.reversed())
    assertEquals(prontas, deNovo)
  }

  // --- um card por disco, sem colapsar pasta com imagem ---

  private fun candidato(
    chave: String,
    formato: FormatoJogo,
    release: Pair<Long, Long>? = 0x4D530001L to 1L,
    fullDump: Boolean = false,
    nome: String = chave,
  ) = CandidatoCard(chave, formato, release, fullDump, nome)

  @Test
  fun pastaEImagemDoMesmoDiscoSaoCardsDiferentes() {
    val escolhidos = escolherUmCardPorDisco(
      listOf(
        candidato("pasta", FormatoJogo.PASTA, nome = "Halo"),
        candidato("imagem", FormatoJogo.IMAGEM, nome = "Halo.iso"),
      )
    )
    assertEquals(setOf("pasta", "imagem"), escolhidos)
  }

  @Test
  fun mesmoFormatoContinuaUmCardPreferindoXiso() {
    val imagens = escolherUmCardPorDisco(
      listOf(
        candidato("dump", FormatoJogo.IMAGEM, fullDump = true, nome = "a.iso"),
        candidato("xiso", FormatoJogo.IMAGEM, fullDump = false, nome = "z.xiso.iso"),
      )
    )
    assertEquals(setOf("xiso"), imagens)

    val pastas = escolherUmCardPorDisco(
      listOf(
        candidato("pasta-b", FormatoJogo.PASTA, nome = "Halo B"),
        candidato("pasta-a", FormatoJogo.PASTA, nome = "Halo A"),
      )
    )
    assertEquals(setOf("pasta-a"), pastas)
  }

  @Test
  fun semReleaseConhecidoTodosMostram() {
    val escolhidos = escolherUmCardPorDisco(
      listOf(
        candidato("a", FormatoJogo.PASTA, release = null),
        candidato("b", FormatoJogo.IMAGEM, release = null),
        candidato("c", FormatoJogo.IMAGEM),
      )
    )
    assertEquals(setOf("a", "b", "c"), escolhidos)
  }

  // --- parser do XBE solto ---

  /** Um XBE sintético mínimo: magic, base, tamanho dos cabeçalhos e o certificado. */
  private fun xbeSintetico(
    titulo: String = "JOGO TESTE",
    titleId: Int = 0x4D53000A,
    versao: Int = 3,
    regioes: Int = 0x80000001.toInt(),
  ): ByteArray {
    val base = 0x10000
    val certOffset = 0x400
    val headersSize = certOffset + 0x1D0
    val buf = ByteBuffer.allocate(headersSize).order(ByteOrder.LITTLE_ENDIAN)
    buf.putInt(0, 0x48454258) // "XBEH"
    buf.putInt(0x104, base)
    buf.putInt(0x108, headersSize)
    buf.putInt(0x118, base + certOffset)
    buf.putInt(certOffset + 8, titleId)
    titulo.forEachIndexed { i, c -> buf.putChar(certOffset + 0x0C + i * 2, c) }
    buf.putInt(certOffset + 0xA0, regioes)
    buf.putInt(certOffset + 0xAC, versao)
    return buf.array()
  }

  @Test
  fun certificadoDoXbeSolto() {
    val cert = XboxDisc.parseXbeSolto(xbeSintetico())
    assertEquals("JOGO TESTE", cert?.titulo)
    assertEquals(0x4D53000AL, cert?.titleId)
    assertEquals(3L, cert?.versao)
    // O bit de manufatura cai; sobra a região NA.
    assertEquals(1, cert?.regioes)
  }

  @Test
  fun xbeInvalidoNaoTemCertificado() {
    assertNull(XboxDisc.parseXbeSolto(ByteArray(0x200)))
    assertNull(XboxDisc.parseXbeSolto("não é um xbe".toByteArray()))
    val truncado = xbeSintetico().copyOf(0x200)
    assertNull(XboxDisc.parseXbeSolto(truncado))
  }
}
