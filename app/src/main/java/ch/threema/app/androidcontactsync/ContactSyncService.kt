package ch.threema.app.androidcontactsync

import android.content.Context
import android.os.UserManager
import androidx.annotation.WorkerThread
import androidx.core.content.getSystemService
import ch.threema.app.androidcontactsync.types.ContactSyncResult
import ch.threema.app.androidcontactsync.types.ContactSyncState
import ch.threema.app.managers.ListenerManager
import ch.threema.app.preference.service.SynchronizedSettingsService
import ch.threema.app.services.ContactService
import ch.threema.app.services.UserService
import ch.threema.app.startup.awaitAppReady
import ch.threema.app.utils.AndroidContactUtil
import ch.threema.base.utils.getThreemaLogger
import ch.threema.common.DispatcherProvider
import ch.threema.data.models.ModelDeletedException
import ch.threema.data.repositories.ContactModelRepository
import ch.threema.domain.models.VerificationLevel
import kotlin.coroutines.resume
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

private val logger = getThreemaLogger("ContactSyncService")

class ContactSyncService(
    private val appContext: Context,
    private val contactService: ContactService,
    private val userService: UserService,
    private val contactModelRepository: ContactModelRepository,
    private val synchronizedSettingsService: SynchronizedSettingsService,
    private val synchronizeAndroidContactsProcess: SynchronizeAndroidContactsProcess,
    private val androidContactUtil: AndroidContactUtil,
    private val dispatcherProvider: DispatcherProvider,
) {
    private val syncState = MutableStateFlow(ContactSyncState.IDLE)

    private val mutex = Mutex()

    @Volatile
    private var syncSuppressed = false

    /**
     * Checks whether the current Android user is allowed to create and modify accounts,
     * which is required for syncing contacts.
     */
    fun canEnableSync(): Boolean =
        !appContext.getSystemService<UserManager>()!!
            .userRestrictions
            .getBoolean(UserManager.DISALLOW_MODIFY_ACCOUNTS, false)

    fun watchSyncState(): StateFlow<ContactSyncState> =
        syncState

    fun isSyncInProgress(): Boolean =
        syncState.value == ContactSyncState.SYNCING

    suspend fun sync(): ContactSyncResult =
        sync(ignoreGraceTime = false)

    private suspend fun sync(ignoreGraceTime: Boolean): ContactSyncResult = withContext(NonCancellable) {
        awaitAppReady()

        mutex.withLock {
            if (syncSuppressed) {
                return@withContext ContactSyncResult.SUPPRESSED
            }

            syncState.value = ContactSyncState.SYNCING
            ListenerManager.synchronizeContactsListeners.handle { it.onStarted() }
            try {
                synchronizeAndroidContactsProcess.run(ignoreGraceTime)
            } finally {
                ListenerManager.synchronizeContactsListeners.handle { it.onFinished() }
                syncState.value = ContactSyncState.IDLE
            }
        }
    }

    suspend fun syncIgnoringGraceTime(): ContactSyncResult =
        sync(ignoreGraceTime = true)

    @WorkerThread
    @Deprecated("Use sync instead")
    fun syncBlocking(): ContactSyncResult =
        try {
            runBlocking {
                sync()
            }
        } catch (_: InterruptedException) {
            ContactSyncResult.INTERRUPTED
        }

    @WorkerThread
    @Deprecated("Use syncIgnoringGraceTime instead")
    fun syncIgnoringGraceTimeBlocking(): ContactSyncResult = try {
        runBlocking {
            syncIgnoringGraceTime()
        }
    } catch (_: InterruptedException) {
        ContactSyncResult.INTERRUPTED
    }

    suspend fun suppressSync(suppress: Boolean) {
        awaitAppReady()
        mutex.withLock {
            syncSuppressed = suppress
        }
    }

    suspend fun enableSyncFromLocal(): Boolean = withContext(dispatcherProvider.io + NonCancellable) {
        awaitAppReady()
        mutex.withLock {
            logger.info("Enabling contact sync")
            userService.getAccount(true)
                ?: return@withContext false
            synchronizedSettingsService.getContactSyncPolicySetting().setFromLocal(true)
        }
        true
    }

    suspend fun disableSyncFromLocal() = withContext(dispatcherProvider.io + NonCancellable) {
        awaitAppReady()
        mutex.withLock {
            logger.info("Disabling contact sync")
            val numDeleted = androidContactUtil.deleteAllThreemaRawContacts()
            logger.info("Deleted {} raw contacts", numDeleted)

            removeAccount()
            contactService.removeAllSystemContactLinks()
            downgradeServerVerifiedContacts()
            synchronizedSettingsService.getContactSyncPolicySetting().setFromLocal(false)
        }
    }

    private fun downgradeServerVerifiedContacts() {
        contactService.getIdentitiesByVerificationLevel(VerificationLevel.SERVER_VERIFIED)
            .forEach { identity ->
                try {
                    contactModelRepository.getByIdentity(identity)
                        ?.setVerificationLevelFromLocal(VerificationLevel.UNVERIFIED)
                } catch (_: ModelDeletedException) {
                    // ignore
                }
            }
    }

    private suspend fun removeAccount() = suspendCancellableCoroutine { continuation ->
        userService.removeAccount {
            continuation.resume(Unit)
        }
    }
}
