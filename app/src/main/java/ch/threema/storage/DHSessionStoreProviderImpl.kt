package ch.threema.storage

import android.content.Context
import ch.threema.base.utils.getThreemaLogger
import ch.threema.common.DispatcherProvider
import ch.threema.common.deleteOrThrow
import ch.threema.domain.stores.DHSessionStore
import ch.threema.domain.stores.DHSessionStoreProvider
import ch.threema.localcrypto.MasterKey
import java.io.IOException
import kotlinx.coroutines.withContext

private val logger = getThreemaLogger("DHSessionStoreProviderImpl")

class DHSessionStoreProviderImpl(
    private val appContext: Context,
    private val dispatcherProvider: DispatcherProvider,
) : DHSessionStoreProvider {

    private var _dhSessionStore: DHSessionStore? = null

    override val dhSessionStore: DHSessionStore
        get() = _dhSessionStore ?: error("cannot access DH session store while it's closed")

    suspend fun open(masterKey: MasterKey) = withContext(dispatcherProvider.io) {
        check(_dhSessionStore == null)

        // We create the DH session store here and execute a null operation on it to prevent
        // the app from being launched when the database is downgraded.
        val dhSessionStore = SQLDHSessionStore(appContext, masterKey.value)
        _dhSessionStore = try {
            dhSessionStore.executeNull()
            dhSessionStore
        } catch (e: Exception) {
            logger.error("Could not execute a statement on the DH session database", e)
            // The database file seems to be corrupt, therefore we delete the file and start a fresh one
            deleteDatabaseFile()
            SQLDHSessionStore(appContext, masterKey.value)
        }
    }

    private fun deleteDatabaseFile() {
        try {
            appContext.getDatabasePath(SQLDHSessionStore.DATABASE_NAME).deleteOrThrow()
        } catch (e: IOException) {
            logger.error("Failed to delete DH Session database", e)
        }
    }

    fun close() {
        _dhSessionStore?.close()
        _dhSessionStore = null
    }
}
