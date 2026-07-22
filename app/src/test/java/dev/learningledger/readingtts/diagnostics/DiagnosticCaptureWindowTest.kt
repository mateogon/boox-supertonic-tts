/*
 * SPDX-License-Identifier: Apache-2.0
 */
package dev.learningledger.readingtts.diagnostics

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DiagnosticCaptureWindowTest {
    @Test
    fun `window is active only before its expiry`() {
        val window = DiagnosticCaptureWindow(
            sessionId = "session",
            startedAtEpochMillis = 1_000L,
            expiresAtEpochMillis = 2_000L,
        )

        assertTrue(window.isActive(1_000L))
        assertTrue(window.isActive(1_999L))
        assertFalse(window.isActive(2_000L))
        assertFalse(window.isActive(3_000L))
    }
}
