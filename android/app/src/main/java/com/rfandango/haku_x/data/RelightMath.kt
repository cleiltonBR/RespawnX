package com.rfandango.haku_x.data

/**
 * Matemática pura da iluminação por profundidade (relighting em espaço
 * de tela): a intensidade vive em por cento nas preferências (global e
 * por jogo) e em fração 0..1 no nativo. Um lugar só decide o clamp e a
 * conversão, para menu rápido, args de lançamento e override por jogo
 * nunca divergirem. O passe em si é GLSL no presenter; a matemática do
 * efeito é verificada no harness sintético
 * (workspace/hakux-neural/relight-harness.py).
 */
object RelightMath {
  const val DEFAULT_PERCENT = 50

  fun clampPercent(percent: Int): Int = percent.coerceIn(0, 100)

  /** Por cento guardado -> fração que o presenter recebe (0 = identidade). */
  fun intensityFraction(percent: Int): Float = clampPercent(percent) / 100f

  /** Override por jogo ("0".."100") ou o global, já clampado. */
  fun percentFromOverride(stored: String?, globalPercent: Int): Int =
    stored?.toIntOrNull()?.let { clampPercent(it) } ?: clampPercent(globalPercent)
}
