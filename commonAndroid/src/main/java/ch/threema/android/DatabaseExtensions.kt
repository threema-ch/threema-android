package ch.threema.android

import android.content.ContentValues
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteProgram
import androidx.sqlite.db.transaction
import java.time.Instant

fun buildContentValues(block: ContentValues.() -> Unit): ContentValues =
    ContentValues().apply(block)

fun ContentValues.put(key: String, value: Instant?) {
    put(key, value?.toEpochMilli())
}

fun SupportSQLiteProgram.bindStringOrNull(index: Int, value: String?) {
    if (value != null) {
        bindString(index, value)
    } else {
        bindNull(index)
    }
}

fun SupportSQLiteProgram.bindLongOrNull(index: Int, value: Long?) {
    if (value != null) {
        bindLong(index, value)
    } else {
        bindNull(index)
    }
}

fun SupportSQLiteProgram.bindInstant(index: Int, value: Instant) {
    bindLong(index, value.toEpochMilli())
}

fun SupportSQLiteProgram.bindInstantOrNull(index: Int, value: Instant?) {
    if (value != null) {
        bindLong(index, value.toEpochMilli())
    } else {
        bindNull(index)
    }
}

/**
 * Same as [transaction], but with the advantage that the type of [DB] is preserved inside [body].
 */
inline fun <T, DB : SupportSQLiteDatabase> DB.runTransaction(
    exclusive: Boolean = true,
    body: DB.() -> T,
): T =
    transaction(exclusive) { body() }
