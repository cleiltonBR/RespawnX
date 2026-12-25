package com.rfandango.haku_x.data

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdatesTest {
  @Test
  fun `updater only applies to the definitive package`() {
    assertTrue(Updates.updaterApplies("com.cleiltonbr.respawnx", debug = false))
    // The debug build is a different app: the release APK would not replace it,
    // so it must never be offered there (the notice kept coming back).
    assertFalse(Updates.updaterApplies("com.cleiltonbr.respawnx.debug", debug = true))
    assertFalse(Updates.updaterApplies("com.cleiltonbr.respawnx", debug = true))
    assertFalse(Updates.updaterApplies("com.cleiltonbr.respawnx.debug", debug = false))
  }

  @Test
  fun `only a higher versionCode is an upgrade`() {
    assertTrue(Updates.isUpgrade(1000004, 1000003))
    assertFalse(Updates.isUpgrade(1000003, 1000003))
    assertFalse(Updates.isUpgrade(1000002, 1000003))
  }
}
