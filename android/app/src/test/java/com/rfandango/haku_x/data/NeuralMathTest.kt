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
    // canais errados, saída de outro tamanho, batch fixo maior que 1
    // (dinâmico espacial resolve na grade: ver contratoDinamicoResolveNaGrade)
    assertNull(NeuralMath.contract(longArrayOf(1, 1, 224, 384), longArrayOf(1, 3, 224, 384)))
    assertNull(NeuralMath.contract(longArrayOf(1, 3, 224, 384), longArrayOf(1, 3, 112, 192)))
    assertNull(NeuralMath.contract(longArrayOf(2, 3, 224, 384), longArrayOf(2, 3, 224, 384)))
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
  fun ruidoEstavelSigmaUmSementeFixa() {
    // Contrato HexEn: campo gaussiano sigma 1, semente fixa 3108,
    // idêntico em todo quadro (sem entrada de quadro na função).
    assertEquals(3108, NeuralMath.NOISE_SEED)
    assertEquals(NeuralMath.noise(10, 20, 0), NeuralMath.noise(10, 20, 0), 0f)
    assertTrue(NeuralMath.noise(10, 20, 0) != NeuralMath.noise(11, 20, 0))
    assertTrue(NeuralMath.noise(10, 20, 0) != NeuralMath.noise(10, 20, 1))
    // média ~0 e variância ~1 sobre uma grade (sigma 0,25 daria ~0,06)
    var sum = 0.0
    var squares = 0.0
    var count = 0
    for (y in 0 until 128) for (x in 0 until 128) for (lane in 0..2) {
      val v = NeuralMath.noise(x, y, lane).toDouble()
      sum += v; squares += v * v; count++
    }
    val mean = sum / count
    val variance = squares / count - mean * mean
    assertEquals(0.0, mean, 0.05)
    assertEquals(1.0, variance, 0.15)
  }

  @Test
  fun lanesDezesseisNaOrdemDoContrato() {
    // 2x1: proxy conhecido, histórico inválido (tamanho errado) duplica
    // o quadro atual (T0).
    val proxy = floatArrayOf(1f, 0.5f, 0f, 0f, 0.5f, 1f)
    val lanes = NeuralMath.lanes16(proxy, FloatArray(0), width = 2, height = 1, nhwc = false)
    fun lane(c: Int, x: Int) = lanes[c * 2 + x]
    for (x in 0..1) {
      for (c in 0..2) assertEquals(NeuralMath.noise(x, 0, c), lane(c, x), 0f)
      assertEquals(1f, lane(3, x), 0f) // constante
      assertEquals(0f, lane(10, x), 0f) // style
      assertEquals(1f, lane(11, x), 0f) // tone
      assertEquals(1f, lane(12, x), 0f) // structure
      assertEquals(-1f, lane(13, x), 0f) // máscara skin desligada
      assertEquals(-1f, lane(14, x), 0f) // auto mask desligada
      assertEquals(0f, lane(15, x), 0f) // spare
    }
    // RGB centrado (x-0,5)/8 e histórico = RGB atual duplicado
    assertEquals((1f - 0.5f) / 8f, lane(4, 0), 0.0001f)
    assertEquals((0f - 0.5f) / 8f, lane(6, 0), 0.0001f)
    assertEquals(lane(4, 0), lane(7, 0), 0f)
    assertEquals(lane(6, 1), lane(9, 1), 0f)
    // NHWC: mesmo conteúdo, layout por pixel
    val nhwc = NeuralMath.lanes16(proxy, proxy, width = 2, height = 1, nhwc = true)
    assertEquals(-1f, nhwc[13], 0f)
    assertEquals(1f, nhwc[16 + 11], 0f)
    assertEquals(lane(4, 1), nhwc[16 + 4], 0f)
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
  fun lutIdentidadePreservaCor() {
    // LUT identidade 17^3 (eixos [canal,b,g,r]), grade zerada e conv que
    // passa só os canais RGB: a saída tem que ser a entrada.
    val v = LutMath.VERTICES
    val lut = FloatArray(3 * v * v * v)
    for (b in 0 until v) for (g in 0 until v) for (r in 0 until v) {
      val base = b * v * v + g * v + r
      lut[base] = r / (v - 1f)
      lut[v * v * v + base] = g / (v - 1f)
      lut[2 * v * v * v + base] = b / (v - 1f)
    }
    val curves = LutMath.curveTables(FloatArray(6 * v * v * v))
    val conv = FloatArray(27)
    conv[6] = 1f; conv[9 + 7] = 1f; conv[18 + 8] = 1f // identidade nos canais 6,7,8 (RGB)
    val pixels = intArrayOf(
      (255 shl 24) or (255 shl 16),                       // vermelho puro
      (255 shl 24) or (128 shl 16) or (128 shl 8) or 128, // cinza médio
      (255 shl 24) or (89 shl 16) or (140 shl 8) or 217,  // azul céu
    )
    val out = LutMath.apply(pixels, lut, curves, conv, FloatArray(3))
    assertEquals(1f, out[0], 0.01f); assertEquals(0f, out[1], 0.01f); assertEquals(0f, out[2], 0.01f)
    assertEquals(128 / 255f, out[3], 0.01f)
    assertEquals(89 / 255f, out[6], 0.01f)
    assertEquals(217 / 255f, out[8], 0.01f)
  }

  @Test
  fun limitadorProtegeSombraERealce() {
    // LUT extrema que manda tudo para preto e outra para branco: a saída
    // tem que ficar entre o piso híbrido e o teto de realce, por canal.
    val v = LutMath.VERTICES
    val curves = LutMath.curveTables(FloatArray(6 * v * v * v))
    val conv = FloatArray(27)
    conv[6] = 1f; conv[9 + 7] = 1f; conv[18 + 8] = 1f
    val pixels = intArrayOf((255 shl 24) or (51 shl 16) or (102 shl 8) or 153)
    val black = LutMath.apply(pixels, FloatArray(3 * v * v * v), curves, conv, FloatArray(3))
    assertEquals(LutMath.limiterFloor(51 / 255f), black[0], 0.001f)
    assertEquals(153 / 255f * 0.75f, black[2], 0.001f)
    val white = LutMath.apply(
      pixels, FloatArray(3 * v * v * v) { 1f }, curves, conv, FloatArray(3))
    val orig = 51 / 255f
    assertEquals(orig + (1f - orig) * 0.55f, white[0], 0.001f)
  }

  @Test
  fun emaAlphaSegueIntervaloReal() {
    // ~0,35 a 33 ms (suavização original), ~1 a 1,8 s (sem LUT atrasada)
    assertEquals(0.34f, LutMath.emaAlpha(33), 0.03f)
    assertEquals(1f, LutMath.emaAlpha(1800), 0.01f)
    assertTrue(LutMath.emaAlpha(0) >= 0.05f)
  }

  @Test
  fun curvasDaGradeInterpolamIntensidade() {
    val v = LutMath.VERTICES
    val grid = FloatArray(6 * v * v * v)
    // canal 0: curva identidade intensidade/16 nos vértices
    for (i in 0 until v) grid[i * v * v] = i / (v - 1f)
    val curves = LutMath.curveTables(grid)
    assertEquals(0f, curves[0][0], 0.001f)
    assertEquals(1f, curves[0][255], 0.001f)
    assertEquals(128 / 255f, curves[0][128], 0.01f)
    assertEquals(0f, curves[1][200], 0.001f) // canal zerado continua zero
  }

  @Test
  fun escolhaDeModeloPorChave() {
    assertEquals(NeuralModelChoice.LUZ_COR, NeuralModelChoice.fromKey("luz-cor"))
    assertEquals(NeuralModelChoice.DETALHE, NeuralModelChoice.fromKey("detalhe"))
    assertEquals(NeuralModelChoice.COMBINADO, NeuralModelChoice.fromKey("combinado"))
    assertEquals(NeuralModelChoice.IMPORTADO, NeuralModelChoice.fromKey("importado"))
    assertEquals(NeuralModelChoice.LUZ_COR, NeuralModelChoice.fromKey(null))
    assertEquals(NeuralModelChoice.LUZ_COR, NeuralModelChoice.fromKey("desconhecido"))
  }

  @Test
  fun versaoDaDllLidaDoRecursoUtf16() {
    val file = java.io.File.createTempFile("nvngx_dlssnr", ".dll")
    try {
      val marker = "FileVersion".toByteArray(Charsets.UTF_16LE)
      val value = "310.8.0.0".toByteArray(Charsets.UTF_16LE)
      file.writeBytes(
        byteArrayOf('M'.code.toByte(), 'Z'.code.toByte()) + ByteArray(64) +
          marker + byteArrayOf(0, 0, 0, 0) + value + byteArrayOf(0, 0)
      )
      assertEquals("310.8.0.0", NeuralModelStore.readFileVersion(file))
      file.writeBytes(byteArrayOf('M'.code.toByte(), 'Z'.code.toByte()) + ByteArray(64))
      assertNull(NeuralModelStore.readFileVersion(file))
    } finally {
      file.delete()
    }
  }

  @Test
  fun contratoDinamicoResolveNaGrade() {
    val contract = NeuralMath.contract(
      longArrayOf(-1, 3, -1, -1), longArrayOf(-1, 3, -1, -1),
      fallbackWidth = 384, fallbackHeight = 216,
    )
    assertNotNull(contract)
    assertEquals(384, contract!!.width)
    assertEquals(216, contract.height)
  }

  @Test
  fun auxiliaresClassificadasPorNome() {
    assertEquals(NeuralMath.AuxKind.NOISE, NeuralMath.classifyAux("noise")!!.first)
    assertEquals(NeuralMath.AuxKind.NOISE, NeuralMath.classifyAux("ruido_gaussiano")!!.first)
    assertEquals(NeuralMath.AuxKind.HISTORY, NeuralMath.classifyAux("history")!!.first)
    assertEquals(NeuralMath.AuxKind.HISTORY, NeuralMath.classifyAux("prev_frame")!!.first)
    assertEquals(NeuralMath.AuxKind.MASK, NeuralMath.classifyAux("mask")!!.first)
    assertEquals(NeuralMath.AuxKind.MASK, NeuralMath.classifyAux("auto_mask")!!.first)
    assertEquals(1f, NeuralMath.classifyAux("strength")!!.second, 0f)
    // condicionamentos do contrato HexEn: style 0, tone 1, structure 1
    assertEquals(0f, NeuralMath.classifyAux("style")!!.second, 0f)
    assertEquals(1f, NeuralMath.classifyAux("tone")!!.second, 0f)
    assertEquals(1f, NeuralMath.classifyAux("structure")!!.second, 0f)
    assertNull(NeuralMath.classifyAux("entrada_misteriosa"))
    assertNull(NeuralMath.classifyAux("input.1"))
  }

  @Test
  fun auxiliarResolveShapeDinamicoERecusaDesconhecida() {
    val contract = NeuralMath.contract(
      longArrayOf(1, 3, 256, 256), longArrayOf(1, 3, 256, 256))!!
    val noise = NeuralMath.resolveAux("noise", longArrayOf(-1, 3, -1, -1), contract)
    assertNotNull(noise)
    assertEquals(listOf(1L, 3L, 256L, 256L), noise!!.shape)
    assertEquals(NeuralMath.AuxLayout.NCHW, noise.layout)
    val scalar = NeuralMath.resolveAux("strength", longArrayOf(1), contract)
    assertEquals(NeuralMath.AuxLayout.VECTOR, scalar!!.layout)
    assertNull(NeuralMath.resolveAux("desconhecida", longArrayOf(1, 3, 256, 256), contract))
    // canal dinâmico não dá para adivinhar
    assertNull(NeuralMath.resolveAux("noise", longArrayOf(1, -1, 256, 256), contract))
  }

  @Test
  fun valoresAuxiliaresRuidoHistoricoEscalarMascara() {
    // contrato direto: contract() recusa grade menor que 64 (guarda de modelo)
    val contract = NeuralMath.Contract(3, 3, 4, 4, false)
    val proxy = FloatArray(4 * 4 * 3) { 0.5f }
    val history = FloatArray(4 * 4 * 3) { it / 48f }

    val noiseSpec = NeuralMath.resolveAux("noise", longArrayOf(1, 3, 4, 4), contract)!!
    val noiseA = NeuralMath.auxValues(noiseSpec, proxy, history, contract)
    val noiseB = NeuralMath.auxValues(noiseSpec, proxy, history, contract)
    assertEquals(48, noiseA.size)
    assertTrue(noiseA.contentEquals(noiseB)) // campo estável entre quadros
    assertEquals(NeuralMath.noise(1, 0, 0), noiseA[1], 0f)

    val histSpec = NeuralMath.resolveAux("history", longArrayOf(1, 3, 4, 4), contract)!!
    val histValues = NeuralMath.auxValues(histSpec, proxy, history, contract)
    // NCHW: canal 0 do pixel 1 = history interleaved[3]
    assertEquals(history[3], histValues[1], 0.0001f)
    assertEquals(history[1], histValues[16], 0.0001f)

    val scalarSpec = NeuralMath.resolveAux("strength", longArrayOf(1, 1), contract)!!
    assertEquals(1f, NeuralMath.auxValues(scalarSpec, proxy, history, contract)[0], 0f)

    val maskSpec = NeuralMath.resolveAux("mask", longArrayOf(1, 1, 4, 4), contract)!!
    // máscaras desligadas em -1 (contrato HexEn), inclusive auto_mask
    assertTrue(NeuralMath.auxValues(maskSpec, proxy, history, contract).all { it == -1f })
    val autoSpec = NeuralMath.resolveAux("auto_mask", longArrayOf(1, 1, 4, 4), contract)!!
    assertTrue(NeuralMath.auxValues(autoSpec, proxy, history, contract).all { it == -1f })
  }

  @Test
  fun erroCruViraPortuguesCurto() {
    val raw = IllegalStateException("ORT_FAIL Missing Input: noise")
    assertEquals(
      "fallback curto",
      NeuralMath.ptError(raw, "fallback curto"),
    )
    val pt = IllegalStateException("Entrada auxiliar \"x\" não reconhecida.")
    assertEquals(pt.message, NeuralMath.ptError(pt, "fallback curto"))
  }

  @Test
  fun mediana() {
    assertEquals(0.0, NeuralMath.median(emptyList()), 0.0)
    assertEquals(3.0, NeuralMath.median(listOf(5.0, 1.0, 3.0)), 0.0)
  }

  @Test
  fun cacheContextoInvalidaPorHashGradeEModo() {
    val base = NeuralMath.contextCacheName("abcdef0123456789ffff", 320, hybrid = true)
    assertEquals("abcdef0123456789-g320-hibrido.ctx.onnx", base)
    // Modelo trocado, grade ou modo diferentes nunca reusam o contexto.
    assertTrue(base != NeuralMath.contextCacheName("00000123456789abcdef", 320, hybrid = true))
    assertTrue(base != NeuralMath.contextCacheName("abcdef0123456789ffff", 640, hybrid = true))
    assertTrue(base != NeuralMath.contextCacheName("abcdef0123456789ffff", 320, hybrid = false))
  }

  @Test
  fun opcoesFinalizacaoSoNoHibrido() {
    // Experimento final: modo 3 + VTCM no teto, só no importado híbrido.
    assertEquals(
      mapOf(
        "htp_graph_finalization_optimization_mode" to "3",
        "vtcm_mb" to "8",
      ),
      NeuralMath.hybridFinalizeOptions(hybrid = true),
    )
    // Embutidos estritos intactos: nenhuma opção extra.
    assertTrue(NeuralMath.hybridFinalizeOptions(hybrid = false).isEmpty())
  }

  @Test
  fun cacheContextoHibridoSoAposPrimeiraFinalizacao() {
    // Embutido sempre pode cachear.
    assertTrue(NeuralMath.contextCacheAllowed(hybrid = false, hybridFinalized = false))
    assertTrue(NeuralMath.contextCacheAllowed(hybrid = false, hybridFinalized = true))
    // Híbrido sem finalização provada: sem uso nem geração de cache.
    assertTrue(!NeuralMath.contextCacheAllowed(hybrid = true, hybridFinalized = false))
    // Depois da primeira finalização bem-sucedida, o cache volta.
    assertTrue(NeuralMath.contextCacheAllowed(hybrid = true, hybridFinalized = true))
    // Se a geração de cache falhar depois, ele fica desligado (sem
    // pagar compilação dupla a cada abertura).
    assertTrue(
      !NeuralMath.contextCacheAllowed(
        hybrid = true, hybridFinalized = true, cacheGenerationFailed = true,
      )
    )
    assertEquals(
      "abcdef0123456789-g320-hibrido.ctx.onnx.finalizado",
      NeuralMath.finalizedMarkerName("abcdef0123456789-g320-hibrido.ctx.onnx"),
    )
    assertEquals(
      "abcdef0123456789-g320-hibrido.ctx.onnx.sem-cache",
      NeuralMath.cacheFailedMarkerName("abcdef0123456789-g320-hibrido.ctx.onnx"),
    )
  }

  @Test
  fun erroInternoCompletoComCausas() {
    val inner = IllegalStateException("FinalizeGraphs 1002")
    val outer = RuntimeException("ORT_FAIL", inner)
    val text = NeuralMath.fullErrorText(outer)
    assertTrue(text.contains("java.lang.RuntimeException: ORT_FAIL"))
    assertTrue(text.contains("java.lang.IllegalStateException: FinalizeGraphs 1002"))
    assertTrue(NeuralMath.fullErrorText(IllegalStateException()).contains("(sem mensagem)"))
  }

  @Test
  fun rotuloHibridoHonestoPorContagemDeNos() {
    assertEquals(
      "Híbrido NPU+CPU · nós QNN 143 / CPU 426",
      NeuralMath.hybridBackendLabel(143, 426),
    )
    assertEquals("NPU · nós QNN 71 / CPU 0", NeuralMath.hybridBackendLabel(71, 0))
    // QNN sem nenhum nó nunca se chama híbrido.
    assertEquals("CPU (sem NPU)", NeuralMath.hybridBackendLabel(0, 11271))
    val (qnn, cpu) = NeuralMath.partitionCounts(
      """[{"provider":"QNNExecutionProvider"},{"provider":"CPUExecutionProvider"},
          {"provider":"CPUExecutionProvider"}]""",
    )
    assertEquals(1, qnn)
    assertEquals(2, cpu)
  }

  @Test
  fun capturaLuzCorMaisLargaQueGrade() {
    // Correção pontual em cubo: captura até 960px, sem células de 320px.
    assertEquals(960, NeuralMath.captureWidth(NeuralModelChoice.LUZ_COR, 320))
    assertEquals(960, NeuralMath.captureWidth(NeuralModelChoice.LUZ_COR, 384))
    assertEquals(960, NeuralMath.captureWidth(NeuralModelChoice.LUZ_COR, 640))
    // Detalhe/combinado/importado reduzem para bucket/contrato: grade.
    assertEquals(320, NeuralMath.captureWidth(NeuralModelChoice.DETALHE, 320))
    assertEquals(320, NeuralMath.captureWidth(NeuralModelChoice.COMBINADO, 320))
    assertEquals(320, NeuralMath.captureWidth(NeuralModelChoice.IMPORTADO, 320))
  }

  @Test
  fun overlayPretoDeCapturaClaraEhRecusado() {
    // Log do aparelho 2026-12-20: detalhe overlay 0,000 de captura 0,115.
    assertTrue(NeuralMath.blackOverlay(0.115f, 0.000f))
    assertTrue(!NeuralMath.blackOverlay(0.115f, 0.230f)) // luz/cor clareando
    assertTrue(!NeuralMath.blackOverlay(0.000f, 0.000f)) // cena preta legitima
    assertTrue(!NeuralMath.blackOverlay(0.020f, 0.000f)) // quase preto
  }

  @Test
  fun ganhoDeMediaLimitado() {
    assertEquals(1f, NeuralMath.meanGain(0.5f, 0.5f), 0.001f)
    // Correção mais escura: ganho sobe, mas limitado a 1,30.
    assertEquals(1.30f, NeuralMath.meanGain(0.5f, 0.25f), 0.001f)
    assertEquals(1.111f, NeuralMath.meanGain(0.5f, 0.45f), 0.001f)
    // Correção clareando cena escura (0,115 -> 0,230): só suaviza.
    assertEquals(0.85f, NeuralMath.meanGain(0.115f, 0.230f), 0.001f)
    assertEquals(1f, NeuralMath.meanGain(0f, 0.5f), 0f)
  }

  @Test
  fun cuboDeCorIdentidadeTrilinear() {
    val v = LutMath.VERTICES
    val lut = FloatArray(3 * v * v * v)
    for (b in 0 until v) for (g in 0 until v) for (r in 0 until v) {
      val base = b * v * v + g * v + r
      lut[base] = r / (v - 1f)
      lut[v * v * v + base] = g / (v - 1f)
      lut[2 * v * v * v + base] = b / (v - 1f)
    }
    val curves = LutMath.curveTables(FloatArray(6 * v * v * v))
    val conv = FloatArray(27)
    conv[6] = 1f; conv[9 + 7] = 1f; conv[18 + 8] = 1f
    val cube = LutMath.colorCube(lut, curves, conv, FloatArray(3))
    assertEquals(33 * 33 * 33 * 3, cube.size)
    val pixels = intArrayOf(
      (255 shl 24) or (200 shl 16) or (100 shl 8) or 50,
      (255 shl 24) or (128 shl 16) or (128 shl 8) or 128,
    )
    val out = LutMath.applyCube(pixels, cube)
    // Identidade dentro do erro trilinear do cubo 33^3.
    assertEquals(200.0, ((out[0] shr 16) and 0xFF).toDouble(), 3.0)
    assertEquals(100.0, ((out[0] shr 8) and 0xFF).toDouble(), 3.0)
    assertEquals(50.0, (out[0] and 0xFF).toDouble(), 3.0)
    assertEquals(128.0, ((out[1] shr 16) and 0xFF).toDouble(), 3.0)
    // Ganho escala o cubo com joelho suave e re-limitador: sem estourar
    // branco além do teto de realce do canal.
    LutMath.scaleCube(cube, 2f)
    val scaled = LutMath.applyCube(pixels, cube)
    val capR = (200 / 255f + (1f - 200 / 255f) * 0.55f) * 255f
    assertEquals(capR.toDouble(), ((scaled[0] shr 16) and 0xFF).toDouble(), 4.0)
    assertTrue(((scaled[0] shr 8) and 0xFF) in 130..210)
  }

  @Test
  fun estagiosSomamERotulam() {
    val total = NeuralStageTimes(1.0, 20.0, 3.0) + NeuralStageTimes(2.0, 30.0, 4.0)
    assertEquals(3.0, total.preMs, 0.0)
    assertEquals(50.0, total.inferenceMs, 0.0)
    assertEquals(7.0, total.postMs, 0.0)
    assertTrue(total.label().contains("inferência=50.0"))
  }
}
