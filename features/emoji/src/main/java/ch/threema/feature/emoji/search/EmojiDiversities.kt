package ch.threema.feature.emoji.search

@ConsistentCopyVisibility
data class EmojiDiversities internal constructor(
    val sequence: String,
    val diversities: List<String>,
)
