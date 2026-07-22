/*
 * SPDX-License-Identifier: Apache-2.0
 */
package dev.learningledger.readingtts.settings

import dev.learningledger.readingtts.contracts.DiagnosticLevel
import dev.learningledger.readingtts.contracts.LanguageMode
import dev.learningledger.readingtts.contracts.SettingsSnapshot

/** Pure, versioned codec for the one-blob SharedPreferences payload. */
object SettingsCodec {
    fun encode(snapshot: SettingsSnapshot): String = listOf(
        FORMAT_VERSION,
        "$KEY_VOICE_ID=${snapshot.voiceId}",
        "$KEY_SPEED=${snapshot.speedMultiplier}",
        "$KEY_LANGUAGE_MODE=${snapshot.languageMode.name}",
        "$KEY_COMMA_PAUSE=${snapshot.commaPauseMilliseconds}",
        "$KEY_COLON_SEMICOLON_PAUSE=${snapshot.colonSemicolonPauseMilliseconds}",
        "$KEY_PERIOD_PAUSE=${snapshot.periodPauseMilliseconds}",
        "$KEY_QUESTION_EXCLAMATION_PAUSE=${snapshot.questionExclamationPauseMilliseconds}",
        "$KEY_FALLBACK_PAUSE=${snapshot.fallbackPauseMilliseconds}",
        "$KEY_DIAGNOSTIC_LEVEL=${snapshot.diagnosticLevel.name}",
    ).joinToString(SEPARATOR)

    fun decode(encoded: String?): SettingsSnapshot? {
        if (encoded.isNullOrBlank()) return null
        val segments = encoded.split(SEPARATOR)
        if (segments.firstOrNull() != FORMAT_VERSION || segments.size != EXPECTED_KEYS.size + 1) {
            return null
        }

        val values = LinkedHashMap<String, String>(EXPECTED_KEYS.size)
        for (segment in segments.drop(1)) {
            val separatorIndex = segment.indexOf(KEY_VALUE_SEPARATOR)
            if (separatorIndex <= 0) return null
            val key = segment.substring(0, separatorIndex)
            val value = segment.substring(separatorIndex + 1)
            if (key !in EXPECTED_KEYS || values.put(key, value) != null) return null
        }
        if (values.keys != EXPECTED_KEYS) return null

        return try {
            SettingsSnapshot(
                voiceId = values[KEY_VOICE_ID]?.toIntOrNull() ?: return null,
                speedMultiplier = values[KEY_SPEED]?.toFloatOrNull() ?: return null,
                languageMode = values[KEY_LANGUAGE_MODE]
                    ?.let { enumValueOrNull<LanguageMode>(it) }
                    ?: return null,
                commaPauseMilliseconds = values[KEY_COMMA_PAUSE]?.toIntOrNull() ?: return null,
                colonSemicolonPauseMilliseconds =
                    values[KEY_COLON_SEMICOLON_PAUSE]?.toIntOrNull() ?: return null,
                periodPauseMilliseconds = values[KEY_PERIOD_PAUSE]?.toIntOrNull() ?: return null,
                questionExclamationPauseMilliseconds =
                    values[KEY_QUESTION_EXCLAMATION_PAUSE]?.toIntOrNull() ?: return null,
                fallbackPauseMilliseconds = values[KEY_FALLBACK_PAUSE]?.toIntOrNull() ?: return null,
                diagnosticLevel = values[KEY_DIAGNOSTIC_LEVEL]
                    ?.let { enumValueOrNull<DiagnosticLevel>(it) }
                    ?: return null,
            )
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    fun decodeOrDefaults(encoded: String?): SettingsSnapshot =
        decode(encoded) ?: SettingsSnapshot()

    private inline fun <reified T : Enum<T>> enumValueOrNull(value: String): T? =
        enumValues<T>().firstOrNull { it.name == value }

    private const val FORMAT_VERSION = "reading-tts-settings-v1"
    private const val SEPARATOR = ";"
    private const val KEY_VALUE_SEPARATOR = '='
    private const val KEY_VOICE_ID = "voice_id"
    private const val KEY_SPEED = "speed"
    private const val KEY_LANGUAGE_MODE = "language_mode"
    private const val KEY_COMMA_PAUSE = "comma_pause_ms"
    private const val KEY_COLON_SEMICOLON_PAUSE = "colon_semicolon_pause_ms"
    private const val KEY_PERIOD_PAUSE = "period_pause_ms"
    private const val KEY_QUESTION_EXCLAMATION_PAUSE = "question_exclamation_pause_ms"
    private const val KEY_FALLBACK_PAUSE = "fallback_pause_ms"
    private const val KEY_DIAGNOSTIC_LEVEL = "diagnostic_level"

    private val EXPECTED_KEYS = linkedSetOf(
        KEY_VOICE_ID,
        KEY_SPEED,
        KEY_LANGUAGE_MODE,
        KEY_COMMA_PAUSE,
        KEY_COLON_SEMICOLON_PAUSE,
        KEY_PERIOD_PAUSE,
        KEY_QUESTION_EXCLAMATION_PAUSE,
        KEY_FALLBACK_PAUSE,
        KEY_DIAGNOSTIC_LEVEL,
    )
}
