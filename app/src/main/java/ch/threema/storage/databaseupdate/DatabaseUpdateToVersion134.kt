package ch.threema.storage.databaseupdate

import net.zetetic.database.sqlcipher.SQLiteDatabase

/**
 * Create the table for tracked calls.
 *
 * @see ch.threema.data.storage.DbCallRecord
 */
internal class DatabaseUpdateToVersion134(
    private val sqLiteDatabase: SQLiteDatabase,
) : DatabaseUpdate {
    override fun run() {
        sqLiteDatabase.rawExecSQL(
            """
                CREATE TABLE IF NOT EXISTS `call_record` (
                    `callId` INTEGER NOT NULL,
                    `peerIdentity` VARCHAR NOT NULL,
                    `date` DATETIME NOT NULL,
                    `initiator` INTEGER NOT NULL DEFAULT 0,
                    `ringingAt` DATETIME DEFAULT NULL,
                    `answeredAt` DATETIME DEFAULT NULL,
                    `outcome` INTEGER DEFAULT NULL,
                    PRIMARY KEY (`callId`, `peerIdentity`)
                )
            """.trimIndent(),
        )
    }

    override val version = 134
}
