/*
 * SPDX-License-Identifier: Apache-2.0
 */
package dev.learningledger.readingtts.diagnostics

import android.os.SystemClock
import android.util.Log
import dev.learningledger.readingtts.contracts.SynthesisEvent
import dev.learningledger.readingtts.contracts.SynthesisEvents
import java.util.LinkedHashMap
import java.util.Locale

/** Monotonic elapsed-time source. Wall-clock time must not drive request metrics. */
fun interface MonotonicClock {
    fun nowMilliseconds(): Long
}

/** Small injection boundary that keeps formatting and state tests off Android. */
fun interface DiagnosticLogSink {
    fun info(message: String)
}

/**
 * Emits bounded, structured, text-free synthesis telemetry to Logcat.
 *
 * This observer never controls synthesis. It retains only timing state and
 * removes it on terminal events; no request text or exception message is held.
 */
class LogcatSynthesisEvents(
    private val clock: MonotonicClock = MonotonicClock { SystemClock.elapsedRealtime() },
    private val sink: DiagnosticLogSink = DiagnosticLogSink { message ->
        Log.i(LOG_TAG, message)
    },
    private val maxTrackedRequests: Int = DEFAULT_MAX_TRACKED_REQUESTS,
) : SynthesisEvents {
    private val lock = Any()
    private val requestStates = LinkedHashMap<Long, RequestTiming>()

    init {
        require(maxTrackedRequests > 0) { "maxTrackedRequests must be positive" }
    }

    override fun onEvent(event: SynthesisEvent) {
        try {
            synchronized(lock) {
                val now = clock.nowMilliseconds()
                val message = DiagnosticEventFormatter.format(event, updateState(event, now))
                // Keep state transitions and their log order aligned across callback threads.
                sink.info(message)
            }
        } catch (_: RuntimeException) {
            // Diagnostics are observational. A clock/formatter/sink failure must
            // never change synthesis control flow or callback completion.
        }
    }

    private fun updateState(event: SynthesisEvent, now: Long): DerivedTimings = when (event) {
        is SynthesisEvent.WaitingForRequest -> DerivedTimings()

        is SynthesisEvent.RequestReceived -> {
            putState(event.requestId, RequestTiming(receivedAtMilliseconds = now))
            DerivedTimings()
        }

        is SynthesisEvent.LocaleResolved -> DerivedTimings()

        is SynthesisEvent.RuntimeWaitStarted -> {
            stateFor(event.requestId).runtimeWaitStartedAtMilliseconds = now
            DerivedTimings()
        }

        is SynthesisEvent.RuntimeReady -> DerivedTimings(
            runtimeWaitMilliseconds = requestStates[event.requestId]
                ?.runtimeWaitStartedAtMilliseconds
                ?.let { elapsedMilliseconds(it, now) },
        ).also {
            requestStates[event.requestId]?.runtimeWaitStartedAtMilliseconds = null
        }

        is SynthesisEvent.SynthesisStarted -> DerivedTimings()

        is SynthesisEvent.FirstAudio -> DerivedTimings(
            timeToFirstAudioMilliseconds = requestStates[event.requestId]
                ?.receivedAtMilliseconds
                ?.let { elapsedMilliseconds(it, now) },
        )

        is SynthesisEvent.Completed -> terminalTimings(event.requestId, now)

        is SynthesisEvent.Cancelled -> {
            requestStates.remove(event.requestId)
            DerivedTimings()
        }

        is SynthesisEvent.Failed -> {
            requestStates.remove(event.requestId)
            DerivedTimings()
        }
    }

    private fun terminalTimings(requestId: Long, now: Long): DerivedTimings {
        val state = requestStates.remove(requestId)
        return DerivedTimings(
            totalMilliseconds = state?.receivedAtMilliseconds?.let {
                elapsedMilliseconds(it, now)
            },
        )
    }

    private fun stateFor(requestId: Long): RequestTiming =
        requestStates[requestId] ?: RequestTiming().also { putState(requestId, it) }

    private fun putState(requestId: Long, state: RequestTiming) {
        if (requestId !in requestStates && requestStates.size >= maxTrackedRequests) {
            val eldestRequestId = requestStates.entries.iterator().next().key
            requestStates.remove(eldestRequestId)
        }
        requestStates[requestId] = state
    }

    private fun elapsedMilliseconds(start: Long, end: Long): Long =
        (end - start).coerceAtLeast(0L)

    private data class RequestTiming(
        val receivedAtMilliseconds: Long? = null,
        var runtimeWaitStartedAtMilliseconds: Long? = null,
    )

    private companion object {
        const val LOG_TAG = "ReadingTtsDiagnostics"
        const val DEFAULT_MAX_TRACKED_REQUESTS = 64
    }
}

/** Metrics derived from monotonic timing state, never from request contents. */
internal data class DerivedTimings(
    val runtimeWaitMilliseconds: Long? = null,
    val timeToFirstAudioMilliseconds: Long? = null,
    val totalMilliseconds: Long? = null,
)

/** Pure formatter: it receives typed events and emits only allow-listed fields. */
internal object DiagnosticEventFormatter {
    fun format(event: SynthesisEvent, timings: DerivedTimings = DerivedTimings()): String {
        val fields = mutableListOf(
            "component=reading_tts",
            "event=${eventName(event)}",
            "request_id=${event.requestId}",
        )

        when (event) {
            is SynthesisEvent.WaitingForRequest -> Unit
            is SynthesisEvent.RequestReceived -> {
                fields += "chars=${event.characterCount.coerceAtLeast(0)}"
                fields += "locale=${safeLocale(event.requestedLocale)}"
            }
            is SynthesisEvent.LocaleResolved ->
                fields += "locale=${safeLocale(event.resolvedLocale)}"
            is SynthesisEvent.RuntimeWaitStarted -> Unit
            is SynthesisEvent.RuntimeReady -> {
                fields += "sample_rate=${event.sampleRate.coerceAtLeast(0)}"
                fields += "wait_ms=${timings.runtimeWaitMilliseconds.metricValue()}"
            }
            is SynthesisEvent.SynthesisStarted -> {
                fields += "mode=${event.mode.name.lowercase(Locale.ROOT)}"
                fields += "sample_rate=${event.sampleRate.coerceAtLeast(0)}"
            }
            is SynthesisEvent.FirstAudio -> {
                fields += "sample_count=${event.sampleCount.coerceAtLeast(0)}"
                fields += "ttfa_ms=${timings.timeToFirstAudioMilliseconds.metricValue()}"
            }
            is SynthesisEvent.Completed -> {
                fields += "emitted_samples=${event.emittedSamples.coerceAtLeast(0L)}"
                fields += "total_ms=${timings.totalMilliseconds.metricValue()}"
            }
            is SynthesisEvent.Cancelled ->
                fields += "stage=${event.stage.name.lowercase(Locale.ROOT)}"
            is SynthesisEvent.Failed -> {
                fields += "stage=${event.stage.name.lowercase(Locale.ROOT)}"
                fields += "error_type=${safeErrorType(event.errorType)}"
            }
        }
        return fields.joinToString(separator = " ")
    }

    private fun eventName(event: SynthesisEvent): String = when (event) {
        is SynthesisEvent.WaitingForRequest -> "waiting_for_request"
        is SynthesisEvent.RequestReceived -> "request_received"
        is SynthesisEvent.LocaleResolved -> "locale_resolved"
        is SynthesisEvent.RuntimeWaitStarted -> "runtime_wait_started"
        is SynthesisEvent.RuntimeReady -> "runtime_ready"
        is SynthesisEvent.SynthesisStarted -> "synthesis_started"
        is SynthesisEvent.FirstAudio -> "first_audio"
        is SynthesisEvent.Completed -> "completed"
        is SynthesisEvent.Cancelled -> "cancelled"
        is SynthesisEvent.Failed -> "failed"
    }

    private fun safeLocale(raw: String): String {
        val value = raw.trim()
        if (value.isEmpty()) return "unspecified"
        if (!SAFE_LOCALE.matches(value)) return "invalid"
        return value.replace('_', '-').lowercase(Locale.ROOT)
    }

    private fun safeErrorType(raw: String): String {
        val typeOnly = raw.trim()
            .substringBefore(':')
            .substringBefore(' ')
            .substringAfterLast('.')
        return typeOnly.takeIf(SAFE_ERROR_TYPE::matches) ?: "unknown"
    }

    private fun Long?.metricValue(): String = this?.coerceAtLeast(0L)?.toString() ?: "unknown"

    private val SAFE_LOCALE = Regex("[A-Za-z]{2,3}(?:[-_][A-Za-z0-9]{2,8}){0,2}")
    // Only class-like categories are loggable. An arbitrary first word from an
    // exception message must collapse to unknown rather than become telemetry.
    private val SAFE_ERROR_TYPE = Regex(
        "(?:[A-Za-z_$][A-Za-z0-9_$]{0,55})?(?:Exception|Error|Failure)",
    )
}
