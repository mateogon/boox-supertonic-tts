/*
 * SPDX-License-Identifier: Apache-2.0
 */
package dev.learningledger.readingtts.runtime

import dev.learningledger.readingtts.contracts.AudioChunkSink
import dev.learningledger.readingtts.contracts.CancellationToken
import dev.learningledger.readingtts.contracts.StreamingSynthesisResult

/** Frozen Wave 3 boundary around the single native Sherpa model instance. */
interface TtsRuntime : AutoCloseable {
    fun ensureLoaded(): RuntimeInfo

    fun generateFull(
        text: String,
        settings: GenerationSettings = GenerationSettings(),
    ): GeneratedSamples

    fun generateStreaming(
        text: String,
        settings: GenerationSettings = GenerationSettings(),
        cancellationToken: CancellationToken = CancellationToken.NONE,
        sink: AudioChunkSink,
    ): StreamingSynthesisResult
}
