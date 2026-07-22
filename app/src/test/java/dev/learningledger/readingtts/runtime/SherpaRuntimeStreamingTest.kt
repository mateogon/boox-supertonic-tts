/*
 * SPDX-License-Identifier: Apache-2.0
 */
package dev.learningledger.readingtts.runtime

import dev.learningledger.readingtts.contracts.AudioChunkSink
import dev.learningledger.readingtts.contracts.CancellationToken
import dev.learningledger.readingtts.contracts.StreamingStopReason
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SherpaRuntimeStreamingTest {
    @Test
    fun `pre-cancel stops before delivering a native chunk`() {
        var sinkCalls = 0
        val state = StreamingCallbackState(
            cancellationToken = CancellationToken { true },
            sink = AudioChunkSink {
                sinkCalls += 1
                true
            },
        )

        assertFalse(state.shouldStart())
        assertEquals(0, state.onNativeSamples(floatArrayOf(0.5f)))
        assertEquals(0, sinkCalls)
        assertEquals(
            expectedResult(StreamingStopReason.CANCELLED, chunks = 0, samples = 0),
            state.result(SAMPLE_RATE),
        )
    }

    @Test
    fun `normal callbacks continue and complete with exact counters`() {
        val deliveredSizes = mutableListOf<Int>()
        val state = StreamingCallbackState(
            cancellationToken = CancellationToken.NONE,
            sink = AudioChunkSink { samples ->
                deliveredSizes += samples.size
                true
            },
        )

        assertTrue(state.shouldStart())
        assertEquals(1, state.onNativeSamples(FloatArray(3)))
        assertEquals(1, state.onNativeSamples(FloatArray(7)))
        assertEquals(listOf(3, 7), deliveredSizes)
        assertEquals(
            expectedResult(StreamingStopReason.COMPLETED, chunks = 2, samples = 10),
            state.result(SAMPLE_RATE),
        )
    }

    @Test
    fun `sink rejection stops once and blocks every later delivery`() {
        var sinkCalls = 0
        val state = StreamingCallbackState(
            cancellationToken = CancellationToken.NONE,
            sink = AudioChunkSink {
                sinkCalls += 1
                false
            },
        )

        assertEquals(0, state.onNativeSamples(FloatArray(4)))
        assertEquals(0, state.onNativeSamples(FloatArray(9)))
        assertEquals(1, sinkCalls)
        assertEquals(
            expectedResult(StreamingStopReason.SINK_REJECTED, chunks = 1, samples = 4),
            state.result(SAMPLE_RATE),
        )
    }

    @Test
    fun `cancellation racing rejection has cancellation precedence`() {
        var cancelled = false
        val state = StreamingCallbackState(
            cancellationToken = CancellationToken { cancelled },
            sink = AudioChunkSink {
                cancelled = true
                false
            },
        )

        assertEquals(0, state.onNativeSamples(FloatArray(5)))
        assertEquals(
            expectedResult(StreamingStopReason.CANCELLED, chunks = 1, samples = 5),
            state.result(SAMPLE_RATE),
        )
    }

    @Test
    fun `cancellation before a later callback does not deliver that chunk`() {
        var cancelled = false
        var sinkCalls = 0
        val state = StreamingCallbackState(
            cancellationToken = CancellationToken { cancelled },
            sink = AudioChunkSink {
                sinkCalls += 1
                true
            },
        )

        assertEquals(1, state.onNativeSamples(FloatArray(2)))
        cancelled = true
        assertEquals(0, state.onNativeSamples(FloatArray(20)))
        assertEquals(1, sinkCalls)
        assertEquals(
            expectedResult(StreamingStopReason.CANCELLED, chunks = 1, samples = 2),
            state.result(SAMPLE_RATE),
        )
    }

    @Test
    fun `callback counters saturate instead of overflowing`() {
        val state = StreamingCallbackState(
            cancellationToken = CancellationToken.NONE,
            sink = AudioChunkSink { true },
            initialCallbackChunks = Int.MAX_VALUE,
            initialCallbackSamples = Long.MAX_VALUE - 1,
        )

        assertEquals(1, state.onNativeSamples(FloatArray(8)))
        assertEquals(
            expectedResult(
                StreamingStopReason.COMPLETED,
                chunks = Int.MAX_VALUE,
                samples = Long.MAX_VALUE,
            ),
            state.result(SAMPLE_RATE),
        )
    }

    @Test(expected = IllegalArgumentException::class)
    fun `result rejects an invalid sample rate`() {
        StreamingCallbackState(CancellationToken.NONE, AudioChunkSink { true }).result(0)
    }

    private fun expectedResult(
        reason: StreamingStopReason,
        chunks: Int,
        samples: Long,
    ) = dev.learningledger.readingtts.contracts.StreamingSynthesisResult(
        sampleRate = SAMPLE_RATE,
        callbackChunks = chunks,
        callbackSamples = samples,
        stopReason = reason,
    )

    private companion object {
        const val SAMPLE_RATE = 44_100
    }
}
