package org.crabplay.server

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException

class ServerKitTest {
    @Test
    fun acceptsTheRequestedPortOrADynamicallyAssignedPort() {
        assertEquals(8091, checkedServerPort(8091, 8091))
        assertEquals(49152, checkedServerPort(49152, 0))
    }

    @Test
    fun onlyAStartupFailureAllowsTryingAnotherListener() {
        assertThrows(IOException::class.java) {
            checkedServerPort(-3, 8090)
        }
        for (error in listOf(-1, -2, -4, -5)) {
            assertThrows(IllegalStateException::class.java) {
                checkedServerPort(error, 8090)
            }
        }
    }

    @Test
    fun rejectsInvalidOrMismatchedPorts() {
        for (unexpected in listOf(0, 65536, 8091)) {
            assertThrows(IllegalStateException::class.java) {
                checkedServerPort(unexpected, 8090)
            }
        }
    }
}
