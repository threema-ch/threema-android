package ch.threema.data.repositories

@Deprecated("Use Koin instead to get access to repositories")
class ModelRepositories(
    val contacts: ContactModelRepository,
    val groups: GroupModelRepository,
    val emojiReaction: EmojiReactionsRepository,
)
