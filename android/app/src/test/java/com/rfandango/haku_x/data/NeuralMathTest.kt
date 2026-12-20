package com.rfandango.haku_x.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Contrato/composição/adaptação do protótipo neural: funções puras, sem
 * aparelho. O que só o Red Magic prova (NPU QNN inicializar, ms real) fica
 * para o benchmark no app; aqui travamos a matemática que decide o resto.
 */
class NeuralMathTest {

  @Test
  fun contratoNchwTresCanais() {
    val contract = NeuralMath.contract(longArrayOf(1, 3, 224, 384), longArrayOf(1, 3, 224, 384))
    assertNotNull(contract)
    assertEquals(3, contract!!.inChannels)
    assertEquals(384, contract.width)
    assertEquals(224, contract.height)
    assertEquals(false, contract.nhwc)
  }

  @Test
  fun contratoDlssDezesseisCanaisResiduo() {
    val contract = NeuralMath.contract(longArrayOf(1, 16, 192, 320), longArrayOf(1, 4, 192, 320))
    assertNotNull(contract)
    assertEquals(16, contract!!.inChannels)
    assertEquals(4, contract.outChannels)
  }

  @Test
  fun contratoNhwc() {
    val contract = NeuralMath.contract(longArrayOf(1, 288, 512, 3), longArrayOf(1, 288, 512, 4))
    assertNotNull(contract)
    assertTrue(contract!!.nhwc)
    assertEquals(512, contract.width)
  }

  @Test
  fun contratoRecusaFormatosForaDoSuportado() {
    // canais errados, saída de outro tamanho, batch fixo maior que 1, dinâmico espacial
    assertNull(NeuralMath.contract(longArrayOf(1, 1, 224, 384), longArrayOf(1, 3, 224, 384)))
    assertNull(NeuralMath.contract(longArrayOf(1, 3, 224, 384), longArrayOf(1, 3, 112, 192)))
    assertNull(NeuralMath.contract(longArrayOf(2, 3, 224, 384), longArrayOf(2, 3, 224, 384)))
    assertNull(NeuralMath.contract(longArrayOf(1, 3, -1, -1), longArrayOf(1, 3, -1, -1)))
    assertNull(NeuralMath.contract(longArrayOf(1, 3, 224), longArrayOf(1, 3, 224)))
  }

  @Test
  fun composicaoResiduoSemBlendTemporal() {
    // logit muito negativo: sigmoid ~0, vale só o neural clamp(proxy + rgb/4)
    val proxy = floatArrayOf(0.5f, 0.5f, 0.5f)
    val history = floatArrayOf(0f, 0f, 0f)
    val out = floatArrayOf(0.4f, -0.4f, 2.0f, -20f)
    val result = NeuralMath.composeResidual(proxy, history, out)
    assertEquals(0.6f, result[0], 0.001f)
    assertEquals(0.4f, result[1], 0.001f)
    assertEquals(1.0f, result[2], 0.001f) // clamp
  }

  @Test
  fun composicaoResiduoBlendTotalParaHistorico() {
    val proxy = floatArrayOf(0.5f, 0.5f, 0.5f)
    val history = floatArrayOf(0.1f, 0.2f, 0.3f)
    val out = floatArrayOf(0.4f, 0.4f, 0.4f, 20f) // sigmoid ~1
    val result = NeuralMath.composeResidual(proxy, history, out)
    assertEquals(0.1f, result[0], 0.001f)
    assertEquals(0.2f, result[1], 0.001f)
    assertEquals(0.3f, result[2], 0.001f)
  }

  @Test
  fun ruidoDeterministicoPorQuadro() {
    assertEquals(NeuralMath.noise(10, 20, 1, 0), NeuralMath.noise(10, 20, 1, 0), 0f)
    assertTrue(NeuralMath.noise(10, 20, 1, 0) != NeuralMath.noise(10, 20, 2, 0))
    assertTrue(NeuralMath.noise(10, 20, 1, 0) != NeuralMath.noise(11, 20, 1, 0))
  }

  @Test
  fun adaptacaoReduzGradeEDesativa() {
    assertEquals(384, NeuralMath.adaptiveGrid(384, 20.0))
    assertEquals(320, NeuralMath.adaptiveGrid(384, 45.0))
    assertEquals(512, NeuralMath.adaptiveGrid(640, 45.0))
    assertEquals(320, NeuralMath.adaptiveGrid(320, 45.0)) // já é a menor: mantém
    assertEquals(-1, NeuralMath.adaptiveGrid(640, 90.0))
    assertEquals(-1, NeuralMath.adaptiveGrid(320, 90.0))
  }

  @Test
  fun mediana() {
    assertEquals(0.0, NeuralMath.median(emptyList()), 0.0)
    assertEquals(3.0, NeuralMath.median(listOf(5.0, 1.0, 3.0)), 0.0)
  }
}
