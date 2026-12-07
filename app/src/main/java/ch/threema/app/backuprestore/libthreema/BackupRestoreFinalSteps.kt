package ch.threema.app.backuprestore.libthreema

import ch.threema.app.BuildFlavor
import ch.threema.app.apptaskexecutor.AppTaskExecutor
import ch.threema.app.apptaskexecutor.tasks.RunApplicationSetupStepsAppTask
import ch.threema.app.backupcenter.models.LocalDataBackupPassword
import ch.threema.app.preference.service.PreferenceService
import ch.threema.app.startup.RemoteSecretProtectionUpdater
import ch.threema.app.usecases.OverrideOneTimeHintsUseCase
import ch.threema.app.work.WorkSync
import ch.threema.base.utils.getThreemaLogger
import ch.threema.common.DispatcherProvider
import ch.threema.common.exponentialBackOff
import ch.threema.localcrypto.MasterKeyManager
import ch.threema.localcrypto.models.RemoteSecretCheckType
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private val logger = getThreemaLogger("BackupRestoreFinalSteps")

class BackupRestoreFinalSteps(
    private val workSync: WorkSync,
    private val appTaskExecutor: AppTaskExecutor,
    private val preferenceService: PreferenceService,
    private val overrideOneTimeHintsUseCase: OverrideOneTimeHintsUseCase,
    private val masterKeyManager: MasterKeyManager,
    private val remoteSecretProtectionUpdater: RemoteSecretProtectionUpdater,
    private val dispatcherProvider: DispatcherProvider,
) {
    suspend fun runOnSuccess(backupPassword: String) {
        if (BuildFlavor.IS_WORK) {
            performWorkSync()
        }
        scheduleApplicationSetupSteps()
        persistMasterKey()

        preferenceService.setOnboardingWizardRunning(true)
        persistPassword(backupPassword)
        overrideOneTimeHintsUseCase.call()
    }

    private suspend fun performWorkSync() {
        // We try to perform the work sync five times until we abort
        repeat(5) { attempt ->
            val workSyncResult = workSync.run(forceAppLogoFetch = true)
            when (workSyncResult) {
                WorkSync.WorkSyncResult.Success -> return
                WorkSync.WorkSyncResult.MissingCredentials -> error("Credentials are missing")
                WorkSync.WorkSyncResult.Fetch2Unauthorized -> error("Fetch2 unauthorized")
                WorkSync.WorkSyncResult.Fetch2Failed,
                WorkSync.WorkSyncResult.ContactUpdateFailed,
                -> {
                    delay(
                        exponentialBackOff(
                            base = 1.seconds,
                            factor = 2.0,
                            exponent = attempt,
                        ),
                    )
                }
            }
        }
        error("Work sync wasn't successful")
    }

    private suspend fun scheduleApplicationSetupSteps() {
        appTaskExecutor.persistAndScheduleTask(
            RunApplicationSetupStepsAppTask(),
        )
    }

    private suspend fun persistMasterKey() {
        if (masterKeyManager.shouldUpdateRemoteSecretProtectionState(RemoteSecretCheckType.APP_STARTUP)) {
            // Note that in case this does not succeed, the HomeActivity will perform the check as well and redirect the user to the
            // RemoteSecretProtectionUpdateActivity. This activity will then display more information/progress to the user. If this happens,
            // there is only a higher risk of losing the restored data in case the app gets killed before the master key has been persisted.
            remoteSecretProtectionUpdater.runRemoteSecretProtectionUpdate()
        } else {
            try {
                withContext(dispatcherProvider.io) {
                    masterKeyManager.persistKeyDataIfNeeded()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.error("Failed to persist master key", e)
            }
        }
    }

    private suspend fun persistPassword(backupPassword: String) {
        try {
            preferenceService.setLocalDataBackupPassword(
                LocalDataBackupPassword(backupPassword),
            )
        } catch (e: IllegalArgumentException) {
            logger.error("Failed to persist backup password", e)
        }
    }
}
