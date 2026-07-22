/*
 * Android TTS shell adapted from k2-fsa/sherpa-onnx SherpaOnnxTtsEngine
 * v1.13.4 (142807252687d81b40d6315f23470a1512a00de3).
 *
 * SPDX-License-Identifier: Apache-2.0
 */
package dev.learningledger.readingtts

import android.media.AudioFormat
import android.os.Build
import android.os.SystemClock
import android.speech.tts.SynthesisCallback
import android.speech.tts.SynthesisRequest
import android.speech.tts.TextToSpeech
import android.speech.tts.TextToSpeechService
import android.util.Log
import dev.learningledger.readingtts.contracts.AudioChunkSink
import dev.learningledger.readingtts.contracts.CancellationToken
import dev.learningledger.readingtts.contracts.DiagnosticLevel
import dev.learningledger.readingtts.contracts.SettingsSnapshot
import dev.learningledger.readingtts.contracts.SynthesisEvent
import dev.learningledger.readingtts.contracts.SynthesisEvents
import dev.learningledger.readingtts.contracts.SynthesisMode
import dev.learningledger.readingtts.contracts.SynthesisStage
import dev.learningledger.readingtts.contracts.StreamingStopReason
import dev.learningledger.readingtts.diagnostics.LogcatSynthesisEvents
import dev.learningledger.readingtts.diagnostics.DiagnosticCaptureControlStore
import dev.learningledger.readingtts.diagnostics.DiagnosticCaptureManager
import dev.learningledger.readingtts.diagnostics.DiagnosticRequestCapture
import dev.learningledger.readingtts.pipeline.SynthesisPipeline
import dev.learningledger.readingtts.pipeline.FullBufferTailTrimmer
import dev.learningledger.readingtts.pipeline.PunctuationPolicy
import dev.learningledger.readingtts.pipeline.SpeechRangePlanner
import dev.learningledger.readingtts.pipeline.text.RequestLanguageResolver
import dev.learningledger.readingtts.runtime.GenerationSettings
import dev.learningledger.readingtts.runtime.SherpaRuntime
import dev.learningledger.readingtts.settings.SharedPreferencesSettingsStore
import java.util.concurrent.atomic.AtomicLong

/**
 * Android TTS boundary for the single-runtime Supertonic synthesis pipeline.
 */
class ReadingTtsService : TextToSpeechService() {
    private val requestGeneration = AtomicLong(0)
    private lateinit var runtime: SherpaRuntime
    private lateinit var pipeline: SynthesisPipeline
    private lateinit var settingsStore: SharedPreferencesSettingsStore
    private lateinit var logcatEvents: SynthesisEvents
    private lateinit var captureManager: DiagnosticCaptureManager

    override fun onCreate() {
        // TextToSpeechService.onCreate() may synchronously call
        // onLoadLanguage(), so every dependency used by that callback must be
        // ready before delegating to the framework lifecycle.
        runtime = SherpaRuntime(assets)
        pipeline = SynthesisPipeline(runtime)
        settingsStore = SharedPreferencesSettingsStore(this)
        logcatEvents = LogcatSynthesisEvents()
        captureManager = DiagnosticCaptureManager(this, DiagnosticCaptureControlStore(this))
        super.onCreate()
        eventsFor(settingsStore.snapshot()).onEvent(SynthesisEvent.WaitingForRequest())
        Log.i(TAG, "TTS service created")
    }

    override fun onDestroy() {
        requestGeneration.incrementAndGet()
        if (::runtime.isInitialized) runtime.close()
        Log.i(TAG, "TTS service destroyed")
        super.onDestroy()
    }

    override fun onIsLanguageAvailable(
        language: String?,
        country: String?,
        variant: String?,
    ): Int = if (resolveLanguage(language, settingsStore.snapshot()) != null) {
        TextToSpeech.LANG_AVAILABLE
    } else {
        TextToSpeech.LANG_NOT_SUPPORTED
    }

    override fun onGetLanguage(): Array<String> {
        val locale = RequestLanguageResolver.advertisedLocale(
            settingsStore.snapshot().languageMode,
        )
        return arrayOf(locale.isO3Language, locale.isO3Country, locale.variant)
    }

    override fun onLoadLanguage(
        language: String?,
        country: String?,
        variant: String?,
    ): Int {
        if (resolveLanguage(language, settingsStore.snapshot()) == null) {
            return TextToSpeech.LANG_NOT_SUPPORTED
        }

        return try {
            runtime.ensureLoaded()
            TextToSpeech.LANG_AVAILABLE
        } catch (error: Throwable) {
            Log.e(TAG, "Unable to load Supertonic runtime", error)
            TextToSpeech.LANG_MISSING_DATA
        }
    }

    override fun onSynthesizeText(
        request: SynthesisRequest?,
        callback: SynthesisCallback?,
    ) {
        if (request == null || callback == null) return

        val token = requestGeneration.incrementAndGet()
        val requestStartedNanos = SystemClock.elapsedRealtimeNanos()
        val settingsSnapshot = settingsStore.snapshot()
        val events = eventsFor(settingsSnapshot)
        val text = request.charSequenceText?.toString().orEmpty()
        val language = request.language
        events.onEvent(SynthesisEvent.RequestReceived(token, text.length, language.orEmpty()))
        val resolvedLanguage = resolveLanguage(language, settingsSnapshot)
        if (resolvedLanguage == null) {
            events.onEvent(
                SynthesisEvent.Failed(token, SynthesisStage.LANGUAGE, "InvalidLocaleError"),
            )
            callback.error(TextToSpeech.ERROR_INVALID_REQUEST)
            return
        }
        events.onEvent(SynthesisEvent.LocaleResolved(token, resolvedLanguage))

        var stage = SynthesisStage.RUNTIME
        var requestCapture: DiagnosticRequestCapture = DiagnosticRequestCapture.NONE
        try {
            events.onEvent(SynthesisEvent.RuntimeWaitStarted(token))
            val runtimeInfo = runtime.ensureLoaded()
            events.onEvent(SynthesisEvent.RuntimeReady(token, runtimeInfo.sampleRate))
            stage = SynthesisStage.CALLBACK
            if (callback.start(
                    runtimeInfo.sampleRate,
                    AudioFormat.ENCODING_PCM_16BIT,
                    CHANNEL_COUNT,
                ) != TextToSpeech.SUCCESS
            ) {
                events.onEvent(
                    SynthesisEvent.Failed(token, SynthesisStage.CALLBACK, "OutputStartError"),
                )
                return
            }

            requestCapture = captureManager.startRequest(
                requestId = token,
                originalText = text,
                sampleRate = runtimeInfo.sampleRate,
                requestStartedNanos = requestStartedNanos,
            )

            if (text.isBlank()) {
                callback.done()
                events.onEvent(SynthesisEvent.Completed(token, 0L))
                requestCapture.complete(0L)
                return
            }

            events.onEvent(
                SynthesisEvent.SynthesisStarted(token, SynthesisMode.STREAMING, runtimeInfo.sampleRate),
            )
            val cancellationToken = CancellationToken { isCancelled(token) }
            var firstAudioReported = false
            val bufferedAudio = mutableListOf<FloatArray>()
            stage = SynthesisStage.GENERATION
            val result = pipeline.synthesizeStreaming(
                text = text,
                settings = GenerationSettings(
                    speed = (mapSpeechRate(request) * settingsSnapshot.speedMultiplier)
                        .coerceIn(MIN_SPEED, MAX_SPEED),
                    sid = settingsSnapshot.voiceId,
                    numSteps = GenerationSettings.recommendedNumSteps(text),
                    extra = mapOf("lang" to resolvedLanguage),
                ),
                settingsSnapshot = settingsSnapshot,
                cancellationToken = cancellationToken,
                capture = requestCapture,
                sink = AudioChunkSink { samples ->
                    if (cancellationToken.isCancellationRequested()) {
                        false
                    } else {
                        // Sherpa's Supertonic callback currently arrives only after
                        // the whole request is generated. Retain the trimmed output
                        // briefly so Android range markers can be scheduled against
                        // the actual delivered frame count before playback begins.
                        bufferedAudio += samples.copyOf()
                        true
                    }
                },
            )

            when (result.runtime.stopReason) {
                StreamingStopReason.COMPLETED -> {
                    stage = SynthesisStage.CALLBACK
                    reportSpeechRanges(
                        callback = callback,
                        originalText = text,
                        totalFrames = result.emittedSamples,
                        sampleRate = runtimeInfo.sampleRate,
                        settingsSnapshot = settingsSnapshot,
                    )
                    var writeResult = SinkWriteResult.ACCEPTED
                    for (samples in bufferedAudio) {
                        writeResult = writeSamples(
                            callback = callback,
                            samples = samples,
                            cancellationToken = cancellationToken,
                            requestCapture = requestCapture,
                            onFirstAudioWritten = { sampleCount ->
                                if (firstAudioReported) return@writeSamples
                                firstAudioReported = true
                                events.onEvent(SynthesisEvent.FirstAudio(token, sampleCount))
                            },
                        )
                        if (writeResult != SinkWriteResult.ACCEPTED) break
                    }
                    when (writeResult) {
                        SinkWriteResult.ACCEPTED -> {
                            callback.done()
                            events.onEvent(SynthesisEvent.Completed(token, result.emittedSamples))
                            requestCapture.complete(result.emittedSamples)
                        }

                        SinkWriteResult.CANCELLED -> {
                            finishStoppedCallback(callback)
                            events.onEvent(SynthesisEvent.Cancelled(token, SynthesisStage.CALLBACK))
                            requestCapture.cancel(SynthesisStage.CALLBACK.name)
                        }

                        SinkWriteResult.OUTPUT_ERROR -> {
                            finishErrorCallback(callback, TextToSpeech.ERROR_OUTPUT)
                            events.onEvent(
                                SynthesisEvent.Failed(
                                    token,
                                    SynthesisStage.CALLBACK,
                                    "OutputRejectedError",
                                ),
                            )
                            requestCapture.fail(SynthesisStage.CALLBACK.name, "OutputRejectedError")
                        }
                    }
                }

                StreamingStopReason.CANCELLED -> {
                    finishStoppedCallback(callback)
                    events.onEvent(SynthesisEvent.Cancelled(token, SynthesisStage.GENERATION))
                    requestCapture.cancel(SynthesisStage.GENERATION.name)
                }

                StreamingStopReason.SINK_REJECTED -> {
                    if (isCancelled(token)) {
                        finishStoppedCallback(callback)
                        events.onEvent(SynthesisEvent.Cancelled(token, SynthesisStage.CALLBACK))
                        requestCapture.cancel(SynthesisStage.CALLBACK.name)
                    } else {
                        finishErrorCallback(callback, TextToSpeech.ERROR_OUTPUT)
                        events.onEvent(
                            SynthesisEvent.Failed(token, SynthesisStage.CALLBACK, "OutputRejectedError"),
                        )
                        requestCapture.fail(SynthesisStage.CALLBACK.name, "OutputRejectedError")
                    }
                }
            }
        } catch (error: Throwable) {
            events.onEvent(SynthesisEvent.Failed(token, stage, error.javaClass.name))
            requestCapture.fail(stage.name, error.javaClass.simpleName)
            Log.e(
                TAG,
                "Synthesis failed: chars=${text.length}, generation=$token, " +
                    "errorType=${error.javaClass.simpleName}",
            )
            if (!callback.hasFinished()) callback.error(TextToSpeech.ERROR_SYNTHESIS)
        }
    }

    override fun onStop() {
        requestGeneration.incrementAndGet()
        Log.i(TAG, "Synthesis stop requested")
    }

    private fun isCancelled(token: Long): Boolean = requestGeneration.get() != token

    private fun resolveLanguage(language: String?, settings: SettingsSnapshot): String? =
        RequestLanguageResolver.resolve(language, settings.languageMode)

    private fun reportSpeechRanges(
        callback: SynthesisCallback,
        originalText: String,
        totalFrames: Long,
        sampleRate: Int,
        settingsSnapshot: SettingsSnapshot,
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val finalTailFrames = FullBufferTailTrimmer.samplesForMilliseconds(
            PunctuationPolicy.tailMilliseconds(originalText, settingsSnapshot),
            sampleRate,
        ).toLong()
        runCatching {
            val isAndroidFileCallback = callback.javaClass.name == ANDROID_FILE_CALLBACK_CLASS
            SpeechRangePlanner.plan(originalText, totalFrames, finalTailFrames).forEach { range ->
                if (isAndroidFileCallback) {
                    // AOSP FileSynthesisCallback forwards its arguments directly
                    // to dispatchOnRangeStart(start, end, frame), despite the
                    // public SynthesisCallback order being frame, start, end.
                    // NeoReader uses synthesizeToFile, so compensate only at
                    // this known Android boundary.
                    callback.rangeStart(range.start, range.end, range.markerInFrames)
                } else {
                    callback.rangeStart(range.markerInFrames, range.start, range.end)
                }
            }
        }.onFailure { error ->
            Log.w(TAG, "Unable to publish speech range markers", error)
        }
    }

    private fun eventsFor(settings: SettingsSnapshot): SynthesisEvents =
        if (settings.diagnosticLevel == DiagnosticLevel.STANDARD) {
            logcatEvents
        } else {
            SynthesisEvents.NONE
        }

    private fun writeSamples(
        callback: SynthesisCallback,
        samples: FloatArray,
        cancellationToken: CancellationToken,
        requestCapture: DiagnosticRequestCapture,
        onFirstAudioWritten: (sampleCount: Int) -> Unit,
    ): SinkWriteResult {
        if (cancellationToken.isCancellationRequested()) return SinkWriteResult.CANCELLED
        if (samples.isEmpty()) return SinkWriteResult.ACCEPTED
        val maxBufferSize = callback.maxBufferSize
        if (maxBufferSize <= 0) return SinkWriteResult.OUTPUT_ERROR
        val pcm = floatToPcm16(samples)

        var offset = 0
        while (offset < pcm.size) {
            if (cancellationToken.isCancellationRequested()) return SinkWriteResult.CANCELLED
            val bytesToWrite = minOf(maxBufferSize, pcm.size - offset)
            when (callback.audioAvailable(pcm, offset, bytesToWrite)) {
                TextToSpeech.SUCCESS -> {
                    requestCapture.onPcmAccepted(pcm, offset, bytesToWrite)
                    onFirstAudioWritten(bytesToWrite / BYTES_PER_SAMPLE)
                    offset += bytesToWrite
                }
                TextToSpeech.STOPPED -> return SinkWriteResult.CANCELLED
                else -> return SinkWriteResult.OUTPUT_ERROR
            }
        }
        return SinkWriteResult.ACCEPTED
    }

    private fun finishStoppedCallback(callback: SynthesisCallback) {
        if (!callback.hasFinished()) callback.done()
    }

    private fun finishErrorCallback(callback: SynthesisCallback, errorCode: Int) {
        if (!callback.hasFinished()) callback.error(errorCode)
        if (!callback.hasFinished()) callback.done()
    }

    private fun mapSpeechRate(request: SynthesisRequest): Float {
        val androidRate = runCatching { request.speechRate }.getOrDefault(-1)
        if (androidRate <= 0) return DEFAULT_SPEED
        return (androidRate / ANDROID_NORMAL_RATE.toFloat()).coerceIn(MIN_SPEED, MAX_SPEED)
    }

    private fun floatToPcm16(samples: FloatArray): ByteArray {
        require(samples.size <= Int.MAX_VALUE / BYTES_PER_SAMPLE) {
            "PCM chunk is too large"
        }
        val bytes = ByteArray(samples.size * BYTES_PER_SAMPLE)
        samples.forEachIndexed { index, rawSample ->
            val finiteSample = if (rawSample.isFinite()) rawSample else 0f
            val pcmSample = (finiteSample.coerceIn(-1f, 1f) * PCM16_MAX).toInt()
            bytes[index * BYTES_PER_SAMPLE] = pcmSample.toByte()
            bytes[index * BYTES_PER_SAMPLE + 1] = (pcmSample shr 8).toByte()
        }
        return bytes
    }

    private companion object {
        const val TAG = "ReadingTts"
        const val CHANNEL_COUNT = 1
        const val BYTES_PER_SAMPLE = 2
        const val PCM16_MAX = 32_767
        const val ANDROID_NORMAL_RATE = 100
        const val DEFAULT_SPEED = 1.0f
        const val MIN_SPEED = 0.1f
        const val MAX_SPEED = 5.0f
        const val ANDROID_FILE_CALLBACK_CLASS = "android.speech.tts.FileSynthesisCallback"
    }

    private enum class SinkWriteResult {
        ACCEPTED,
        CANCELLED,
        OUTPUT_ERROR,
    }

}
