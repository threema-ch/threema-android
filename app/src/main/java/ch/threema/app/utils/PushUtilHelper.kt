package ch.threema.app.utils

import ch.threema.app.startup.awaitAppReady
import ch.threema.localcrypto.MasterKeyManager
import kotlinx.coroutines.runBlocking

/**
 * This object only exists to allow [PushUtil] to make use of suspend functions.
 */
object PushUtilHelper {
    @JvmStatic
    fun isProtected(masterKeyManager: MasterKeyManager): Boolean = runBlocking {
        masterKeyManager.isProtected()
    }

    @JvmStatic
    fun blockingAwaitAppReady() = runBlocking {
        awaitAppReady()
    }
}
