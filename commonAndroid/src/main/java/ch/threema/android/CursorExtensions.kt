package ch.threema.android

import android.database.Cursor
import androidx.annotation.IntRange
import androidx.core.database.getIntOrNull
import androidx.core.database.getLongOrNull
import java.time.Instant

/**
 * Iterates through the cursor starting at its next position.
 *
 * Note that the cursor is *closed* afterward.
 */
inline fun Cursor.iterate(operation: (Cursor) -> Unit) = use {
    while (moveToNext()) {
        operation(this)
    }
}

/**
 * Iterates through the cursor starting at its next position and returns a list of the results of [transform] for each of the cursor's entries.
 *
 * Note that the cursor is *closed* afterward.
 */
inline fun <T> Cursor.map(transform: (Cursor) -> T): List<T> = buildList {
    this@map.iterate { cursor ->
        add(transform(cursor))
    }
}

/**
 * Moves the cursor to the first position if there is one and returns the transformed result for the entry at that position, or null otherwise.
 *
 * Note that the cursor is *closed* afterward.
 */
inline fun <T> Cursor.firstOrNull(transform: (Cursor) -> T) = use {
    if (moveToFirst()) {
        transform(this)
    } else {
        null
    }
}

/**
 * Reads and returns the result of a `SELECT COUNT(*) ...` query.
 *
 * Note that the cursor is *closed* afterward.
 */
fun Cursor?.readCountQueryResult(): Long =
    this?.use {
        if (moveToFirst()) {
            getLong(0)
        } else {
            0L
        }
    }
        ?: 0L

/**
 * Returns the value of the requested column as an Instant, assuming that it contains
 * the unix timestamp in milliseconds as a numeric value.
 *
 * @throws java.time.DateTimeException if the value exceeds the maximum or minimum instant
 */
fun Cursor.getInstant(@IntRange(from = 0) columnIndex: Int): Instant {
    val timestampMs = getLong(columnIndex)
    return Instant.ofEpochMilli(timestampMs)
}

/**
 * Returns the value of the requested column as an Instant, assuming that it contains
 * the unix timestamp in milliseconds as a numeric value.
 *
 * If the column contains a null value, then null is returned.
 *
 * @throws java.time.DateTimeException if the value exceeds the maximum or minimum instant
 */
fun Cursor.getInstantOrNull(@IntRange(from = 0) columnIndex: Int): Instant? {
    val timestampMs = getLongOrNull(columnIndex) ?: return null
    return Instant.ofEpochMilli(timestampMs)
}

/**
 * Returns the value of the requested column as a Boolean, assuming that it contains
 * a numeric 1 or 0 value.
 *
 * If the column contains another value than 0 or 1, then null is returned.
 */
fun Cursor.getIntAsBooleanOrNull(@IntRange(from = 0) columnIndex: Int): Boolean? {
    val numericBool = getIntOrNull(columnIndex) ?: return null
    return when (numericBool) {
        0 -> false
        1 -> true
        else -> null
    }
}
