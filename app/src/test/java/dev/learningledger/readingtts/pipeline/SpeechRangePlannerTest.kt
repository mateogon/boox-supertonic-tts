/*
 * SPDX-License-Identifier: Apache-2.0
 */
package dev.learningledger.readingtts.pipeline

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeechRangePlannerTest {
    @Test
    fun `ranges use original UTF-16 offsets and progress monotonically`() {
        val text = "  Árboles, acción y memoria."

        val ranges = SpeechRangePlanner.plan(text, totalFrames = 12_000, finalTailFrames = 1_000)

        assertEquals(listOf("Árboles", "acción", "y", "memoria"), ranges.map { text.substring(it.start, it.end) })
        assertEquals(0, ranges.first().markerInFrames)
        assertTrue(ranges.zipWithNext().all { (left, right) ->
            left.markerInFrames <= right.markerInFrames
        })
        assertTrue(ranges.all { it.markerInFrames in 0 until 11_000 })
    }

    @Test
    fun `emoji before a word does not corrupt UTF-16 source offsets`() {
        val text = "📚 Leer mejor"

        val ranges = SpeechRangePlanner.plan(text, totalFrames = 5_000)

        assertEquals(listOf("Leer", "mejor"), ranges.map { text.substring(it.start, it.end) })
        assertEquals(3, ranges.first().start)
    }

    @Test
    fun `punctuation adds delay before the following word`() {
        val withComma = SpeechRangePlanner.plan("uno, dos", totalFrames = 10_000)
        val withoutComma = SpeechRangePlanner.plan("uno dos", totalFrames = 10_000)

        assertTrue(withComma[1].markerInFrames > withoutComma[1].markerInFrames)
    }

    @Test
    fun `blank punctuation-only and empty-audio requests have no ranges`() {
        assertTrue(SpeechRangePlanner.plan("   ", totalFrames = 10).isEmpty())
        assertTrue(SpeechRangePlanner.plan("...", totalFrames = 10).isEmpty())
        assertTrue(SpeechRangePlanner.plan("texto", totalFrames = 0).isEmpty())
    }

    @Test
    fun `combining marks and supplementary characters retain original UTF-16 ranges`() {
        val text = "📚 accio\u0301n y 漢字"

        val ranges = SpeechRangePlanner.plan(text, totalFrames = 8_000)

        assertEquals(listOf("accio\u0301n", "y", "漢字"), ranges.map { text.substring(it.start, it.end) })
        assertEquals(3, ranges.first().start)
        assertTrue(ranges.all { it.start >= 0 && it.end in (it.start + 1)..text.length })
    }

    @Test
    fun `tail consuming the audio keeps every marker inside the available frame range`() {
        val ranges = SpeechRangePlanner.plan(
            originalText = "uno dos tres",
            totalFrames = 3,
            finalTailFrames = 3,
        )

        assertEquals(listOf(0, 0, 0), ranges.map(SpeechRange::markerInFrames))
    }

    @Test
    fun `frame counts above Android Int range are clamped safely`() {
        val ranges = SpeechRangePlanner.plan("uno dos", totalFrames = Long.MAX_VALUE)

        assertTrue(ranges.all { it.markerInFrames in 0 until Int.MAX_VALUE })
        assertTrue(ranges.zipWithNext().all { (left, right) ->
            left.markerInFrames <= right.markerInFrames
        })
    }

    @Test
    fun `negative frame counts are rejected`() {
        assertThrows(IllegalArgumentException::class.java) {
            SpeechRangePlanner.plan("texto", totalFrames = -1)
        }
        assertThrows(IllegalArgumentException::class.java) {
            SpeechRangePlanner.plan("texto", totalFrames = 1, finalTailFrames = -1)
        }
    }
}
