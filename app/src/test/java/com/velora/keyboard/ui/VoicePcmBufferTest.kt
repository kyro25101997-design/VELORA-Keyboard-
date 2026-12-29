package com.velora.keyboard.ui

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class VoicePcmBufferTest {

    @Test
    fun pauseResumeSegmentsAppendInOriginalOrderWithoutLosingSamples() {
        val buffer = VoicePcmBuffer(capacity = 12)

        // First capture segment, then a pause, then the resumed capture segment.
        assertEquals(4, buffer.append(shortArrayOf(10, 11, 12, 13), 4))
        assertEquals(4, buffer.size())
        assertEquals(3, buffer.append(shortArrayOf(20, 21, 22), 3))

        assertArrayEquals(
            shortArrayOf(10, 11, 12, 13, 20, 21, 22),
            buffer.snapshot()
        )
    }

    @Test
    fun capacityDoesNotOverwriteEarlierSpeech() {
        val buffer = VoicePcmBuffer(capacity = 5)

        assertEquals(4, buffer.append(shortArrayOf(1, 2, 3, 4), 4))
        assertEquals(1, buffer.append(shortArrayOf(5, 6, 7), 3))
        assertEquals(0, buffer.append(shortArrayOf(8, 9), 2))

        assertArrayEquals(shortArrayOf(1, 2, 3, 4, 5), buffer.snapshot())
    }

    @Test
    fun snapshotIsIndependentAndClearResetsTheRecording() {
        val buffer = VoicePcmBuffer(capacity = 4)
        buffer.append(shortArrayOf(7, 8), 2)

        val firstSnapshot = buffer.snapshot()
        buffer.append(shortArrayOf(9), 1)
        assertArrayEquals(shortArrayOf(7, 8), firstSnapshot)

        buffer.clear()
        assertEquals(0, buffer.size())
        assertArrayEquals(shortArrayOf(), buffer.snapshot())
    }
}
