package ch.threema.storage

import android.content.ContentValues
import android.database.Cursor
import net.zetetic.database.sqlcipher.SQLiteCursor
import net.zetetic.database.sqlcipher.SQLiteDatabase

fun SQLiteDatabase.runQuery(
    table: String,
    columns: Array<String>? = null,
    selection: String? = null,
    selectionArgs: Array<String>? = null,
    groupBy: String? = null,
    having: String? = null,
    orderBy: String? = null,
    limit: String? = null,
): Cursor =
    query(
        table,
        columns,
        selection,
        selectionArgs,
        groupBy,
        having,
        orderBy,
        limit,
    )

fun SQLiteDatabase.runInsert(
    table: String,
    values: ContentValues,
): Long =
    insertOrThrow(table, null, values)

fun SQLiteDatabase.runUpdate(
    table: String,
    values: ContentValues,
    whereClause: String?,
    whereArgs: Array<String>? = null,
): Int =
    update(table, values, whereClause, whereArgs)

fun SQLiteDatabase.runDelete(
    table: String,
    whereClause: String?,
    whereArgs: Array<out Any?>? = null,
): Int =
    delete(
        table,
        whereClause,
        whereArgs,
    )

fun SQLiteDatabase.queryByBlob(query: String, blob: ByteArray): Cursor =
    rawQueryWithFactory(
        { _, masterQuery, editTable, query ->
            query.bindBlob(1, blob)
            SQLiteCursor(masterQuery, editTable, query)
        },
        query,
        null,
        null,
    )

fun SQLiteDatabase.exists(
    table: String,
    selection: String? = null,
    selectionArgs: Array<Any>? = null,
): Boolean {
    val sql = "SELECT EXISTS(SELECT 1 FROM $table WHERE $selection LIMIT 1)"
    val cursor = if (selectionArgs != null) query(sql, selectionArgs) else query(sql)
    return cursor.use {
        cursor.moveToFirst() && cursor.getInt(0) == 1
    }
}
