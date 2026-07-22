/*
 * SPDX-License-Identifier: Apache-2.0
 */
package dev.learningledger.readingtts.settings

import android.content.Context
import android.content.SharedPreferences
import dev.learningledger.readingtts.contracts.SettingsProvider
import dev.learningledger.readingtts.contracts.SettingsSnapshot

/** Shared settings owner used by both the configuration activity and TTS service. */
class SharedPreferencesSettingsStore(context: Context) : SettingsProvider {
    private val preferences: SharedPreferences = context.applicationContext.getSharedPreferences(
        PREFERENCES_NAME,
        Context.MODE_PRIVATE,
    )

    @Synchronized
    override fun snapshot(): SettingsSnapshot {
        val encoded = try {
            preferences.getString(PAYLOAD_KEY, null)
        } catch (_: RuntimeException) {
            null
        }
        return SettingsCodec.decodeOrDefaults(encoded)
    }

    /**
     * Persists one validated snapshot as one payload and one synchronous commit.
     * Callers can therefore report a failure instead of presenting unsaved state.
     */
    @Synchronized
    fun save(snapshot: SettingsSnapshot): Boolean = try {
        preferences.edit()
            .putString(PAYLOAD_KEY, SettingsCodec.encode(snapshot))
            .commit()
    } catch (_: RuntimeException) {
        false
    }

    @Synchronized
    fun restoreDefaults(): Boolean = save(SettingsSnapshot())

    private companion object {
        const val PREFERENCES_NAME = "reading_tts_settings"
        const val PAYLOAD_KEY = "settings_payload"
    }
}
