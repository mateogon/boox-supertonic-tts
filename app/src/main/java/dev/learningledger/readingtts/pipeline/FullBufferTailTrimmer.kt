/*
 * SPDX-License-Identifier: Apache-2.0
 */
package dev.learningledger.readingtts.pipeline

import kotlin.math.abs

/**
 * Applies the accepted full-buffer final-silence policy without touching
 * voiced samples or internal pauses.
 */
class FullBufferTailTrimmer(
    private val threshold: Float = DEFAULT_VOICE_THRESHOLD,
    private val minimumRemovedMilliseconds: Int = DEFAULT_MINIMUM_REMOVED_MS,
) {
    init {
        require(threshold.isFinite() && threshold >= 0f) {
            "threshold must be finite and non-negative"
        }
        require(minimumRemovedMilliseconds >= 0) {
            "minimumRemovedMilliseconds must be non-negative"
        }
    }

    fun trim(samples: FloatArray, text: String, sampleRate: Int): FloatArray {
        require(sampleRate > 0) { "sampleRate must be positive" }
        if (samples.isEmpty()) return samples

        val lastVoicedIndex = samples.indexOfLast(::isVoiced)
        // With no voiced anchor there is no proven "final" silence to trim.
        // Preserve the native result instead of manufacturing a shorter buffer.
        if (lastVoicedIndex < 0) return samples
        val targetTailSamples = samplesForMilliseconds(
            PunctuationPolicy.tailMilliseconds(text),
            sampleRate,
        )
        val desiredEndExclusive = (
            lastVoicedIndex.toLong() + 1L + targetTailSamples.toLong()
        ).coerceAtMost(samples.size.toLong()).toInt()
        val removableSamples = samples.size - desiredEndExclusive
        val minimumRemovedSamples = samplesForMilliseconds(
            minimumRemovedMilliseconds,
            sampleRate,
        )

        if (removableSamples < minimumRemovedSamples || removableSamples == 0) {
            return samples
        }
        return samples.copyOf(desiredEndExclusive)
    }

    private fun isVoiced(sample: Float): Boolean =
        sample.isNaN() || abs(sample) > threshold

    companion object {
        const val DEFAULT_VOICE_THRESHOLD = 0.003f
        const val DEFAULT_MINIMUM_REMOVED_MS = 20

        fun samplesForMilliseconds(milliseconds: Int, sampleRate: Int): Int {
            require(milliseconds >= 0) { "milliseconds must be non-negative" }
            require(sampleRate > 0) { "sampleRate must be positive" }
            if (milliseconds == 0) return 0
            val numerator = sampleRate.toLong() * milliseconds.toLong()
            return ((numerator + MILLISECONDS_PER_SECOND - 1L) / MILLISECONDS_PER_SECOND)
                .coerceAtMost(Int.MAX_VALUE.toLong())
                .toInt()
        }

        private const val MILLISECONDS_PER_SECOND = 1_000L
    }
}
