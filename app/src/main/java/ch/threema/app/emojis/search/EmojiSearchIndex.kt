package ch.threema.app.emojis.search

import android.content.Context
import android.database.sqlite.SQLiteConstraintException
import androidx.annotation.WorkerThread
import androidx.room.Room
import ch.threema.app.preference.service.PreferenceService
import ch.threema.base.utils.getThreemaLogger
import ch.threema.feature.emoji.search.SearchIndex

private val logger = getThreemaLogger("EmojiSearchIndex")

class EmojiSearchIndex(
    private val context: Context,
    private val preferenceService: PreferenceService,
) {
    private val index = SearchIndex(context)
    private val db by lazy { buildDatabase() }
    private val brokenSearchTermLanguages = mutableSetOf<String>()

    private val languageVersion = mutableMapOf<String, Int>()
    private var searchIndexVersion = preferenceService.getEmojiSearchIndexVersion()

    fun supportsLanguage(language: String): Boolean =
        index.supportsLanguage(language)

    @WorkerThread
    fun search(language: String, searchTerm: String): List<Emoji> {
        prepareSearchIndex(language)
        return db.emojiDao().search(language, searchTerm)
    }

    @WorkerThread
    fun prepareSearchIndex(language: String) {
        synchronized(db) {
            val dao = db.emojiDao()
            if (searchIndexVersion != SEARCH_INDEX_VERSION) {
                logger.info("Prepare emoji search index for version {}", SEARCH_INDEX_VERSION)
                resetDatabase(dao)
                val emojis = index.readEmojisOrdersFromAssets()
                dao.insertEmojis(emojis)
                dao.updateEmojiDiversities(index.readEmojiDiversitiesFromAssets())
                preferenceService.setEmojiSearchIndexVersion(SEARCH_INDEX_VERSION)
                searchIndexVersion = SEARCH_INDEX_VERSION
            }
            prepareSearchTerms(language, dao)
        }
    }

    @WorkerThread
    private fun prepareSearchTerms(language: String, dao: EmojiDao) {
        if (language in brokenSearchTermLanguages) {
            logger.warn("Search terms for language '{}' are broken", language)
        } else if (getLanguageVersion(language, dao) != SEARCH_INDEX_VERSION) {
            logger.info(
                "Prepare emoji search terms for language '{}' and version {}",
                language,
                SEARCH_INDEX_VERSION,
            )
            dao.deleteSearchTermsForLanguage(language)
            val terms = index.readSearchTermsFromAssets(language)
                .map { SearchTerm(it.emojiSequence, it.language, it.term) }
            insertSearchTerms(language, terms, dao)
        }
    }

    @WorkerThread
    private fun insertSearchTerms(language: String, terms: List<SearchTerm>, dao: EmojiDao) {
        try {
            dao.insertSearchTerms(terms)
            dao.insertLanguageVersion(SearchTermsLanguageVersion(language, SEARCH_INDEX_VERSION))
            languageVersion[language] = SEARCH_INDEX_VERSION
        } catch (e: SQLiteConstraintException) {
            logger.error("Could not prepare search terms for language '{}'", language, e)
            brokenSearchTermLanguages.add(language)
        }
    }

    private fun getLanguageVersion(language: String, dao: EmojiDao): Int? {
        if (!languageVersion.containsKey(language)) {
            dao.getLanguageVersion(language)?.let {
                languageVersion[language] = it
            }
        }
        return languageVersion[language]
    }

    private fun resetDatabase(dao: EmojiDao) {
        dao.deleteSearchTermLanguageVersions()
        dao.deleteEmojis()
    }

    private fun buildDatabase(): EmojiSearchIndexDatabase =
        Room.databaseBuilder(context, EmojiSearchIndexDatabase::class.java, DATABASE_NAME)
            .build()

    private companion object {
        const val SEARCH_INDEX_VERSION = 12
        const val DATABASE_NAME = "emoji-search-index.db"
    }
}
