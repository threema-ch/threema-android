package ch.threema.app.stores

import ch.threema.android.writeAtomically
import ch.threema.base.utils.getThreemaLogger
import ch.threema.common.DispatcherProvider
import ch.threema.common.decodeFromStringOrNull
import ch.threema.localcrypto.MasterKeyProvider
import ch.threema.localcrypto.exceptions.MasterKeyLockedException
import java.io.File
import java.io.FileInputStream
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.isActive
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray

private val logger = getThreemaLogger("EncryptedPreferenceStoreImpl")

class EncryptedPreferenceStoreImpl(
    private val directory: File,
    private val masterKeyProvider: MasterKeyProvider,
    private val dispatcherProvider: DispatcherProvider,
) : BasePreferenceStore(), EncryptedPreferenceStore {
    /**
     * The actual value of [changeFlow] has no meaning, it is just incremented every time there is any change.
     */
    private val changeFlow = MutableStateFlow(0)

    private fun notifyChange() {
        changeFlow.value++
    }

    override fun remove(key: String) {
        synchronized(this) {
            val file = getEncryptedFile(key)
            if (file.exists()) {
                if (file.delete()) {
                    logger.info("Deleted encrypted file for key {}", key)
                    notifyChange()
                } else {
                    logger.error("Failed to delete encrypted file for key {}", key)
                }
            }
        }
    }

    override fun save(key: String, value: String?) {
        saveDataToEncryptedFile(key, value?.toByteArray())
    }

    override fun save(key: String, value: Map<String, String?>?) {
        save(key, value?.encodeToJsonArray()?.toString())
    }

    override fun save(key: String, value: Array<String>?) {
        saveDataToEncryptedFile(key, value?.encodeToString()?.toByteArray())
    }

    override fun save(key: String, value: ByteArray?) {
        saveDataToEncryptedFile(key, value)
    }

    override fun getString(key: String): String? =
        getDataFromEncryptedFile(key)?.decodeToString()

    override fun getStringArray(key: String): Array<String>? {
        val bytes = getDataFromEncryptedFile(key)
        return bytes?.decodeToString()?.decodeToStringArray()
    }

    override fun getMap(key: String): Map<String, String?>? {
        val bytes = getDataFromEncryptedFile(key)
            ?: return null
        val jsonArray = Json.decodeFromStringOrNull<JsonArray>(String(bytes))
        return jsonArray?.decodeToStringMap()
    }

    override fun getBytes(key: String): ByteArray? =
        getDataFromEncryptedFile(key)

    override fun watchString(key: String): Flow<String?> =
        watchLatest {
            getString(key)
        }

    override fun clear() {
        synchronized(this) {
            directory
                .listFiles { _, filename: String ->
                    filename.startsWith(ENCRYPTED_FILE_PREFIX)
                }
                ?.forEach { file ->
                    if (file.delete()) {
                        logger.info("Deleted encrypted file {}", file.name)
                    } else {
                        logger.error("Failed to delete encrypted file {}", file.name)
                    }
                }
            notifyChange()
        }
    }

    override fun containsKey(key: String): Boolean =
        getEncryptedFile(key).exists()

    private fun getEncryptedFile(key: String): File =
        File(directory, ENCRYPTED_FILE_PREFIX + key)

    private fun saveDataToEncryptedFile(key: String, data: ByteArray?) {
        if (data == null) {
            remove(key)
            return
        }
        val masterKey = masterKeyProvider.getMasterKey()
        val file = getEncryptedFile(key)
        try {
            synchronized(this) {
                file.writeAtomically { fileOutputStream ->
                    masterKey.encrypt(fileOutputStream).use { cipherOutputStream ->
                        cipherOutputStream.write(data)
                    }
                }
                notifyChange()
            }
        } catch (e: Exception) {
            logger.error("Failed to store encrypted file with key {}", key, e)
            throw e
        }
    }

    private fun getDataFromEncryptedFile(key: String): ByteArray? {
        val file = getEncryptedFile(key)
        if (!file.exists()) {
            return null
        }
        val masterKey = masterKeyProvider.getMasterKey()
        try {
            return FileInputStream(file).use { fileInputStream ->
                masterKey.decrypt(fileInputStream).use { cipherInputStream ->
                    cipherInputStream.readBytes()
                }
            }
        } catch (e: Exception) {
            logger.error("Failed to read data from encrypted file for key {}", key, e)
            throw e
        }
    }

    private fun <T> watchLatest(
        read: () -> T,
    ): Flow<T> =
        callbackFlow {
            while (isActive) {
                masterKeyProvider.awaitUnlocked()
                try {
                    changeFlow.collect {
                        send(read())
                    }
                } catch (_: MasterKeyLockedException) {
                    // If the master key gets locked, we loop back and wait for it to get unlocked again.
                    // We do NOT emit anything here on purpose, as the value itself has not changed.
                }
            }
        }
            .flowOn(dispatcherProvider.io)
            .conflate()
            .distinctUntilChanged()

    companion object {
        private const val ENCRYPTED_FILE_PREFIX = ".crs-"
    }
}
