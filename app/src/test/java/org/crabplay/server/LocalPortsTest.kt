package org.crabplay.server

import org.junit.Assert.assertEquals
import org.junit.Test

class LocalPortsTest {
    @Test
    fun automaticModeKeepsPrismaConnectedAfterAConflict() {
        assertEquals(listOf(8090, 8091), portCandidates(preferred = 0, previous = 8090))
        assertEquals(listOf(8091, 8090), portCandidates(preferred = 0, previous = 8091))
    }

    @Test
    fun explicitPortHasPriorityOverTheLastFallback() {
        assertEquals(listOf(8090, 8091), portCandidates(preferred = 8090, previous = 8091))
        assertEquals(listOf(8123, 8091, 8090), portCandidates(preferred = 8123, previous = 8091))
    }

    @Test
    fun invalidSavedPortsDoNotPreventStartup() {
        assertEquals(listOf(8090, 8091), portCandidates(preferred = 65536, previous = -1))
        assertEquals(listOf(8090, 8091), portCandidates(preferred = 80, previous = 0))
    }
}
