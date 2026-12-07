package ch.threema.storage.factories

import android.database.Cursor
import androidx.core.database.getIntOrNull
import ch.threema.android.buildContentValues
import ch.threema.android.firstOrNull
import ch.threema.android.getInstant
import ch.threema.android.getInstantOrNull
import ch.threema.android.map
import ch.threema.android.put
import ch.threema.data.storage.DbCallRecord
import ch.threema.storage.DatabaseCreationProvider
import ch.threema.storage.DatabaseProvider
import ch.threema.storage.runQuery
import java.time.Instant
import net.zetetic.database.sqlcipher.SQLiteDatabase

class CallRecordFactory(
    databaseProvider: DatabaseProvider,
) : ModelFactory(
    databaseProvider = databaseProvider,
    tableName = DbCallRecord.TABLE,
) {
    fun createOrUpdate(dbCallRecord: DbCallRecord) {
        writableDatabase.insert(
            table = tableName,
            conflictAlgorithm = SQLiteDatabase.CONFLICT_REPLACE,
            values = dbCallRecord.toContentValues(),
        )
    }

    fun read(callId: Long, peerIdentity: String): DbCallRecord? =
        readableDatabase.runQuery(
            table = tableName,
            selection = "${DbCallRecord.COLUMN_CALL_ID}=? AND ${DbCallRecord.COLUMN_PEER_IDENTITY}=?",
            selectionArgs = arrayOf(callId.toString(), peerIdentity),
        )
            .firstOrNull { cursor ->
                cursor.mapToDbCallRecord()
            }

    fun readOpen(): List<DbCallRecord> =
        readableDatabase.runQuery(
            table = tableName,
            selection = "${DbCallRecord.COLUMN_OUTCOME} IS NULL",
        )
            .map { cursor ->
                cursor.mapToDbCallRecord()
            }

    fun deleteOlderThan(date: Instant): Int =
        writableDatabase.delete(
            table = tableName,
            whereClause = "${DbCallRecord.COLUMN_DATE}<?",
            whereArgs = arrayOf(date.toEpochMilli()),
        )

    private fun Cursor.mapToDbCallRecord(): DbCallRecord {
        val callId = getLong(getColumnIndexOrThrow(DbCallRecord.COLUMN_CALL_ID))
        val peerIdentity = getString(getColumnIndexOrThrow(DbCallRecord.COLUMN_PEER_IDENTITY))
        val date = getInstant(getColumnIndexOrThrow(DbCallRecord.COLUMN_DATE))
        val initiator = getIntOrNull(getColumnIndexOrThrow(DbCallRecord.COLUMN_INITIATOR)) ?: 0
        val ringingAt = getInstantOrNull(getColumnIndexOrThrow(DbCallRecord.COLUMN_RINGING_AT))
        val answeredAt = getInstantOrNull(getColumnIndexOrThrow(DbCallRecord.COLUMN_ANSWERED_AT))
        val outcome = getIntOrNull(getColumnIndexOrThrow(DbCallRecord.COLUMN_OUTCOME))
        return DbCallRecord(
            callId = callId,
            peerIdentity = peerIdentity,
            date = date,
            initiator = initiator,
            ringingAt = ringingAt,
            answeredAt = answeredAt,
            outcome = outcome,
        )
    }

    private fun DbCallRecord.toContentValues() = buildContentValues {
        put(DbCallRecord.COLUMN_CALL_ID, callId)
        put(DbCallRecord.COLUMN_PEER_IDENTITY, peerIdentity)
        put(DbCallRecord.COLUMN_DATE, date)
        put(DbCallRecord.COLUMN_INITIATOR, initiator)
        put(DbCallRecord.COLUMN_RINGING_AT, ringingAt)
        put(DbCallRecord.COLUMN_ANSWERED_AT, answeredAt)
        put(DbCallRecord.COLUMN_OUTCOME, outcome)
    }

    object Creator : DatabaseCreationProvider {
        override fun getCreationStatements() = arrayOf(
            """
                CREATE TABLE IF NOT EXISTS `${DbCallRecord.TABLE}` (
                    `${DbCallRecord.COLUMN_CALL_ID}` INTEGER NOT NULL,
                    `${DbCallRecord.COLUMN_PEER_IDENTITY}` VARCHAR NOT NULL,
                    `${DbCallRecord.COLUMN_DATE}` DATETIME NOT NULL,
                    `${DbCallRecord.COLUMN_INITIATOR}` INTEGER NOT NULL DEFAULT 0,
                    `${DbCallRecord.COLUMN_RINGING_AT}` DATETIME DEFAULT NULL,
                    `${DbCallRecord.COLUMN_ANSWERED_AT}` DATETIME DEFAULT NULL,
                    `${DbCallRecord.COLUMN_OUTCOME}` INTEGER DEFAULT NULL,
                    PRIMARY KEY (`${DbCallRecord.COLUMN_CALL_ID}`, `${DbCallRecord.COLUMN_PEER_IDENTITY}`)
                )
            """.trimIndent(),
        )
    }
}
