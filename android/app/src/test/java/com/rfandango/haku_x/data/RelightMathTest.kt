package com.rfandango.haku_x.data

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Intensidade do relighting: clamp e conversão por cento -> fração,
 * funções puras sem aparelho (o passe GLSL e o custo real só o
 * aparelho prova; a matemática do efeito está no harness sintético).
 */
class RelightMathTest {

  @Test
  fun clampNosLimites() {
    assertEquals(0, RelightMath.clampPercent(-10))
    assertEquals(0, RelightMath.clampPercent(0))
    assertEquals(50, RelightMath.clampPercent(50))
    assertEquals(100, RelightMath.clampPercent(100))
    assertEquals(100, RelightMath.clampPercent(250))
  }

  @Test
  fun fracaoParaONativo() {
    assertEquals(0f, RelightMath.intensityFraction(0), 0.0001f)
    assertEquals(0.5f, RelightMath.intensityFraction(50), 0.0001f)
    assertEquals(1f, RelightMath.intensityFraction(100), 0.0001f)
    // fora da faixa também clampado: o nativo nunca recebe > 1
    assertEquals(1f, RelightMath.intensityFraction(999), 0.0001f)
    assertEquals(0f, RelightMath.intensityFraction(-5), 0.0001f)
  }

  @Test
  fun overridePorJogo() {
    assertEquals(80, RelightMath.percentFromOverride("80", 50))
    assertEquals(100, RelightMath.percentFromOverride("140", 50))
    // sem override ou valor ilegível: vale o global
    assertEquals(50, RelightMath.percentFromOverride(null, 50))
    assertEquals(50, RelightMath.percentFromOverride("abc", 50))
    assertEquals(30, RelightMath.percentFromOverride("", 30))
  }
}
