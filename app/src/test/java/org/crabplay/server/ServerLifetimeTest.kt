package org.crabplay.server

import org.junit.Assert.assertEquals
import org.junit.Test

class ServerLifetimeTest {
    @Test
    fun onlyAnExplicitStartWorksWithRecoveryDisabled() {
        assertEquals(
            ServerLifetime.Once,
            serverLifetime(installed = true, remote = "", recoveryEnabled = false, restoring = false),
        )
        assertEquals(
            ServerLifetime.Stop,
            serverLifetime(installed = true, remote = null, recoveryEnabled = false, restoring = true),
        )
    }

    @Test
    fun activeLocalServerRemainsRecoverableAfterAndroidRestartsIt() {
        for (restoring in listOf(false, true)) {
            assertEquals(
                ServerLifetime.Recover,
                serverLifetime(installed = true, remote = null, recoveryEnabled = true, restoring = restoring),
            )
        }
    }

    @Test
    fun switchingServersOrRemovingTheModuleInvalidatesPendingStarts() {
        for (restoring in listOf(false, true)) {
            assertEquals(
                ServerLifetime.Stop,
                serverLifetime(installed = false, remote = "", recoveryEnabled = true, restoring = restoring),
            )
            assertEquals(
                ServerLifetime.Stop,
                serverLifetime(
                    installed = true,
                    remote = "https://server.example",
                    recoveryEnabled = true,
                    restoring = restoring,
                ),
            )
        }
    }
}
