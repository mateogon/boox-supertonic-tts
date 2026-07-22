/*
 * SPDX-License-Identifier: Apache-2.0
 */
package dev.learningledger.readingtts.pipeline

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class FullBufferTailTrimmerTest {
    @Test
    fun `keeps the exact frozen punctuation tails at 44100 hertz`() {
        val cases = listOf(
            "," to 1_323,
            ":" to 5_292,
            ";" to 5_292,
            "." to 7_938,
            "…" to 7_938,
            "?" to 8_820,
            "!" to 8_820,
            "sin signo" to 4_410,
        )

        cases.forEach { (text, expectedTailSamples) ->
            val input = voicedSampleWithTrailingSilence(expectedTailSamples + 1_000)
            val result = trimmer.trim(input, text, SAMPLE_RATE_44_100)

            assertEquals(
                "Unexpected output size for '$text'",
                1 + expectedTailSamples,
                result.size,
            )
            assertEquals(VOICE, result.first())
            assertEquals(0f, result.last())
        }
    }

    @Test
    fun `derives tails from the supplied sample rate`() {
        val cases = listOf(
            SampleRateCase(sampleRate = 1_000, text = ",", expectedTail = 30),
            SampleRateCase(sampleRate = 1_000, text = ".", expectedTail = 180),
            SampleRateCase(sampleRate = 8_000, text = ";", expectedTail = 960),
            SampleRateCase(sampleRate = 44_100, text = "?", expectedTail = 8_820),
        )

        cases.forEach { case ->
            val input = voicedSampleWithTrailingSilence(case.expectedTail + case.sampleRate)
            val result = trimmer.trim(input, case.text, case.sampleRate)

            assertEquals(1 + case.expectedTail, result.size)
        }
    }

    @Test
    fun `returns empty and all-silence output without fabricating voice`() {
        val empty = floatArrayOf()
        val silence = FloatArray(250)

        assertEquals(0, trimmer.trim(empty, ".", 1_000).size)
        assertArrayEquals(silence, trimmer.trim(silence, ",", 1_000), 0f)
    }

    @Test
    fun `does not trim voice ending without excess tail`() {
        val exactTarget = voicedSampleWithTrailingSilence(30)
        val shorterThanTarget = voicedSampleWithTrailingSilence(29)

        assertArrayEquals(
            exactTarget,
            trimmer.trim(exactTarget, ",", 1_000),
            0f,
        )
        assertArrayEquals(
            shorterThanTarget,
            trimmer.trim(shorterThanTarget, ",", 1_000),
            0f,
        )
    }

    @Test
    fun `preserves internal silence when voice resumes`() {
        val input = FloatArray(1 + 200 + 1 + 100).also { samples ->
            samples[0] = VOICE
            samples[201] = -VOICE
        }

        val result = trimmer.trim(input, ",", 1_000)

        assertEquals(1 + 200 + 1 + 30, result.size)
        assertEquals(VOICE, result[0])
        assertEquals(-VOICE, result[201])
        assertArrayEquals(FloatArray(200), result.copyOfRange(1, 201), 0f)
    }

    @Test
    fun `trims only when at least twenty milliseconds are removable`() {
        val nineteenRemovable = voicedSampleWithTrailingSilence(30 + 19)
        val twentyRemovable = voicedSampleWithTrailingSilence(30 + 20)
        val twentyOneRemovable = voicedSampleWithTrailingSilence(30 + 21)

        assertEquals(
            1 + 30 + 19,
            trimmer.trim(nineteenRemovable, ",", 1_000).size,
        )
        assertEquals(
            1 + 30,
            trimmer.trim(twentyRemovable, ",", 1_000).size,
        )
        assertEquals(
            1 + 30,
            trimmer.trim(twentyOneRemovable, ",", 1_000).size,
        )
    }

    @Test
    fun `treats amplitudes below and equal to point zero zero three as silence`() {
        assertEquals(1 + 30, trimWithBoundarySample(0.002_999f).size)
        assertEquals(1 + 30, trimWithBoundarySample(0.003f).size)
    }

    @Test
    fun `treats amplitude above point zero zero three as voice`() {
        val result = trimWithBoundarySample(0.003_001f)

        assertEquals(1 + 100 + 1 + 30, result.size)
        assertEquals(0.003_001f, result[101])
    }

    @Test
    fun `never mutates the source array`() {
        val input = voicedSampleWithTrailingSilence(200).also { samples ->
            samples[3] = -0.7f
        }
        val snapshot = input.copyOf()

        val result = trimmer.trim(input, ",", 1_000)

        assertArrayEquals(snapshot, input, 0f)
        assertEquals(34, result.size)
    }

    private fun trimWithBoundarySample(boundaryAmplitude: Float): FloatArray {
        val input = FloatArray(1 + 100 + 1 + 100).also { samples ->
            samples[0] = VOICE
            samples[101] = boundaryAmplitude
        }
        return trimmer.trim(input, ",", 1_000)
    }

    private fun voicedSampleWithTrailingSilence(silenceSamples: Int): FloatArray =
        FloatArray(1 + silenceSamples).also { it[0] = VOICE }

    private data class SampleRateCase(
        val sampleRate: Int,
        val text: String,
        val expectedTail: Int,
    )

    private companion object {
        const val SAMPLE_RATE_44_100 = 44_100
        const val VOICE = 0.5f
    }

    private val trimmer = FullBufferTailTrimmer()
}
