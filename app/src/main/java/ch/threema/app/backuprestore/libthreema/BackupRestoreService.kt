package ch.threema.app.backuprestore.libthreema

import android.app.Notification
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import ch.threema.android.buildNotification
import ch.threema.android.buildServiceIntent
import ch.threema.android.getPendingIntentForActivity
import ch.threema.android.getPendingIntentForForegroundService
import ch.threema.android.getPendingIntentForService
import ch.threema.android.getSerializableExtraCompat
import ch.threema.app.GlobalAppState
import ch.threema.app.R
import ch.threema.app.backupcenter.models.LocalDataBackupPassword
import ch.threema.app.notifications.NotificationChannels
import ch.threema.app.notifications.NotificationIDs
import ch.threema.app.notifications.NotificationRequestCodes
import ch.threema.app.reset.ResetAppTask
import ch.threema.app.services.LifetimeService
import ch.threema.app.services.awaitDisconnected
import ch.threema.app.setupwizard.RestoreLocalDataBackupActivity
import ch.threema.base.utils.getThreemaLogger
import ch.threema.common.DispatcherProvider
import ch.threema.common.takeUnlessEmpty
import java.io.File
import kotlin.system.exitProcess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.GlobalScope
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject

private val logger = getThreemaLogger("BackupRestoreService")

class BackupRestoreService : LifecycleService() {
    // TODO(ANDR-5148): Master key should only be persisted after a successful restore
    //  (`MasterKeyManager#persistKeyDataIfNeeded()` called in `HomeActivity`). If this is not done, restarting the app should clear any data.
    //  - Is this already working?
    //  - Is it sufficient?
    //  - Could the home activity be started when restoring a backup failed?
    //  - Will the "deleting mechanism" be triggered, when restoring a backup failed?

    private val lifetimeService: LifetimeService by inject()
    private val backupRestoreManager: BackupRestoreManager by inject()
    private val backupRestoreStateManager: BackupRestoreStateManager by inject()
    private val resetAppTask: ResetAppTask by inject()
    private val globalAppState: GlobalAppState by inject()
    private val backupRestoreFinalSteps: BackupRestoreFinalSteps by inject()
    private val dispatcherProvider: DispatcherProvider by inject()

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        logger.debug("onStartCommand")
        super.onStartCommand(intent, flags, startId)

        if (intent == null) {
            logger.error("Intent is null")
            stopSelf()
            return START_NOT_STICKY
        }

        if (intent.isCancelIntent()) {
            logger.info("Cancel intent received. Abort backup restoration")
            stopSelf()
            return START_NOT_STICKY
        }

        val backupFile = intent.getBackupFile() ?: run {
            logger.error("Invalid input. No backup file provided")
            stopSelf()
            return START_NOT_STICKY
        }

        val backupPassword = intent.getBackupPassword() ?: run {
            logger.error("Invalid input. No password provided")
            stopSelf()
            return START_NOT_STICKY
        }

        val backupRestoreParameters = BackupRestoreParameters(
            backupFile = backupFile,
            backupPassword = backupPassword,
        )

        NotificationChannels.createOrMigrateNotificationChannels(this)
        ServiceCompat.startForeground(
            this,
            NotificationIDs.CROSS_PLATFORM_BACKUP_RESTORE_ACTIVE_NOTIFICATION_ID,
            createPersistentNotification(),
            FG_SERVICE_TYPE,
        )

        lifecycleScope.launch(dispatcherProvider.worker) {
            try {
                globalAppState.startSpecialMode(GlobalAppState.SpecialMode.CROSS_PLATFORM_BACKUP_RESTORE)
                // It is not mandatory to wait for the connection to be disconnected, as establishing a connection
                // is not possible at this stage anyway. But things might change in the future and a connection might be possible at this point.
                // Therefore, and as waiting does no harm either (the call will just return immediately), "disconnecting" is still awaited.
                lifetimeService.awaitDisconnected()
                restoreBackup(backupRestoreParameters)
            } finally {
                // Restoring has finished, stop the restore service
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    private fun Intent.isCancelIntent() = getBooleanExtra(EXTRA_ID_CANCEL, false)

    private fun Intent.getBackupFile(): File? = getSerializableExtraCompat<File>(EXTRA_ID_RESTORE_BACKUP_FILE)

    private fun Intent.getBackupPassword(): String? = getStringExtra(EXTRA_ID_RESTORE_BACKUP_PASSWORD)
        ?.takeUnlessEmpty()

    private fun createPersistentNotification(): Notification =
        buildNotification(
            context = this,
            channelId = NotificationChannels.NOTIFICATION_CHANNEL_BACKUP_RESTORE_IN_PROGRESS,
        ) {
            val contentIntent = getPendingIntentForActivity(
                context = this@BackupRestoreService,
                requestCode = NotificationRequestCodes.CROSS_PLATFORM_BACKUP_RESTORE_IN_PROGRESS,
                intent = RestoreLocalDataBackupActivity.createIntent(this@BackupRestoreService),
                flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            setContentIntent(contentIntent)
            // TODO(ANDR-4847): finalize text
            setContentTitle(getString(R.string.restoring_backup))
            setContentText(getString(R.string.please_wait))
            setOngoing(true)
            setSmallIcon(R.drawable.ic_notification_small)
            setLocalOnly(true)
            addAction(R.drawable.ic_close_white_24dp, getString(R.string.cancel), getCancelPendingIntent())
        }

    private fun getCancelPendingIntent(): PendingIntent {
        val cancelIntent = createCancelIntent(this)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            getPendingIntentForForegroundService(
                context = this,
                requestCode = NotificationRequestCodes.CROSS_PLATFORM_BACKUP_RESTORE_CANCEL,
                intent = cancelIntent,
                flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        } else {
            getPendingIntentForService(
                context = this,
                requestCode = NotificationRequestCodes.RESTORE_CANCEL,
                intent = cancelIntent,
                flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }
    }

    private suspend fun restoreBackup(backupRestoreParameters: BackupRestoreParameters) {
        backupRestoreStateManager.updateState(
            state = BackupRestoreState.InProgress(
                backupFile = backupRestoreParameters.backupFile,
            ),
        )
        val backupRestoreResult = runCatching {
            // TODO(ADNR-5060): Make sure the app is properly prepared for restoring a backup

            backupRestoreManager.restoreBackup(
                backupRestoreParameters = backupRestoreParameters,
            )
        }

        val result: BackupRestoreResult = backupRestoreResult.fold(
            onSuccess = { result -> result },
            onFailure = { throwable ->
                if (throwable is CancellationException) {
                    backupRestoreStateManager.updateState(
                        state = BackupRestoreState.Initial,
                    )
                    throw throwable
                }

                logger.error("Restoring backup failed exceptionally", throwable)

                backupRestoreStateManager.updateState(
                    state = BackupRestoreState.Done.Failure(
                        backupFile = backupRestoreParameters.backupFile,
                        shouldResetApp = true,
                    ),
                )

                BackupRestoreResult.Failure(
                    shouldResetApp = true,
                )
            },
        )

        when (result) {
            is BackupRestoreResult.Failure -> {
                logger.error("Backup restoration failed")
                if (result.shouldResetApp) {
                    launchAppReset()
                }
            }
            is BackupRestoreResult.Success -> {
                logger.info("Backup restoration completed successfully")
                backupRestoreFinalSteps.runOnSuccess(backupRestoreParameters.backupPassword)
            }
        }
    }

    /**
     * This will reset all app data without terminating the app process. This is launched in the [GlobalScope]
     * as resetting the app must not depend on this services' lifecycle.
     *
     * This should only be used in case of a failed restoration to reset the already restored data and still be able to display the UI.
     * To continue using the app, it must be restarted.
     */
    @OptIn(DelicateCoroutinesApi::class)
    private suspend fun launchAppReset() {
        GlobalScope.launch(dispatcherProvider.worker) {
            try {
                resetAppTask.execute(mode = ResetAppTask.Mode.PARTIAL)
            } catch (e: Exception) {
                logger.error("Failed to reset app", e)

                // Deletion may have partially succeeded, so the app may be in an inconsistent state now.
                // Therefore, it is safer to close the app entirely.
                exitProcess(0)
            }
        }
            .join()
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        super.onTimeout(startId, fgsType)
        logger.error("Timeout reached")
        stopSelf()
    }

    override fun onDestroy() {
        super.onDestroy()
        globalAppState.endSpecialMode(GlobalAppState.SpecialMode.CROSS_PLATFORM_BACKUP_RESTORE)
        stopForeground(STOP_FOREGROUND_REMOVE)
    }

    class Scheduler(
        private val appContext: Context,
    ) {
        fun start(file: File, password: LocalDataBackupPassword) {
            ContextCompat.startForegroundService(
                appContext,
                createStartIntent(appContext, file, password),
            )
        }

        fun stop() {
            ContextCompat.startForegroundService(
                appContext,
                createCancelIntent(appContext),
            )
        }
    }

    companion object {
        private val FG_SERVICE_TYPE = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        } else {
            0
        }

        private const val EXTRA_ID_CANCEL = "EXTRA_ID_CANCEL"
        private const val EXTRA_ID_RESTORE_BACKUP_FILE = "EXTRA_ID_RESTORE_BACKUP_FILE"
        private const val EXTRA_ID_RESTORE_BACKUP_PASSWORD = "EXTRA_ID_RESTORE_BACKUP_PASSWORD"

        private fun createStartIntent(
            context: Context,
            file: File,
            password: LocalDataBackupPassword,
        ) = buildServiceIntent<BackupRestoreService>(context) {
            putExtra(EXTRA_ID_RESTORE_BACKUP_FILE, file)
            putExtra(EXTRA_ID_RESTORE_BACKUP_PASSWORD, password.passwordString)
        }

        private fun createCancelIntent(context: Context) = buildServiceIntent<BackupRestoreService>(context) {
            putExtra(EXTRA_ID_CANCEL, true)
        }
    }
}
