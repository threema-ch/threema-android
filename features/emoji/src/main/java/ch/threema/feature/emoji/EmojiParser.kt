package ch.threema.feature.emoji

import ch.threema.feature.emoji.generated.emojiTrie

object EmojiParser {
    /**
     * Greedily process the char sequence and try to find an emoji at the
     * specified index.
     *
     * The first time this static method is called, the parse trie will be initialized.
     */
    @JvmStatic
    fun parseAt(charSequence: CharSequence, index: Int): ParseResult? {
        var lastFound: ParseResult? = null

        // Process codepoints
        val codepoints = mutableListOf<Int>()
        var i = 0
        while (true) {
            val codepoint: Int
            try {
                codepoint = Character.codePointAt(charSequence, index + i)
                codepoints.add(codepoint)
            } catch (_: IndexOutOfBoundsException) {
                // We're at the end of the char sequence
                return lastFound
            }
            val value = emojiTrie.get(codepoints)
            if (value == null) {
                // Unknown path
                return lastFound
            }
            if (value.value != null) {
                // This is a valid path
                lastFound = value.value
            }
            if (value.isLeaf) {
                // We're done!
                return lastFound
            }
            i += Character.charCount(codepoint)
        }
    }

    data class ParseResult(
        @JvmField val length: Int,
        @JvmField val coords: SpriteCoordinates,
    )
}
