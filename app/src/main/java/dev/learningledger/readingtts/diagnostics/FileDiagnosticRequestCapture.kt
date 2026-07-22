/*
 * SPDX-License-Identifier: Apache-2.0
 */
package dev.learningledger.readingtts.diagnostics

import dev.learningledger.readingtts.contracts.StreamingStopReason
import dev.learningledger.readingtts.contracts.SynthesisCapture
import java.io.BufferedWriter
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStreamWriter
import java.security.MessageDigest

fun interface NanosecondClock {
    fun now(): Long
}

interface DiagnosticRequestCapture : SynthesisCapture {
    fun onPcmAccepted(bytes: ByteArray, offset: Int, length: Int)
    fun complete(emittedSamples: Long)
    fun cancel(stage: String)
    fun fail(stage: String, errorType: String)

    companion object {
        val NONE = object : DiagnosticRequestCapture {
            override fun onNormalizedText(text: String) = Unit
            override fun onSegmentsPlanned(segments: List<String>) = Unit
            override fun onSegmentStarted(index: Int, text: String) = Unit
            override fun onSegmentCompleted(
                index: Int,
                callbackSamples: Long,
                stopReason: StreamingStopReason,
            ) = Unit
            override fun onPcmAccepted(bytes: ByteArray, offset: Int, length: Int) = Unit
            override fun complete(emittedSamples: Long) = Unit
            override fun cancel(stage: String) = Unit
            override fun fail(stage: String, errorType: String) = Unit
        }
    }
}

internal class FileDiagnosticRequestCapture(
    private val requestDirectory: File,
    private val requestId: Long,
    originalText: String,
    private val sampleRate: Int,
    private val requestStartedNanos: Long,
    private val clock: NanosecondClock,
) : DiagnosticRequestCapture {
    private val events: BufferedWriter
    private val audioEvents: BufferedWriter
    private val wavWriter: Pcm16WavWriter
    private var currentSegment = -1
    private var estimatedQueueEndNanos: Long? = null
    private var closed = false
    private var healthy = true

    init {
        require(requestDirectory.mkdirs() || requestDirectory.isDirectory) {
            "Unable to create request capture directory"
        }
        require(sampleRate > 0) { "sampleRate must be positive" }
        requestDirectory.resolve("original.txt").writeText(originalText, Charsets.UTF_8)
        requestDirectory.resolve("request.tsv").writeText(
            "request_id\t$requestId\nsample_rate\t$sampleRate\n" +
                "started_elapsed_nanos\t$requestStartedNanos\n",
            Charsets.UTF_8,
        )
        events = writerFor(requestDirectory.resolve("events.tsv"))
        events.write("elapsed_ms\tevent\tsegment\tdetail\n")
        audioEvents = writerFor(requestDirectory.resolve("audio.tsv"))
        audioEvents.write(
            "elapsed_ms\tsegment\tbyte_offset\tbyte_count\tqueued_audio_ms\t" +
                "estimated_underrun_ms\n",
        )
        wavWriter = Pcm16WavWriter(requestDirectory.resolve("delivered.wav"), sampleRate)
        event("capture_started", "chars=${originalText.length}")
    }

    override fun onNormalizedText(text: String) = safely {
        requestDirectory.resolve("normalized.txt").writeText(text, Charsets.UTF_8)
        event("normalized", "chars=${text.length};sha256=${sha256(text)}")
    }

    override fun onSegmentsPlanned(segments: List<String>) = safely {
        val index = StringBuilder("segment\tchars\tcodepoints\tterminal\tsha256\tfile\n")
        segments.forEachIndexed { segmentIndex, segment ->
            val fileName = "segment-${segmentIndex.toString().padStart(3, '0')}.txt"
            requestDirectory.resolve(fileName).writeText(segment, Charsets.UTF_8)
            index.append(segmentIndex).append('\t')
                .append(segment.length).append('\t')
                .append(segment.codePointCount(0, segment.length)).append('\t')
                .append(terminalLabel(segment)).append('\t')
                .append(sha256(segment)).append('\t')
                .append(fileName).append('\n')
        }
        requestDirectory.resolve("segments.tsv").writeText(index.toString(), Charsets.UTF_8)
        event("segments_planned", "count=${segments.size}")
    }

    override fun onSegmentStarted(index: Int, text: String) = safely {
        currentSegment = index
        event("segment_started", "chars=${text.length}", index)
    }

    override fun onSegmentCompleted(
        index: Int,
        callbackSamples: Long,
        stopReason: StreamingStopReason,
    ) = safely {
        event(
            "segment_completed",
            "callback_samples=$callbackSamples;stop_reason=${stopReason.name.lowercase()}",
            index,
        )
        currentSegment = -1
    }

    override fun onPcmAccepted(bytes: ByteArray, offset: Int, length: Int) = safely {
        val now = clock.now()
        val previousQueueEnd = estimatedQueueEndNanos
        val underrunNanos = previousQueueEnd?.let { (now - it).coerceAtLeast(0L) } ?: 0L
        val queueBase = maxOf(now, previousQueueEnd ?: now)
        val sampleCount = length / BYTES_PER_SAMPLE
        val durationNanos = sampleCount.toLong() * NANOS_PER_SECOND / sampleRate
        val byteOffset = wavWriter.dataByteCount()
        wavWriter.write(bytes, offset, length)
        estimatedQueueEndNanos = queueBase + durationNanos
        val queuedNanos = (estimatedQueueEndNanos!! - now).coerceAtLeast(0L)
        audioEvents.write(
            "${elapsedMilliseconds(now)}\t$currentSegment\t$byteOffset\t$length\t" +
                "${nanosToMilliseconds(queuedNanos)}\t${nanosToMilliseconds(underrunNanos)}\n",
        )
        audioEvents.flush()
    }

    override fun complete(emittedSamples: Long) = finish(
        "completed",
        "emitted_samples=$emittedSamples",
    )

    override fun cancel(stage: String) = finish("cancelled", "stage=${safeToken(stage)}")

    override fun fail(stage: String, errorType: String) = finish(
        "failed",
        "stage=${safeToken(stage)};error_type=${safeToken(errorType)}",
    )

    private fun finish(eventName: String, detail: String) {
        if (closed) return
        safely { event(eventName, detail) }
        closeResources()
        runCatching {
            requestDirectory.resolve("TERMINAL").writeText("$eventName\n", Charsets.UTF_8)
        }
    }

    private fun event(name: String, detail: String, segment: Int = currentSegment) {
        events.write("${elapsedMilliseconds(clock.now())}\t$name\t$segment\t$detail\n")
        events.flush()
    }

    private inline fun safely(block: () -> Unit) {
        if (closed || !healthy) return
        try {
            block()
        } catch (_: Exception) {
            healthy = false
            closeResources()
        }
    }

    private fun closeResources() {
        if (closed) return
        closed = true
        runCatching { wavWriter.close() }
        runCatching { audioEvents.close() }
        runCatching { events.close() }
    }

    private fun elapsedMilliseconds(nowNanos: Long): Long =
        ((nowNanos - requestStartedNanos).coerceAtLeast(0L)) / NANOS_PER_MILLISECOND

    private fun nanosToMilliseconds(value: Long): Long = value / NANOS_PER_MILLISECOND

    private fun writerFor(file: File): BufferedWriter = BufferedWriter(
        OutputStreamWriter(FileOutputStream(file), Charsets.UTF_8),
    )

    private fun sha256(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8))
        .joinToString("") { byte -> "%02x".format(byte) }

    private fun terminalLabel(value: String): String = value.lastOrNull()?.let { character ->
        "U+${character.code.toString(16).uppercase().padStart(4, '0')}"
    } ?: "none"

    private fun safeToken(value: String): String = value.filter { it.isLetterOrDigit() || it == '_' }
        .take(80)
        .ifEmpty { "unknown" }

    private companion object {
        const val BYTES_PER_SAMPLE = 2
        const val NANOS_PER_SECOND = 1_000_000_000L
        const val NANOS_PER_MILLISECOND = 1_000_000L
    }
}
