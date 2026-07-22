/*
 * SPDX-License-Identifier: Apache-2.0
 */
package dev.learningledger.readingtts.pipeline

import dev.learningledger.readingtts.contracts.SettingsSnapshot

/** Selects the maximum final-silence tail retained after synthesis. */
object PunctuationPolicy {
    /**
     * Returns the baseline tail for the last meaningful character in [text].
     * Whitespace, quotes, and closing delimiters after punctuation are ignored.
     */
    fun tailMilliseconds(
        text: String,
        settings: SettingsSnapshot = SettingsSnapshot(),
    ): Int {
        val last = text.lastOrNull { !isIgnoredTrailing(it) }
        return when (last) {
            ',' -> settings.commaPauseMilliseconds
            ':', ';' -> settings.colonSemicolonPauseMilliseconds
            '.', '…' -> settings.periodPauseMilliseconds
            '?', '!' -> settings.questionExclamationPauseMilliseconds
            else -> settings.fallbackPauseMilliseconds
        }
    }

    private fun isIgnoredTrailing(character: Char): Boolean =
        character.isWhitespace() || character in IGNORED_TRAILING_CHARACTERS

    private val IGNORED_TRAILING_CHARACTERS = setOf(
        '\'', '"', '‘', '’', '“', '”', '«', '»', '‹', '›',
        ')', ']', '}', '>',
    )
}
