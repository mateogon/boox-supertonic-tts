/*
 * SPDX-License-Identifier: Apache-2.0
 */
package dev.learningledger.readingtts.pipeline

import dev.learningledger.readingtts.contracts.AudioChunkSink
import dev.learningledger.readingtts.contracts.CancellationToken
import dev.learningledger.readingtts.contracts.StreamingStopReason
import dev.learningledger.readingtts.contracts.StreamingSynthesisResult
import dev.learningledger.readingtts.runtime.GeneratedSamples
import dev.learningledger.readingtts.runtime.GenerationSettings
import dev.learningledger.readingtts.runtime.RuntimeInfo
import dev.learningledger.readingtts.runtime.TtsRuntime
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SynthesisPipelineStreamingTest {
    @Test
    fun `blank text completes without starting native generation`() {
        val runtime = FakeRuntime(chunks = listOf(floatArrayOf(VOICE)))

        val result = SynthesisPipeline(runtime).synthesizeStreaming(
            text = " \n\t ",
            sink = AudioChunkSink { error("blank request reached sink") },
        )

        assertEquals(StreamingStopReason.COMPLETED, result.runtime.stopReason)
        assertEquals(0, result.runtime.callbackChunks)
        assertEquals(0L, result.emittedSamples)
        assertTrue(runtime.receivedTexts.isEmpty())
    }

    @Test
    fun `normalizes ebook layout before the single native request`() {
        val runtime = FakeRuntime(chunks = listOf(floatArrayOf(VOICE)))

        SynthesisPipeline(runtime).synthesizeStreaming(
            text = "  Esta idea inter-\nnacional continúa sin perder contenido.  ",
            sink = AudioChunkSink { true },
        )

        assertEquals(
            listOf("Esta idea internacional continúa sin perder contenido."),
            runtime.receivedTexts,
        )
    }

    @Test
    fun `keeps the complete NeoReader request in one native generation`() {
        val runtime = FakeRuntime(chunks = listOf(floatArrayOf(VOICE) + FloatArray(220)))
        val first = "Esta explicación forma una oración completa."
        val second = "Esta parte forma una segunda oración."
        val request = "$first $second"
        val output = RecordingSink()

        val result = SynthesisPipeline(runtime).synthesizeStreaming(
            text = request,
            sink = output,
        )

        assertEquals(listOf(request), runtime.receivedTexts)
        assertEquals(
            listOf(request.codePointCount(0, request.length).toString()),
            runtime.receivedSettings.map { it.extra["max_len"] },
        )
        assertTrue(runtime.receivedSettings.all { it.extra["lang"] == "es" })
        assertEquals(1, result.runtime.callbackChunks)
        assertEquals(221L, result.runtime.callbackSamples)
        assertEquals(181L, result.emittedSamples)
        assertEquals(181, output.samples().size)
    }

    @Test
    fun `preserves internal silence and applies period tail`() {
        val runtime = FakeRuntime(
            chunks = listOf(
                floatArrayOf(VOICE),
                FloatArray(25),
                floatArrayOf(-VOICE),
                FloatArray(220),
            ),
        )
        val output = RecordingSink()

        val result = SynthesisPipeline(runtime).synthesizeStreaming(
            text = "Una prueba.",
            sink = output,
        )

        assertEquals(StreamingStopReason.COMPLETED, result.runtime.stopReason)
        assertEquals(207L, result.emittedSamples)
        assertEquals(247L, result.runtime.callbackSamples)
        assertArrayEquals(
            floatArrayOf(VOICE) + FloatArray(25) + floatArrayOf(-VOICE) + FloatArray(180),
            output.samples(),
            0f,
        )
    }

    @Test
    fun `preserves final tail when fewer than twenty milliseconds are removable`() {
        val runtime = FakeRuntime(chunks = listOf(floatArrayOf(VOICE) + FloatArray(199)))
        val output = RecordingSink()

        val result = SynthesisPipeline(runtime).synthesizeStreaming(
            text = "Una prueba.",
            sink = output,
        )

        assertEquals(StreamingStopReason.COMPLETED, result.runtime.stopReason)
        assertEquals(200L, result.emittedSamples)
        assertEquals(200, output.samples().size)
    }

    @Test
    fun `propagates a rejecting output sink without counting rejected samples`() {
        val runtime = FakeRuntime(chunks = listOf(floatArrayOf(VOICE, -VOICE)))

        val result = SynthesisPipeline(runtime).synthesizeStreaming(
            text = "Prueba,",
            sink = AudioChunkSink { false },
        )

        assertEquals(StreamingStopReason.SINK_REJECTED, result.runtime.stopReason)
        assertEquals(0L, result.emittedSamples)
    }

    @Test
    fun `pre-cancel emits nothing`() {
        val runtime = FakeRuntime(chunks = listOf(floatArrayOf(VOICE)))

        val result = SynthesisPipeline(runtime).synthesizeStreaming(
            text = "Prueba.",
            cancellationToken = CancellationToken { true },
            sink = AudioChunkSink { error("cancelled request reached sink") },
        )

        assertEquals(StreamingStopReason.CANCELLED, result.runtime.stopReason)
        assertEquals(0L, result.emittedSamples)
    }

    @Test
    fun `cancellation after first output prevents later chunks and final tail`() {
        val runtime = FakeRuntime(
            chunks = listOf(FloatArray(4_096) { VOICE }, FloatArray(300), floatArrayOf(-VOICE)),
        )
        var cancelled = false
        val output = RecordingSink { cancelled = true }

        val result = SynthesisPipeline(runtime).synthesizeStreaming(
            text = "Prueba.",
            cancellationToken = CancellationToken { cancelled },
            sink = output,
        )

        assertEquals(StreamingStopReason.CANCELLED, result.runtime.stopReason)
        assertEquals(4_096L, result.emittedSamples)
        assertArrayEquals(FloatArray(4_096) { VOICE }, output.samples(), 0f)
    }

    @Test
    fun `consecutive requests do not share tail or cancellation state`() {
        val runtime = FakeRuntime(chunks = listOf(floatArrayOf(VOICE) + FloatArray(220)))
        val pipeline = SynthesisPipeline(runtime)
        val firstOutput = RecordingSink()
        val secondOutput = RecordingSink()

        val first = pipeline.synthesizeStreaming("Primera solicitud.", sink = firstOutput)
        val second = pipeline.synthesizeStreaming("Segunda solicitud.", sink = secondOutput)

        assertEquals(StreamingStopReason.COMPLETED, first.runtime.stopReason)
        assertEquals(StreamingStopReason.COMPLETED, second.runtime.stopReason)
        assertEquals(181L, first.emittedSamples)
        assertEquals(181L, second.emittedSamples)
        assertArrayEquals(firstOutput.samples(), secondOutput.samples(), 0f)
        assertEquals(listOf("Primera solicitud.", "Segunda solicitud."), runtime.receivedTexts)
    }

    @Test
    fun `shared millisecond conversion is ceiling based and validates inputs`() {
        assertEquals(1, FullBufferTailTrimmer.samplesForMilliseconds(1, 1))
        assertEquals(45, FullBufferTailTrimmer.samplesForMilliseconds(1, 44_100))
        assertEquals(1_323, FullBufferTailTrimmer.samplesForMilliseconds(30, 44_100))
        assertEquals(7_938, FullBufferTailTrimmer.samplesForMilliseconds(180, 44_100))
        assertFailsWithIllegalArgument {
            FullBufferTailTrimmer.samplesForMilliseconds(-1, 44_100)
        }
        assertFailsWithIllegalArgument {
            FullBufferTailTrimmer.samplesForMilliseconds(1, 0)
        }
    }

    private class FakeRuntime(
        private val chunks: List<FloatArray>,
        private val sampleRate: Int = 1_000,
    ) : TtsRuntime {
        val receivedSettings = mutableListOf<GenerationSettings>()
        val receivedTexts = mutableListOf<String>()
        override fun ensureLoaded(): RuntimeInfo = RuntimeInfo(sampleRate, "fake")

        override fun generateFull(
            text: String,
            settings: GenerationSettings,
        ): GeneratedSamples = GeneratedSamples(chunks.fold(FloatArray(0), FloatArray::plus), sampleRate)

        override fun generateStreaming(
            text: String,
            settings: GenerationSettings,
            cancellationToken: CancellationToken,
            sink: AudioChunkSink,
        ): StreamingSynthesisResult {
            receivedTexts += text
            receivedSettings += settings
            var callbackChunks = 0
            var callbackSamples = 0L
            var reason = if (cancellationToken.isCancellationRequested()) {
                StreamingStopReason.CANCELLED
            } else {
                StreamingStopReason.COMPLETED
            }

            if (reason == StreamingStopReason.COMPLETED) {
                for (chunk in chunks) {
                    if (cancellationToken.isCancellationRequested()) {
                        reason = StreamingStopReason.CANCELLED
                        break
                    }
                    callbackChunks += 1
                    callbackSamples += chunk.size
                    val accepted = sink.onSamples(chunk)
                    if (cancellationToken.isCancellationRequested()) {
                        reason = StreamingStopReason.CANCELLED
                        break
                    }
                    if (!accepted) {
                        reason = StreamingStopReason.SINK_REJECTED
                        break
                    }
                }
            }
            return StreamingSynthesisResult(
                sampleRate = sampleRate,
                callbackChunks = callbackChunks,
                callbackSamples = callbackSamples,
                stopReason = reason,
            )
        }

        override fun close() = Unit
    }

    private class RecordingSink(
        private val afterFirstCall: (() -> Unit)? = null,
    ) : AudioChunkSink {
        private val chunks = mutableListOf<FloatArray>()

        override fun onSamples(samples: FloatArray): Boolean {
            chunks += samples.copyOf()
            if (chunks.size == 1) afterFirstCall?.invoke()
            return true
        }

        fun samples(): FloatArray = chunks.fold(FloatArray(0), FloatArray::plus)
    }

    private fun assertFailsWithIllegalArgument(block: () -> Unit) {
        try {
            block()
            throw AssertionError("Expected IllegalArgumentException")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }
    }

    private companion object {
        const val VOICE = 0.5f
    }
}
