package ch.threema.app.emojis

import ch.threema.app.di.SessionAware
import ch.threema.app.preference.service.PreferenceService

class RecentEmojiStore(
    private val preferenceService: PreferenceService,
) : SessionAware {
    private var _recentEmoji: List<String>? = null
    private var recentEmoji: List<String>
        get() = synchronized(this) {
            _recentEmoji ?: run {
                preferenceService.getRecentEmojis()
                    .also {
                        _recentEmoji = it
                    }
            }
        }
        set(value) = synchronized(this) {
            _recentEmoji = value
            preferenceService.setRecentEmojis(value)
        }

    fun add(emojiSequence: String) {
        synchronized(this) {
            recentEmoji = buildList {
                add(emojiSequence)
                recentEmoji.forEach { recentEmojiSequence ->
                    if (size >= RECENT_SIZE_LIMIT) {
                        return@buildList
                    }
                    if (recentEmojiSequence != emojiSequence) {
                        add(recentEmojiSequence)
                    }
                }
            }
        }
    }

    fun remove(emojiSequence: String) {
        synchronized(this) {
            recentEmoji = recentEmoji.minus(emojiSequence)
        }
    }

    fun get(): List<String> =
        recentEmoji

    override suspend fun onSessionEnded() {
        synchronized(this) {
            _recentEmoji = null
        }
    }

    companion object {
        private const val RECENT_SIZE_LIMIT = 100
    }
}
