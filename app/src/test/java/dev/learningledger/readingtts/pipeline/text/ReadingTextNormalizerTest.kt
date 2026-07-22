/*
 * SPDX-License-Identifier: Apache-2.0
 */
package dev.learningledger.readingtts.pipeline.text

import org.junit.Assert.assertEquals
import org.junit.Test

class ReadingTextNormalizerTest {
    @Test
    fun `trims edges and collapses Unicode layout whitespace`() {
        val input = " \t Lectura\u00a0\u2003con\u200bcontroles\r\ny saltos \u0000 "

        assertEquals(
            "Lectura con controles y saltos",
            ReadingTextNormalizer.normalize(input),
        )
    }

    @Test
    fun `single layout line break becomes a space`() {
        assertEquals(
            "una línea continúa aquí",
            ReadingTextNormalizer.normalize("una línea\ncontinúa aquí"),
        )
    }

    @Test
    fun `semantic paragraphs remain separated`() {
        val input = "Primer párrafo.\r\n  \r\nSegundo párrafo.\u2029Tercero."

        assertEquals(
            "Primer párrafo.\n\nSegundo párrafo.\n\nTercero.",
            ReadingTextNormalizer.normalize(input),
        )
    }

    @Test
    fun `soft hyphen is removed with and without a line break`() {
        assertEquals(
            "cooperar internacional",
            ReadingTextNormalizer.normalize("co\u00adoperar inter\u00ad\nnacional"),
        )
    }

    @Test
    fun `real line hyphenation joins letters`() {
        assertEquals(
            "internacional extraordinario accio\u0301ncolectiva",
            ReadingTextNormalizer.normalize(
                "inter-\nnacional extra‐\r\nordinario accio\u0301n-\ncolectiva",
            ),
        )
    }

    @Test
    fun `lexical and numeric hyphens are preserved`() {
        assertEquals(
            "teórico-práctico COVID-19 2025- 2026",
            ReadingTextNormalizer.normalize("teórico-práctico COVID-19 2025-\n2026"),
        )
    }

    @Test
    fun `hyphenation never joins across a paragraph`() {
        assertEquals(
            "inter-\n\nnacional",
            ReadingTextNormalizer.normalize("inter-\n\nnacional"),
        )
    }

    @Test
    fun `punctuation numbers accents and emoji are not rewritten`() {
        val input = "¿Costo: 1.234,50 €? Acción útil 😀."

        assertEquals(input, ReadingTextNormalizer.normalize(input))
    }

    @Test
    fun `normalization is idempotent`() {
        val once = ReadingTextNormalizer.normalize(
            "  Un texto inter-\nnacional.\n\n Otra sección\u00ad útil.  ",
        )

        assertEquals(once, ReadingTextNormalizer.normalize(once))
    }

    @Test
    fun `empty and layout-only input becomes empty`() {
        assertEquals("", ReadingTextNormalizer.normalize(""))
        assertEquals("", ReadingTextNormalizer.normalize(" \t\u200b\r\n "))
    }
}
