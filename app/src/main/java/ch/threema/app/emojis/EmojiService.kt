package ch.threema.app.emojis

import androidx.annotation.AnyThread
import androidx.annotation.WorkerThread
import ch.threema.app.emojis.search.EmojiSearchIndex
import ch.threema.app.preference.service.PreferenceService
import ch.threema.base.utils.getThreemaLogger
import ch.threema.common.DispatcherProvider
import ch.threema.feature.emoji.EmojiInfo
import ch.threema.feature.emoji.EmojiSpritemap
import java.lang.Exception
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val logger = getThreemaLogger("EmojiService")

class EmojiService(
    private val preferenceService: PreferenceService,
    private val searchIndex: EmojiSearchIndex,
    private val recentEmojiStore: RecentEmojiStore,
    private val dispatcherProvider: DispatcherProvider,
) {
    private val preferredDiversities = preferenceService.getDiverseEmojiPrefs().toMutableMap()

    fun addToRecentEmojis(emojiSequence: String) {
        recentEmojiStore.add(emojiSequence)
    }

    fun removeRecentEmoji(emojiSequence: String) {
        recentEmojiStore.remove(emojiSequence)
    }

    fun hasNoRecentEmojis(): Boolean =
        getRecentEmojiSequences().isEmpty()

    fun getRecentEmojis(): List<EmojiInfo> =
        getRecentEmojiSequences().map {
            EmojiInfo(
                it,
                EmojiSpritemap.DIVERSITY_NONE,
                null,
                EmojiSpritemap.DISPLAY_NO,
            )
        }

    fun getPreferredDiversity(emojiSequence: String): String =
        preferredDiversities[emojiSequence] ?: emojiSequence

    fun setDiverseEmojiPreference(emojiParent: String, emojiSequence: String) {
        preferredDiversities[emojiParent] = emojiSequence
        preferenceService.setDiverseEmojiPrefs(preferredDiversities)
    }

    fun isEmojiSearchAvailable(): Boolean =
        searchIndex.supportsLanguage(getLanguageCode())

    @AnyThread
    fun prepareEmojiSearch() {
        CoroutineScope(dispatcherProvider.io).launch {
            logger.debug("Prepare emoji search")
            searchIndex.prepareSearchIndex(getLanguageCode())
            logger.debug("Emoji search prepared")
        }
    }

    /**
     * If the search term is not empty, a list of emojis that have indexed keywords starting with
     * the (trimmed) term are returned.
     *
     * Otherwise, a list of recent emojis is returned.
     */
    suspend fun search(term: String): List<EmojiInfo> = withContext(dispatcherProvider.io) {
        val searchTerm = term.trim()
        if (searchTerm.isEmpty()) {
            getRecentEmojis()
        } else {
            try {
                searchEmojis(searchTerm)
            } catch (e: Exception) {
                logger.warn("Error while searching emojis", e)
                emptyList()
            }
        }
    }

    @WorkerThread
    private fun searchEmojis(term: String): List<EmojiInfo> {
        val results = searchIndex.search(getLanguageCode(), term).map {
            val (diversities, diversityFlag) = if (it.diversities?.isEmpty() != false) {
                Pair(null, EmojiSpritemap.DIVERSITY_NONE)
            } else {
                Pair(it.diversities.toTypedArray(), EmojiSpritemap.DIVERSITY_PARENT)
            }
            EmojiInfo(
                it.sequence,
                diversityFlag,
                diversities,
                EmojiSpritemap.DISPLAY_YES,
            )
        }
        if (results.isEmpty() && EmojiUtil.isFullyQualifiedEmoji(term)) {
            return listOf(
                EmojiInfo(
                    term,
                    EmojiSpritemap.DIVERSITY_NONE,
                    null,
                    EmojiSpritemap.DISPLAY_YES,
                ),
            )
        }
        return results
    }

    private fun getRecentEmojiSequences(): List<String> =
        recentEmojiStore.get()

    private fun getLanguageCode(): String =
        Locale.getDefault().language
}
