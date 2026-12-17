package org.crabplay.player

import org.junit.Assert.assertEquals
import org.junit.Test

class ExternalPlaybackTest {
    @Test
    fun bothViMuPackagesUseDirectPlayback() {
        for (name in listOf("net.gtvbox.vimuhd", "net.gtvbox.videoplayer")) {
            assertEquals(ExternalPlayback.VIMU, externalPlayback(name, authenticated = false))
        }
    }

    @Test
    fun protectedStreamsStayWithCrabPlay() {
        for (name in listOf("net.gtvbox.vimuhd", "net.gtvbox.videoplayer", "android", null)) {
            assertEquals(ExternalPlayback.PROVIDER, externalPlayback(name, authenticated = true))
        }
    }

    @Test
    fun systemPickerReceivesTheNetworkUrlWhileGalleryKeepsFileAccess() {
        assertEquals(ExternalPlayback.SYSTEM_CHOOSER, externalPlayback("android", authenticated = false))
        assertEquals(ExternalPlayback.PROVIDER, externalPlayback("com.android.gallery3d", authenticated = false))
    }
}
