/*
 * SPDX-License-Identifier: Apache-2.0
 */
package dev.learningledger.readingtts.pipeline.text

/** Conservatively removes ebook layout artifacts without rewriting content. */
object ReadingTextNormalizer {
    fun normalize(text: String): String {
        if (text.isEmpty()) return ""

        val layoutNormalized = StringBuilder(text.length)
        var offset = 0
        while (offset < text.length) {
            val codePoint = Character.codePointAt(text, offset)
            val width = Character.charCount(codePoint)

            if (codePoint in LINE_HYPHENS) {
                val joinAt = hyphenatedWordContinuation(text, offset, width)
                if (joinAt != null) {
                    offset = joinAt
                    continue
                }
                if (codePoint == SOFT_HYPHEN) {
                    offset += width
                    continue
                }
            }

            when {
                codePoint == CARRIAGE_RETURN -> {
                    layoutNormalized.append('\n')
                    offset += width
                    if (offset < text.length &&
                        Character.codePointAt(text, offset) == LINE_FEED
                    ) {
                        offset += Character.charCount(LINE_FEED)
                    }
                }
                codePoint == LINE_FEED || codePoint == LINE_SEPARATOR -> {
                    layoutNormalized.append('\n')
                    offset += width
                }
                codePoint == PARAGRAPH_SEPARATOR -> {
                    layoutNormalized.append("\n\n")
                    offset += width
                }
                isLayoutWhitespace(codePoint) -> {
                    layoutNormalized.append(' ')
                    offset += width
                }
                else -> {
                    layoutNormalized.appendCodePoint(codePoint)
                    offset += width
                }
            }
        }

        return PARAGRAPH_BREAK.split(layoutNormalized.toString())
            .map { paragraph -> INLINE_LAYOUT.replace(paragraph, " ").trim() }
            .filter(String::isNotEmpty)
            .joinToString("\n\n")
    }

    /**
     * Returns the UTF-16 offset of the next letter only for the exact ebook
     * pattern letter + hyphen + one layout line break + letter.
     */
    private fun hyphenatedWordContinuation(
        text: String,
        hyphenOffset: Int,
        hyphenWidth: Int,
    ): Int? {
        if (hyphenOffset == 0) return null
        if (!hasLetterBeforeOptionalMarks(text, hyphenOffset)) return null

        var offset = hyphenOffset + hyphenWidth
        offset = skipHorizontalLayout(text, offset)
        if (offset >= text.length) return null

        offset = when (Character.codePointAt(text, offset)) {
            CARRIAGE_RETURN -> {
                var next = offset + Character.charCount(CARRIAGE_RETURN)
                if (next < text.length && Character.codePointAt(text, next) == LINE_FEED) {
                    next += Character.charCount(LINE_FEED)
                }
                next
            }
            LINE_FEED, LINE_SEPARATOR ->
                offset + Character.charCount(Character.codePointAt(text, offset))
            else -> return null
        }

        offset = skipHorizontalLayout(text, offset)
        if (offset >= text.length) return null
        val next = Character.codePointAt(text, offset)
        if (isLineBreak(next) || !Character.isLetter(next)) return null
        return offset
    }

    private fun hasLetterBeforeOptionalMarks(text: String, initialOffset: Int): Boolean {
        var offset = initialOffset
        while (offset > 0) {
            val codePoint = Character.codePointBefore(text, offset)
            if (Character.isLetter(codePoint)) return true
            if (!isCombiningMark(codePoint)) return false
            offset -= Character.charCount(codePoint)
        }
        return false
    }

    private fun isCombiningMark(codePoint: Int): Boolean =
        when (Character.getType(codePoint)) {
            Character.NON_SPACING_MARK.toInt(),
            Character.COMBINING_SPACING_MARK.toInt(),
            Character.ENCLOSING_MARK.toInt(),
            -> true
            else -> false
        }

    private fun skipHorizontalLayout(text: String, initialOffset: Int): Int {
        var offset = initialOffset
        while (offset < text.length) {
            val codePoint = Character.codePointAt(text, offset)
            if (isLineBreak(codePoint) || !isLayoutWhitespace(codePoint)) break
            offset += Character.charCount(codePoint)
        }
        return offset
    }

    private fun isLineBreak(codePoint: Int): Boolean =
        codePoint == CARRIAGE_RETURN ||
            codePoint == LINE_FEED ||
            codePoint == LINE_SEPARATOR ||
            codePoint == PARAGRAPH_SEPARATOR

    private fun isLayoutWhitespace(codePoint: Int): Boolean =
        Character.isWhitespace(codePoint) ||
            Character.isSpaceChar(codePoint) ||
            Character.isISOControl(codePoint) ||
            codePoint in LAYOUT_CONTROLS

    private val PARAGRAPH_BREAK = Regex(" *\\n(?: *\\n)+ *")
    private val INLINE_LAYOUT = Regex("[ \\n]+")

    private val LINE_HYPHENS = setOf(
        '-'.code,
        '‐'.code,
        '\u00ad'.code,
    )

    private val LAYOUT_CONTROLS = setOf(
        '\u200b'.code, // zero-width space
        '\u2060'.code, // word joiner
        '\ufeff'.code, // zero-width no-break space / BOM
    )

    private const val SOFT_HYPHEN = 0x00ad
    private const val LINE_FEED = 0x000a
    private const val CARRIAGE_RETURN = 0x000d
    private const val LINE_SEPARATOR = 0x2028
    private const val PARAGRAPH_SEPARATOR = 0x2029
}
