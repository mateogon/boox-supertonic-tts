/*
 * SPDX-License-Identifier: Apache-2.0
 */
package dev.learningledger.readingtts.pipeline

import dev.learningledger.readingtts.contracts.AudioChunkSink
import dev.learningledger.readingtts.contracts.CancellationToken
import dev.learningledger.readingtts.contracts.SettingsSnapshot
import dev.learningledger.readingtts.contracts.SynthesisCapture
import dev.learningledger.readingtts.contracts.StreamingStopReason
import dev.learningledger.readingtts.contracts.StreamingSynthesisResult
import dev.learningledger.readingtts.runtime.GenerationSettings
import dev.learningledger.readingtts.runtime.TtsRuntime
import dev.learningledger.readingtts.pipeline.text.ReadingTextNormalizer

data class SynthesisResult(
    val samples: FloatArray,
    val sampleRate: Int,
)

data class StreamingPipelineResult(
    val runtime: StreamingSynthesisResult,
    val emittedSamples: Long,
)

/** Coordinates full-buffer or streaming generation with one tail policy. */
class SynthesisPipeline(
    private val runtime: TtsRuntime,
    private val tailTrimmer: FullBufferTailTrimmer = FullBufferTailTrimmer(),
) {
    fun synthesizeFull(
        text: String,
        settings: GenerationSettings = GenerationSettings(),
    ): SynthesisResult {
        val generated = runtime.generateFull(text, settings)
        val trimmed = tailTrimmer.trim(generated.samples, text, generated.sampleRate)
        return SynthesisResult(trimmed, generated.sampleRate)
    }

    fun synthesizeStreaming(
        text: String,
        settings: GenerationSettings = GenerationSettings(),
        settingsSnapshot: SettingsSnapshot = SettingsSnapshot(),
        cancellationToken: CancellationToken = CancellationToken.NONE,
        capture: SynthesisCapture = SynthesisCapture.NONE,
        sink: AudioChunkSink,
    ): StreamingPipelineResult {
        val sampleRate = runtime.ensureLoaded().sampleRate
        var emittedSamples = 0L
        val countingSink = AudioChunkSink { samples ->
            if (cancellationToken.isCancellationRequested()) {
                false
            } else if (sink.onSamples(samples)) {
                emittedSamples = saturatingAdd(emittedSamples, samples.size)
                true
            } else {
                false
            }
        }

        val normalizedText = ReadingTextNormalizer.normalize(text)
        observeCapture { capture.onNormalizedText(normalizedText) }
        val segments = normalizedText.takeIf(String::isNotBlank)?.let(::listOf).orEmpty()
        observeCapture { capture.onSegmentsPlanned(segments) }
        if (segments.isEmpty()) {
            return streamingResult(sampleRate, 0, 0L, StreamingStopReason.COMPLETED, 0L)
        }

        if (cancellationToken.isCancellationRequested()) {
            return streamingResult(sampleRate, 0, 0L, StreamingStopReason.CANCELLED, 0L)
        }

        val synthesisText = segments.single()
        observeCapture { capture.onSegmentStarted(0, synthesisText) }
        val trimmer = StreamingTailTrimmer(
            tailSamples = FullBufferTailTrimmer.samplesForMilliseconds(
                PunctuationPolicy.tailMilliseconds(synthesisText, settingsSnapshot),
                sampleRate,
            ).toLong(),
            minimumRemovedSamples = FullBufferTailTrimmer.samplesForMilliseconds(
                FullBufferTailTrimmer.DEFAULT_MINIMUM_REMOVED_MS,
                sampleRate,
            ).toLong(),
            threshold = FullBufferTailTrimmer.DEFAULT_VOICE_THRESHOLD,
        )
        val runtimeResult = runtime.generateStreaming(
            text = synthesisText,
            settings = settings.copy(
                // NeoReader owns request boundaries. Keep the complete request in one
                // native chunk so Kotlin does not introduce prosody resets or gaps.
                extra = settings.extra +
                    (NATIVE_MAX_LENGTH_KEY to codePointCount(synthesisText).toString()),
            ),
            cancellationToken = cancellationToken,
            sink = AudioChunkSink { samples -> trimmer.accept(samples, countingSink) },
        )
        check(runtimeResult.sampleRate == sampleRate) {
            "Runtime sample rate changed during streaming synthesis"
        }
        observeCapture {
            capture.onSegmentCompleted(0, runtimeResult.callbackSamples, runtimeResult.stopReason)
        }

        val tailAccepted = if (runtimeResult.stopReason == StreamingStopReason.COMPLETED) {
            trimmer.finish(countingSink)
        } else {
            false
        }
        val stopReason = if (runtimeResult.stopReason != StreamingStopReason.COMPLETED) {
            runtimeResult.stopReason
        } else if (cancellationToken.isCancellationRequested()) {
            StreamingStopReason.CANCELLED
        } else if (tailAccepted) {
            StreamingStopReason.COMPLETED
        } else {
            StreamingStopReason.SINK_REJECTED
        }

        return streamingResult(
            sampleRate = sampleRate,
            callbackChunks = runtimeResult.callbackChunks,
            callbackSamples = runtimeResult.callbackSamples,
            stopReason = stopReason,
            emittedSamples = emittedSamples,
        )
    }

    private fun streamingResult(
        sampleRate: Int,
        callbackChunks: Int,
        callbackSamples: Long,
        stopReason: StreamingStopReason,
        emittedSamples: Long,
    ): StreamingPipelineResult = StreamingPipelineResult(
        runtime = StreamingSynthesisResult(
            sampleRate = sampleRate,
            callbackChunks = callbackChunks,
            callbackSamples = callbackSamples,
            stopReason = stopReason,
        ),
        emittedSamples = emittedSamples,
    )

    private fun saturatingAdd(current: Long, additional: Int): Long =
        if (current > Long.MAX_VALUE - additional.toLong()) {
            Long.MAX_VALUE
        } else {
            current + additional.toLong()
        }

    private fun codePointCount(value: String): Int = value.codePointCount(0, value.length)

    private inline fun observeCapture(block: () -> Unit) {
        runCatching(block)
    }

    private companion object {
        const val NATIVE_MAX_LENGTH_KEY = "max_len"
    }
}
