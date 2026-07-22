/*
 * SPDX-License-Identifier: Apache-2.0
 */
package dev.learningledger.readingtts.diagnostics

import android.content.Context
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

data class DiagnosticCaptureWindow(
    val sessionId: String,
    val startedAtEpochMillis: Long,
    val expiresAtEpochMillis: Long,
) {
    fun isActive(nowEpochMillis: Long): Boolean = nowEpochMillis < expiresAtEpochMillis
}

/** Explicit, time-bounded control plane for privacy-sensitive text/audio capture. */
class DiagnosticCaptureControlStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        PREFERENCES_NAME,
        Context.MODE_PRIVATE,
    )

    @Synchronized
    fun start(nowEpochMillis: Long = System.currentTimeMillis()): DiagnosticCaptureWindow? {
        val window = DiagnosticCaptureWindow(
            sessionId = createSessionId(nowEpochMillis),
            startedAtEpochMillis = nowEpochMillis,
            expiresAtEpochMillis = nowEpochMillis + CAPTURE_DURATION_MILLIS,
        )
        val saved = runCatching {
            preferences.edit()
                .putString(KEY_SESSION_ID, window.sessionId)
                .putLong(KEY_STARTED_AT, window.startedAtEpochMillis)
                .putLong(KEY_EXPIRES_AT, window.expiresAtEpochMillis)
                .commit()
        }.getOrDefault(false)
        return window.takeIf { saved }
    }

    @Synchronized
    fun active(nowEpochMillis: Long = System.currentTimeMillis()): DiagnosticCaptureWindow? {
        val sessionId = preferences.getString(KEY_SESSION_ID, null)?.takeIf(String::isNotBlank)
            ?: return null
        val startedAt = preferences.getLong(KEY_STARTED_AT, 0L)
        val expiresAt = preferences.getLong(KEY_EXPIRES_AT, 0L)
        val window = DiagnosticCaptureWindow(sessionId, startedAt, expiresAt)
        if (startedAt <= 0L || expiresAt <= startedAt || !window.isActive(nowEpochMillis)) {
            stop()
            return null
        }
        return window
    }

    @Synchronized
    fun stop(): Boolean = runCatching { preferences.edit().clear().commit() }.getOrDefault(false)

    private fun createSessionId(nowEpochMillis: Long): String {
        val formatter = SimpleDateFormat("yyyyMMdd'T'HHmmss'Z'", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
        return "${formatter.format(Date(nowEpochMillis))}-${UUID.randomUUID().toString().take(8)}"
    }

    companion object {
        const val CAPTURE_DURATION_MILLIS = 5 * 60 * 1_000L
        private const val PREFERENCES_NAME = "diagnostic_capture_control"
        private const val KEY_SESSION_ID = "session_id"
        private const val KEY_STARTED_AT = "started_at_epoch_ms"
        private const val KEY_EXPIRES_AT = "expires_at_epoch_ms"
    }
}
