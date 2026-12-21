package com.rfandango.haku_x.ui.theme

import com.rfandango.haku_x.R

/**
 * Real image art per theme (Parte 1, owner 2026-12-20: the themes must look
 * like their concept images, not a recolour). Each theme ships one sprite
 * atlas (1536x1024, 6x4 cells of 256) rendered at high quality with
 * transparency: A B X Y, white, black, stick base, stick knob, D-pad,
 * trigger L, trigger R, BACK, START, menu X, LS, RS, panel texture,
 * slider thumb, switch on, switch off, gear, play, pause, save.
 * The art travels as base64 in respawn-assets/ and is decoded into
 * drawable-nodpi at build time.
 */
object ThemeArt {
  const val CELL = 256
  const val COLS = 6

  // Cell indices in the atlas, row by row.
  const val A = 0; const val B = 1; const val X = 2; const val Y = 3
  const val WHITE = 4; const val BLACK = 5
  const val STICK_BASE = 6; const val STICK_KNOB = 7; const val DPAD = 8
  const val TRIGGER_L = 9; const val TRIGGER_R = 10
  const val PILL_BACK = 11; const val PILL_START = 12; const val MENU_X = 13
  const val CLICK_LS = 14; const val CLICK_RS = 15; const val PANEL = 16
  const val SLIDER = 17; const val SWITCH_ON = 18; const val SWITCH_OFF = 19
  const val GEAR = 20; const val PLAY = 21; const val PAUSE = 22; const val SAVE = 23

  /** Atlas drawable for a palette id, or 0 for the classic/no theme. */
  fun atlasRes(paletteId: String?): Int = when (paletteId) {
    "tema-cristal" -> R.drawable.tema_atlas_cristal
    "tema-esmeralda" -> R.drawable.tema_atlas_esmeralda
    "tema-dourado" -> R.drawable.tema_atlas_dourado
    "tema-rubi" -> R.drawable.tema_atlas_rubi
    "tema-safira" -> R.drawable.tema_atlas_safira
    "tema-ametista" -> R.drawable.tema_atlas_ametista
    "tema-prata-platina" -> R.drawable.tema_atlas_prata_platina
    "tema-carbono" -> R.drawable.tema_atlas_carbono
    "tema-militar" -> R.drawable.tema_atlas_militar
    "tema-retro-arcade" -> R.drawable.tema_atlas_retro_arcade
    "tema-oceano" -> R.drawable.tema_atlas_oceano
    else -> 0
  }
}
