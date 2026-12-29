package com.velora.keyboard.ui

/**
 * Thread-safe bounded PCM16 accumulator shared by recording, pause/resume and
 * finalization. Appending after capacity is reached is rejected, never overwrites
 * earlier speech, and snapshots are returned in chronological order.
 */
internal class VoicePcmBuffer(private val capacity: Int) {
    private val lock = Any()
    private val samples = ShortArray(capacity)
    private var count = 0

    init {
        require(capacity > 0) { "PCM capacity must be positive" }
    }

    fun append(source: ShortArray, length: Int): Int = synchronized(lock) {
        require(length in 0..source.size) { "Invalid PCM length" }
        val accepted = minOf(length, capacity - count)
        if (accepted > 0) {
            source.copyInto(samples, destinationOffset = count, startIndex = 0, endIndex = accepted)
            count += accepted
        }
        accepted
    }

    fun snapshot(): ShortArray = synchronized(lock) {
        samples.copyOf(count)
    }

    fun size(): Int = synchronized(lock) { count }

    fun clear() = synchronized(lock) {
        samples.fill(0)
        count = 0
    }
}
