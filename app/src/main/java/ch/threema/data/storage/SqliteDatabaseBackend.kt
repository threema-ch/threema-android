package ch.threema.data.storage

import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteException
import androidx.core.database.getBlobOrNull
import androidx.core.database.getIntOrNull
import androidx.core.database.getLongOrNull
import androidx.core.database.getStringOrNull
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteQueryBuilder
import ch.threema.android.bindInstant
import ch.threema.android.bindInstantOrNull
import ch.threema.android.bindLongOrNull
import ch.threema.android.bindStringOrNull
import ch.threema.android.buildContentValues
import ch.threema.android.firstOrNull
import ch.threema.android.getInstant
import ch.threema.android.getInstantOrNull
import ch.threema.android.getIntAsBooleanOrNull
import ch.threema.android.map
import ch.threema.android.put
import ch.threema.android.runTransaction
import ch.threema.app.BuildConfig
import ch.threema.base.crypto.NaCl
import ch.threema.base.utils.getThreemaLogger
import ch.threema.common.DatabaseHelpers.makePlaceholders
import ch.threema.common.isAllZeroes
import ch.threema.data.IdentityProvider
import ch.threema.data.datatypes.AvailabilityStatus
import ch.threema.data.datatypes.ConversationVisibility
import ch.threema.data.datatypes.GroupIdentity
import ch.threema.domain.models.AcquaintanceLevel
import ch.threema.domain.models.ContactSyncState
import ch.threema.domain.models.GroupId
import ch.threema.domain.models.IdentityState
import ch.threema.domain.models.IdentityType
import ch.threema.domain.models.ReadReceiptPolicy
import ch.threema.domain.models.TypingIndicatorPolicy
import ch.threema.domain.models.UserState
import ch.threema.domain.models.VerificationLevel
import ch.threema.domain.models.WorkVerificationLevel
import ch.threema.domain.protocol.csp.ProtocolDefines
import ch.threema.domain.types.GroupDatabaseId
import ch.threema.domain.types.Identity
import ch.threema.domain.types.IdentityString
import ch.threema.storage.DatabaseProvider
import ch.threema.storage.DbAvailabilityStatus
import ch.threema.storage.exists
import ch.threema.storage.models.ContactModel
import ch.threema.storage.models.GroupMessageModel
import ch.threema.storage.models.IncomingGroupSyncRequestLogModel
import ch.threema.storage.models.group.GroupMemberModel
import ch.threema.storage.models.group.GroupModelOld
import ch.threema.storage.runQuery
import java.time.Instant
import java.util.Collections
import net.zetetic.database.sqlcipher.SQLiteDatabase

private val logger = getThreemaLogger("data.SqliteDatabaseBackend")

class DatabaseException internal constructor(message: String, cause: Throwable?) :
    RuntimeException(message, cause) {
    internal constructor(message: String) : this(message, null)
}

class SqliteDatabaseBackend(
    private val databaseProvider: DatabaseProvider,
    private val identityProvider: IdentityProvider,
) : DatabaseBackend {

    /**
     * @return All existing contacts from the database or an empty list in case of an error while reading.
     */
    override fun getAllContacts(): List<DbContact> =
        try {
            /*
             * SELECT contacts.*, contact_availability_status.category, contact_availability_status.description
             *  FROM contacts LEFT JOIN contact_availability_status
             *  ON contacts.identity = contact_availability_status.identity;
             */
            val query = """
                SELECT ${ContactModel.TABLE}.*, $COLUMN_AVAILABILITY_STATUS_CATEGORY, $COLUMN_AVAILABILITY_STATUS_DESCRIPTION
                FROM ${ContactModel.TABLE} LEFT JOIN ${DbAvailabilityStatus.TABLE}
                ON $COLUMN_CONTACTS_IDENTITY = $COLUMN_AVAILABILITY_STATUS_IDENTITY;
            """.trimIndent()
            databaseProvider.readableDatabase
                .query(query)
                .map { cursor ->
                    cursor.mapToDbContact()
                }
        } catch (e: Exception) {
            logger.error("Failed to read contacts.", e)
            emptyList()
        }

    override fun getAllContactIdentities(): Set<IdentityString> =
        databaseProvider.readableDatabase
            .runQuery(
                table = ContactModel.TABLE,
                columns = arrayOf(ContactModel.COLUMN_IDENTITY),
            )
            .map { cursor ->
                cursor.getString(0)
            }
            .toSet()

    override fun contactExists(identity: IdentityString): Boolean =
        databaseProvider.readableDatabase.exists(
            table = ContactModel.TABLE,
            selection = "${ContactModel.COLUMN_IDENTITY} = ?",
            selectionArgs = arrayOf(identity),
        )

    override fun countExistingContacts(identities: Set<IdentityString>): UInt {
        if (identities.isEmpty()) {
            return 0u
        }

        return identities.chunked(MAX_VARIABLE_NUMBER).sumOf { chunk ->
            val placeholders = makePlaceholders(chunk.size)
            val query = "SELECT COUNT(*) FROM ${ContactModel.TABLE} WHERE ${ContactModel.COLUMN_IDENTITY} IN ($placeholders)"
            databaseProvider.readableDatabase.rawQuery(query, chunk.toTypedArray())
                .firstOrNull { cursor ->
                    cursor.getInt(0).toUInt()
                }
                ?: 0U
        }
    }

    override fun createContact(vararg dbContacts: DbContact) {
        if (dbContacts.isEmpty()) {
            return
        }

        dbContacts.forEach { dbContact ->
            require(dbContact.identity.length == ProtocolDefines.IDENTITY_LEN) {
                "Cannot create contact with invalid identity: ${dbContact.identity}"
            }
            require(dbContact.publicKey.size == NaCl.PUBLIC_KEY_BYTES) {
                "Cannot create contact (${dbContact.identity}) with public key of invalid length: ${dbContact.publicKey.size}"
            }
            require(!dbContact.publicKey.isAllZeroes()) {
                "Cannot create contact (${dbContact.identity}) with all zeroes public key"
            }
            require(dbContact.identity != identityProvider.requireIdentityString()) {
                "Cannot create contact with the user's identity"
            }
        }
        if (databaseProvider.readableDatabase.doesAnyPublicKeyAlreadyExist(dbContacts.map(DbContact::publicKey))) {
            throw DatabaseException("Cannot create contact with a public key that already exists")
        }

        databaseProvider.writableDatabase.runTransaction {
            dbContacts.forEach { dbContact ->
                val contentValuesContact = buildContentValues {
                    put(ContactModel.COLUMN_IDENTITY, dbContact.identity)
                    put(ContactModel.COLUMN_PUBLIC_KEY, dbContact.publicKey)
                    put(ContactModel.COLUMN_CREATED_AT, dbContact.createdAt)
                    update(dbContact)
                }

                insert(
                    table = ContactModel.TABLE,
                    conflictAlgorithm = SQLiteDatabase.CONFLICT_ROLLBACK,
                    values = contentValuesContact,
                )
                if (BuildConfig.AVAILABILITY_STATUS_ENABLED) {
                    dbContact.availabilityStatusSet
                        ?.toDatabaseModel(dbContact.identity)
                        ?.let { dbAvailabilityStatusSet ->
                            insert(
                                table = DbAvailabilityStatus.TABLE,
                                conflictAlgorithm = SQLiteDatabase.CONFLICT_ROLLBACK,
                                values = dbAvailabilityStatusSet.toContentValues(),
                            )
                        }
                }
            }
        }
    }

    private fun SQLiteDatabase.doesAnyPublicKeyAlreadyExist(publicKeys: Collection<ByteArray>): Boolean {
        publicKeys
            .chunked(MAX_VARIABLE_NUMBER)
            .forEach { chunk ->
                val placeholders = makePlaceholders(chunk.size)
                val sql = "SELECT EXISTS(SELECT 1 FROM ${ContactModel.TABLE} WHERE ${ContactModel.COLUMN_PUBLIC_KEY} IN ($placeholders) LIMIT 1)"

                compileStatement(sql).use { statement ->
                    chunk.forEachIndexed { index, publicKey ->
                        statement.bindBlob(index + 1, publicKey)
                    }
                    if (statement.simpleQueryForLong() == 1L) {
                        return true
                    }
                }
            }
        return false
    }

    override fun getContactByIdentity(identity: IdentityString): DbContact? {
        /*
         * SELECT contacts.*, contact_availability_status.category, contact_availability_status.description
         *  FROM contacts LEFT JOIN contact_availability_status
         *  ON contacts.identity = contact_availability_status.identity
         *  WHERE contacts.identity = ?;
         */
        val query = """
            SELECT ${ContactModel.TABLE}.*, $COLUMN_AVAILABILITY_STATUS_CATEGORY, $COLUMN_AVAILABILITY_STATUS_DESCRIPTION
            FROM ${ContactModel.TABLE} LEFT JOIN ${DbAvailabilityStatus.TABLE}
            ON $COLUMN_CONTACTS_IDENTITY = $COLUMN_AVAILABILITY_STATUS_IDENTITY
            WHERE $COLUMN_CONTACTS_IDENTITY = ?;
        """.trimIndent()
        val bindArgs = arrayOf(identity)
        val cursor = databaseProvider.readableDatabase.query(query, bindArgs)
        return cursor.firstOrNull { cursor ->
            cursor.mapToDbContact()
        }
    }

    override fun getContactsByIdentities(identities: Set<IdentityString>): List<DbContact> {
        if (identities.isEmpty()) {
            return emptyList()
        }
        val placeholders = makePlaceholders(identities.size)
        /*
         * SELECT contacts.*, contact_availability_status.category, contact_availability_status.description
         *  FROM contacts LEFT JOIN contact_availability_status
         *  ON contacts.identity = contact_availability_status.identity
         *  WHERE contacts.identity IN (?, ?, ?, ...);
         */
        val query = """
            SELECT ${ContactModel.TABLE}.*, $COLUMN_AVAILABILITY_STATUS_CATEGORY, $COLUMN_AVAILABILITY_STATUS_DESCRIPTION
            FROM ${ContactModel.TABLE} LEFT JOIN ${DbAvailabilityStatus.TABLE}
            ON $COLUMN_CONTACTS_IDENTITY = $COLUMN_AVAILABILITY_STATUS_IDENTITY
            WHERE $COLUMN_CONTACTS_IDENTITY IN ($placeholders);
        """.trimIndent()
        val bindArgs = identities.toTypedArray()
        return databaseProvider.readableDatabase.query(query, bindArgs)
            .map { cursor ->
                cursor.mapToDbContact()
            }
    }

    /**
     * **Query:**
     * ```
     * SELECT COUNT(*)
     *   FROM contacts
     *  WHERE identity IN (?, ?, ?, ...)
     *    AND acquaintanceLevel = ?;
     * ```
     */
    override fun allContactsExistWithAcquaintanceLevel(
        identities: Set<IdentityString>,
        acquaintanceLevel: AcquaintanceLevel,
    ): Boolean {
        if (identities.isEmpty()) {
            return true
        }
        val acquaintanceLevelRaw = when (acquaintanceLevel) {
            AcquaintanceLevel.DIRECT -> 0
            AcquaintanceLevel.GROUP_OR_DELETED -> 1
        }
        // -1 because we use 1 placeholder for the acquaintance level
        val identitiesChunkSize = MAX_VARIABLE_NUMBER - 1
        identities.chunked(identitiesChunkSize).forEach { identitiesChunk ->
            val placeholders = makePlaceholders(identitiesChunk.size)
            val query = """
                SELECT COUNT(*)
                FROM ${ContactModel.TABLE}
                WHERE ${ContactModel.COLUMN_IDENTITY} IN ($placeholders)
                AND ${ContactModel.COLUMN_ACQUAINTANCE_LEVEL} = ?;
            """.trimIndent()
            val bindArgs = identitiesChunk.toTypedArray() + acquaintanceLevelRaw.toString()
            val count = databaseProvider.readableDatabase.query(query, bindArgs)
                .firstOrNull { cursor ->
                    cursor.getLong(0)
                }
            if (count == null || count < identitiesChunk.size) {
                return false
            }
        }
        return true
    }

    /**
     * Maps this cursor at its current position to a [DbContact].
     *
     * @throws DatabaseException if the cursor does not contain all required columns.
     */
    private fun Cursor.mapToDbContact(): DbContact {
        val identity = getString(getColumnIndexOrThrow(ContactModel.COLUMN_IDENTITY))
        val publicKey = getBlob(getColumnIndexOrThrow(ContactModel.COLUMN_PUBLIC_KEY))
        val createdAt = getInstant(getColumnIndexOrThrow(ContactModel.COLUMN_CREATED_AT))
        val lastUpdateAt = getInstantOrNull(getColumnIndexOrThrow(ContactModel.COLUMN_LAST_UPDATE_AT))
        val firstName = getStringOrNull(getColumnIndexOrThrow(ContactModel.COLUMN_FIRST_NAME)) ?: ""
        val lastName = getStringOrNull(getColumnIndexOrThrow(ContactModel.COLUMN_LAST_NAME)) ?: ""
        val nickname = getStringOrNull(getColumnIndexOrThrow(ContactModel.COLUMN_PUBLIC_NICK_NAME))
        var colorIndex = getInt(getColumnIndexOrThrow(ContactModel.COLUMN_ID_COLOR_INDEX))
        val verificationLevelRaw = getInt(getColumnIndexOrThrow(ContactModel.COLUMN_VERIFICATION_LEVEL))
        val isWorkVerifiedRaw = getInt(getColumnIndexOrThrow(ContactModel.COLUMN_IS_WORK))
        val identityTypeRaw = getInt(getColumnIndexOrThrow(ContactModel.COLUMN_TYPE))
        val acquaintanceLevelRaw = getInt(getColumnIndexOrThrow(ContactModel.COLUMN_ACQUAINTANCE_LEVEL))
        val activityStateRaw = getStringOrNull(getColumnIndexOrThrow(ContactModel.COLUMN_STATE))
        val syncStateRaw = getInt(getColumnIndexOrThrow(ContactModel.COLUMN_SYNC_STATE))
        var featureMask = getLong(getColumnIndexOrThrow(ContactModel.COLUMN_FEATURE_MASK))
        val readReceipts = getInt(getColumnIndexOrThrow(ContactModel.COLUMN_READ_RECEIPTS))
        val typingIndicators = getInt(getColumnIndexOrThrow(ContactModel.COLUMN_TYPING_INDICATORS))
        val conversationVisibilityRaw = getInt(getColumnIndexOrThrow(ContactModel.COLUMN_CONVERSATION_VISIBILITY))
        val conversationCategory = getInt(getColumnIndexOrThrow(ContactModel.COLUMN_CONVERSATION_CATEGORY))
        val androidContactLookupKey = getStringOrNull(getColumnIndexOrThrow(ContactModel.COLUMN_ANDROID_CONTACT_LOOKUP_KEY))
        val localProfilePictureExpires = getInstantOrNull(getColumnIndexOrThrow(ContactModel.COLUMN_LOCAL_PROFILE_PICTURE_EXPIRES))
        val isRestored = getIntAsBooleanOrNull(getColumnIndexOrThrow(ContactModel.COLUMN_IS_RESTORED)) ?: false
        val profilePictureBlobId = getBlobOrNull(getColumnIndexOrThrow(ContactModel.COLUMN_PROFILE_PIC_BLOB_ID))
        val jobTitle = getStringOrNull(getColumnIndexOrThrow(ContactModel.COLUMN_JOB_TITLE))
        val department = getStringOrNull(getColumnIndexOrThrow(ContactModel.COLUMN_DEPARTMENT))
        val notificationTriggerPolicyOverridePolicy =
            getIntOrNull(getColumnIndexOrThrow(ContactModel.COLUMN_NOTIFICATION_TRIGGER_POLICY_OVERRIDE_POLICY))
        val notificationTriggerPolicyOverrideExpiresAt =
            getInstantOrNull(getColumnIndexOrThrow(ContactModel.COLUMN_NOTIFICATION_TRIGGER_POLICY_OVERRIDE_EXPIRES_AT))
        val availabilityStatusCategoryRaw = getIntOrNull(getColumnIndexOrThrow(DbAvailabilityStatus.COLUMN_CATEGORY))
        val availabilityStatusDescription = getStringOrNull(getColumnIndexOrThrow(DbAvailabilityStatus.COLUMN_DESCRIPTION))
        val workLastFullSyncAtRaw = getLongOrNull(getColumnIndexOrThrow(ContactModel.COLUMN_WORK_LAST_FULL_SYNC_AT))

        // Validation and mapping
        if (colorIndex !in 0..255) {
            logger.error("colorIndex value out of range: {}. Falling back to -1.", colorIndex)
            colorIndex = -1
        }
        val verificationLevel = when (verificationLevelRaw) {
            0 -> VerificationLevel.UNVERIFIED
            1 -> VerificationLevel.SERVER_VERIFIED
            2 -> VerificationLevel.FULLY_VERIFIED
            else -> {
                logger.error(
                    "verificationLevel value out of range: {}. Falling back to UNVERIFIED.",
                    verificationLevelRaw,
                )
                VerificationLevel.UNVERIFIED
            }
        }
        val workVerificationLevel = when (isWorkVerifiedRaw) {
            0 -> WorkVerificationLevel.NONE
            1 -> WorkVerificationLevel.WORK_SUBSCRIPTION_VERIFIED
            else -> {
                logger.error(
                    "workVerificationLevel value out of range: {}. Falling back to NONE.",
                    isWorkVerifiedRaw,
                )
                WorkVerificationLevel.NONE
            }
        }
        val identityType = when (identityTypeRaw) {
            0 -> IdentityType.REGULAR
            1 -> IdentityType.WORK
            else -> {
                logger.error(
                    "identityType value out of range: {}. Falling back to NORMAL.",
                    identityTypeRaw,
                )
                IdentityType.REGULAR
            }
        }
        val acquaintanceLevel = when (acquaintanceLevelRaw) {
            0 -> AcquaintanceLevel.DIRECT
            1 -> AcquaintanceLevel.GROUP_OR_DELETED
            else -> {
                logger.error(
                    "acquaintanceLevel value out of range: {}. Falling back to DIRECT.",
                    acquaintanceLevelRaw,
                )
                AcquaintanceLevel.DIRECT
            }
        }
        val activityState = when (activityStateRaw) {
            "INACTIVE" -> IdentityState.INACTIVE
            "INVALID" -> IdentityState.INVALID
            "ACTIVE" -> IdentityState.ACTIVE
            "TEMPORARY" -> IdentityState.ACTIVE // Legacy state, see !276
            else -> {
                logger.error(
                    "activityState value out of range: {}. Falling back to ACTIVE.",
                    activityStateRaw,
                )
                IdentityState.ACTIVE
            }
        }
        val syncState = when (syncStateRaw) {
            0 -> ContactSyncState.INITIAL
            1 -> ContactSyncState.IMPORTED
            2 -> ContactSyncState.CUSTOM
            else -> {
                logger.error(
                    "syncState value out of range: {}. Falling back to INITIAL.",
                    syncStateRaw,
                )
                ContactSyncState.INITIAL
            }
        }
        if (featureMask < 0) {
            logger.error("featureMask value out of range: {}. Falling back to 0.", featureMask)
            featureMask = 0
        }
        val readReceiptPolicy = when (readReceipts) {
            0 -> ReadReceiptPolicy.DEFAULT
            1 -> ReadReceiptPolicy.SEND
            2 -> ReadReceiptPolicy.DONT_SEND
            else -> {
                logger.error(
                    "readReceipts value out of range: {}. Falling back to DEFAULT.",
                    readReceipts,
                )
                ReadReceiptPolicy.DEFAULT
            }
        }
        val typingIndicatorPolicy = when (typingIndicators) {
            0 -> TypingIndicatorPolicy.DEFAULT
            1 -> TypingIndicatorPolicy.SEND
            2 -> TypingIndicatorPolicy.DONT_SEND
            else -> {
                logger.error(
                    "typingIndicators value out of range: {}. Falling back to DEFAULT.",
                    typingIndicators,
                )
                TypingIndicatorPolicy.DEFAULT
            }
        }
        val conversationVisibility = ConversationVisibility.deserialize(conversationVisibilityRaw) ?: run {
            logger.error(
                "Conversation visibility value of contact is out of range: {}. Falling back to {}.",
                conversationVisibilityRaw,
                ConversationVisibility.NORMAL,
            )
            ConversationVisibility.NORMAL
        }

        // Since both these values are joined via LEFT JOIN, they actually can be null, although they are defined as NOT NULL in their dedicated table
        @Suppress("SimplifyBooleanWithConstants")
        val availabilityStatus: AvailabilityStatus.Set? =
            if (
                BuildConfig.AVAILABILITY_STATUS_ENABLED &&
                availabilityStatusCategoryRaw != null &&
                availabilityStatusDescription != null
            ) {
                AvailabilityStatus.fromDatabaseValues(
                    categorySerialized = availabilityStatusCategoryRaw,
                    description = availabilityStatusDescription,
                ) as? AvailabilityStatus.Set
            } else {
                null
            }

        val workLastFullSyncAt: Instant? = workLastFullSyncAtRaw?.let(Instant::ofEpochMilli)

        return DbContact(
            identity = identity,
            publicKey = publicKey,
            createdAt = createdAt,
            lastUpdateAt = lastUpdateAt,
            firstName = firstName,
            lastName = lastName,
            nickname = nickname,
            colorIndex = colorIndex,
            verificationLevel = verificationLevel,
            workVerificationLevel = workVerificationLevel,
            identityType = identityType,
            acquaintanceLevel = acquaintanceLevel,
            activityState = activityState,
            syncState = syncState,
            featureMask = featureMask.toULong(),
            readReceiptPolicy = readReceiptPolicy,
            typingIndicatorPolicy = typingIndicatorPolicy,
            conversationVisibility = conversationVisibility,
            conversationCategory = conversationCategory,
            androidContactLookupKey = androidContactLookupKey,
            localProfilePictureExpires = localProfilePictureExpires,
            isRestored = isRestored,
            profilePictureBlobId = profilePictureBlobId,
            jobTitle = jobTitle,
            department = department,
            notificationTriggerPolicyOverridePolicy = notificationTriggerPolicyOverridePolicy,
            notificationTriggerPolicyOverrideExpiresAt = notificationTriggerPolicyOverrideExpiresAt,
            availabilityStatusSet = availabilityStatus,
            workLastFullSyncAt = workLastFullSyncAt,
        )
    }

    override fun updateContact(dbContact: DbContact) {
        val contentValuesContact = buildContentValues {
            update(dbContact)
        }
        databaseProvider.writableDatabase.runTransaction {
            update(
                table = ContactModel.TABLE,
                conflictAlgorithm = SQLiteDatabase.CONFLICT_ROLLBACK,
                values = contentValuesContact,
                whereClause = "${ContactModel.COLUMN_IDENTITY} = ?",
                whereArgs = arrayOf(dbContact.identity),
            )
            if (BuildConfig.AVAILABILITY_STATUS_ENABLED) {
                updateAvailabilityStatus(
                    identity = dbContact.identity,
                    availabilityStatusSet = dbContact.availabilityStatusSet,
                )
            }
        }
    }

    /**
     * **Query:**
     * ```sql
     * UPDATE contacts
     *    SET workLastFullSyncAt = ?
     *  WHERE identity = ?
     * ```
     */
    override fun updateContactWorkLastFullSyncAtTimestamps(workLastFullSyncAtTimestamps: Map<IdentityString, Instant>) {
        if (workLastFullSyncAtTimestamps.isEmpty()) {
            return
        }
        databaseProvider.writableDatabase.runTransaction {
            compileStatement(
                sql = """
                    UPDATE ${ContactModel.TABLE}
                    SET ${ContactModel.COLUMN_WORK_LAST_FULL_SYNC_AT} = ?
                    WHERE ${ContactModel.COLUMN_IDENTITY} = ?
                """.trimIndent(),
            ).use { statement ->
                workLastFullSyncAtTimestamps.forEach { (identity, instant) ->
                    statement.bindInstant(1, instant)
                    statement.bindString(2, identity)
                    statement.executeUpdateDelete()
                    statement.clearBindings()
                }
            }
        }
    }

    override fun persistAvailabilityStatuses(availabilityStatuses: Map<IdentityString, AvailabilityStatus>) {
        if (!BuildConfig.AVAILABILITY_STATUS_ENABLED) {
            logger.error("Cannot persist availability statuses because this build does not support this feature")
            return
        }
        if (availabilityStatuses.isEmpty()) {
            return
        }
        val availabilityStatusesToDelete: Set<IdentityString> = availabilityStatuses
            .filter { (_, availabilityStatus) -> availabilityStatus is AvailabilityStatus.None }
            .keys
        val availabilityStatusesToUpsert: List<DbAvailabilityStatus> = availabilityStatuses
            .filter { (_, availabilityStatus) -> availabilityStatus !is AvailabilityStatus.None }
            .map { (identity, availabilityStatus) -> availabilityStatus.toDatabaseModel(identity) }
        databaseProvider.writableDatabase.runTransaction {
            deleteAvailabilityStatuses(
                identities = availabilityStatusesToDelete,
            )
            upsertAvailabilityStatuses(
                availabilityStatuses = availabilityStatusesToUpsert,
            )
        }
    }

    /**
     * **Query:**
     * ```sql
     * DELETE FROM contact_availability_status
     *  WHERE identity IN (?, ?, ...)
     * ```
     */
    private fun SupportSQLiteDatabase.deleteAvailabilityStatuses(identities: Set<IdentityString>) {
        if (identities.isEmpty()) {
            return
        }
        identities.chunked(MAX_VARIABLE_NUMBER).forEach { chunk ->
            val placeholders = makePlaceholders(chunk.size)
            compileStatement(
                sql = """
                    DELETE FROM ${DbAvailabilityStatus.TABLE}
                    WHERE ${DbAvailabilityStatus.COLUMN_IDENTITY} IN ($placeholders)
                """.trimIndent(),
            ).use { statement ->
                chunk.forEachIndexed { index, identity ->
                    statement.bindString(index + 1, identity)
                }
                statement.executeUpdateDelete()
            }
        }
    }

    /**
     * **Query:**
     * ```sql
     * INSERT INTO contact_availability_status (identity, category, description)
     *   VALUES (?, ?, ?)
     * ON CONFLICT (identity)
     *   DO UPDATE SET category = ?, description = ?
     * ```
     */
    private fun SupportSQLiteDatabase.upsertAvailabilityStatuses(availabilityStatuses: List<DbAvailabilityStatus>) {
        if (availabilityStatuses.isEmpty()) {
            return
        }
        compileStatement(
            sql = """
                INSERT INTO ${DbAvailabilityStatus.TABLE} (
                ${DbAvailabilityStatus.COLUMN_IDENTITY},
                ${DbAvailabilityStatus.COLUMN_CATEGORY},
                ${DbAvailabilityStatus.COLUMN_DESCRIPTION})
                VALUES (?, ?, ?)
                ON CONFLICT (${DbAvailabilityStatus.COLUMN_IDENTITY})
                DO UPDATE SET
                ${DbAvailabilityStatus.COLUMN_CATEGORY} = ?,
                ${DbAvailabilityStatus.COLUMN_DESCRIPTION} = ?
            """.trimIndent(),
        ).use { statement ->
            availabilityStatuses.forEach { dbAvailabilityStatus ->
                statement.bindString(1, dbAvailabilityStatus.identity)
                statement.bindLong(2, dbAvailabilityStatus.category.toLong())
                statement.bindString(3, dbAvailabilityStatus.description)
                statement.bindLong(4, dbAvailabilityStatus.category.toLong())
                statement.bindString(5, dbAvailabilityStatus.description)
                statement.executeInsert()
                statement.clearBindings()
            }
        }
    }

    /**
     *  Updating the availability status on database.
     *
     *  In case [availabilityStatusSet] is not null, a database row will be created or replaced for the given [identity]. If `null` was passed,
     *  any potential existing database entry for the given [identity] gets deleted.
     */
    private fun SupportSQLiteDatabase.updateAvailabilityStatus(
        identity: IdentityString,
        availabilityStatusSet: AvailabilityStatus.Set?,
    ) {
        if (availabilityStatusSet != null) {
            insert(
                table = DbAvailabilityStatus.TABLE,
                conflictAlgorithm = SQLiteDatabase.CONFLICT_REPLACE,
                values = availabilityStatusSet.toDatabaseModel(identity).toContentValues(),
            )
        } else {
            delete(
                table = DbAvailabilityStatus.TABLE,
                whereClause = "${DbAvailabilityStatus.COLUMN_IDENTITY} = ?",
                whereArgs = arrayOf(identity),
            )
        }
    }

    private fun ContentValues.update(contact: DbContact) {
        // Note: Identity, public key and created at cannot be updated.
        put(ContactModel.COLUMN_LAST_UPDATE_AT, contact.lastUpdateAt)
        put(ContactModel.COLUMN_FIRST_NAME, contact.firstName)
        put(ContactModel.COLUMN_LAST_NAME, contact.lastName)
        put(ContactModel.COLUMN_PUBLIC_NICK_NAME, contact.nickname)
        put(ContactModel.COLUMN_ID_COLOR_INDEX, contact.colorIndex)
        put(ContactModel.COLUMN_VERIFICATION_LEVEL, contact.verificationLevel.code)
        put(
            ContactModel.COLUMN_IS_WORK,
            when (contact.workVerificationLevel) {
                WorkVerificationLevel.NONE -> 0
                WorkVerificationLevel.WORK_SUBSCRIPTION_VERIFIED -> 1
            },
        )
        put(
            ContactModel.COLUMN_TYPE,
            when (contact.identityType) {
                IdentityType.REGULAR -> 0
                IdentityType.WORK -> 1
            },
        )
        put(
            ContactModel.COLUMN_ACQUAINTANCE_LEVEL,
            when (contact.acquaintanceLevel) {
                AcquaintanceLevel.DIRECT -> 0
                AcquaintanceLevel.GROUP_OR_DELETED -> 1
            },
        )
        put(
            ContactModel.COLUMN_STATE,
            when (contact.activityState) {
                IdentityState.ACTIVE -> "ACTIVE"
                IdentityState.INACTIVE -> "INACTIVE"
                IdentityState.INVALID -> "INVALID"
            },
        )
        put(
            ContactModel.COLUMN_SYNC_STATE,
            when (contact.syncState) {
                ContactSyncState.INITIAL -> 0
                ContactSyncState.IMPORTED -> 1
                ContactSyncState.CUSTOM -> 2
            },
        )
        put(ContactModel.COLUMN_FEATURE_MASK, contact.featureMask.toLong())
        put(
            ContactModel.COLUMN_READ_RECEIPTS,
            when (contact.readReceiptPolicy) {
                ReadReceiptPolicy.DEFAULT -> 0
                ReadReceiptPolicy.SEND -> 1
                ReadReceiptPolicy.DONT_SEND -> 2
            },
        )
        put(
            ContactModel.COLUMN_TYPING_INDICATORS,
            when (contact.typingIndicatorPolicy) {
                TypingIndicatorPolicy.DEFAULT -> 0
                TypingIndicatorPolicy.SEND -> 1
                TypingIndicatorPolicy.DONT_SEND -> 2
            },
        )
        put(ContactModel.COLUMN_CONVERSATION_VISIBILITY, contact.conversationVisibility.serializedValue)
        put(ContactModel.COLUMN_CONVERSATION_CATEGORY, contact.conversationCategory)
        put(ContactModel.COLUMN_ANDROID_CONTACT_LOOKUP_KEY, contact.androidContactLookupKey)
        put(ContactModel.COLUMN_LOCAL_PROFILE_PICTURE_EXPIRES, contact.localProfilePictureExpires)
        put(ContactModel.COLUMN_IS_RESTORED, contact.isRestored)
        put(ContactModel.COLUMN_PROFILE_PIC_BLOB_ID, contact.profilePictureBlobId)
        put(ContactModel.COLUMN_JOB_TITLE, contact.jobTitle)
        put(ContactModel.COLUMN_DEPARTMENT, contact.department)
        put(ContactModel.COLUMN_NOTIFICATION_TRIGGER_POLICY_OVERRIDE_POLICY, contact.notificationTriggerPolicyOverridePolicy)
        put(ContactModel.COLUMN_NOTIFICATION_TRIGGER_POLICY_OVERRIDE_EXPIRES_AT, contact.notificationTriggerPolicyOverrideExpiresAt)
        put(ContactModel.COLUMN_WORK_LAST_FULL_SYNC_AT, contact.workLastFullSyncAt)
    }

    private fun DbAvailabilityStatus.toContentValues() = buildContentValues {
        put(DbAvailabilityStatus.COLUMN_IDENTITY, identity)
        put(DbAvailabilityStatus.COLUMN_CATEGORY, category)
        put(DbAvailabilityStatus.COLUMN_DESCRIPTION, description)
    }

    /**
     *  Delete the contact from database by [identity].
     *
     *  The corresponding optional [AvailabilityStatus] in table [DbAvailabilityStatus.TABLE] will also be deleted (implicitly by the SQLite
     *  constraint).
     */
    override fun deleteContactByIdentity(identity: IdentityString): Boolean =
        databaseProvider.writableDatabase.delete(
            table = ContactModel.TABLE,
            whereClause = "${ContactModel.COLUMN_IDENTITY} = ?",
            whereArgs = arrayOf(identity),
        ) > 0

    override fun isContactInGroup(identity: IdentityString): Boolean {
        val query = "SELECT EXISTS(SELECT 1 FROM ${GroupModelOld.TABLE} g INNER JOIN ${GroupMemberModel.TABLE} m " +
            "ON m.${GroupMemberModel.COLUMN_GROUP_ID} = g.${GroupModelOld.COLUMN_ID} WHERE m.${GroupMemberModel.COLUMN_IDENTITY} = ?)"
        return databaseProvider.readableDatabase.query(query, arrayOf(identity))
            .firstOrNull { cursor ->
                cursor.getInt(0) == 1
            }
            ?: run {
                logger.error("Could not execute query to check whether contact is group member")
                false
            }
    }

    /**
     * Create a group.
     *
     * @throws DatabaseException if the constraints fail while inserting the group
     *
     * @see createGroups
     */
    @Throws(DatabaseException::class)
    override fun createGroup(group: DbGroup) {
        val contentValues = buildContentValues {
            put(GroupModelOld.COLUMN_CREATOR_IDENTITY, group.creatorIdentity)
            put(GroupModelOld.COLUMN_API_GROUP_ID, group.groupId)
            put(GroupModelOld.COLUMN_CREATED_AT, group.createdAt)
            update(group)
        }

        val rowId = try {
            databaseProvider.writableDatabase.insert(
                table = GroupModelOld.TABLE,
                conflictAlgorithm = SQLiteDatabase.CONFLICT_ROLLBACK,
                values = contentValues,
            )
        } catch (e: SQLiteException) {
            throw DatabaseException("Could not insert group", e)
        }

        if (rowId < 0) {
            throw DatabaseException("Could not insert group")
        }

        updateGroupMembers(rowId, group.members)
    }

    /**
     * Create multiple new groups at once.
     *
     * If *any* of the given [groups] fails to insert, a rollback is performed. Meaning that in this case no group or group member is persisted.
     *
     * @return The group identities of all persisted groups
     *
     * @throws DatabaseException if any constraint fails while inserting new groups or members
     *
     * @see createGroup
     */
    @Throws(DatabaseException::class)
    override fun createGroups(groups: Set<DbGroup>): Set<GroupIdentity> {
        if (groups.isEmpty()) {
            return emptySet()
        }
        val insertGroupStatement = databaseProvider.writableDatabase.compileStatement(
            """
                INSERT INTO ${GroupModelOld.TABLE} (
                ${GroupModelOld.COLUMN_CREATOR_IDENTITY},
                ${GroupModelOld.COLUMN_API_GROUP_ID},
                ${GroupModelOld.COLUMN_CREATED_AT},
                ${GroupModelOld.COLUMN_NAME},
                ${GroupModelOld.COLUMN_LAST_UPDATE},
                ${GroupModelOld.COLUMN_SYNCHRONIZED_AT},
                ${GroupModelOld.COLUMN_CONVERSATION_VISIBILITY},
                ${GroupModelOld.COLUMN_CONVERSATION_CATEGORY},
                ${GroupModelOld.COLUMN_COLOR_INDEX},
                ${GroupModelOld.COLUMN_GROUP_DESC},
                ${GroupModelOld.COLUMN_GROUP_DESC_CHANGED_TIMESTAMP},
                ${GroupModelOld.COLUMN_USER_STATE},
                ${GroupModelOld.COLUMN_NOTIFICATION_TRIGGER_POLICY_OVERRIDE_POLICY},
                ${GroupModelOld.COLUMN_NOTIFICATION_TRIGGER_POLICY_OVERRIDE_EXPIRES_AT},
                ${GroupModelOld.COLUMN_SPAM_REPORTING_STATE}
                ) VALUES (${makePlaceholders(15)})
            """.trimIndent(),
        )
        val insertGroupMemberStatement = databaseProvider.writableDatabase.compileStatement(
            """
                INSERT INTO ${GroupMemberModel.TABLE} (
                ${GroupMemberModel.COLUMN_IDENTITY},
                ${GroupMemberModel.COLUMN_GROUP_ID}
                ) VALUES (?, ?)
            """.trimIndent(),
        )
        val newGroupIdentities = mutableSetOf<GroupIdentity>()
        try {
            databaseProvider.writableDatabase.runTransaction {
                for (group in groups) {
                    val groupRowId = with(insertGroupStatement) {
                        clearBindings()
                        bindString(1, group.creatorIdentity)
                        bindString(2, group.groupId)
                        bindInstant(3, group.createdAt)
                        bindStringOrNull(4, group.name)
                        bindInstantOrNull(5, group.lastUpdate)
                        bindInstantOrNull(6, group.synchronizedAt)
                        bindLong(7, group.conversationVisibility.serializedValue.toLong())
                        bindLong(8, group.conversationCategory.toLong())
                        bindLong(9, group.colorIndex.toLong())
                        bindStringOrNull(10, group.groupDescription)
                        bindInstantOrNull(11, group.groupDescriptionChangedAt)
                        bindLong(12, group.userState.value.toLong())
                        bindLongOrNull(13, group.notificationTriggerPolicyOverridePolicy?.toLong())
                        bindInstantOrNull(14, group.notificationTriggerPolicyOverrideExpiresAt)
                        bindLong(15, group.spamReportingState.toLong())
                        executeInsert()
                            .also { rowId ->
                                if (rowId < 0) {
                                    throw SQLiteException("Insert group failed")
                                }
                            }
                    }
                    for (memberIdentity in group.members) {
                        with(insertGroupMemberStatement) {
                            clearBindings()
                            bindString(1, memberIdentity)
                            bindLong(2, groupRowId)
                            executeInsert()
                                .also {
                                    if (it < 0) {
                                        throw SQLiteException("Insert group member failed")
                                    }
                                }
                        }
                    }
                    newGroupIdentities.add(
                        GroupIdentity(
                            creatorIdentity = group.creatorIdentity,
                            groupId = GroupId(group.groupId).toLong(),
                        ),
                    )
                }
            }
        } catch (e: SQLiteException) {
            logger.error("Failed to insert group or member", e)
            throw DatabaseException("Failed to insert group or member", e)
        } finally {
            insertGroupStatement.close()
            insertGroupMemberStatement.close()
        }
        return newGroupIdentities
    }

    override fun removeGroup(localDbId: Long) {
        // Remove messages
        databaseProvider.writableDatabase.delete(
            table = GroupMessageModel.TABLE,
            whereClause = "${GroupMessageModel.COLUMN_GROUP_ID} = ?",
            whereArgs = arrayOf(localDbId),
        )

        // Remove members
        databaseProvider.writableDatabase.delete(
            table = GroupMemberModel.TABLE,
            whereClause = "${GroupMemberModel.COLUMN_GROUP_ID} = ?",
            whereArgs = arrayOf(localDbId),
        )

        // Remove incoming group sync request log model. Note that outgoing group sync request logs
        // must not be removed as they need to be persisted to prevent sending sync requests too
        // often.
        databaseProvider.writableDatabase.delete(
            table = IncomingGroupSyncRequestLogModel.TABLE,
            whereClause = "${IncomingGroupSyncRequestLogModel.COLUMN_GROUP_ID} = ?",
            whereArgs = arrayOf(localDbId),
        )

        // TODO(ANDR-3633): Remove group calls and polls here as they are also located in the
        //  database.

        // Remove the group itself
        databaseProvider.writableDatabase.delete(
            table = GroupModelOld.TABLE,
            whereClause = "${GroupModelOld.COLUMN_ID} = ?",
            whereArgs = arrayOf(localDbId),
        )
    }

    override fun getAllGroups(): Collection<DbGroup> {
        val query = SupportSQLiteQueryBuilder.builder(GroupModelOld.TABLE)
            .columns(null)
            .selection("TRUE", emptyArray())
            .create()

        return databaseProvider.readableDatabase.query(query)
            .map { cursor ->
                cursor.getGroup()
            }
    }

    override fun getAllArchivedGroups(): Collection<DbGroup> {
        val query = SupportSQLiteQueryBuilder
            .builder(GroupModelOld.TABLE)
            .columns(null)
            .selection(
                GroupModelOld.COLUMN_CONVERSATION_VISIBILITY + " = ?",
                arrayOf(ConversationVisibility.ARCHIVED.serializedValue),
            ).create()
        return databaseProvider.readableDatabase.query(query)
            .map { cursor ->
                cursor.getGroup()
            }
    }

    override fun getGroupsByCreator(identity: Identity): Collection<DbGroup> =
        databaseProvider.readableDatabase.runQuery(
            table = GroupModelOld.TABLE,
            selection = "${GroupModelOld.COLUMN_CREATOR_IDENTITY} = ?",
            selectionArgs = arrayOf(identity.value),
        )
            .map { cursor ->
                cursor.getGroup()
            }

    override fun getGroupByGroupDatabaseId(groupDatabaseId: GroupDatabaseId): DbGroup? =
        getGroup { queryBuilder ->
            queryBuilder.selection(
                selection = "${GroupModelOld.COLUMN_ID} = ?",
                bindArgs = arrayOf(groupDatabaseId),
            )
        }

    override fun getGroupByGroupIdentity(groupIdentity: GroupIdentity): DbGroup? {
        val creatorIdentitySelection = "${GroupModelOld.COLUMN_CREATOR_IDENTITY} = ?"
        val groupIdSelection = "${GroupModelOld.COLUMN_API_GROUP_ID} = ?"
        val creatorIdentitySelectionArg = groupIdentity.creatorIdentity
        val groupIdSelectionArg = groupIdentity.apiGroupIdHexString
        val selection = "$creatorIdentitySelection AND $groupIdSelection"
        val selectionArgs = arrayOf(creatorIdentitySelectionArg, groupIdSelectionArg)

        return getGroup {
            it.selection(selection, selectionArgs)
        }
    }

    /**
     * **Query:**
     * ```
     * SELECT * FROM m_group
     *  WHERE (apiGroupId, creatorIdentity) IN ((?, ?), ..., (?, ?))
     * ```
     */
    override fun getGroupsByGroupIdentities(groupIdentities: Set<GroupIdentity>): Set<DbGroup> {
        if (groupIdentities.isEmpty()) {
            return emptySet()
        }
        val groups = mutableSetOf<DbGroup>()
        // Use half of the max size because the query uses 2 placeholders per group identity
        val chunkSize = MAX_VARIABLE_NUMBER / 2
        groupIdentities
            .chunked(chunkSize)
            .forEach { groupIdentitiesChunk ->
                val placeholders = groupIdentitiesChunk.joinToString { "(?, ?)" }
                val sql = """
                    SELECT * FROM ${GroupModelOld.TABLE}
                    WHERE (${GroupModelOld.COLUMN_API_GROUP_ID}, ${GroupModelOld.COLUMN_CREATOR_IDENTITY}) IN ($placeholders)
                """.trimIndent()
                val bindArgs = buildList(groupIdentitiesChunk.size * 2) {
                    groupIdentitiesChunk.forEach { groupIdentity ->
                        add(groupIdentity.apiGroupIdHexString)
                        add(groupIdentity.creatorIdentity)
                    }
                }.toTypedArray()
                databaseProvider
                    .readableDatabase
                    .rawQuery(sql, bindArgs)
                    .use { cursor ->
                        while (cursor.moveToNext()) {
                            groups.add(cursor.getGroup())
                        }
                    }
            }
        return groups
    }

    /**
     * **Query:**
     * ```
     * SELECT COUNT(*)
     *   FROM m_group
     *  WHERE (apiGroupId, creatorIdentity) IN ((?, ?), (?, ?), ...)
     * ```
     */
    override fun allGroupsExist(groupIdentities: Set<GroupIdentity>): Boolean {
        if (groupIdentities.isEmpty()) {
            return true
        }
        // Use half of the max size because the query uses 2 placeholders per group identity
        val chunkSize = MAX_VARIABLE_NUMBER / 2
        groupIdentities.chunked(chunkSize).forEach { groupIdentitiesChunk ->
            val placeholders = groupIdentitiesChunk.joinToString { "(?, ?)" }
            val sql = """
                SELECT COUNT(*)
                FROM ${GroupModelOld.TABLE}
                WHERE (${GroupModelOld.COLUMN_API_GROUP_ID}, ${GroupModelOld.COLUMN_CREATOR_IDENTITY}) IN ($placeholders)
            """.trimIndent()
            val bindArgs = buildList(groupIdentitiesChunk.size * 2) {
                groupIdentitiesChunk.forEach { groupIdentity ->
                    add(groupIdentity.apiGroupIdHexString)
                    add(groupIdentity.creatorIdentity)
                }
            }.toTypedArray()
            val count = databaseProvider.readableDatabase.rawQuery(sql, bindArgs)
                .firstOrNull { cursor ->
                    cursor.getLong(0)
                }
            if (count == null || count < groupIdentitiesChunk.size) {
                return false
            }
        }
        return true
    }

    override fun getGroupDatabaseId(groupIdentity: GroupIdentity): Long? {
        val query = SupportSQLiteQueryBuilder.builder(GroupModelOld.TABLE)
            .columns(
                arrayOf(GroupModelOld.COLUMN_ID),
            ).selection(
                GroupModelOld.COLUMN_API_GROUP_ID + "=? AND " + GroupModelOld.COLUMN_CREATOR_IDENTITY + "=?",
                arrayOf<String?>(groupIdentity.apiGroupIdHexString, groupIdentity.creatorIdentity),
            ).create()

        return databaseProvider.readableDatabase.query(query)
            .firstOrNull { cursor ->
                cursor.getLong(cursor.getColumnIndexOrThrow(GroupModelOld.COLUMN_ID))
            }
    }

    /**
     * **Query:**
     * ```
     * SELECT id, apiGroupId, creatorIdentity
     *   FROM m_group
     *  WHERE (apiGroupId, creatorIdentity) IN ((?, ?), (?, ?), ...)
     * ```
     */
    override fun getGroupDatabaseIdsByGroupIdentities(groupIdentities: Set<GroupIdentity>): Map<GroupIdentity, GroupDatabaseId> {
        if (groupIdentities.isEmpty()) {
            return emptyMap()
        }
        // Use half of the max size because the query uses 2 placeholders per group identity
        val results = mutableMapOf<GroupIdentity, GroupDatabaseId>()
        val chunkSize = MAX_VARIABLE_NUMBER / 2
        groupIdentities.chunked(chunkSize).forEach { groupIdentitiesChunk ->
            val placeholders = groupIdentitiesChunk.joinToString { "(?, ?)" }
            val sql = """
                SELECT ${GroupModelOld.COLUMN_ID}, ${GroupModelOld.COLUMN_API_GROUP_ID}, ${GroupModelOld.COLUMN_CREATOR_IDENTITY}
                FROM ${GroupModelOld.TABLE}
                WHERE (${GroupModelOld.COLUMN_API_GROUP_ID}, ${GroupModelOld.COLUMN_CREATOR_IDENTITY}) IN ($placeholders)
            """.trimIndent()
            val bindArgs = buildList(groupIdentitiesChunk.size * 2) {
                groupIdentitiesChunk.forEach { groupIdentity ->
                    add(groupIdentity.apiGroupIdHexString)
                    add(groupIdentity.creatorIdentity)
                }
            }.toTypedArray()
            databaseProvider.readableDatabase.rawQuery(sql, bindArgs).use { cursor ->
                while (cursor.moveToNext()) {
                    val groupDatabaseId = cursor.getLong(
                        cursor.getColumnIndexOrThrow(GroupModelOld.COLUMN_ID),
                    )
                    val groupApiId = cursor.getString(
                        cursor.getColumnIndexOrThrow(GroupModelOld.COLUMN_API_GROUP_ID),
                    )
                    val creatorIdentity = cursor.getString(
                        cursor.getColumnIndexOrThrow(GroupModelOld.COLUMN_CREATOR_IDENTITY),
                    )
                    val groupIdentity = GroupIdentity(
                        creatorIdentity = creatorIdentity,
                        groupId = GroupId(groupApiId).toLong(),
                    )
                    results[groupIdentity] = groupDatabaseId
                }
            }
        }
        return results
    }

    private fun getGroup(addSelection: (SupportSQLiteQueryBuilder) -> Unit): DbGroup? =
        databaseProvider.readableDatabase.query(
            SupportSQLiteQueryBuilder.builder(GroupModelOld.TABLE)
                .columns(
                    arrayOf(
                        GroupModelOld.COLUMN_ID,
                        GroupModelOld.COLUMN_API_GROUP_ID,
                        GroupModelOld.COLUMN_NAME,
                        GroupModelOld.COLUMN_CREATOR_IDENTITY,
                        GroupModelOld.COLUMN_CREATED_AT,
                        GroupModelOld.COLUMN_SYNCHRONIZED_AT,
                        GroupModelOld.COLUMN_LAST_UPDATE,
                        GroupModelOld.COLUMN_CONVERSATION_VISIBILITY,
                        GroupModelOld.COLUMN_CONVERSATION_CATEGORY,
                        GroupModelOld.COLUMN_COLOR_INDEX,
                        GroupModelOld.COLUMN_GROUP_DESC,
                        GroupModelOld.COLUMN_GROUP_DESC_CHANGED_TIMESTAMP,
                        GroupModelOld.COLUMN_USER_STATE,
                        GroupModelOld.COLUMN_NOTIFICATION_TRIGGER_POLICY_OVERRIDE_POLICY,
                        GroupModelOld.COLUMN_NOTIFICATION_TRIGGER_POLICY_OVERRIDE_EXPIRES_AT,
                        GroupModelOld.COLUMN_SPAM_REPORTING_STATE,
                    ),
                )
                .apply(addSelection)
                .create(),
        )
            .firstOrNull { cursor ->
                cursor.getGroup()
            }

    override fun updateGroup(group: DbGroup) {
        val localGroupDbId = getLocalGroupDbId(group)

        // First update general group information
        val contentValues = buildContentValues { update(group) }

        databaseProvider.writableDatabase.update(
            table = GroupModelOld.TABLE,
            conflictAlgorithm = SQLiteDatabase.CONFLICT_ROLLBACK,
            values = contentValues,
            whereClause = "${GroupModelOld.COLUMN_ID} = ?",
            whereArgs = arrayOf(localGroupDbId),
        )

        // Then update group members
        updateGroupMembers(localGroupDbId, group.members)
    }

    /**
     * **Query:**
     * ```
     * SELECT EXISTS(
     *  SELECT 1 FROM m_group
     *   WHERE apiGroupId = ?
     *     AND creatorIdentity = ?
     *  LIMIT 1
     * )
     * ```
     */
    override fun groupExists(groupIdentity: GroupIdentity): Boolean =
        databaseProvider.readableDatabase.exists(
            table = GroupModelOld.TABLE,
            selection = GroupModelOld.COLUMN_API_GROUP_ID + " = ? AND " + GroupModelOld.COLUMN_CREATOR_IDENTITY + " = ?",
            selectionArgs = arrayOf(groupIdentity.apiGroupIdHexString, groupIdentity.creatorIdentity),
        )

    override fun anyGroupExists(groupIdentities: Set<GroupIdentity>): Boolean {
        if (groupIdentities.isEmpty()) {
            return false
        }
        return if (groupIdentities.size > (MAX_VARIABLE_NUMBER / 2)) {
            anyGroupExistsInternalChunked(groupIdentities)
        } else {
            anyGroupExistsInternal(groupIdentities)
        }
    }

    /**
     * Checks if *any* of the given [groupIdentities] exist.
     *
     * This query uses 2 placeholders per given [GroupIdentity]. If the number of [groupIdentities] is greater than `MAX_VARIABLE_NUMBER / 2`,
     * use [anyGroupExistsInternalChunked] instead.
     *
     * **Query:**
     * ```
     * SELECT EXISTS (
     *   SELECT 1 FROM m_group
     *    WHERE (apiGroupId, creatorIdentity) IN ((?, ?), ..., (?, ?))
     *    LIMIT 1
     * )
     * ```
     */
    private fun anyGroupExistsInternal(groupIdentities: Set<GroupIdentity>): Boolean {
        if (groupIdentities.isEmpty()) {
            return false
        }
        val placeholders = groupIdentities.joinToString { "(?, ?)" }
        val sql = """
            SELECT EXISTS (
              SELECT 1 FROM ${GroupModelOld.TABLE}
              WHERE (${GroupModelOld.COLUMN_API_GROUP_ID}, ${GroupModelOld.COLUMN_CREATOR_IDENTITY}) IN ($placeholders)
              LIMIT 1
            )
        """.trimIndent()
        val bindingArgs =
            buildList {
                groupIdentities.forEach { groupIdentity ->
                    add(groupIdentity.apiGroupIdHexString)
                    add(groupIdentity.creatorIdentity)
                }
            }.toTypedArray()
        return databaseProvider
            .readableDatabase
            .rawQuery(sql, bindingArgs)
            .firstOrNull { cursor ->
                cursor.getInt(0) == 1
            }
            ?: false
    }

    /**
     * Checks if *any* of the given [groupIdentities] exist.
     *
     * The check is performed in chunks to not surpass the max variable count of Sqlite.
     *
     * @see MAX_VARIABLE_NUMBER
     * @see anyGroupExistsInternal
     */
    private fun anyGroupExistsInternalChunked(groupIdentities: Set<GroupIdentity>): Boolean {
        if (groupIdentities.isEmpty()) {
            return false
        }
        // Use half of the max size because the query uses 2 placeholders per group identity
        val chunkSize = MAX_VARIABLE_NUMBER / 2
        databaseProvider.readableDatabase.runTransaction {
            for (groupIdentitiesChunk in groupIdentities.chunked(chunkSize)) {
                val anyGroupExists = anyGroupExistsInternal(groupIdentitiesChunk.toSet())
                if (anyGroupExists) {
                    return true
                }
            }
        }
        return false
    }

    /**
     *  **Query:**
     *
     *  ```
     *  SELECT EXISTS (
     *   SELECT 1
     *   FROM group_member gm
     *   JOIN m_group g ON g.id = gm.groupId
     *   WHERE gm.identity = ?
     *     AND g.userState = ?
     *
     *   UNION ALL
     *
     *   SELECT 1
     *   FROM m_group
     *   WHERE creatorIdentity = ?
     *     AND userState = ?
     * )
     * ```
     */
    override fun isPartOfAnyGroupWithUserState(contactIdentity: IdentityString, userState: UserState): Boolean =
        databaseProvider.readableDatabase.query(
            """
                SELECT EXISTS (
                  SELECT 1
                  FROM ${GroupMemberModel.TABLE} gm
                  JOIN ${GroupModelOld.TABLE} g ON g.${GroupModelOld.COLUMN_ID} = gm.${GroupMemberModel.COLUMN_GROUP_ID}
                  WHERE gm.${GroupMemberModel.COLUMN_IDENTITY} = ?
                    AND g.${GroupModelOld.COLUMN_USER_STATE} = ?

                  UNION ALL

                  SELECT 1
                  FROM ${GroupModelOld.TABLE}
                  WHERE ${GroupModelOld.COLUMN_CREATOR_IDENTITY} = ?
                    AND ${GroupModelOld.COLUMN_USER_STATE} = ?
                )
            """.trimIndent(),
            arrayOf<Any>(contactIdentity, userState.value, contactIdentity, userState.value),
        )
            .firstOrNull { cursor ->
                cursor.getInt(0) == 1
            }
            ?: false

    /**
     * **Query:**
     *
     * ```
     * SELECT EXISTS (
     *   SELECT 1 FROM group_member WHERE identity = ?
     *   UNION ALL
     *   SELECT 1 FROM m_group WHERE creatorIdentity = ?
     * )
     * ```
     */
    override fun isPartOfAnyGroup(contactIdentity: IdentityString): Boolean =
        databaseProvider.readableDatabase.query(
            """
                SELECT EXISTS (
                  SELECT 1 FROM ${GroupMemberModel.TABLE} WHERE ${GroupMemberModel.COLUMN_IDENTITY} = ?
                  UNION ALL
                  SELECT 1 FROM ${GroupModelOld.TABLE} WHERE ${GroupModelOld.COLUMN_CREATOR_IDENTITY} = ?
                )
            """.trimIndent(),
            arrayOf(contactIdentity, contactIdentity),
        )
            .firstOrNull { cursor ->
                cursor.getInt(0) == 1
            }
            ?: false

    /**
     * **Query:**
     *
     * ```
     * SELECT apiGroupId, creatorIdentity
     *   FROM m_group
     * ```
     */
    override fun getAllGroupIdentities(): Set<GroupIdentity> =
        databaseProvider.readableDatabase.query(
            "SELECT ${GroupModelOld.COLUMN_API_GROUP_ID}, ${GroupModelOld.COLUMN_CREATOR_IDENTITY} FROM ${GroupModelOld.TABLE}",
        )
            .map { cursor ->
                val groupId = cursor.getString(
                    cursor.getColumnIndexOrThrow(GroupModelOld.COLUMN_API_GROUP_ID),
                )
                val creatorIdentity = cursor.getString(
                    cursor.getColumnIndexOrThrow(GroupModelOld.COLUMN_CREATOR_IDENTITY),
                )
                GroupIdentity(creatorIdentity, GroupId(groupId).toLong())
            }
            .toSet()

    private fun Cursor.getGroup(): DbGroup {
        val localDbId = getLong(getColumnIndexOrThrow(GroupModelOld.COLUMN_ID))
        val creatorIdentity = getString(getColumnIndexOrThrow(GroupModelOld.COLUMN_CREATOR_IDENTITY))
        val groupId = getString(getColumnIndexOrThrow(GroupModelOld.COLUMN_API_GROUP_ID))
        val name = getStringOrNull(getColumnIndexOrThrow(GroupModelOld.COLUMN_NAME))
        val createdAt = getInstant(getColumnIndexOrThrow(GroupModelOld.COLUMN_CREATED_AT))
        val synchronizedAt = getInstantOrNull(getColumnIndexOrThrow(GroupModelOld.COLUMN_SYNCHRONIZED_AT))
        val lastUpdate = getInstantOrNull(getColumnIndexOrThrow(GroupModelOld.COLUMN_LAST_UPDATE))
        val conversationVisibility = getInt(getColumnIndexOrThrow(GroupModelOld.COLUMN_CONVERSATION_VISIBILITY))
            .let { conversationVisibilityValue ->
                ConversationVisibility.deserialize(conversationVisibilityValue) ?: run {
                    logger.error(
                        "Conversation visibility value of group is out of range: {}. Falling back to {}.",
                        conversationVisibilityValue,
                        ConversationVisibility.NORMAL,
                    )
                    // We use normal as fallback in case we cannot deserialize the conversation visibility
                    ConversationVisibility.NORMAL
                }
            }
        val conversationCategory = getInt(getColumnIndexOrThrow(GroupModelOld.COLUMN_CONVERSATION_CATEGORY))
        val colorIndex = getInt(getColumnIndexOrThrow(GroupModelOld.COLUMN_COLOR_INDEX))
        val groupDesc = getStringOrNull(getColumnIndexOrThrow(GroupModelOld.COLUMN_GROUP_DESC))
        val groupDescChangedAt = getInstantOrNull(getColumnIndexOrThrow(GroupModelOld.COLUMN_GROUP_DESC_CHANGED_TIMESTAMP))
        val members = getGroupMembers(localDbId)
        val userStateValue = getInt(getColumnIndexOrThrow(GroupModelOld.COLUMN_USER_STATE))
        val userState = UserState.getByValue(userStateValue) ?: run {
            logger.error("Invalid group user state: {}", userStateValue)
            // We use member as fallback to not accidentally remove the user from the group
            UserState.MEMBER
        }
        val notificationTriggerPolicyOverridePolicy =
            getIntOrNull(getColumnIndexOrThrow(GroupModelOld.COLUMN_NOTIFICATION_TRIGGER_POLICY_OVERRIDE_POLICY))
        val notificationTriggerPolicyOverrideExpiresAt =
            getInstantOrNull(getColumnIndexOrThrow(GroupModelOld.COLUMN_NOTIFICATION_TRIGGER_POLICY_OVERRIDE_EXPIRES_AT))
        val spamReportingState = getInt(getColumnIndexOrThrow(GroupModelOld.COLUMN_SPAM_REPORTING_STATE))

        return DbGroup(
            creatorIdentity = creatorIdentity,
            groupId = groupId,
            name = name,
            createdAt = createdAt,
            synchronizedAt = synchronizedAt,
            lastUpdate = lastUpdate,
            conversationVisibility = conversationVisibility,
            conversationCategory = conversationCategory,
            colorIndex = colorIndex,
            groupDescription = groupDesc,
            groupDescriptionChangedAt = groupDescChangedAt,
            members = members.let { members ->
                Collections.unmodifiableSet(members)
            },
            userState = userState,
            notificationTriggerPolicyOverridePolicy = notificationTriggerPolicyOverridePolicy,
            notificationTriggerPolicyOverrideExpiresAt = notificationTriggerPolicyOverrideExpiresAt,
            spamReportingState = spamReportingState,
        )
    }

    private fun ContentValues.update(group: DbGroup) {
        // Note: creator identity, group id, and created at cannot be updated
        put(GroupModelOld.COLUMN_NAME, group.name)
        put(GroupModelOld.COLUMN_LAST_UPDATE, group.lastUpdate)
        put(GroupModelOld.COLUMN_SYNCHRONIZED_AT, group.synchronizedAt)
        put(GroupModelOld.COLUMN_CONVERSATION_VISIBILITY, group.conversationVisibility.serializedValue)
        put(GroupModelOld.COLUMN_CONVERSATION_CATEGORY, group.conversationCategory)
        put(GroupModelOld.COLUMN_COLOR_INDEX, group.colorIndex)
        put(GroupModelOld.COLUMN_GROUP_DESC, group.groupDescription)
        put(GroupModelOld.COLUMN_GROUP_DESC_CHANGED_TIMESTAMP, group.groupDescriptionChangedAt)
        put(GroupModelOld.COLUMN_USER_STATE, group.userState.value)
        put(GroupModelOld.COLUMN_NOTIFICATION_TRIGGER_POLICY_OVERRIDE_POLICY, group.notificationTriggerPolicyOverridePolicy)
        put(GroupModelOld.COLUMN_NOTIFICATION_TRIGGER_POLICY_OVERRIDE_EXPIRES_AT, group.notificationTriggerPolicyOverrideExpiresAt)
        put(GroupModelOld.COLUMN_SPAM_REPORTING_STATE, group.spamReportingState)
    }

    private fun getLocalGroupDbId(group: DbGroup): Long {
        val creatorIdentitySelection = "${GroupModelOld.COLUMN_CREATOR_IDENTITY} = ?"
        val groupIdSelection = "${GroupModelOld.COLUMN_API_GROUP_ID} = ?"
        val creatorIdentitySelectionArg = group.creatorIdentity
        val groupIdSelectionArg = group.groupId
        val selection = "$creatorIdentitySelection AND $groupIdSelection"
        val selectionArgs = arrayOf(creatorIdentitySelectionArg, groupIdSelectionArg)

        return databaseProvider.readableDatabase.query(
            SupportSQLiteQueryBuilder.builder(GroupModelOld.TABLE)
                .columns(arrayOf(GroupModelOld.COLUMN_ID))
                .selection(selection, selectionArgs)
                .create(),
        )
            .firstOrNull { cursor ->
                cursor.getLong(cursor.getColumnIndexOrThrow(GroupModelOld.COLUMN_ID))
            }
            ?: throw DatabaseException("Could not find a group with creator ${group.creatorIdentity} and id ${group.groupId}")
    }

    private fun getGroupMembers(localDbId: Long): Set<String> =
        databaseProvider.readableDatabase.query(
            SupportSQLiteQueryBuilder.builder(GroupMemberModel.TABLE)
                .columns(arrayOf(GroupMemberModel.COLUMN_IDENTITY))
                .selection("${GroupMemberModel.COLUMN_GROUP_ID} = ?", arrayOf(localDbId))
                .create(),
        )
            .map { cursor ->
                cursor.getString(
                    cursor.getColumnIndexOrThrow(GroupMemberModel.COLUMN_IDENTITY),
                )
            }
            .toSet()

    private fun updateGroupMembers(localDbId: Long, members: Set<String>) {
        // First remove all members that are not part of the group anymore
        val whereGroupId = "${GroupMemberModel.COLUMN_GROUP_ID} = ?"
        val whereNotMember = "${GroupMemberModel.COLUMN_IDENTITY} NOT IN ( ${makePlaceholders(members.size)} )"

        databaseProvider.writableDatabase.delete(
            table = GroupMemberModel.TABLE,
            whereClause = "$whereGroupId AND $whereNotMember",
            whereArgs = (listOf(localDbId) + members).toTypedArray<Any>(),
        )

        // Add all members (if not already exists)
        val existingMembers = getGroupMembers(localDbId)
        val contentValuesList = (members - existingMembers).map { memberIdentity ->
            buildContentValues {
                put(GroupMemberModel.COLUMN_IDENTITY, memberIdentity)
                put(GroupMemberModel.COLUMN_GROUP_ID, localDbId)
            }
        }

        contentValuesList.forEach { contentValues ->
            databaseProvider.writableDatabase.insert(
                table = GroupMemberModel.TABLE,
                conflictAlgorithm = SQLiteDatabase.CONFLICT_FAIL,
                values = contentValues,
            )
        }
    }

    companion object {
        private const val COLUMN_CONTACTS_IDENTITY = ContactModel.TABLE + "." + ContactModel.COLUMN_IDENTITY
        private const val COLUMN_AVAILABILITY_STATUS_IDENTITY = DbAvailabilityStatus.TABLE + "." + DbAvailabilityStatus.COLUMN_IDENTITY
        private const val COLUMN_AVAILABILITY_STATUS_CATEGORY = DbAvailabilityStatus.TABLE + "." + DbAvailabilityStatus.COLUMN_CATEGORY
        private const val COLUMN_AVAILABILITY_STATUS_DESCRIPTION = DbAvailabilityStatus.TABLE + "." + DbAvailabilityStatus.COLUMN_DESCRIPTION

        /**
         * Sqlite has a max variable number (usually called `SQLITE_MAX_VARIABLE_NUMBER`). This value used to be 999 for historical reasons. In some
         * newer versions, the default is 32766, but this is likely not the case for all android versions we support. Therefore, we define a lower
         * bound to be on the safe side.
         *
         * This value represents what we use as max amount of variables and not what actually is supported.
         */
        const val MAX_VARIABLE_NUMBER = 500
    }
}
