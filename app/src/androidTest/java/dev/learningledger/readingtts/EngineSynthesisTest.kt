/*
 * SPDX-License-Identifier: Apache-2.0
 */
package dev.learningledger.readingtts

import android.content.Context
import android.os.Build
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.io.File
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.sqrt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Proves the installed Android service can produce a non-empty WAV via Binder. */
@RunWith(AndroidJUnit4::class)
class EngineSynthesisTest {
    @Test
    fun reportsProgressRangesWithOriginalTextOffsetsDuringPlayback() {
        assertTrue("Range callbacks require Android 8+", Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
        val context = ApplicationProvider.getApplicationContext<Context>()
        val engine = createEngine(context, ENGINE_PACKAGE)
        val text = "Árboles, acción y memoria."
        val completed = CountDownLatch(1)
        val ranges = CopyOnWriteArrayList<ReportedRange>()
        val errorCode = AtomicInteger(NO_ERROR)

        try {
            engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) = Unit

                override fun onRangeStart(
                    utteranceId: String?,
                    start: Int,
                    end: Int,
                    frame: Int,
                ) {
                    ranges += ReportedRange(frame, start, end)
                }

                override fun onDone(id: String?) {
                    completed.countDown()
                }

                @Deprecated("Android invokes the error-code overload on supported versions")
                override fun onError(id: String?) {
                    errorCode.compareAndSet(NO_ERROR, TextToSpeech.ERROR)
                    completed.countDown()
                }

                override fun onError(id: String?, error: Int) {
                    errorCode.set(error)
                    completed.countDown()
                }
            })

            assertEquals(
                TextToSpeech.SUCCESS,
                engine.speak(text, TextToSpeech.QUEUE_FLUSH, Bundle.EMPTY, "$UTTERANCE_ID-ranges"),
            )
            assertTrue("TTS playback timed out", completed.await(120, TimeUnit.SECONDS))
            assertEquals("Android TTS reported an error", NO_ERROR, errorCode.get())
            assertEquals(
                listOf("Árboles", "acción", "y", "memoria"),
                ranges.map { text.substring(it.start, it.end) },
            )
            assertEquals(0, ranges.first().frame)
            assertTrue(ranges.zipWithNext().all { (left, right) -> left.frame <= right.frame })
        } finally {
            engine.shutdown()
        }
    }

    @Test
    fun reportsProgressRangesWithOriginalTextOffsetsThroughAndroidFileCallback() {
        assertTrue("Range callbacks require Android 8+", Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
        val context = ApplicationProvider.getApplicationContext<Context>()
        val engine = createEngine(context, ENGINE_PACKAGE)
        val text = "Árboles, acción y memoria."
        val output = File(context.cacheDir, "reading-tts-ranges.wav")
        val completed = CountDownLatch(1)
        val ranges = CopyOnWriteArrayList<ReportedRange>()
        val errorCode = AtomicInteger(NO_ERROR)

        try {
            engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) = Unit

                override fun onRangeStart(
                    utteranceId: String?,
                    start: Int,
                    end: Int,
                    frame: Int,
                ) {
                    ranges += ReportedRange(frame, start, end)
                }

                override fun onDone(id: String?) {
                    completed.countDown()
                }

                @Deprecated("Android invokes the error-code overload on supported versions")
                override fun onError(id: String?) {
                    errorCode.compareAndSet(NO_ERROR, TextToSpeech.ERROR)
                    completed.countDown()
                }

                override fun onError(id: String?, error: Int) {
                    errorCode.set(error)
                    completed.countDown()
                }
            })

            output.delete()
            assertEquals(
                TextToSpeech.SUCCESS,
                engine.synthesizeToFile(text, Bundle.EMPTY, output, "$UTTERANCE_ID-ranges-file"),
            )
            assertTrue("TTS file synthesis timed out", completed.await(120, TimeUnit.SECONDS))
            assertEquals("Android TTS reported an error", NO_ERROR, errorCode.get())
            assertEquals(
                listOf("Árboles", "acción", "y", "memoria"),
                ranges.map { text.substring(it.start, it.end) },
            )
            assertEquals(0, ranges.first().frame)
            assertTrue(ranges.zipWithNext().all { (left, right) -> left.frame <= right.frame })
        } finally {
            engine.shutdown()
        }
    }

    @Test
    fun synthesizesSpanishToFileThroughAndroidTts() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val engine = createEngine(context, ENGINE_PACKAGE)

        try {
            val cases = listOf(
                ProbeCase(
                    fileName = "reading-tts-comma.wav",
                    text = "Esta primera prueba termina con una coma,",
                    expectedTailSamples = 1_323,
                ),
                ProbeCase(
                    fileName = "reading-tts-period.wav",
                    text = "La segunda prueba termina con claridad.",
                    expectedTailSamples = 7_938,
                ),
            )

            cases.forEachIndexed { index, probe ->
                val output = synthesizeToFile(
                    engine = engine,
                    output = File(context.cacheDir, probe.fileName),
                    text = probe.text,
                    utteranceId = "$UTTERANCE_ID-$index",
                )
                val actualTail = trailingSilentSamples(output)
                assertTrue(
                    "Unexpected final tail for ${probe.fileName}: " +
                        "expected ${probe.expectedTailSamples}±$PCM_QUANTIZATION_TOLERANCE, " +
                        "got $actualTail",
                    abs(actualTail - probe.expectedTailSamples) <= PCM_QUANTIZATION_TOLERANCE,
                )
            }
        } finally {
            engine.shutdown()
        }
    }

    @Test
    fun streamingContractMatchesAcceptedBaselineForFrozenParagraph() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val newEngine = createEngine(context, ENGINE_PACKAGE)
        val baselineEngine = createEngine(context, BASELINE_ENGINE_PACKAGE)

        try {
            val text =
                "Los sistemas complejos tienen demoras, y por eso sus efectos no siempre son inmediatos."
            val newRuns = mutableListOf<WavMetrics>()
            val baselineRuns = mutableListOf<WavMetrics>()

            repeat(PARITY_RUNS) { index ->
                newRuns += wavMetrics(
                    synthesizeToFile(
                        engine = newEngine,
                        output = File(context.cacheDir, "reading-tts-ab-new-$index.wav"),
                        text = text,
                        utteranceId = "$UTTERANCE_ID-new-$index",
                    ),
                )
                baselineRuns += wavMetrics(
                    synthesizeToFile(
                        engine = baselineEngine,
                        output = File(context.cacheDir, "reading-tts-ab-baseline-$index.wav"),
                        text = text,
                        utteranceId = "$UTTERANCE_ID-baseline-$index",
                    ),
                )
            }

            (newRuns + baselineRuns).forEach { metrics ->
                assertEquals(EXPECTED_SAMPLE_RATE, metrics.sampleRate)
                assertEquals(1, metrics.channelCount)
                assertEquals(16, metrics.bitsPerSample)
                assertTrue("Expected non-empty PCM", metrics.frames > 0)
                assertTrue(metrics.voicedFrames > 0)
                assertTrue(
                    "Period tail was inflated: ${metrics.trailingSilentSamples}",
                    metrics.trailingSilentSamples <=
                        EXPECTED_PERIOD_TAIL_SAMPLES + PCM_QUANTIZATION_TOLERANCE,
                )
                assertTrue("Expected finite, non-zero RMS", metrics.rms.isFinite() && metrics.rms > 0.0)
                assertTrue("Normalized RMS exceeded PCM range: ${metrics.rms}", metrics.rms <= 1.0)
                assertEquals("PCM clipping detected", 0, metrics.clippedSamples)
            }

            assertDistributionsComparable(
                label = "voiced duration",
                baseline = baselineRuns.map { it.voicedFrames.toDouble() },
                actual = newRuns.map { it.voicedFrames.toDouble() },
                tolerance = DURATION_RELATIVE_TOLERANCE,
            )
            assertDistributionsComparable(
                label = "RMS",
                baseline = baselineRuns.map { it.rms },
                actual = newRuns.map { it.rms },
                tolerance = RMS_RELATIVE_TOLERANCE,
            )
            assertDistributionsComparable(
                label = "period tail",
                baseline = baselineRuns.map { it.trailingSilentSamples.toDouble() },
                actual = newRuns.map { it.trailingSilentSamples.toDouble() },
                tolerance = TAIL_RELATIVE_TOLERANCE,
            )

            // Supertonic generation is stochastic even with the same model and
            // GenerationConfig. The direct probe above remains the strict proof
            // of the 30/180 ms cap. This A/B instead compares the mean and median
            // of several runs because a generated waveform cannot retain silence
            // the model did not produce. The per-run upper bound still prevents
            // the engine from inflating the configured final tail.
            println("new parity runs=$newRuns")
            println("baseline parity runs=$baselineRuns")
        } finally {
            newEngine.shutdown()
            baselineEngine.shutdown()
        }
    }

    private fun createEngine(context: Context, packageName: String): TextToSpeech {
        val initialized = CountDownLatch(1)
        val initStatus = AtomicInteger(Int.MIN_VALUE)
        val engine = TextToSpeech(
            context,
            { status ->
                initStatus.set(status)
                initialized.countDown()
            },
            packageName,
        )
        assertTrue(
            "TTS engine initialization timed out: $packageName",
            initialized.await(90, TimeUnit.SECONDS),
        )
        assertEquals("TTS engine initialization failed: $packageName", TextToSpeech.SUCCESS, initStatus.get())
        assertTrue(engine.setLanguage(Locale("es", "ES")) >= TextToSpeech.LANG_AVAILABLE)
        return engine
    }

    private fun synthesizeToFile(
        engine: TextToSpeech,
        output: File,
        text: String,
        utteranceId: String,
    ): File {
        output.delete()
        val completed = CountDownLatch(1)
        val errorCode = AtomicInteger(NO_ERROR)

        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) = Unit

            override fun onDone(id: String?) {
                completed.countDown()
            }

            @Deprecated("Android invokes the error-code overload on supported versions")
            override fun onError(id: String?) {
                errorCode.compareAndSet(NO_ERROR, TextToSpeech.ERROR)
                completed.countDown()
            }

            override fun onError(id: String?, error: Int) {
                errorCode.set(error)
                completed.countDown()
            }
        })

        assertEquals(
            TextToSpeech.SUCCESS,
            engine.synthesizeToFile(text, Bundle.EMPTY, output, utteranceId),
        )
        assertTrue("TTS synthesis timed out", completed.await(120, TimeUnit.SECONDS))
        assertEquals("Android TTS reported an error", NO_ERROR, errorCode.get())
        assertTrue("Expected a WAV header and non-empty PCM", output.length() > WAV_HEADER_BYTES)
        return output
    }

    private fun trailingSilentSamples(wav: File): Int {
        val bytes = wav.readBytes()
        val (chunkData, chunkSize) = wavDataChunk(bytes)
        require(chunkSize % BYTES_PER_SAMPLE == 0)
        var offset = chunkData + chunkSize - BYTES_PER_SAMPLE
        var trailingSamples = 0
        while (offset >= chunkData) {
            val sample = littleEndianShort(bytes, offset)
            if (abs(sample) >= PCM_SILENCE_THRESHOLD) break
            trailingSamples += 1
            offset -= BYTES_PER_SAMPLE
        }
        return trailingSamples
    }

    private fun wavMetrics(wav: File): WavMetrics {
        val bytes = wav.readBytes()
        val format = wavFormat(bytes)
        val (chunkData, chunkSize) = wavDataChunk(bytes)
        require(format.bitsPerSample == 16)
        require(chunkSize % BYTES_PER_SAMPLE == 0)

        var offset = chunkData
        var sumSquares = 0.0
        var clippedSamples = 0
        while (offset < chunkData + chunkSize) {
            val sample = littleEndianShort(bytes, offset)
            sumSquares += sample.toDouble() * sample
            if (abs(sample) >= PCM_CLIP_THRESHOLD) clippedSamples += 1
            offset += BYTES_PER_SAMPLE
        }
        val frameCount = chunkSize / BYTES_PER_SAMPLE
        val trailing = trailingSilentSamples(wav)
        return WavMetrics(
            sampleRate = format.sampleRate,
            channelCount = format.channelCount,
            bitsPerSample = format.bitsPerSample,
            frames = frameCount,
            trailingSilentSamples = trailing,
            rms = sqrt(sumSquares / frameCount) / PCM16_SCALE,
            clippedSamples = clippedSamples,
        )
    }

    private fun wavFormat(bytes: ByteArray): WavFormat {
        require(bytes.copyOfRange(0, 4).decodeToString() == "RIFF")
        require(bytes.copyOfRange(8, 12).decodeToString() == "WAVE")

        var chunkOffset = 12
        while (chunkOffset + 8 <= bytes.size) {
            val chunkName = bytes.copyOfRange(chunkOffset, chunkOffset + 4).decodeToString()
            val chunkSize = littleEndianInt(bytes, chunkOffset + 4)
            val chunkData = chunkOffset + 8
            if (chunkName == "fmt ") {
                require(chunkSize >= 16 && chunkData + chunkSize <= bytes.size)
                return WavFormat(
                    channelCount = littleEndianShort(bytes, chunkData + 2),
                    sampleRate = littleEndianInt(bytes, chunkData + 4),
                    bitsPerSample = littleEndianShort(bytes, chunkData + 14),
                )
            }
            require(chunkSize >= 0)
            chunkOffset = chunkData + chunkSize + (chunkSize and 1)
        }
        error("WAV fmt chunk not found")
    }

    private fun wavDataChunk(bytes: ByteArray): Pair<Int, Int> {
        require(bytes.copyOfRange(0, 4).decodeToString() == "RIFF")
        require(bytes.copyOfRange(8, 12).decodeToString() == "WAVE")

        var chunkOffset = 12
        while (chunkOffset + 8 <= bytes.size) {
            val chunkName = bytes.copyOfRange(chunkOffset, chunkOffset + 4).decodeToString()
            val chunkSize = littleEndianInt(bytes, chunkOffset + 4)
            val chunkData = chunkOffset + 8
            if (chunkName == "data") {
                require(chunkSize >= 0 && chunkData + chunkSize <= bytes.size)
                return chunkData to chunkSize
            }
            require(chunkSize >= 0)
            chunkOffset = chunkData + chunkSize + (chunkSize and 1)
        }
        error("WAV data chunk not found")
    }

    private fun littleEndianInt(bytes: ByteArray, offset: Int): Int =
        (bytes[offset].toInt() and 0xff) or
            ((bytes[offset + 1].toInt() and 0xff) shl 8) or
            ((bytes[offset + 2].toInt() and 0xff) shl 16) or
            ((bytes[offset + 3].toInt() and 0xff) shl 24)

    private fun littleEndianShort(bytes: ByteArray, offset: Int): Int =
        (((bytes[offset + 1].toInt() and 0xff) shl 8) or
            (bytes[offset].toInt() and 0xff)).toShort().toInt()

    private fun assertRelativeDifference(
        label: String,
        expected: Double,
        actual: Double,
        tolerance: Double,
    ) {
        require(expected > 0.0)
        val difference = abs(actual - expected) / expected
        assertTrue(
            "$label differs by ${difference * 100.0}%: baseline=$expected, new=$actual",
            difference <= tolerance,
        )
    }

    private fun assertDistributionsComparable(
        label: String,
        baseline: List<Double>,
        actual: List<Double>,
        tolerance: Double,
    ) {
        require(baseline.isNotEmpty() && baseline.size == actual.size)
        require(baseline.all { it.isFinite() && it > 0.0 })
        require(actual.all { it.isFinite() && it > 0.0 })

        assertRelativeDifference(
            label = "$label mean",
            expected = baseline.average(),
            actual = actual.average(),
            tolerance = tolerance,
        )
        assertRelativeDifference(
            label = "$label median",
            expected = baseline.median(),
            actual = actual.median(),
            // With three expensive on-device samples, the median is one run and
            // therefore noisier than the mean. Keep the mean gate strict while
            // allowing modest sampling jitter in this second distribution check.
            tolerance = tolerance * MEDIAN_TOLERANCE_MULTIPLIER,
        )
    }

    private fun List<Double>.median(): Double {
        require(isNotEmpty())
        val sorted = sorted()
        val middle = sorted.size / 2
        return if (sorted.size % 2 == 1) {
            sorted[middle]
        } else {
            (sorted[middle - 1] + sorted[middle]) / 2.0
        }
    }

    private data class ProbeCase(
        val fileName: String,
        val text: String,
        val expectedTailSamples: Int,
    )

    private data class WavFormat(
        val channelCount: Int,
        val sampleRate: Int,
        val bitsPerSample: Int,
    )

    private data class WavMetrics(
        val sampleRate: Int,
        val channelCount: Int,
        val bitsPerSample: Int,
        val frames: Int,
        val trailingSilentSamples: Int,
        val rms: Double,
        val clippedSamples: Int,
    ) {
        val voicedFrames: Int = frames - trailingSilentSamples
    }

    private data class ReportedRange(
        val frame: Int,
        val start: Int,
        val end: Int,
    )

    private companion object {
        const val ENGINE_PACKAGE = "dev.learningledger.readingtts"
        const val BASELINE_ENGINE_PACKAGE = "com.k2fsa.sherpa.onnx.tts.engine"
        const val UTTERANCE_ID = "reading-tts-instrumented-probe"
        const val NO_ERROR = Int.MIN_VALUE
        const val WAV_HEADER_BYTES = 44L
        const val BYTES_PER_SAMPLE = 2
        const val PCM_SILENCE_THRESHOLD = 98
        // 0.003 * 32767 is 98.301. Treat magnitude 98 as the PCM boundary so
        // near-threshold voiced samples do not inflate the measured tail.
        // Unit tests prove the exact float-domain pad length.
        const val PCM_QUANTIZATION_TOLERANCE = 2
        const val PCM_CLIP_THRESHOLD = 32_766
        const val PCM16_SCALE = 32_768.0
        const val EXPECTED_SAMPLE_RATE = 44_100
        const val EXPECTED_PERIOD_TAIL_SAMPLES = 7_938
        const val PARITY_RUNS = 3
        // Same text, model and settings should keep voiced duration within 5%;
        // exceeding it indicates pacing or truncation drift rather than random phase.
        const val DURATION_RELATIVE_TOLERANCE = 0.05
        // Waveform phase/prosody changes RMS more than duration; 15% still catches
        // a material gain or normalization change while accepting stochastic runs.
        const val RMS_RELATIVE_TOLERANCE = 0.15
        // 5% is about 9 ms at the 180 ms period cap: wide enough for stochastic
        // waveform/threshold jitter, but narrow enough to catch a punctuation
        // policy regression toward the 100 ms fallback or a materially clipped tail.
        const val TAIL_RELATIVE_TOLERANCE = 0.05
        const val MEDIAN_TOLERANCE_MULTIPLIER = 1.5
    }
}
