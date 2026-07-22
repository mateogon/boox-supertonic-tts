/*
 * SPDX-License-Identifier: Apache-2.0
 */
package dev.learningledger.readingtts.pipeline

import dev.learningledger.readingtts.contracts.AudioChunkSink
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class StreamingTailTrimmerTest {
    @Test
    fun `preserves ordering across callback boundaries`() {
        val trimmer = StreamingTailTrimmer(tailSamples = 2, outputChunkSize = 2)
        val sink = RecordingSink()

        assertTrue(trimmer.accept(floatArrayOf(VOICE, 0f), sink))
        assertTrue(trimmer.accept(floatArrayOf(0f, -VOICE, 0f), sink))
        assertTrue(trimmer.accept(floatArrayOf(VOICE, 0f, 0f, 0f), sink))
        assertTrue(trimmer.finish(sink))

        assertArrayEquals(
            floatArrayOf(VOICE, 0f, 0f, -VOICE, 0f, VOICE, 0f, 0f),
            sink.samples(),
            0f,
        )
    }

    @Test
    fun `emits a full output block and delays only following silence`() {
        val trimmer = StreamingTailTrimmer(tailSamples = 1, outputChunkSize = 2)
        val sink = RecordingSink()

        assertTrue(trimmer.accept(floatArrayOf(VOICE, -VOICE, 0f, 0f), sink))

        assertArrayEquals(floatArrayOf(VOICE, -VOICE), sink.samples(), 0f)
        assertTrue(trimmer.finish(sink))
        assertArrayEquals(floatArrayOf(VOICE, -VOICE, 0f), sink.samples(), 0f)
    }

    @Test
    fun `re-emits pending silence before resumed voice`() {
        val trimmer = StreamingTailTrimmer(tailSamples = 0, outputChunkSize = 2)
        val sink = RecordingSink()

        assertTrue(trimmer.accept(floatArrayOf(VOICE, 0f, 0f, 0f), sink))
        assertTrue(trimmer.accept(floatArrayOf(-VOICE), sink))
        assertTrue(trimmer.finish(sink))

        assertArrayEquals(floatArrayOf(VOICE, 0f, 0f, 0f, -VOICE), sink.samples(), 0f)
    }

    @Test
    fun `keeps the lesser of available final silence and requested tail`() {
        listOf(
            TailCase(available = 2, tail = 3, expected = 2),
            TailCase(available = 3, tail = 3, expected = 3),
            TailCase(available = 5, tail = 3, expected = 3),
            TailCase(available = 5, tail = 0, expected = 0),
        ).forEach { case ->
            val trimmer = StreamingTailTrimmer(tailSamples = case.tail.toLong())
            val sink = RecordingSink()

            trimmer.accept(floatArrayOf(VOICE) + FloatArray(case.available), sink)
            trimmer.finish(sink)

            assertEquals("Unexpected output for $case", 1 + case.expected, sink.sampleCount)
        }
    }

    @Test
    fun `trims only when the removable tail reaches the configured minimum`() {
        listOf(
            MinimumRemovalCase(pending = 49, expected = 49),
            MinimumRemovalCase(pending = 50, expected = 30),
            MinimumRemovalCase(pending = 51, expected = 30),
        ).forEach { case ->
            val trimmer = StreamingTailTrimmer(
                tailSamples = 30,
                minimumRemovedSamples = 20,
            )
            val sink = RecordingSink()

            trimmer.accept(floatArrayOf(VOICE) + FloatArray(case.pending), sink)
            trimmer.finish(sink)

            assertEquals("Unexpected output for $case", 1 + case.expected, sink.sampleCount)
        }
    }

    @Test
    fun `preserves all-silence duration instead of applying the tail`() {
        val trimmer = StreamingTailTrimmer(tailSamples = 2, outputChunkSize = 3)
        val sink = RecordingSink()

        assertTrue(trimmer.accept(FloatArray(4), sink))
        assertTrue(trimmer.accept(FloatArray(5) { 0.002f }, sink))
        assertEquals(0, sink.sampleCount)
        assertTrue(trimmer.finish(sink))

        assertArrayEquals(FloatArray(9), sink.samples(), 0f)
    }

    @Test
    fun `empty chunks and an empty stream emit nothing`() {
        val trimmer = StreamingTailTrimmer(tailSamples = 10)
        val sink = RecordingSink()

        assertTrue(trimmer.accept(floatArrayOf(), sink))
        assertTrue(trimmer.accept(floatArrayOf(), sink))
        assertTrue(trimmer.finish(sink))

        assertEquals(0, sink.calls)
    }

    @Test
    fun `does not manufacture a requested tail after voice-only input`() {
        val trimmer = StreamingTailTrimmer(tailSamples = 10)
        val sink = RecordingSink()

        assertTrue(trimmer.accept(floatArrayOf(VOICE), sink))
        assertTrue(trimmer.finish(sink))

        assertArrayEquals(floatArrayOf(VOICE), sink.samples(), 0f)
    }

    @Test
    fun `classifies exact threshold as silence and values around it as voice`() {
        val trimmer = StreamingTailTrimmer(tailSamples = 0)
        val sink = RecordingSink()
        val input = floatArrayOf(
            0.002_999f,
            0.003f,
            0.003_001f,
            -0.002_999f,
            -0.003f,
            -0.003_001f,
        )

        trimmer.accept(input, sink)
        trimmer.finish(sink)

        assertArrayEquals(
            floatArrayOf(0f, 0f, 0.003_001f, 0f, 0f, -0.003_001f),
            sink.samples(),
            0f,
        )
    }

    @Test
    fun `does not mutate or retain callback arrays`() {
        val trimmer = StreamingTailTrimmer(tailSamples = 0)
        val sink = RecordingSink()
        val input = floatArrayOf(VOICE, -VOICE)
        val snapshot = input.copyOf()

        trimmer.accept(input, sink)
        assertArrayEquals(snapshot, input, 0f)
        input.fill(0f)
        trimmer.finish(sink)

        assertArrayEquals(floatArrayOf(VOICE, -VOICE), sink.samples(), 0f)
        assertArrayEquals(floatArrayOf(0f, 0f), input, 0f)
        assertFalse(snapshot.contentEquals(input))
    }

    @Test
    fun `sink rejection during voice stops all future emission`() {
        val sink = RejectingSink(rejectCall = 1)
        val trimmer = StreamingTailTrimmer(tailSamples = 2, outputChunkSize = 1)

        assertFalse(trimmer.accept(floatArrayOf(VOICE, 0f, -VOICE), sink))
        assertFalse(trimmer.accept(floatArrayOf(VOICE), sink))
        assertFalse(trimmer.finish(sink))

        assertEquals(1, sink.calls)
    }

    @Test
    fun `sink rejection during long silence flush stops before voice`() {
        val sink = RejectingSink(rejectCall = 3)
        val trimmer = StreamingTailTrimmer(tailSamples = 0, outputChunkSize = 4)

        assertTrue(trimmer.accept(floatArrayOf(VOICE) + FloatArray(10), sink))
        assertFalse(trimmer.accept(floatArrayOf(-VOICE), sink))
        assertFalse(trimmer.finish(sink))

        // Voice and pending silence are coalesced into bounded output blocks.
        assertEquals(3, sink.calls)
        assertEquals(listOf(4, 4, 4), sink.receivedSizes)
    }

    @Test
    fun `sink rejection while finishing all-silence input is terminal`() {
        val sink = RejectingSink(rejectCall = 2)
        val trimmer = StreamingTailTrimmer(tailSamples = 1, outputChunkSize = 4)

        assertTrue(trimmer.accept(FloatArray(12), sink))
        assertFalse(trimmer.finish(sink))
        assertFalse(trimmer.accept(floatArrayOf(VOICE), sink))
        assertFalse(trimmer.finish(sink))

        assertEquals(2, sink.calls)
        assertEquals(listOf(4, 4), sink.receivedSizes)
    }

    @Test
    fun `long internal silence uses bounded output blocks`() {
        val trimmer = StreamingTailTrimmer(tailSamples = 0, outputChunkSize = 128)
        val sink = CountingSink()

        assertTrue(trimmer.accept(floatArrayOf(VOICE), sink))
        repeat(1_000) {
            assertTrue(trimmer.accept(FloatArray(1_000), sink))
        }
        assertEquals(0L, sink.sampleCount)
        assertTrue(trimmer.accept(floatArrayOf(-VOICE), sink))
        assertTrue(trimmer.finish(sink))

        assertEquals(1_000_002L, sink.sampleCount)
        assertTrue(sink.maximumChunkSize <= 128)
    }

    @Test
    fun `zero crossings are coalesced instead of producing tiny Android callbacks`() {
        val trimmer = StreamingTailTrimmer(tailSamples = 0, outputChunkSize = 4_096)
        val sink = RecordingSink()
        val waveform = FloatArray(10_000) { index -> if (index % 2 == 0) VOICE else 0f }

        assertTrue(trimmer.accept(waveform, sink))
        assertTrue(trimmer.finish(sink))

        assertEquals(9_999, sink.sampleCount)
        assertEquals(3, sink.calls)
        assertArrayEquals(waveform.copyOf(9_999), sink.samples(), 0f)
    }

    @Test
    fun `rejects accept and a second finish after completion`() {
        val trimmer = StreamingTailTrimmer(tailSamples = 0)
        val sink = RecordingSink()
        trimmer.finish(sink)

        assertFailsWithIllegalState { trimmer.accept(floatArrayOf(VOICE), sink) }
        assertFailsWithIllegalState { trimmer.finish(sink) }
        assertEquals(0, sink.calls)
    }

    @Test
    fun `validates constructor arguments`() {
        assertFailsWithIllegalArgument { StreamingTailTrimmer(tailSamples = -1) }
        assertFailsWithIllegalArgument {
            StreamingTailTrimmer(tailSamples = 0, minimumRemovedSamples = -1)
        }
        assertFailsWithIllegalArgument { StreamingTailTrimmer(0, threshold = -0.1f) }
        assertFailsWithIllegalArgument { StreamingTailTrimmer(0, threshold = Float.NaN) }
        assertFailsWithIllegalArgument { StreamingTailTrimmer(0, outputChunkSize = 0) }
    }

    private class RecordingSink : AudioChunkSink {
        private val received = mutableListOf<FloatArray>()
        var calls = 0
            private set

        val sampleCount: Int
            get() = received.sumOf { it.size }

        override fun onSamples(samples: FloatArray): Boolean {
            calls += 1
            received += samples.copyOf()
            return true
        }

        fun samples(): FloatArray = received.fold(FloatArray(0)) { result, chunk ->
            result + chunk
        }
    }

    private class RejectingSink(private val rejectCall: Int) : AudioChunkSink {
        var calls = 0
            private set
        val receivedSizes = mutableListOf<Int>()

        override fun onSamples(samples: FloatArray): Boolean {
            calls += 1
            receivedSizes += samples.size
            return calls < rejectCall
        }
    }

    private class CountingSink : AudioChunkSink {
        var sampleCount = 0L
            private set
        var maximumChunkSize = 0
            private set

        override fun onSamples(samples: FloatArray): Boolean {
            sampleCount += samples.size.toLong()
            maximumChunkSize = maxOf(maximumChunkSize, samples.size)
            return true
        }
    }

    private data class TailCase(
        val available: Int,
        val tail: Int,
        val expected: Int,
    )

    private data class MinimumRemovalCase(
        val pending: Int,
        val expected: Int,
    )

    private fun assertFailsWithIllegalState(block: () -> Unit) {
        try {
            block()
            fail("Expected IllegalStateException")
        } catch (_: IllegalStateException) {
            // Expected.
        }
    }

    private fun assertFailsWithIllegalArgument(block: () -> Unit) {
        try {
            block()
            fail("Expected IllegalArgumentException")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }
    }

    private companion object {
        const val VOICE = 0.5f
    }
}
