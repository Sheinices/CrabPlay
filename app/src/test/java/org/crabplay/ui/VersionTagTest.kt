package org.crabplay.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import org.crabplay.R
import org.crabplay.isNewerVersion
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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

    @Test
    fun adaptsNavRailWidthsForCollapsedAndExpandedModes() {
        assertEquals(76, navRailCollapsedWidthDp(isTv = true))
        assertEquals(72, navRailCollapsedWidthDp(isTv = false))
        assertEquals(244, navRailExpandedWidthDp(screenWidthDp = 960, isTv = true))
        assertEquals(244, navRailExpandedWidthDp(screenWidthDp = 800, isTv = true))
        assertEquals(228, navRailExpandedWidthDp(screenWidthDp = 800, isTv = false))
        assertEquals(228, navRailExpandedWidthDp(screenWidthDp = 1039, isTv = false))
        assertEquals(240, navRailExpandedWidthDp(screenWidthDp = 1040, isTv = false))
        assertEquals(240, navRailExpandedWidthDp(screenWidthDp = 1280, isTv = false))
        assertEquals(6, SettingsSection.entries.size)
    }

    @Test
    fun resolvesRailVersionStateAcrossServerAndUpdateModes() {
        val connectedLocal = resolveRailVersionState(
            appVersionRaw = "1.1.9",
            serverVersionRaw = "CrabServer 0.2.0",
            localServerModuleVersion = "0.2.0",
            remoteAddress = "",
            connected = true,
            connecting = false,
            connectionError = 0,
            appUpdateRaw = null,
            serverUpdateRaw = null,
        )
        assertEquals("v1.1.9", connectedLocal.appVersion)
        assertEquals("v0.2.0", connectedLocal.serverVersion)
        assertEquals(RailServerStatus.Connected, connectedLocal.serverStatus)
        assertFalse(connectedLocal.hasUpdate)
        assertFalse(connectedLocal.remote)

        val remoteWithUpdates = resolveRailVersionState(
            appVersionRaw = "1.1.9",
            serverVersionRaw = "CrabServer 0.2.0",
            localServerModuleVersion = null,
            remoteAddress = "http://192.168.1.10:8090",
            connected = true,
            connecting = false,
            connectionError = 0,
            appUpdateRaw = "1.1.10",
            serverUpdateRaw = "0.2.1",
        )
        assertTrue(remoteWithUpdates.remote)
        assertTrue(remoteWithUpdates.hasUpdate)
        assertEquals("v1.1.10", remoteWithUpdates.appUpdate)
        assertEquals("v0.2.1", remoteWithUpdates.serverUpdate)

        val connecting = resolveRailVersionState(
            appVersionRaw = "1.1.9",
            serverVersionRaw = "",
            localServerModuleVersion = "0.2.0",
            remoteAddress = "",
            connected = false,
            connecting = true,
            connectionError = 0,
            appUpdateRaw = "   ",
            serverUpdateRaw = "CrabServer ",
        )
        assertEquals(RailServerStatus.Connecting, connecting.serverStatus)
        assertNull(connecting.appUpdate)
        assertNull(connecting.serverUpdate)
        assertFalse(connecting.hasUpdate)

        val stoppedLocal = resolveRailVersionState(
            appVersionRaw = "1.1.9",
            serverVersionRaw = "",
            localServerModuleVersion = "0.2.0",
            remoteAddress = "",
            connected = false,
            connecting = false,
            connectionError = R.string.stopped,
            appUpdateRaw = null,
            serverUpdateRaw = null,
        )
        assertEquals(RailServerStatus.Stopped, stoppedLocal.serverStatus)
        assertEquals("v0.2.0", stoppedLocal.serverVersion)

        val missingLocal = resolveRailVersionState(
            appVersionRaw = "1.1.9",
            serverVersionRaw = "",
            localServerModuleVersion = null,
            remoteAddress = "",
            connected = false,
            connecting = false,
            connectionError = R.string.server_removed,
            appUpdateRaw = null,
            serverUpdateRaw = null,
        )
        assertEquals(RailServerStatus.NotInstalled, missingLocal.serverStatus)
        assertNull(missingLocal.serverVersion)

        val failedLocal = resolveRailVersionState(
            appVersionRaw = "1.1.9",
            serverVersionRaw = "",
            localServerModuleVersion = "0.2.0",
            remoteAddress = "",
            connected = false,
            connecting = false,
            connectionError = R.string.start_failed,
            appUpdateRaw = null,
            serverUpdateRaw = null,
        )
        assertEquals(RailServerStatus.Offline, failedLocal.serverStatus)
        assertEquals("v0.2.0", failedLocal.serverVersion)

        val offlineRemote = resolveRailVersionState(
            appVersionRaw = "1.1.9",
            serverVersionRaw = "",
            localServerModuleVersion = "0.2.0",
            remoteAddress = "http://192.168.1.10:8090",
            connected = false,
            connecting = false,
            connectionError = R.string.connection_failed,
            appUpdateRaw = null,
            serverUpdateRaw = null,
        )
        assertEquals(RailServerStatus.Offline, offlineRemote.serverStatus)
        assertNull(offlineRemote.serverVersion)

        val transientDropRemote = resolveRailVersionState(
            appVersionRaw = "1.1.9",
            serverVersionRaw = "CrabServer 0.2.0",
            localServerModuleVersion = null,
            remoteAddress = "http://192.168.1.10:8090",
            connected = false,
            connecting = false,
            connectionError = R.string.connection_failed,
            appUpdateRaw = null,
            serverUpdateRaw = null,
        )
        assertEquals(RailServerStatus.Offline, transientDropRemote.serverStatus)
        assertEquals("v0.2.0", transientDropRemote.serverVersion)
    }
}
