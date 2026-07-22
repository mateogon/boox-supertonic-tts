/*
 * SPDX-License-Identifier: Apache-2.0
 */
package dev.learningledger.readingtts.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class GenerationSettingsTest {
    @Test
    fun `defaults reproduce the accepted Supertonic baseline`() {
        val settings = GenerationSettings()

        assertEquals(0.2f, settings.silenceScale)
        assertEquals(1.0f, settings.speed)
        assertEquals(7, settings.sid)
        assertEquals(5, settings.numSteps)
        assertEquals(mapOf("lang" to "es"), settings.extra)
    }

    @Test
    fun `caller can vary speech rate without changing the other baseline values`() {
        val settings = GenerationSettings(speed = 1.25f)

        assertEquals(0.2f, settings.silenceScale)
        assertEquals(1.25f, settings.speed)
        assertEquals(7, settings.sid)
        assertEquals(5, settings.numSteps)
        assertEquals("es", settings.extra["lang"])
    }

    @Test
    fun `accepts canonical Supertonic languages and rejects unknown ones`() {
        assertEquals("en", GenerationSettings(extra = mapOf("lang" to "en")).extra["lang"])
        assertEquals("pt", GenerationSettings(extra = mapOf("lang" to "pt")).extra["lang"])
        assertThrows(IllegalArgumentException::class.java) {
            GenerationSettings(extra = mapOf("lang" to "xx"))
        }
    }

    @Test
    fun `keeps baseline steps for short fragments and balances only long requests`() {
        assertEquals(5, GenerationSettings.recommendedNumSteps("Sin embargo,"))
        assertEquals(5, GenerationSettings.recommendedNumSteps("a".repeat(99)))
        assertEquals(4, GenerationSettings.recommendedNumSteps("a".repeat(100)))
        assertEquals(4, GenerationSettings.recommendedNumSteps("📚".repeat(100)))
    }
}
