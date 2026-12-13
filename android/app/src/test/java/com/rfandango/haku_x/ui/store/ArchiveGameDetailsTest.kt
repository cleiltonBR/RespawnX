package com.rfandango.haku_x.ui.store

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Casamento de títulos da ficha: franquia/subtítulo sim, jogo errado não. */
class ArchiveGameDetailsTest {
  @Test fun cleanTitleStripsRegionSuffixes() {
    assertEquals("Brothers in Arms: Road to Hill 30",
      ArchiveGameInfoRepository.cleanTitle("Brothers in Arms: Road to Hill 30 (World) (En,Fr,De,Es,It)"))
    assertEquals("007 Nightfire", ArchiveGameInfoRepository.cleanTitle("007 Nightfire (USA)"))
  }

  @Test fun franchisePrefixMatches() {
    assertTrue(ArchiveGameInfoRepository.titleScore("James Bond 007: Nightfire", "007 Nightfire") >= 95)
    assertTrue(ArchiveGameInfoRepository.titleScore(
      "Tom Clancy's Rainbow Six: Critical Hour", "Rainbow Six: Critical Hour") >= 95)
    assertTrue(ArchiveGameInfoRepository.titleScore("Area 51 (2005 video game)", "Area 51") >= 95)
  }

  @Test fun wrongGameNeverMatches() {
    assertEquals(0, ArchiveGameInfoRepository.titleScore("Black Myth: Wukong", "Black"))
    assertEquals(0, ArchiveGameInfoRepository.titleScore("Medal of Honor: Frontline", "Medal of Honor: European Assault"))
    assertEquals(0, ArchiveGameInfoRepository.titleScore("Operation Flashpoint: Cold War Crisis", "Operation Flashpoint: Elite"))
  }
}
