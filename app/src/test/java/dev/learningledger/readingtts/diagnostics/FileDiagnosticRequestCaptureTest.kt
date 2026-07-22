/*
 * SPDX-License-Identifier: Apache-2.0
 */
package dev.learningledger.readingtts.diagnostics

import dev.learningledger.readingtts.contracts.StreamingStopReason
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FileDiagnosticRequestCaptureTest {
    @Test
    fun `writes exact PCM WAV text segments and estimated underrun evidence`() {
        val root = Files.createTempDirectory("reading-tts-capture").toFile()
        var now = 1_000_000_000L
        val capture = FileDiagnosticRequestCapture(
            requestDirectory = root.resolve("request-000007"),
            requestId = 7L,
            originalText = "Primera oración. Segunda oración.",
            sampleRate = 1_000,
            requestStartedNanos = now,
            clock = NanosecondClock { now },
        )
        val first = ByteArray(200) { index -> index.toByte() }
        val second = ByteArray(200) { index -> (255 - index).toByte() }

        capture.onNormalizedText("Primera oración. Segunda oración.")
        capture.onSegmentsPlanned(listOf("Primera oración.", "Segunda oración."))
        capture.onSegmentStarted(0, "Primera oración.")
        capture.onPcmAccepted(first, 0, first.size)
        capture.onSegmentCompleted(0, 100L, StreamingStopReason.COMPLETED)
        now += 250_000_000L
        capture.onSegmentStarted(1, "Segunda oración.")
        capture.onPcmAccepted(second, 0, second.size)
        capture.onSegmentCompleted(1, 100L, StreamingStopReason.COMPLETED)
        capture.complete(200L)

        val request = root.resolve("request-000007")
        val wav = request.resolve("delivered.wav").readBytes()
        assertEquals(44 + 400, wav.size)
        assertEquals("RIFF", wav.copyOfRange(0, 4).toString(Charsets.US_ASCII))
        assertEquals(400, littleEndianInt(wav, 40))
        assertTrue(wav.copyOfRange(44, 244).contentEquals(first))
        assertTrue(wav.copyOfRange(244, 444).contentEquals(second))
        assertEquals("Primera oración.", request.resolve("segment-000.txt").readText())
        assertEquals("Segunda oración.", request.resolve("segment-001.txt").readText())
        assertTrue(request.resolve("segments.tsv").readText().contains("segment-001.txt"))
        assertTrue(request.resolve("audio.tsv").readText().contains("\t150\n"))
        assertEquals("completed\n", request.resolve("TERMINAL").readText())
    }

    @Test
    fun `terminal operation is idempotent`() {
        val root = Files.createTempDirectory("reading-tts-capture-terminal").toFile()
        val capture = FileDiagnosticRequestCapture(
            requestDirectory = root.resolve("request-000001"),
            requestId = 1L,
            originalText = "Texto.",
            sampleRate = 44_100,
            requestStartedNanos = 0L,
            clock = NanosecondClock { 1L },
        )

        capture.cancel("generation")
        capture.complete(99L)

        assertEquals("cancelled\n", root.resolve("request-000001/TERMINAL").readText())
    }

    private fun littleEndianInt(bytes: ByteArray, offset: Int): Int = ByteBuffer
        .wrap(bytes, offset, 4)
        .order(ByteOrder.LITTLE_ENDIAN)
        .int
}
