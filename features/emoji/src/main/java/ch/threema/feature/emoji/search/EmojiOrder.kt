package ch.threema.feature.emoji.search

@ConsistentCopyVisibility
data class EmojiOrder internal constructor(
    val sequence: String,
    val order: Long = 9999,
)
