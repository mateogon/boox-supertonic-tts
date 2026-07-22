/*
 * SPDX-License-Identifier: Apache-2.0
 */
package dev.learningledger.readingtts

import android.app.Activity
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.Spinner
import android.widget.TextView
import dev.learningledger.readingtts.contracts.DiagnosticLevel
import dev.learningledger.readingtts.contracts.LanguageMode
import dev.learningledger.readingtts.contracts.SettingsSnapshot
import dev.learningledger.readingtts.diagnostics.DiagnosticCaptureControlStore
import dev.learningledger.readingtts.pipeline.text.RequestLanguageResolver
import dev.learningledger.readingtts.settings.SharedPreferencesSettingsStore

/** Compact, dependency-free settings surface designed for an e-ink reader. */
class MainActivity : Activity() {
    private lateinit var store: SharedPreferencesSettingsStore
    private lateinit var captureControlStore: DiagnosticCaptureControlStore
    private lateinit var voiceIdField: EditText
    private lateinit var speedField: EditText
    private lateinit var languageModeField: Spinner
    private lateinit var commaPauseField: EditText
    private lateinit var colonSemicolonPauseField: EditText
    private lateinit var periodPauseField: EditText
    private lateinit var questionExclamationPauseField: EditText
    private lateinit var fallbackPauseField: EditText
    private lateinit var diagnosticLevelField: Spinner
    private lateinit var testVoiceButton: Button
    private lateinit var statusView: TextView
    private lateinit var captureStatusView: TextView

    private var previewTts: TextToSpeech? = null
    private var previewGeneration = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        store = SharedPreferencesSettingsStore(this)
        captureControlStore = DiagnosticCaptureControlStore(this)
        bindViews()
        findViewById<TextView>(R.id.model_value).text = SettingsSnapshot.MODEL_ID
        populate(store.snapshot())

        findViewById<Button>(R.id.save_button).setOnClickListener { saveFromForm() }
        findViewById<Button>(R.id.restore_defaults_button).setOnClickListener { restoreDefaults() }
        testVoiceButton.setOnClickListener { saveAndTestVoice() }
        findViewById<Button>(R.id.start_capture_button).setOnClickListener { startDiagnosticCapture() }
        findViewById<Button>(R.id.stop_capture_button).setOnClickListener { stopDiagnosticCapture() }
        updateCaptureStatus()
    }

    override fun onResume() {
        super.onResume()
        if (::captureControlStore.isInitialized) updateCaptureStatus()
    }

    override fun onDestroy() {
        shutdownPreview()
        super.onDestroy()
    }

    private fun bindViews() {
        voiceIdField = findViewById(R.id.voice_id_field)
        speedField = findViewById(R.id.speed_field)
        languageModeField = findViewById(R.id.language_mode_field)
        commaPauseField = findViewById(R.id.comma_pause_field)
        colonSemicolonPauseField = findViewById(R.id.colon_semicolon_pause_field)
        periodPauseField = findViewById(R.id.period_pause_field)
        questionExclamationPauseField = findViewById(R.id.question_exclamation_pause_field)
        fallbackPauseField = findViewById(R.id.fallback_pause_field)
        diagnosticLevelField = findViewById(R.id.diagnostic_level_field)
        testVoiceButton = findViewById(R.id.test_voice_button)
        statusView = findViewById(R.id.settings_status)
        captureStatusView = findViewById(R.id.capture_status)
    }

    private fun populate(snapshot: SettingsSnapshot) {
        voiceIdField.setText(snapshot.voiceId.toString())
        speedField.setText(snapshot.speedMultiplier.toString())
        languageModeField.setSelection(LANGUAGE_MODES.indexOf(snapshot.languageMode))
        commaPauseField.setText(snapshot.commaPauseMilliseconds.toString())
        colonSemicolonPauseField.setText(snapshot.colonSemicolonPauseMilliseconds.toString())
        periodPauseField.setText(snapshot.periodPauseMilliseconds.toString())
        questionExclamationPauseField.setText(
            snapshot.questionExclamationPauseMilliseconds.toString(),
        )
        fallbackPauseField.setText(snapshot.fallbackPauseMilliseconds.toString())
        diagnosticLevelField.setSelection(DIAGNOSTIC_LEVELS.indexOf(snapshot.diagnosticLevel))
        clearFieldErrors()
    }

    private fun saveFromForm(): Boolean {
        val snapshot = snapshotFromForm() ?: return false
        return if (store.save(snapshot)) {
            showStatus(R.string.settings_saved, isError = false)
            true
        } else {
            showStatus(R.string.settings_save_failed, isError = true)
            false
        }
    }

    private fun restoreDefaults() {
        shutdownPreview()
        val defaults = SettingsSnapshot()
        if (store.restoreDefaults()) {
            populate(defaults)
            showStatus(R.string.settings_defaults_restored, isError = false)
        } else {
            showStatus(R.string.settings_save_failed, isError = true)
        }
    }

    private fun saveAndTestVoice() {
        val snapshot = snapshotFromForm() ?: return
        if (!store.save(snapshot)) {
            showStatus(R.string.settings_save_failed, isError = true)
            return
        }
        startVoicePreview(snapshot.languageMode)
    }

    private fun snapshotFromForm(): SettingsSnapshot? {
        clearFieldErrors()
        val voiceId = parseInteger(voiceIdField, R.string.error_non_negative_integer)
        val speed = parseSpeed()
        val comma = parsePause(commaPauseField)
        val colonSemicolon = parsePause(colonSemicolonPauseField)
        val period = parsePause(periodPauseField)
        val questionExclamation = parsePause(questionExclamationPauseField)
        val fallback = parsePause(fallbackPauseField)
        val languageMode = LANGUAGE_MODES.getOrNull(languageModeField.selectedItemPosition)
        val diagnosticLevel = DIAGNOSTIC_LEVELS.getOrNull(
            diagnosticLevelField.selectedItemPosition,
        )
        if (
            voiceId == null || speed == null || comma == null || colonSemicolon == null ||
            period == null || questionExclamation == null || fallback == null ||
            languageMode == null || diagnosticLevel == null
        ) {
            showStatus(R.string.settings_invalid, isError = true)
            return null
        }

        return try {
            SettingsSnapshot(
                voiceId = voiceId,
                speedMultiplier = speed,
                languageMode = languageMode,
                commaPauseMilliseconds = comma,
                colonSemicolonPauseMilliseconds = colonSemicolon,
                periodPauseMilliseconds = period,
                questionExclamationPauseMilliseconds = questionExclamation,
                fallbackPauseMilliseconds = fallback,
                diagnosticLevel = diagnosticLevel,
            )
        } catch (_: IllegalArgumentException) {
            showStatus(R.string.settings_invalid, isError = true)
            null
        }
    }

    private fun parseInteger(field: EditText, errorResource: Int): Int? {
        val value = field.text.toString().trim().toIntOrNull()
        if (value == null || value < 0) {
            field.error = getString(errorResource)
            showStatus(R.string.settings_invalid, isError = true)
            return null
        }
        return value
    }

    private fun parseSpeed(): Float? {
        val value = speedField.text.toString().trim().replace(',', '.').toFloatOrNull()
        if (value == null || !value.isFinite() || value !in SettingsSnapshot.MIN_SPEED..SettingsSnapshot.MAX_SPEED) {
            speedField.error = getString(R.string.error_speed_range)
            showStatus(R.string.settings_invalid, isError = true)
            return null
        }
        return value
    }

    private fun parsePause(field: EditText): Int? {
        val value = field.text.toString().trim().toIntOrNull()
        if (value == null || value !in 0..SettingsSnapshot.MAX_PAUSE_MS) {
            field.error = getString(R.string.error_pause_range)
            showStatus(R.string.settings_invalid, isError = true)
            return null
        }
        return value
    }

    private fun clearFieldErrors() {
        listOf(
            voiceIdField,
            speedField,
            commaPauseField,
            colonSemicolonPauseField,
            periodPauseField,
            questionExclamationPauseField,
            fallbackPauseField,
        ).forEach { it.error = null }
    }

    private fun startVoicePreview(languageMode: LanguageMode) {
        shutdownPreview()
        val generation = previewGeneration
        testVoiceButton.isEnabled = false
        showStatus(R.string.preview_initializing, isError = false)
        previewTts = TextToSpeech(
            applicationContext,
            { status ->
                runOnUiThread { onPreviewInitialized(generation, status, languageMode) }
            },
            ENGINE_PACKAGE,
        )
    }

    private fun onPreviewInitialized(
        generation: Long,
        status: Int,
        languageMode: LanguageMode,
    ) {
        if (generation != previewGeneration) return
        val engine = previewTts ?: return
        if (status != TextToSpeech.SUCCESS) {
            finishPreview(generation, R.string.preview_init_failed, isError = true)
            return
        }

        engine.setOnUtteranceProgressListener(previewListener(generation))
        val locale = RequestLanguageResolver.advertisedLocale(languageMode)
        if (engine.setLanguage(locale) < TextToSpeech.LANG_AVAILABLE) {
            finishPreview(generation, R.string.preview_language_failed, isError = true)
            return
        }
        val sampleText = if (locale.language == ENGLISH_LANGUAGE) {
            R.string.sample_text_english
        } else {
            R.string.sample_text_spanish
        }
        val result = engine.speak(
            getString(sampleText),
            TextToSpeech.QUEUE_FLUSH,
            Bundle.EMPTY,
            PREVIEW_UTTERANCE_ID,
        )
        if (result != TextToSpeech.SUCCESS) {
            finishPreview(generation, R.string.preview_start_failed, isError = true)
        } else {
            showStatus(R.string.preview_speaking, isError = false)
        }
    }

    private fun previewListener(generation: Long): UtteranceProgressListener =
        object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = Unit

            override fun onDone(utteranceId: String?) {
                finishPreviewOnUiThread(generation, R.string.preview_completed, isError = false)
            }

            @Deprecated("Android invokes the error-code overload on supported versions")
            override fun onError(utteranceId: String?) {
                finishPreviewOnUiThread(generation, R.string.preview_failed, isError = true)
            }

            override fun onError(utteranceId: String?, errorCode: Int) {
                finishPreviewOnUiThread(generation, R.string.preview_failed, isError = true)
            }
        }

    private fun finishPreviewOnUiThread(generation: Long, message: Int, isError: Boolean) {
        runOnUiThread { finishPreview(generation, message, isError) }
    }

    private fun finishPreview(generation: Long, message: Int, isError: Boolean) {
        if (generation != previewGeneration) return
        shutdownPreview()
        testVoiceButton.isEnabled = true
        showStatus(message, isError)
    }

    private fun shutdownPreview() {
        previewGeneration += 1
        previewTts?.stop()
        previewTts?.shutdown()
        previewTts = null
        if (::testVoiceButton.isInitialized) testVoiceButton.isEnabled = true
    }

    private fun showStatus(message: Int, isError: Boolean) {
        statusView.text = getString(message)
        @Suppress("DEPRECATION")
        statusView.setTextColor(
            resources.getColor(if (isError) android.R.color.holo_red_dark else android.R.color.black),
        )
        statusView.visibility = View.VISIBLE
    }

    private fun startDiagnosticCapture() {
        if (captureControlStore.start() == null) {
            captureStatusView.text = getString(R.string.capture_start_failed)
            return
        }
        updateCaptureStatus()
    }

    private fun stopDiagnosticCapture() {
        captureControlStore.stop()
        updateCaptureStatus()
    }

    private fun updateCaptureStatus() {
        val active = captureControlStore.active()
        captureStatusView.text = if (active == null) {
            getString(R.string.capture_inactive)
        } else {
            val remainingSeconds = ((active.expiresAtEpochMillis - System.currentTimeMillis()) / 1_000L)
                .coerceAtLeast(0L)
            getString(R.string.capture_active, remainingSeconds, active.sessionId)
        }
    }

    private companion object {
        const val ENGINE_PACKAGE = "dev.learningledger.readingtts"
        const val PREVIEW_UTTERANCE_ID = "reading-tts-settings-preview"
        const val ENGLISH_LANGUAGE = "en"
        val LANGUAGE_MODES = LanguageMode.values().toList()
        val DIAGNOSTIC_LEVELS = listOf(DiagnosticLevel.OFF, DiagnosticLevel.STANDARD)
    }
}
