/*
 * SPDX-License-Identifier: Apache-2.0
 */
package dev.learningledger.readingtts.settings

import dev.learningledger.readingtts.contracts.DiagnosticLevel
import dev.learningledger.readingtts.contracts.LanguageMode
import dev.learningledger.readingtts.contracts.SettingsSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SettingsCodecTest {
    @Test
    fun `default payload is stable and round trips exactly`() {
        val defaults = SettingsSnapshot()
        val encoded = SettingsCodec.encode(defaults)

        assertEquals(
            "reading-tts-settings-v1;voice_id=7;speed=1.0;" +
                "language_mode=FORCE_SPANISH;comma_pause_ms=30;" +
                "colon_semicolon_pause_ms=120;period_pause_ms=180;" +
                "question_exclamation_pause_ms=200;fallback_pause_ms=100;" +
                "diagnostic_level=STANDARD",
            encoded,
        )
        assertEquals(defaults, SettingsCodec.decode(encoded))
    }

    @Test
    fun `non-default validated snapshot round trips exactly`() {
        val snapshot = SettingsSnapshot(
            voiceId = 3,
            speedMultiplier = 1.35f,
            languageMode = LanguageMode.FOLLOW_REQUEST,
            commaPauseMilliseconds = 15,
            colonSemicolonPauseMilliseconds = 90,
            periodPauseMilliseconds = 160,
            questionExclamationPauseMilliseconds = 210,
            fallbackPauseMilliseconds = 75,
            diagnosticLevel = DiagnosticLevel.OFF,
        )

        assertEquals(snapshot, SettingsCodec.decode(SettingsCodec.encode(snapshot)))
    }

    @Test
    fun `English language selection round trips without changing the format`() {
        val snapshot = SettingsSnapshot(languageMode = LanguageMode.FORCE_ENGLISH)

        assertEquals(snapshot, SettingsCodec.decode(SettingsCodec.encode(snapshot)))
    }

    @Test
    fun `missing extra duplicate or unknown fields are rejected`() {
        val valid = SettingsCodec.encode(SettingsSnapshot())

        assertNull(SettingsCodec.decode(valid.substringBeforeLast(';')))
        assertNull(SettingsCodec.decode("$valid;unexpected=1"))
        assertNull(SettingsCodec.decode(valid.replace("voice_id=7", "voice_id=7;voice_id=8")))
        assertNull(SettingsCodec.decode(valid.replace("voice_id=7", "unknown=7")))
    }

    @Test
    fun `wrong version malformed values and invalid enums are rejected`() {
        val valid = SettingsCodec.encode(SettingsSnapshot())

        assertNull(SettingsCodec.decode(null))
        assertNull(SettingsCodec.decode(""))
        assertNull(SettingsCodec.decode(valid.replace("settings-v1", "settings-v2")))
        assertNull(SettingsCodec.decode(valid.replace("voice_id=7", "voice_id=seven")))
        assertNull(SettingsCodec.decode(valid.replace("language_mode=FORCE_SPANISH", "language_mode=AUTO")))
        assertNull(SettingsCodec.decode(valid.replace("diagnostic_level=STANDARD", "diagnostic_level=VERBOSE")))
    }

    @Test
    fun `contract-invalid numeric data falls back instead of escaping`() {
        val valid = SettingsCodec.encode(SettingsSnapshot())

        assertNull(SettingsCodec.decode(valid.replace("voice_id=7", "voice_id=-1")))
        assertNull(SettingsCodec.decode(valid.replace("speed=1.0", "speed=NaN")))
        assertNull(SettingsCodec.decode(valid.replace("speed=1.0", "speed=2.01")))
        assertNull(SettingsCodec.decode(valid.replace("comma_pause_ms=30", "comma_pause_ms=2001")))
    }

    @Test
    fun `safe fallback restores every exact default from corrupt data`() {
        assertEquals(SettingsSnapshot(), SettingsCodec.decodeOrDefaults("payload corrupto"))
        assertEquals(SettingsSnapshot(), SettingsCodec.decodeOrDefaults(null))
    }
}
