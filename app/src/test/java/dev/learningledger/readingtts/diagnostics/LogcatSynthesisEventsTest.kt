/*
 * SPDX-License-Identifier: Apache-2.0
 */
package dev.learningledger.readingtts.diagnostics

import dev.learningledger.readingtts.contracts.SynthesisEvent
import dev.learningledger.readingtts.contracts.SynthesisMode
import dev.learningledger.readingtts.contracts.SynthesisStage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LogcatSynthesisEventsTest {
    @Test
    fun `emits every lifecycle event with monotonic derived metrics`() {
        val clock = FakeClock()
        val log = mutableListOf<String>()
        val events = LogcatSynthesisEvents(clock, DiagnosticLogSink(log::add))

        events.onEvent(SynthesisEvent.WaitingForRequest())
        clock.now = 100
        events.onEvent(SynthesisEvent.RequestReceived(7, 83, "es_ES"))
        clock.now = 105
        events.onEvent(SynthesisEvent.LocaleResolved(7, "es"))
        clock.now = 110
        events.onEvent(SynthesisEvent.RuntimeWaitStarted(7))
        clock.now = 125
        events.onEvent(SynthesisEvent.RuntimeReady(7, 44_100))
        clock.now = 130
        events.onEvent(SynthesisEvent.SynthesisStarted(7, SynthesisMode.STREAMING, 44_100))
        clock.now = 145
        events.onEvent(SynthesisEvent.FirstAudio(7, 512))
        clock.now = 190
        events.onEvent(SynthesisEvent.Completed(7, 12_345))

        assertEquals(
            listOf(
                "component=reading_tts event=waiting_for_request request_id=0",
                "component=reading_tts event=request_received request_id=7 chars=83 locale=es-es",
                "component=reading_tts event=locale_resolved request_id=7 locale=es",
                "component=reading_tts event=runtime_wait_started request_id=7",
                "component=reading_tts event=runtime_ready request_id=7 sample_rate=44100 wait_ms=15",
                "component=reading_tts event=synthesis_started request_id=7 mode=streaming sample_rate=44100",
                "component=reading_tts event=first_audio request_id=7 sample_count=512 ttfa_ms=45",
                "component=reading_tts event=completed request_id=7 emitted_samples=12345 total_ms=90",
            ),
            log,
        )
    }

    @Test
    fun `terminal events distinguish cancellation and safe failure type`() {
        val clock = FakeClock(10)
        val log = mutableListOf<String>()
        val events = LogcatSynthesisEvents(clock, DiagnosticLogSink(log::add))

        events.onEvent(SynthesisEvent.RequestReceived(1, 20, "spa"))
        events.onEvent(SynthesisEvent.Cancelled(1, SynthesisStage.CALLBACK))
        events.onEvent(SynthesisEvent.RequestReceived(2, 20, "es"))
        events.onEvent(
            SynthesisEvent.Failed(
                requestId = 2,
                stage = SynthesisStage.RUNTIME,
                errorType = "java.lang.IllegalStateException: contenido privado del libro",
            ),
        )

        assertTrue(log.any { it == "component=reading_tts event=cancelled request_id=1 stage=callback" })
        assertTrue(
            log.any {
                it == "component=reading_tts event=failed request_id=2 " +
                    "stage=runtime error_type=IllegalStateException"
            },
        )
        val combined = log.joinToString("\n")
        assertFalse(combined.contains("contenido"))
        assertFalse(combined.contains("privado"))
        assertFalse(combined.contains("libro"))
    }

    @Test
    fun `invalid locale and error message cannot leak through the pure formatter`() {
        val request = DiagnosticEventFormatter.format(
            SynthesisEvent.RequestReceived(
                requestId = 4,
                characterCount = 999,
                requestedLocale = "es-ES texto secreto",
            ),
        )
        val failure = DiagnosticEventFormatter.format(
            SynthesisEvent.Failed(
                requestId = 4,
                stage = SynthesisStage.GENERATION,
                errorType = "contenido secreto del libro",
            ),
        )

        assertEquals(
            "component=reading_tts event=request_received request_id=4 chars=999 locale=invalid",
            request,
        )
        assertEquals(
            "component=reading_tts event=failed request_id=4 stage=generation error_type=unknown",
            failure,
        )
        val combined = request + failure
        assertFalse(combined.contains("contenido"))
        assertFalse(combined.contains("secreto"))
        assertFalse(combined.contains("libro"))
    }

    @Test
    fun `evicts eldest request when timing state reaches its bound`() {
        val clock = FakeClock()
        val log = mutableListOf<String>()
        val events = LogcatSynthesisEvents(
            clock = clock,
            sink = DiagnosticLogSink(log::add),
            maxTrackedRequests = 2,
        )

        events.onEvent(SynthesisEvent.RequestReceived(1, 1, "es"))
        clock.now = 10
        events.onEvent(SynthesisEvent.RequestReceived(2, 1, "es"))
        clock.now = 20
        events.onEvent(SynthesisEvent.RequestReceived(3, 1, "es"))
        clock.now = 30
        events.onEvent(SynthesisEvent.FirstAudio(1, 64))
        events.onEvent(SynthesisEvent.FirstAudio(2, 64))

        assertTrue(log.any { it.contains("request_id=1 sample_count=64 ttfa_ms=unknown") })
        assertTrue(log.any { it.contains("request_id=2 sample_count=64 ttfa_ms=20") })
    }

    @Test
    fun `terminal completion cleans timing state`() {
        val clock = FakeClock(50)
        val log = mutableListOf<String>()
        val events = LogcatSynthesisEvents(clock, DiagnosticLogSink(log::add))

        events.onEvent(SynthesisEvent.RequestReceived(9, 4, "es"))
        clock.now = 75
        events.onEvent(SynthesisEvent.Completed(9, 100))
        clock.now = 100
        events.onEvent(SynthesisEvent.FirstAudio(9, 20))

        assertTrue(log.any { it.contains("request_id=9 emitted_samples=100 total_ms=25") })
        assertTrue(log.last().endsWith("sample_count=20 ttfa_ms=unknown"))
    }

    @Test
    fun `elapsed metrics never become negative if an injected clock regresses`() {
        val clock = FakeClock(100)
        val log = mutableListOf<String>()
        val events = LogcatSynthesisEvents(clock, DiagnosticLogSink(log::add))

        events.onEvent(SynthesisEvent.RequestReceived(11, 4, "es"))
        clock.now = 90
        events.onEvent(SynthesisEvent.FirstAudio(11, 20))
        events.onEvent(SynthesisEvent.Completed(11, 20))

        assertTrue(log.any { it.endsWith("sample_count=20 ttfa_ms=0") })
        assertTrue(log.any { it.endsWith("emitted_samples=20 total_ms=0") })
    }

    @Test
    fun `rejects an unbounded zero-sized state budget`() {
        try {
            LogcatSynthesisEvents(maxTrackedRequests = 0)
            throw AssertionError("Expected IllegalArgumentException")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }
    }

    @Test
    fun `diagnostic sink failure never escapes into synthesis control flow`() {
        val events = LogcatSynthesisEvents(
            clock = FakeClock(),
            sink = DiagnosticLogSink { error("Logcat unavailable") },
        )

        events.onEvent(SynthesisEvent.RequestReceived(12, 20, "es"))
        events.onEvent(SynthesisEvent.Completed(12, 100))
    }

    private class FakeClock(var now: Long = 0L) : MonotonicClock {
        override fun nowMilliseconds(): Long = now
    }
}
