package ch.threema.app.stores

import androidx.annotation.WorkerThread
import ch.threema.localcrypto.exceptions.MasterKeyLockedException
import java.io.IOException
import kotlinx.coroutines.flow.Flow

interface EncryptedPreferenceStore {

    @WorkerThread
    fun remove(key: String)

    /**
     * @throws MasterKeyLockedException if the master key is locked
     * @throws IOException if encrypting or writing the value fails
     */
    @WorkerThread
    fun save(key: String, value: String?)

    /**
     * @throws MasterKeyLockedException if the master key is locked
     * @throws IOException if encrypting or writing the value fails
     */
    @WorkerThread
    fun save(key: String, value: Map<String, String?>?)

    /**
     * Warning: strings in array must NOT contain ";" characters and must NOT be empty.
     *
     * @throws MasterKeyLockedException if the master key is locked
     * @throws IOException if encrypting or writing the value fails
     */
    @WorkerThread
    fun save(key: String, value: Array<String>?)

    /**
     * @throws MasterKeyLockedException if the master key is locked
     * @throws IOException if encrypting or writing the value fails
     */
    @WorkerThread
    fun save(key: String, value: ByteArray?)

    /**
     * @throws MasterKeyLockedException if the master key is locked
     * @throws IOException if reading or decrypting the stored value fails
     * @return The stored string, or null if no such value is stored
     */
    @WorkerThread
    fun getString(key: String): String?

    /**
     * @throws MasterKeyLockedException if the master key is locked
     * @throws IOException if reading or decrypting the stored value fails
     * @return The stored bytes, or null if no such value is stored
     */
    @WorkerThread
    fun getBytes(key: String): ByteArray?

    /**
     * @throws MasterKeyLockedException if the master key is locked
     * @throws IOException if reading or decrypting the stored value fails
     */
    @WorkerThread
    fun getStringArray(key: String): Array<String>?

    /**
     * @throws MasterKeyLockedException if the master key is locked
     * @throws IOException if reading or decrypting the stored value fails
     * @return The stored map, or null if no such value is stored or if the value is not a valid map
     */
    @WorkerThread
    fun getMap(key: String): Map<String, String?>?

    fun watchString(key: String): Flow<String?>

    @WorkerThread
    fun containsKey(key: String): Boolean

    @WorkerThread
    fun clear()

    companion object {
        const val PREFS_PRIVATE_KEY = "private_key"
        const val PREFS_MD_PROPERTIES = "md_properties"
    }
}
