package ch.threema.feature.emoji

@ConsistentCopyVisibility
data class EmojiCategory internal constructor(
    @JvmField val emojiInfos: List<EmojiInfo>,
)
