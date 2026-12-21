package org.crabplay.updates

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ModulesTest {
    private fun header(elfClass: Int, machine: Int): ByteArray {
        return ByteArray(20).apply {
            this[0] = 0x7f
            this[1] = 'E'.code.toByte()
            this[2] = 'L'.code.toByte()
            this[3] = 'F'.code.toByte()
            this[4] = elfClass.toByte()
            this[5] = 1
            this[18] = machine.toByte()
            this[19] = (machine shr 8).toByte()
        }
    }

    @Test
    fun recognizesSupportedArchitectures() {
        assertEquals("arm64-v8a", elfAbi(header(2, 183)))
        assertEquals("armeabi-v7a", elfAbi(header(1, 40)))
        assertEquals("x86", elfAbi(header(1, 3)))
        assertEquals("x86_64", elfAbi(header(2, 62)))
    }

    @Test
    fun rejectsAnUnsupportedMachineOrWrongBitness() {
        assertNull(elfAbi(header(1, 183)))
        assertNull(elfAbi(header(2, 40)))
        assertNull(elfAbi(header(1, 62)))
        assertNull(elfAbi(header(2, 3)))
        assertNull(elfAbi(header(2, 0x1b7)))
    }

    @Test
    fun rejectsTruncatedCorruptAndBigEndianHeaders() {
        val arm = header(2, 183)
        assertNull(elfAbi(arm.copyOf(19)))
        assertNull(elfAbi(arm.copyOf().apply { this[0] = 0 }))
        assertNull(elfAbi(arm.copyOf().apply { this[5] = 2 }))
    }
}
