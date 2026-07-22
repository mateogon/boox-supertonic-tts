/*
 * SPDX-License-Identifier: Apache-2.0
 */
package dev.learningledger.readingtts.pipeline

import kotlin.math.roundToLong

/** A UTF-16 text range expected to begin at [markerInFrames] in the delivered PCM. */
data class SpeechRange(
    val markerInFrames: Int,
    val start: Int,
    val end: Int,
)

/**
 * Produces deterministic Android TTS progress markers when the model exposes no
 * word alignments. Markers are estimates: letters carry speech weight while
 * punctuation between words carries pause weight. Source offsets always refer
 * to the original Android request, never to normalized synthesis text.
 */
object SpeechRangePlanner {
    fun plan(
        originalText: String,
        totalFrames: Long,
        finalTailFrames: Long = 0L,
    ): List<SpeechRange> {
        require(totalFrames >= 0L) { "totalFrames must be non-negative" }
        require(finalTailFrames >= 0L) { "finalTailFrames must be non-negative" }
        if (totalFrames == 0L || originalText.isBlank()) return emptyList()

        val words = WORD.findAll(originalText).toList()
        if (words.isEmpty()) return emptyList()

        val speechFrames = (totalFrames - finalTailFrames)
            .coerceAtLeast(1L)
            .coerceAtMost(Int.MAX_VALUE.toLong())
        val firstStart = words.first().range.first
        val totalWeight = weight(originalText, firstStart, originalText.length)
            .coerceAtLeast(MINIMUM_WEIGHT)
        var previousFrame = 0L

        return words.map { word ->
            val elapsedWeight = weight(originalText, firstStart, word.range.first)
            val estimatedFrame = ((speechFrames - 1L) * elapsedWeight / totalWeight)
                .roundToLong()
                .coerceIn(previousFrame, speechFrames - 1L)
            previousFrame = estimatedFrame
            SpeechRange(
                markerInFrames = estimatedFrame.toInt(),
                start = word.range.first,
                end = word.range.last + 1,
            )
        }
    }

    private fun weight(text: String, start: Int, end: Int): Double {
        var total = 0.0
        var offset = start
        while (offset < end) {
            val codePoint = text.codePointAt(offset)
            total += when {
                Character.isLetterOrDigit(codePoint) -> LETTER_WEIGHT
                Character.getType(codePoint) == Character.NON_SPACING_MARK.toInt() -> LETTER_WEIGHT
                Character.isWhitespace(codePoint) -> WHITESPACE_WEIGHT
                codePoint == '.'.code || codePoint == '!'.code || codePoint == '?'.code ->
                    SENTENCE_PUNCTUATION_WEIGHT
                codePoint == ','.code || codePoint == ';'.code || codePoint == ':'.code ->
                    CLAUSE_PUNCTUATION_WEIGHT
                codePoint == '—'.code || codePoint == '–'.code -> DASH_WEIGHT
                else -> OTHER_WEIGHT
            }
            offset += Character.charCount(codePoint)
        }
        return total
    }

    private val WORD = Regex("[\\p{L}\\p{M}\\p{N}]+(?:[’'][\\p{L}\\p{M}\\p{N}]+)*")
    private const val LETTER_WEIGHT = 1.0
    private const val WHITESPACE_WEIGHT = 0.25
    private const val CLAUSE_PUNCTUATION_WEIGHT = 2.0
    private const val SENTENCE_PUNCTUATION_WEIGHT = 3.0
    private const val DASH_WEIGHT = 1.5
    private const val OTHER_WEIGHT = 0.5
    private const val MINIMUM_WEIGHT = 1.0
}
