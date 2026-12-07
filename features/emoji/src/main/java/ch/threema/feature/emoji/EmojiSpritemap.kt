package ch.threema.feature.emoji

import ch.threema.feature.emoji.generated.EmojiSpritemaps

object EmojiSpritemap {
    const val DIVERSITY_NONE: Byte = 0
    const val DIVERSITY_PARENT: Byte = 1
    const val DIVERSITY_CHILD: Byte = 2

    const val DISPLAY_NO: Byte = 0
    const val DISPLAY_YES: Byte = 1

    /**
     * List containing all groups containing all emoji in correct order.
     */
    @JvmField
    val emojiCategories: List<EmojiCategory> = EmojiSpritemaps.getEmojiCategories()
}
