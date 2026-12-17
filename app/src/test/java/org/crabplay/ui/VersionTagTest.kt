package org.crabplay.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import org.crabplay.isNewerVersion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VersionTagTest {
    @Test
    fun formatsAppAndServerVersionsConsistently() {
        assertEquals("v1.1.4", formatVersionTag("1.1.4"))
        assertEquals("v0.2.0", formatVersionTag("CrabServer 0.2.0"))
        assertEquals("v0.2.0", formatVersionTag("CrabServer v0.2.0"))
        assertEquals("v0.2.0-rc1", formatVersionTag("CrabServer V0.2.0-rc1"))
        assertEquals("dev", formatVersionTag("CrabServer dev"))
        assertEquals("—", formatVersionTag("   "))
    }

    @Test
    fun comparesNumericVersionsForServerUpdates() {
        assertTrue(isNewerVersion("CrabServer 0.2.0", "0.2.1"))
        assertTrue(isNewerVersion("CrabServer 0.2.0", "0.10.0"))
        assertTrue(isNewerVersion("CrabServer 0.2.0-rc1", "0.2.0"))
        assertFalse(isNewerVersion("CrabServer 0.2.0", "0.2.0"))
        assertFalse(isNewerVersion("CrabServer 0.10.0", "0.2.0"))
        assertFalse(isNewerVersion("CrabServer 0.2.0", "0.2.0-rc1"))
        assertFalse(isNewerVersion("CrabServer dev", "0.2.0"))
    }

    @Test
    fun resolvesFocusColorPresetsWithWhiteDefaultAndPreservedCoral() {
        assertEquals(FocusAccent.White, FocusAccent.fromId("unknown"))
        assertEquals(FocusAccent.Coral, FocusAccent.fromId("coral"))
        assertEquals(FocusAccent.Cyan, FocusAccent.fromId("cyan"))
        assertEquals(FocusAccent.Mint, FocusAccent.fromId("mint"))
        assertEquals(FocusAccent.Violet, FocusAccent.fromId("violet"))
        val darkPrimaries = FocusAccent.entries.map { it.palette(dark = true).primary }.toSet()
        assertEquals(FocusAccent.entries.size, darkPrimaries.size)
    }

    @OptIn(ExperimentalFoundationApi::class)
    @Test
    fun bringIntoViewKeepsLookaheadAboveAndBelow() {
        val spec = ComfortableBringIntoViewSpec
        // Item near top edge scrolls up to reveal preceding content (30% margin = 180px of 600px).
        assertEquals(-180f, spec.calculateScrollDistance(offset = 0f, size = 60f, containerSize = 600f), 0.1f)
        // Item comfortably inside viewport needs no jump.
        assertEquals(0f, spec.calculateScrollDistance(offset = 240f, size = 60f, containerSize = 600f), 0.1f)
        // Item near bottom edge scrolls down to keep 20% trailing margin (targetBottom = 480px).
        assertEquals(120f, spec.calculateScrollDistance(offset = 540f, size = 60f, containerSize = 600f), 0.1f)
        // Item taller than viewport aligns its top.
        assertTrue(spec.calculateScrollDistance(offset = -120f, size = 700f, containerSize = 600f) == -120f)
    }
}
