package ch.threema.app.stores

import androidx.annotation.AnyThread
import java.time.Instant
import kotlinx.coroutines.flow.Flow

interface PreferenceStore {
    @AnyThread
    fun remove(key: String)

    @AnyThread
    fun remove(keys: Set<String>)

    @AnyThread
    fun save(key: String, value: String?)

    @AnyThread
    fun save(key: String, value: Map<String, String?>)

    /**
     * Warning: strings in array must NOT contain ";" characters.
     */
    @AnyThread
    fun save(key: String, value: Array<String>)

    @AnyThread
    fun save(key: String, value: Set<String>)

    @AnyThread
    fun save(key: String, value: Int)

    @AnyThread
    fun save(key: String, value: Boolean)

    @AnyThread
    fun save(key: String, value: ByteArray)

    @AnyThread
    fun save(key: String, value: Long)

    @AnyThread
    fun save(key: String, value: Float)

    @AnyThread
    fun save(key: String, value: Instant?)

    @AnyThread
    fun getString(key: String): String?

    @AnyThread
    fun getLong(key: String) = getLong(key, defaultValue = 0L)

    @AnyThread
    fun getLong(key: String, defaultValue: Long): Long

    @AnyThread
    fun getInt(key: String) = getInt(key, defaultValue = 0)

    @AnyThread
    fun getInt(key: String, defaultValue: Int): Int

    @AnyThread
    fun getFloat(key: String) = getFloat(key, defaultValue = 0f)

    @AnyThread
    fun getFloat(key: String, defaultValue: Float): Float

    @AnyThread
    fun getBoolean(key: String) = getBoolean(key, defaultValue = false)

    @AnyThread
    fun getBoolean(key: String, defaultValue: Boolean): Boolean

    @AnyThread
    fun getBytes(key: String): ByteArray?

    @AnyThread
    fun getInstant(key: String): Instant?

    @AnyThread
    fun getStringArray(key: String): Array<String>?

    @AnyThread
    fun getMap(key: String): Map<String, String?>

    @AnyThread
    fun getStringSet(key: String): Set<String>?

    @AnyThread
    fun watchString(key: String): Flow<String?>

    @AnyThread
    fun watchBoolean(key: String) = watchBoolean(key, defaultValue = false)

    @AnyThread
    fun watchBoolean(key: String, defaultValue: Boolean): Flow<Boolean>

    @AnyThread
    fun watchLong(key: String) = watchLong(key, defaultValue = 0L)

    @AnyThread
    fun watchLong(key: String, defaultValue: Long): Flow<Long>

    @AnyThread
    fun watchInt(key: String): Flow<Int> = watchInt(key, defaultValue = 0)

    @AnyThread
    fun watchInt(key: String, defaultValue: Int): Flow<Int>

    @AnyThread
    fun watchInstant(key: String): Flow<Instant?>

    @AnyThread
    fun containsKey(key: String): Boolean

    @AnyThread
    fun clear()

    companion object {
        const val PREFS_IDENTITY = "identity"
        const val PREFS_SERVER_GROUP = "server_group"
        const val PREFS_PUBLIC_KEY = "public_key"
        const val PREFS_PUBLIC_NICKNAME = "nickname"
        const val PREFS_LINKED_EMAIL = "linked_email"
        const val PREFS_LINKED_MOBILE = "linked_mobile"
        const val PREFS_LINKED_EMAIL_PENDING = "linked_mobile_pending" // typo
        const val PREFS_LINKED_MOBILE_PENDING = "linked_mobile_pending_since"
        const val PREFS_MOBILE_VERIFICATION_ID = "linked_mobile_verification_id"
        const val PREFS_LAST_REVOCATION_KEY_SET = "last_revocation_key_set"
        const val PREFS_REVOCATION_KEY_CHECKED = "revocation_key_checked"
        const val PREFS_MD_MEDIATOR_MAX_SLOTS = "md_mediator_max_slots"
    }
}
