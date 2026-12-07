package ch.threema.feature.emoji.search

@ConsistentCopyVisibility
data class SearchTerm internal constructor(
    val emojiSequence: String,
    val language: String,
    val term: String,
)
