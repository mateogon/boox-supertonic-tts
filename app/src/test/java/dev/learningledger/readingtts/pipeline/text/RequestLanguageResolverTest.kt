/*
 * SPDX-License-Identifier: Apache-2.0
 */
package dev.learningledger.readingtts.pipeline.text

import dev.learningledger.readingtts.contracts.LanguageMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RequestLanguageResolverTest {
    @Test
    fun `follows canonical Spanish English and Portuguese`() {
        assertEquals("es", follow("es"))
        assertEquals("en", follow("en"))
        assertEquals("pt", follow("pt"))
    }

    @Test
    fun `normalizes requested ISO 639-2 aliases`() {
        assertEquals("es", follow("spa"))
        assertEquals("en", follow("eng"))
        assertEquals("pt", follow("por"))
    }

    @Test
    fun `normalizes compound Android locales case and spaces`() {
        assertEquals("es", follow("  ES-es  "))
        assertEquals("en", follow(" en_US "))
        assertEquals("pt", follow(" POR-br "))
    }

    @Test
    fun `returns null for absent empty and unsupported requests`() {
        assertNull(follow(null))
        assertNull(follow(""))
        assertNull(follow("   "))
        assertNull(follow("xx-ZZ"))
    }

    @Test
    fun `forced mode always resolves Spanish`() {
        listOf(null, "", "en", "por-BR", "unknown").forEach { request ->
            assertEquals(
                "es",
                RequestLanguageResolver.resolve(request, LanguageMode.FORCE_SPANISH),
            )
        }
    }

    @Test
    fun `English selection always resolves English`() {
        listOf(null, "", "es", "spa-CL", "unknown").forEach { request ->
            assertEquals(
                "en",
                RequestLanguageResolver.resolve(request, LanguageMode.FORCE_ENGLISH),
            )
        }
    }

    @Test
    fun `advertises the language selected in settings`() {
        val spanish = RequestLanguageResolver.advertisedLocale(LanguageMode.FORCE_SPANISH)
        val english = RequestLanguageResolver.advertisedLocale(LanguageMode.FORCE_ENGLISH)

        assertEquals("spa", spanish.isO3Language)
        assertEquals("ESP", spanish.isO3Country)
        assertEquals("eng", english.isO3Language)
        assertEquals("USA", english.isO3Country)
        assertEquals(
            "spa",
            RequestLanguageResolver.advertisedLocale(LanguageMode.FOLLOW_REQUEST).isO3Language,
        )
    }

    @Test
    fun `accepts every canonical Supertonic v1_13_4 language`() {
        val supported = listOf(
            "en", "ko", "ja", "ar", "bg", "cs", "da", "de", "el", "es", "et",
            "fi", "fr", "hi", "hr", "hu", "id", "it", "lt", "lv", "nl", "pl",
            "pt", "ro", "ru", "sk", "sl", "sv", "tr", "uk", "vi",
        )

        supported.forEach { language -> assertEquals(language, follow(language)) }
    }

    @Test
    fun `accepts bibliographic and legacy Android aliases`() {
        val aliases = mapOf(
            "cze" to "cs",
            "ger" to "de",
            "gre" to "el",
            "fre" to "fr",
            "in" to "id",
            "dut" to "nl",
            "rum" to "ro",
            "slo" to "sk",
        )

        aliases.forEach { (request, expected) -> assertEquals(expected, follow(request)) }
    }

    private fun follow(request: String?): String? =
        RequestLanguageResolver.resolve(request, LanguageMode.FOLLOW_REQUEST)
}
