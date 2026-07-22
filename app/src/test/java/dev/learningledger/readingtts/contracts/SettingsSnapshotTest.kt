/*
 * SPDX-License-Identifier: Apache-2.0
 */
package dev.learningledger.readingtts.contracts

import org.junit.Assert.assertEquals
import org.junit.Test

class SettingsSnapshotTest {
    @Test
    fun `defaults preserve the accepted engine behavior`() {
        val snapshot = SettingsSnapshot()

        assertEquals(7, snapshot.voiceId)
        assertEquals(1.0f, snapshot.speedMultiplier)
        assertEquals(LanguageMode.FORCE_SPANISH, snapshot.languageMode)
        assertEquals(listOf(30, 120, 180, 200, 100), snapshot.pauses())
        assertEquals(DiagnosticLevel.STANDARD, snapshot.diagnosticLevel)
    }

    @Test
    fun `language choices preserve the settings spinner order`() {
        assertEquals(
            listOf(
                LanguageMode.FOLLOW_REQUEST,
                LanguageMode.FORCE_SPANISH,
                LanguageMode.FORCE_ENGLISH,
            ),
            LanguageMode.values().toList(),
        )
    }

    @Test
    fun `rejects values outside runtime and pause bounds`() {
        assertInvalid { SettingsSnapshot(voiceId = -1) }
        assertInvalid { SettingsSnapshot(speedMultiplier = 0.49f) }
        assertInvalid { SettingsSnapshot(speedMultiplier = 2.01f) }
        assertInvalid { SettingsSnapshot(speedMultiplier = Float.NaN) }
        assertInvalid { SettingsSnapshot(commaPauseMilliseconds = -1) }
        assertInvalid { SettingsSnapshot(periodPauseMilliseconds = 2_001) }
    }

    private fun assertInvalid(block: () -> Unit) {
        try {
            block()
            throw AssertionError("Expected IllegalArgumentException")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }
    }
}
