package ch.threema.feature.emoji.search

import android.content.Context
import au.com.bytecode.opencsv.CSVReader
import java.io.File
import java.io.IOException
import java.io.InputStreamReader
import kotlin.collections.contains

class SearchIndex(
    private val appContext: Context,
) {
    private val languageSupport = mutableMapOf<String, Boolean>()

    fun supportsLanguage(language: String): Boolean {
        if (!languageSupport.containsKey(language)) {
            val searchTermsFileName = getSearchTermsFileName(language)
            val indexFiles = appContext.assets.list(ASSETS_PATH) ?: emptyArray()
            languageSupport[language] = searchTermsFileName in indexFiles
        }
        return languageSupport[language] == true
    }

    fun readEmojisOrdersFromAssets(): List<EmojiOrder> =
        readCsvRows(joinPath(ASSETS_PATH, EMOJI_ORDERS_FILE))
            .filter { it.size > 1 }
            .map { EmojiOrder(it[0], it[1].toLong()) }

    fun readEmojiDiversitiesFromAssets(): List<EmojiDiversities> =
        readCsvRows(joinPath(ASSETS_PATH, EMOJI_DIVERSITIES_FILE))
            .filter { it.size > 1 }
            .map { EmojiDiversities(it[0], it.subList(1, it.size)) }

    fun readSearchTermsFromAssets(language: String): List<SearchTerm> =
        readCsvRows(getSearchTermsFilePath(language))
            .filter { it.size > 1 }
            .flatMap { it.subList(1, it.size).map { term -> SearchTerm(it[0], language, term) } }

    private fun getSearchTermsFilePath(language: String): String =
        joinPath(ASSETS_PATH, getSearchTermsFileName(language))

    private fun getSearchTermsFileName(language: String): String =
        "${language}${INDEX_FILE_EXTENSION}"

    private fun readCsvRows(file: String): List<List<String>> = try {
        val reader = InputStreamReader(appContext.assets.open(file))
        CSVReader(reader, CSV_SEPARATOR).readAll().map { it.asList() }
    } catch (_: IOException) {
        emptyList()
    }

    internal companion object {
        const val INDEX_FILE_EXTENSION = ".csv"
        const val EMOJI_ORDERS_FILE = "orders.csv"
        const val EMOJI_DIVERSITIES_FILE = "diversities.csv"
        const val CSV_SEPARATOR = '|'
        val ASSETS_PATH = joinPath("emojis", "search-index")

        private fun joinPath(vararg parts: String): String =
            parts.joinToString(File.separator)
    }
}
