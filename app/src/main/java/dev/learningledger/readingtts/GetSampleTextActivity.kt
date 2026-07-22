/*
 * Android TTS sample-text response adapted from k2-fsa/sherpa-onnx
 * SherpaOnnxTtsEngine v1.13.4.
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package dev.learningledger.readingtts

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.speech.tts.TextToSpeech
import dev.learningledger.readingtts.pipeline.text.RequestLanguageResolver
import dev.learningledger.readingtts.settings.SharedPreferencesSettingsStore

class GetSampleTextActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val locale = RequestLanguageResolver.advertisedLocale(
            SharedPreferencesSettingsStore(this).snapshot().languageMode,
        )
        val sampleText = if (locale.language == ENGLISH_LANGUAGE) {
            R.string.sample_text_english
        } else {
            R.string.sample_text_spanish
        }
        val result = Intent().apply {
            putExtra(TextToSpeech.Engine.EXTRA_SAMPLE_TEXT, getString(sampleText))
        }
        setResult(TextToSpeech.LANG_AVAILABLE, result)
        finish()
    }

    private companion object {
        const val ENGLISH_LANGUAGE = "en"
    }
}
