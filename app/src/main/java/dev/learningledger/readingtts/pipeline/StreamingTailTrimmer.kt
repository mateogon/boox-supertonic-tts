/*
 * SPDX-License-Identifier: Apache-2.0
 */
package dev.learningledger.readingtts.pipeline

import dev.learningledger.readingtts.contracts.AudioChunkSink
import kotlin.math.abs
import kotlin.math.min

/**
 * Preserves internal pauses while bounding only the final silence tail.
 *
 * Silence is represented as a count until voice resumes or synthesis finishes.
 * This keeps live memory independent of the length of a silent run. Samples at
 * or below [threshold] are deliberately re-emitted as zeros, matching the
 * streaming contract's duration-preserving silence classification.
 *
 * [minimumRemovedSamples] defaults to zero because this owner does not know the
 * sample rate. For full-buffer parity, the caller must pass the sample count
 * corresponding to the baseline 20 ms minimum-removal window.
 */
class StreamingTailTrimmer(
    private val tailSamples: Long,
    private val minimumRemovedSamples: Long = 0L,
    private val threshold: Float = DEFAULT_VOICE_THRESHOLD,
    outputChunkSize: Int = DEFAULT_OUTPUT_CHUNK_SIZE,
) {
    private val outputBuffer = FloatArray(outputChunkSize)
    private var outputSize = 0
    private var pendingSilenceSamples = 0L
    private var hasSeenVoice = false
    private var state = State.OPEN

    init {
        require(tailSamples >= 0L) { "tailSamples must be non-negative" }
        require(minimumRemovedSamples >= 0L) {
            "minimumRemovedSamples must be non-negative"
        }
        require(threshold.isFinite() && threshold >= 0f) {
            "threshold must be finite and non-negative"
        }
        require(outputChunkSize > 0) { "outputChunkSize must be positive" }
    }

    /**
     * Accepts one synchronous native callback chunk.
     *
     * Returns false once the sink rejects output. No subsequent call will emit
     * more samples. The input is neither mutated nor retained.
     */
    fun accept(chunk: FloatArray, sink: AudioChunkSink): Boolean {
        when (state) {
            State.FINISHED -> error("cannot accept samples after finish")
            State.SINK_REJECTED -> return false
            State.OPEN -> Unit
        }

        var index = 0
        while (index < chunk.size) {
            if (!isVoiced(chunk[index])) {
                val silenceStart = index
                while (index < chunk.size && !isVoiced(chunk[index])) {
                    index += 1
                }
                addPendingSilence(index - silenceStart)
                continue
            }

            if (!emitPendingSilence(sink, pendingSilenceSamples)) return false
            pendingSilenceSamples = 0L

            val voiceStart = index
            while (index < chunk.size && isVoiced(chunk[index])) {
                index += 1
            }
            hasSeenVoice = true
            if (!append(chunk, voiceStart, index, sink)) return false
        }
        return true
    }

    /**
     * Flushes the final tail and permanently closes this trimmer.
     *
     * An all-silence stream is preserved in full because it has no voiced
     * anchor from which a final tail could be identified.
     */
    fun finish(sink: AudioChunkSink): Boolean {
        when (state) {
            State.FINISHED -> error("finish has already been called")
            State.SINK_REJECTED -> return false
            State.OPEN -> Unit
        }

        val samplesToEmit = if (hasSeenVoice) {
            val targetTailSamples = min(pendingSilenceSamples, tailSamples)
            val removableSamples = pendingSilenceSamples - targetTailSamples
            if (removableSamples < minimumRemovedSamples) {
                pendingSilenceSamples
            } else {
                targetTailSamples
            }
        } else {
            pendingSilenceSamples
        }
        if (!emitPendingSilence(sink, samplesToEmit)) return false
        if (!flushOutput(sink)) return false

        pendingSilenceSamples = 0L
        state = State.FINISHED
        return true
    }

    private fun addPendingSilence(count: Int) {
        check(pendingSilenceSamples <= Long.MAX_VALUE - count.toLong()) {
            "silent sample count overflow"
        }
        pendingSilenceSamples += count.toLong()
    }

    private fun emitPendingSilence(sink: AudioChunkSink, count: Long): Boolean {
        var remaining = count
        while (remaining > 0L) {
            val blockSize = min(remaining, (outputBuffer.size - outputSize).toLong()).toInt()
            outputBuffer.fill(0f, outputSize, outputSize + blockSize)
            outputSize += blockSize
            remaining -= blockSize.toLong()
            if (outputSize == outputBuffer.size && !flushOutput(sink)) return false
        }
        return true
    }

    private fun append(
        samples: FloatArray,
        start: Int,
        end: Int,
        sink: AudioChunkSink,
    ): Boolean {
        var offset = start
        while (offset < end) {
            val blockSize = min(end - offset, outputBuffer.size - outputSize)
            samples.copyInto(outputBuffer, outputSize, offset, offset + blockSize)
            outputSize += blockSize
            offset += blockSize
            if (outputSize == outputBuffer.size && !flushOutput(sink)) return false
        }
        return true
    }

    private fun flushOutput(sink: AudioChunkSink): Boolean {
        if (outputSize == 0) return true
        val block = if (outputSize == outputBuffer.size) {
            outputBuffer.copyOf()
        } else {
            outputBuffer.copyOf(outputSize)
        }
        outputSize = 0
        if (sink.onSamples(block)) return true
        state = State.SINK_REJECTED
        pendingSilenceSamples = 0L
        return false
    }

    private fun isVoiced(sample: Float): Boolean =
        sample.isNaN() || abs(sample) > threshold

    private enum class State {
        OPEN,
        SINK_REJECTED,
        FINISHED,
    }

    private companion object {
        const val DEFAULT_VOICE_THRESHOLD = 0.003f
        const val DEFAULT_OUTPUT_CHUNK_SIZE = 4_096
    }
}
