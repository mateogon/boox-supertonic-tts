/*
 * SPDX-License-Identifier: Apache-2.0
 */
package dev.learningledger.readingtts.contracts

/**
 * Synchronous consumer for native audio chunks.
 *
 * The sample array is valid only for the duration of this call and must not be
 * retained. Return false to stop native generation as soon as possible.
 */
fun interface AudioChunkSink {
    fun onSamples(samples: FloatArray): Boolean
}

/** Opt-in observer for diagnostic capture. It must never control synthesis. */
interface SynthesisCapture {
    fun onNormalizedText(text: String)
    fun onSegmentsPlanned(segments: List<String>)
    fun onSegmentStarted(index: Int, text: String)
    fun onSegmentCompleted(
        index: Int,
        callbackSamples: Long,
        stopReason: StreamingStopReason,
    )

    companion object {
        val NONE = object : SynthesisCapture {
            override fun onNormalizedText(text: String) = Unit
            override fun onSegmentsPlanned(segments: List<String>) = Unit
            override fun onSegmentStarted(index: Int, text: String) = Unit
            override fun onSegmentCompleted(
                index: Int,
                callbackSamples: Long,
                stopReason: StreamingStopReason,
            ) = Unit
        }
    }
}

/** Cancellation is polled before inference and at every native callback. */
fun interface CancellationToken {
    fun isCancellationRequested(): Boolean

    companion object {
        val NONE = CancellationToken { false }
    }
}

enum class StreamingStopReason {
    COMPLETED,
    CANCELLED,
    SINK_REJECTED,
}

data class StreamingSynthesisResult(
    val sampleRate: Int,
    val callbackChunks: Int,
    val callbackSamples: Long,
    val stopReason: StreamingStopReason,
)

enum class SynthesisMode {
    FULL_BUFFER,
    STREAMING,
}

enum class SynthesisStage {
    REQUEST,
    LANGUAGE,
    RUNTIME,
    GENERATION,
    CALLBACK,
}

/** Typed, text-free events consumed by the later diagnostics owner. */
sealed interface SynthesisEvent {
    val requestId: Long

    data class WaitingForRequest(
        override val requestId: Long = 0L,
    ) : SynthesisEvent

    data class RequestReceived(
        override val requestId: Long,
        val characterCount: Int,
        val requestedLocale: String,
    ) : SynthesisEvent

    data class LocaleResolved(
        override val requestId: Long,
        val resolvedLocale: String,
    ) : SynthesisEvent

    data class RuntimeWaitStarted(
        override val requestId: Long,
    ) : SynthesisEvent

    data class RuntimeReady(
        override val requestId: Long,
        val sampleRate: Int,
    ) : SynthesisEvent

    data class SynthesisStarted(
        override val requestId: Long,
        val mode: SynthesisMode,
        val sampleRate: Int,
    ) : SynthesisEvent

    data class FirstAudio(
        override val requestId: Long,
        val sampleCount: Int,
    ) : SynthesisEvent

    data class Completed(
        override val requestId: Long,
        val emittedSamples: Long,
    ) : SynthesisEvent

    data class Cancelled(
        override val requestId: Long,
        val stage: SynthesisStage,
    ) : SynthesisEvent

    data class Failed(
        override val requestId: Long,
        val stage: SynthesisStage,
        val errorType: String,
    ) : SynthesisEvent
}

fun interface SynthesisEvents {
    fun onEvent(event: SynthesisEvent)

    companion object {
        val NONE = SynthesisEvents { }
    }
}
