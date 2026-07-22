/*
 * SPDX-License-Identifier: Apache-2.0
 */
package dev.learningledger.readingtts.pipeline.text

import dev.learningledger.readingtts.contracts.LanguageMode
import java.util.Locale

/** Resolves Android language codes to canonical Supertonic language codes. */
object RequestLanguageResolver {
    fun isSupportedCanonical(language: String): Boolean =
        language in CANONICAL_LANGUAGES

    /**
     * Returns a supported lowercase ISO 639-1 code, or null when
     * [LanguageMode.FOLLOW_REQUEST] receives an unsupported/absent language.
     * No content-based language detection is performed.
     */
    fun resolve(requestLanguage: String?, mode: LanguageMode): String? {
        when (mode) {
            LanguageMode.FORCE_SPANISH -> return SPANISH
            LanguageMode.FORCE_ENGLISH -> return ENGLISH
            LanguageMode.FOLLOW_REQUEST -> Unit
        }

        val language = requestLanguage
            ?.trim()
            ?.substringBefore('-')
            ?.substringBefore('_')
            ?.trim()
            ?.lowercase(Locale.ROOT)
            ?.takeIf(String::isNotEmpty)
            ?: return null

        return ALIASES[language]
    }

    /** Locale reported to Android and used by the settings preview. */
    fun advertisedLocale(mode: LanguageMode): Locale = when (mode) {
        LanguageMode.FORCE_ENGLISH -> Locale.US
        LanguageMode.FORCE_SPANISH, LanguageMode.FOLLOW_REQUEST -> SPANISH_LOCALE
    }

    private const val ENGLISH = "en"
    private const val SPANISH = "es"
    private val SPANISH_LOCALE = Locale("es", "ES")

    private val CANONICAL_LANGUAGES = setOf(
        "en", "ko", "ja", "ar", "bg", "cs", "da", "de", "el", "es", "et",
        "fi", "fr", "hi", "hr", "hu", "id", "it", "lt", "lv", "nl", "pl",
        "pt", "ro", "ru", "sk", "sl", "sv", "tr", "uk", "vi",
    )

    /** Supertonic v1.13.4 language list plus ISO 639-2/Android aliases. */
    private val ALIASES = buildMap {
        alias("en", "eng")
        alias("ko", "kor")
        alias("ja", "jpn")
        alias("ar", "ara")
        alias("bg", "bul")
        alias("cs", "ces", "cze")
        alias("da", "dan")
        alias("de", "deu", "ger")
        alias("el", "ell", "gre")
        alias("es", "spa")
        alias("et", "est")
        alias("fi", "fin")
        alias("fr", "fra", "fre")
        alias("hi", "hin")
        alias("hr", "hrv")
        alias("hu", "hun")
        alias("id", "ind", "in")
        alias("it", "ita")
        alias("lt", "lit")
        alias("lv", "lav")
        alias("nl", "nld", "dut")
        alias("pl", "pol")
        alias("pt", "por")
        alias("ro", "ron", "rum")
        alias("ru", "rus")
        alias("sk", "slk", "slo")
        alias("sl", "slv")
        alias("sv", "swe")
        alias("tr", "tur")
        alias("uk", "ukr")
        alias("vi", "vie")
    }

    private fun MutableMap<String, String>.alias(
        canonical: String,
        vararg alternatives: String,
    ) {
        put(canonical, canonical)
        alternatives.forEach { alternative -> put(alternative, canonical) }
    }
}
