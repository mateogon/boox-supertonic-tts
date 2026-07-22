/*
 * SPDX-License-Identifier: Apache-2.0
 */
package dev.learningledger.readingtts.contracts

enum class LanguageMode {
    FOLLOW_REQUEST,
    FORCE_SPANISH,
    FORCE_ENGLISH,
}

enum class DiagnosticLevel {
    OFF,
    STANDARD,
}

/** Immutable, validated settings consumed once at the start of each request. */
data class SettingsSnapshot(
    val voiceId: Int = DEFAULT_VOICE_ID,
    val speedMultiplier: Float = DEFAULT_SPEED_MULTIPLIER,
    val languageMode: LanguageMode = LanguageMode.FORCE_SPANISH,
    val commaPauseMilliseconds: Int = DEFAULT_COMMA_PAUSE_MS,
    val colonSemicolonPauseMilliseconds: Int = DEFAULT_COLON_SEMICOLON_PAUSE_MS,
    val periodPauseMilliseconds: Int = DEFAULT_PERIOD_PAUSE_MS,
    val questionExclamationPauseMilliseconds: Int = DEFAULT_QUESTION_EXCLAMATION_PAUSE_MS,
    val fallbackPauseMilliseconds: Int = DEFAULT_FALLBACK_PAUSE_MS,
    val diagnosticLevel: DiagnosticLevel = DiagnosticLevel.STANDARD,
) {
    init {
        require(voiceId >= 0) { "voiceId must be non-negative" }
        require(speedMultiplier.isFinite() && speedMultiplier in MIN_SPEED..MAX_SPEED) {
            "speedMultiplier must be between $MIN_SPEED and $MAX_SPEED"
        }
        pauses().forEach { milliseconds ->
            require(milliseconds in 0..MAX_PAUSE_MS) {
                "pause values must be between 0 and $MAX_PAUSE_MS milliseconds"
            }
        }
    }

    fun pauses(): List<Int> = listOf(
        commaPauseMilliseconds,
        colonSemicolonPauseMilliseconds,
        periodPauseMilliseconds,
        questionExclamationPauseMilliseconds,
        fallbackPauseMilliseconds,
    )

    companion object {
        const val MODEL_ID = "sherpa-onnx-supertonic-3-tts-int8-2026-05-11"
        const val DEFAULT_VOICE_ID = 7
        const val DEFAULT_SPEED_MULTIPLIER = 1.0f
        const val DEFAULT_COMMA_PAUSE_MS = 30
        const val DEFAULT_COLON_SEMICOLON_PAUSE_MS = 120
        const val DEFAULT_PERIOD_PAUSE_MS = 180
        const val DEFAULT_QUESTION_EXCLAMATION_PAUSE_MS = 200
        const val DEFAULT_FALLBACK_PAUSE_MS = 100
        const val MIN_SPEED = 0.5f
        const val MAX_SPEED = 2.0f
        const val MAX_PAUSE_MS = 2_000
    }
}

fun interface SettingsProvider {
    fun snapshot(): SettingsSnapshot
}
