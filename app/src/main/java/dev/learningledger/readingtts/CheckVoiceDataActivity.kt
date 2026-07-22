/*
 * Android TTS voice-data response adapted from k2-fsa/sherpa-onnx
 * SherpaOnnxTtsEngine v1.13.4.
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package dev.learningledger.readingtts

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.speech.tts.TextToSpeech

class CheckVoiceDataActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val result = Intent().apply {
            putStringArrayListExtra(
                TextToSpeech.Engine.EXTRA_AVAILABLE_VOICES,
                arrayListOf(SPANISH_VOICE, ENGLISH_VOICE),
            )
            putStringArrayListExtra(
                TextToSpeech.Engine.EXTRA_UNAVAILABLE_VOICES,
                arrayListOf(),
            )
        }

        setResult(TextToSpeech.Engine.CHECK_VOICE_DATA_PASS, result)
        finish()
    }

    private companion object {
        const val SPANISH_VOICE = "spa-ESP"
        const val ENGLISH_VOICE = "eng-USA"
    }
}
