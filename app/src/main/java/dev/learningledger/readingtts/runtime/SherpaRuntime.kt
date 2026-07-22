/*
 * Runtime configuration adapted from k2-fsa/sherpa-onnx
 * android/SherpaOnnxTtsEngine v1.13.4.
 * SPDX-License-Identifier: Apache-2.0
 */
package dev.learningledger.readingtts.runtime

import android.content.res.AssetManager
import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsSupertonicModelConfig
import dev.learningledger.readingtts.contracts.AudioChunkSink
import dev.learningledger.readingtts.contracts.CancellationToken
import dev.learningledger.readingtts.contracts.StreamingStopReason
import dev.learningledger.readingtts.contracts.StreamingSynthesisResult

data class RuntimeInfo(
    val sampleRate: Int,
    val modelIdentity: String,
)

data class GeneratedSamples(
    val samples: FloatArray,
    val sampleRate: Int,
)

/**
 * Sole owner of the native [OfflineTts] instance.
 *
 * Initialization, generation, and release share one monitor. This deliberately
 * serializes inference and prevents close from racing a native call.
 */
class SherpaRuntime(
    private val assetManager: AssetManager,
    private val modelDirectory: String = MODEL_DIRECTORY,
) : TtsRuntime {
    private val monitor = Any()
    private var offlineTts: OfflineTts? = null
    private var loadedInfo: RuntimeInfo? = null

    override fun ensureLoaded(): RuntimeInfo = synchronized(monitor) {
        ensureLoadedLocked()
    }

    override fun generateFull(
        text: String,
        settings: GenerationSettings,
    ): GeneratedSamples = synchronized(monitor) {
        val runtime = ensureLoadedLocked()
        if (text.isBlank()) {
            return@synchronized GeneratedSamples(FloatArray(0), runtime.sampleRate)
        }

        val generated = checkNotNull(offlineTts).generateWithConfig(
            text = text,
            config = GenerationConfig(
                silenceScale = settings.silenceScale,
                speed = settings.speed,
                sid = settings.sid,
                numSteps = settings.numSteps,
                extra = settings.extra.toMap(),
            ),
        )
        require(generated.sampleRate > 0) { "Sherpa returned an invalid sample rate" }
        check(generated.sampleRate == runtime.sampleRate) {
            "Sherpa sample rate changed during generation: " +
                "${runtime.sampleRate} -> ${generated.sampleRate}"
        }
        GeneratedSamples(generated.samples, generated.sampleRate)
    }

    override fun generateStreaming(
        text: String,
        settings: GenerationSettings,
        cancellationToken: CancellationToken,
        sink: AudioChunkSink,
    ): StreamingSynthesisResult = synchronized(monitor) {
        val runtime = ensureLoadedLocked()
        val callbackState = StreamingCallbackState(cancellationToken, sink)

        if (!callbackState.shouldStart()) {
            return@synchronized callbackState.result(runtime.sampleRate)
        }
        if (text.isBlank()) {
            return@synchronized callbackState.result(runtime.sampleRate)
        }

        val generated = checkNotNull(offlineTts).generateWithConfigAndCallback(
            text = text,
            config = settings.toNativeConfig(),
            callback = callbackState::onNativeSamples,
        )
        require(generated.sampleRate > 0) { "Sherpa returned an invalid sample rate" }
        check(generated.sampleRate == runtime.sampleRate) {
            "Sherpa sample rate changed during generation: " +
                "${runtime.sampleRate} -> ${generated.sampleRate}"
        }
        callbackState.result(generated.sampleRate)
    }

    override fun close() {
        synchronized(monitor) {
            val current = offlineTts
            offlineTts = null
            loadedInfo = null
            // Release under the lifecycle monitor. Releasing later would allow
            // ensureLoaded() to create a second model while this one still lives.
            current?.release()
        }
    }

    private fun ensureLoadedLocked(): RuntimeInfo {
        loadedInfo?.let { return it }

        val created = OfflineTts(
            assetManager = assetManager,
            config = createOfflineConfig(),
        )
        val sampleRate = try {
            created.sampleRate()
        } catch (failure: Throwable) {
            runCatching { created.release() }
                .exceptionOrNull()
                ?.let(failure::addSuppressed)
            throw failure
        }
        if (sampleRate <= 0) {
            created.release()
            throw IllegalStateException("Sherpa reported invalid sample rate: $sampleRate")
        }
        val info = RuntimeInfo(sampleRate, modelDirectory)
        offlineTts = created
        loadedInfo = info
        return info
    }

    private fun createOfflineConfig(): OfflineTtsConfig = OfflineTtsConfig(
        model = OfflineTtsModelConfig(
            supertonic = OfflineTtsSupertonicModelConfig(
                durationPredictor = "$modelDirectory/duration_predictor.int8.onnx",
                textEncoder = "$modelDirectory/text_encoder.int8.onnx",
                vectorEstimator = "$modelDirectory/vector_estimator.int8.onnx",
                vocoder = "$modelDirectory/vocoder.int8.onnx",
                ttsJson = "$modelDirectory/tts.json",
                unicodeIndexer = "$modelDirectory/unicode_indexer.bin",
                voiceStyle = "$modelDirectory/voice.bin",
            ),
            numThreads = THREAD_COUNT,
            debug = false,
            provider = "cpu",
        ),
        maxNumSentences = 1,
        silenceScale = DEFAULT_SILENCE_SCALE,
    )

    companion object {
        const val MODEL_DIRECTORY = "sherpa-onnx-supertonic-3-tts-int8-2026-05-11"
        const val THREAD_COUNT = 2
        const val EXPECTED_SAMPLE_RATE = 44_100
        private const val DEFAULT_SILENCE_SCALE = 0.2f
    }
}

private fun GenerationSettings.toNativeConfig(): GenerationConfig = GenerationConfig(
    silenceScale = silenceScale,
    speed = speed,
    sid = sid,
    numSteps = numSteps,
    extra = extra.toMap(),
)

/**
 * Pure callback state machine kept beside the runtime owner.
 *
 * It never retains a native sample array. Counters describe chunks offered to
 * the sink, including a final chunk the sink rejects.
 */
internal class StreamingCallbackState(
    private val cancellationToken: CancellationToken,
    private val sink: AudioChunkSink,
    initialCallbackChunks: Int = 0,
    initialCallbackSamples: Long = 0L,
) {
    private var callbackChunks = initialCallbackChunks.coerceAtLeast(0)
    private var callbackSamples = initialCallbackSamples.coerceAtLeast(0L)
    private var stopReason: StreamingStopReason? = null

    @Synchronized
    fun shouldStart(): Boolean {
        if (stopReason != null) return false
        if (cancellationToken.isCancellationRequested()) {
            stopReason = StreamingStopReason.CANCELLED
            return false
        }
        return true
    }

    /** Returns the native callback convention: 1 continues and 0 stops. */
    @Synchronized
    fun onNativeSamples(samples: FloatArray): Int {
        if (stopReason != null) return NATIVE_STOP
        if (cancellationToken.isCancellationRequested()) {
            stopReason = StreamingStopReason.CANCELLED
            return NATIVE_STOP
        }

        callbackChunks = saturatingIncrement(callbackChunks)
        callbackSamples = saturatingAdd(callbackSamples, samples.size)
        val accepted = sink.onSamples(samples)

        // Cancellation wins if it races a rejecting sink. This preserves the
        // caller's explicit stop cause while still returning 0 to native code.
        if (cancellationToken.isCancellationRequested()) {
            stopReason = StreamingStopReason.CANCELLED
            return NATIVE_STOP
        }
        if (!accepted) {
            stopReason = StreamingStopReason.SINK_REJECTED
            return NATIVE_STOP
        }
        return NATIVE_CONTINUE
    }

    @Synchronized
    fun result(sampleRate: Int): StreamingSynthesisResult {
        require(sampleRate > 0) { "sampleRate must be positive" }
        val finalReason = stopReason ?: if (cancellationToken.isCancellationRequested()) {
            StreamingStopReason.CANCELLED
        } else {
            StreamingStopReason.COMPLETED
        }
        stopReason = finalReason
        return StreamingSynthesisResult(
            sampleRate = sampleRate,
            callbackChunks = callbackChunks,
            callbackSamples = callbackSamples,
            stopReason = finalReason,
        )
    }

    private fun saturatingIncrement(value: Int): Int =
        if (value == Int.MAX_VALUE) Int.MAX_VALUE else value + 1

    private fun saturatingAdd(value: Long, additionalSamples: Int): Long {
        val additional = additionalSamples.toLong()
        return if (value > Long.MAX_VALUE - additional) Long.MAX_VALUE else value + additional
    }

    private companion object {
        const val NATIVE_STOP = 0
        const val NATIVE_CONTINUE = 1
    }
}
