/*
 * SPDX-License-Identifier: Apache-2.0
 */
package dev.learningledger.readingtts.runtime

import dev.learningledger.readingtts.pipeline.text.RequestLanguageResolver

/** Per-request values passed to Sherpa's GenerationConfig. */
data class GenerationSettings(
    val silenceScale: Float = 0.2f,
    val speed: Float = 1.0f,
    val sid: Int = 7,
    val numSteps: Int = BASELINE_NUM_STEPS,
    val extra: Map<String, String> = mapOf("lang" to DEFAULT_LANGUAGE),
) {
    init {
        require(silenceScale.isFinite() && silenceScale >= 0f) {
            "silenceScale must be finite and non-negative"
        }
        require(speed.isFinite() && speed > 0f) { "speed must be finite and positive" }
        require(sid >= 0) { "sid must be non-negative" }
        require(numSteps > 0) { "numSteps must be positive" }
        require(extra["lang"]?.let(RequestLanguageResolver::isSupportedCanonical) == true) {
            "Supertonic language must be one of the v1.13.4 supported languages"
        }
    }

    companion object {
        /**
         * Keeps the accepted five-step baseline for short NeoReader fragments.
         * Four steps are used only once generation cost dominates: device A/B
         * probes found that short fragments could hallucinate at four steps,
         * while representative long excerpts remained intelligible and unclipped.
         */
        fun recommendedNumSteps(text: String): Int =
            if (text.codePointCount(0, text.length) >= BALANCED_MIN_CODE_POINTS) {
                BALANCED_NUM_STEPS
            } else {
                BASELINE_NUM_STEPS
            }

        const val DEFAULT_LANGUAGE = "es"
        const val BASELINE_NUM_STEPS = 5
        const val BALANCED_NUM_STEPS = 4
        const val BALANCED_MIN_CODE_POINTS = 100
    }
}
