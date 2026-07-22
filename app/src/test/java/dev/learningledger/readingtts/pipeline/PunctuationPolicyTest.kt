/*
 * SPDX-License-Identifier: Apache-2.0
 */
package dev.learningledger.readingtts.pipeline

import dev.learningledger.readingtts.contracts.SettingsSnapshot
import org.junit.Assert.assertEquals
import org.junit.Test

class PunctuationPolicyTest {
    @Test
    fun `maps every frozen punctuation class to its target tail`() {
        val cases = listOf(
            "," to 30,
            ":" to 120,
            ";" to 120,
            "." to 180,
            "…" to 180,
            "?" to 200,
            "!" to 200,
            "plain text" to 100,
            "" to 100,
        )

        cases.forEach { (text, expectedMilliseconds) ->
            assertEquals(
                "Unexpected tail for ${text.ifEmpty { "<empty>" }}",
                expectedMilliseconds,
                PunctuationPolicy.tailMilliseconds(text),
            )
        }
    }

    @Test
    fun `ignores trailing whitespace quotes and closing delimiters`() {
        val cases = listOf(
            "inciso,   \n\t" to 30,
            "inciso,\u2003" to 30,
            "frase.\"" to 180,
            "frase.\u201d\u2019" to 180,
            "pregunta?')]}»  " to 200,
            "apartado;\u201d} \n" to 120,
        )

        cases.forEach { (text, expectedMilliseconds) ->
            assertEquals(expectedMilliseconds, PunctuationPolicy.tailMilliseconds(text))
        }
    }

    @Test
    fun `uses the last meaningful character rather than earlier punctuation`() {
        assertEquals(100, PunctuationPolicy.tailMilliseconds("primero, luego palabras"))
        assertEquals(180, PunctuationPolicy.tailMilliseconds("pregunta? respuesta."))
        assertEquals(180, PunctuationPolicy.tailMilliseconds("elipsis ASCII..."))
    }

    @Test
    fun `uses one validated settings snapshot for every punctuation class`() {
        val settings = SettingsSnapshot(
            commaPauseMilliseconds = 11,
            colonSemicolonPauseMilliseconds = 22,
            periodPauseMilliseconds = 33,
            questionExclamationPauseMilliseconds = 44,
            fallbackPauseMilliseconds = 55,
        )

        assertEquals(11, PunctuationPolicy.tailMilliseconds("inciso,", settings))
        assertEquals(22, PunctuationPolicy.tailMilliseconds("cláusula;", settings))
        assertEquals(33, PunctuationPolicy.tailMilliseconds("oración.", settings))
        assertEquals(44, PunctuationPolicy.tailMilliseconds("pregunta?", settings))
        assertEquals(55, PunctuationPolicy.tailMilliseconds("sin signo", settings))
    }
}
