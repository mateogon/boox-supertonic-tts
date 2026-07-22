/*
 * SPDX-License-Identifier: Apache-2.0
 */
package dev.learningledger.readingtts.diagnostics

import android.content.Context
import android.os.SystemClock
import java.io.File

class DiagnosticCaptureManager(
    private val context: Context,
    private val controlStore: DiagnosticCaptureControlStore,
) {
    fun startRequest(
        requestId: Long,
        originalText: String,
        sampleRate: Int,
        requestStartedNanos: Long,
    ): DiagnosticRequestCapture {
        val window = runCatching { controlStore.active() }.getOrNull()
            ?: return DiagnosticRequestCapture.NONE
        return runCatching {
            val sessionDirectory = captureRoot().resolve(window.sessionId)
            enforceLimits(sessionDirectory)
            writeSessionMetadata(sessionDirectory, window)
            FileDiagnosticRequestCapture(
                requestDirectory = sessionDirectory.resolve(
                    "request-${requestId.toString().padStart(6, '0')}",
                ),
                requestId = requestId,
                originalText = originalText,
                sampleRate = sampleRate,
                requestStartedNanos = requestStartedNanos,
                clock = NanosecondClock(SystemClock::elapsedRealtimeNanos),
            )
        }.getOrElse {
            controlStore.stop()
            DiagnosticRequestCapture.NONE
        }
    }

    fun captureRoot(): File {
        val base = context.getExternalFilesDir(null) ?: context.filesDir
        return base.resolve(CAPTURE_DIRECTORY)
    }

    private fun enforceLimits(sessionDirectory: File) {
        val requestCount = sessionDirectory.listFiles()
            ?.count { it.isDirectory && it.name.startsWith("request-") }
            ?: 0
        require(requestCount < MAX_REQUESTS) { "diagnostic request limit reached" }
        require(directorySize(sessionDirectory) < MAX_SESSION_BYTES) {
            "diagnostic byte limit reached"
        }
    }

    private fun writeSessionMetadata(
        sessionDirectory: File,
        window: DiagnosticCaptureWindow,
    ) {
        require(sessionDirectory.mkdirs() || sessionDirectory.isDirectory) {
            "Unable to create diagnostic session directory"
        }
        val metadata = sessionDirectory.resolve("session.tsv")
        if (!metadata.exists()) {
            metadata.writeText(
                "format\treading-tts-diagnostic-v1\n" +
                    "session_id\t${window.sessionId}\n" +
                    "started_at_epoch_ms\t${window.startedAtEpochMillis}\n" +
                    "expires_at_epoch_ms\t${window.expiresAtEpochMillis}\n" +
                    "privacy\texplicit_local_text_and_pcm_capture\n",
                Charsets.UTF_8,
            )
        }
    }

    private fun directorySize(file: File): Long = when {
        !file.exists() -> 0L
        file.isFile -> file.length()
        else -> file.listFiles()?.fold(0L) { total, child ->
            val size = directorySize(child)
            if (total > Long.MAX_VALUE - size) Long.MAX_VALUE else total + size
        } ?: 0L
    }

    private companion object {
        const val CAPTURE_DIRECTORY = "diagnostic-captures"
        const val MAX_REQUESTS = 100
        const val MAX_SESSION_BYTES = 128L * 1024L * 1024L
    }
}
