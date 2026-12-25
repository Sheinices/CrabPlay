package org.crabplay.ui

import androidx.compose.runtime.saveable.SaverScope
import org.crabplay.api.MIB
import org.crabplay.api.ServerSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerFormTest {
    private val settings = ServerSettings(
        cacheSize = 64 * MIB,
        preloadCache = 50,
        useDisk = false,
        disableUpload = false,
        downloadRateLimit = 0,
        uploadRateLimit = 0,
        connectionsLimit = 25,
        trackTimecode = true,
        smartStart = false,
        responsiveMode = false,
        role = "admin",
    )

    @Test
    fun smartStartIsPendingInBothDirectionsUntilSavedOrReverted() {
        for (enabled in listOf(false, true)) {
            val original = settings.copy(smartStart = enabled)
            val form = ServerForm(original)
            assertFalse(form.changed)
            form.options = original.copy(smartStart = !enabled)
            assertTrue(form.valid)
            assertTrue(form.smartStartChanged)
            assertTrue(form.changed)
            assertEquals(original.copy(smartStart = !enabled), form.draft)
            assertFalse(form.draft.resetsStreams(original))

            form.options = original
            var left = false
            form.leave { left = true }
            assertTrue(left)
            assertNull(form.pendingExit)
            assertFalse(form.smartStartChanged)
            assertFalse(form.changed)
        }
    }

    @Test
    fun cancelKeepsTheDraftAndDiscardResetsAllFieldsBeforeSwitchingServers() {
        val form = ServerForm(settings)
        form.options = settings.copy(smartStart = true)
        form.cache.text = "128"
        form.preload.text = "25"
        assertTrue(form.draft.resetsStreams(settings))
        form.leave { error("Cancelled navigation must not run") }
        assertNotNull(form.pendingExit)
        form.dismissPrompt()
        assertNull(form.pendingExit)
        assertTrue(form.changed)
        assertEquals(128 * MIB, form.draft.cacheSize)
        assertEquals(true, form.draft.smartStart)

        var exits = 0
        form.leave {
            assertEquals(settings, form.draft)
            assertFalse(form.changed)
            exits++
        }
        form.discardAndLeave()
        form.discardAndLeave()
        assertEquals(1, exits)
        assertNull(form.pendingExit)
    }

    @Test
    fun invalidEditsRequireConfirmationButCannotBeSaved() {
        val form = ServerForm(settings)
        form.cache.text = ""
        assertFalse(form.valid)
        assertTrue(form.changed)
        form.leave { error("An invalid draft must not be silently lost") }
        assertNotNull(form.pendingExit)
        form.dismissPrompt()
        form.cache.text = "64,0"
        assertTrue(form.valid)
        assertFalse(form.changed)
    }

    @Test
    fun unsupportedValuesFromOlderServersDoNotPromptUntilEdited() {
        val form = ServerForm(settings.copy(preloadCache = 110))
        assertFalse(form.valid)
        assertFalse(form.changed)
        form.preload.text = "75"
        assertTrue(form.valid)
        assertTrue(form.changed)
    }

    @Test
    fun stateRestorationPreservesUnsavedEditsWithoutReplayingNavigation() {
        val form = ServerForm(settings)
        form.options = settings.copy(smartStart = true)
        form.preload.text = "25"
        form.leave { error("Navigation callbacks are only valid on the original screen") }

        val saver = ServerForm.saver(settings)
        val saved = with(saver) { SaverScope { true }.save(form) }
        val restored = requireNotNull(saver.restore(requireNotNull(saved)))
        assertEquals(settings.copy(smartStart = true, preloadCache = 25), restored.draft)
        assertTrue(restored.changed)
        assertNull(restored.pendingExit)
    }

    @Test
    fun readOnlyAndRestrictedConnectionsNeverPromptForChanges() {
        for (connection in listOf(settings.copy(readOnly = true), settings.copy(role = "viewer"))) {
            val form = ServerForm(connection)
            form.preload.text = "25"
            assertFalse(form.changed)
        }
    }
}
