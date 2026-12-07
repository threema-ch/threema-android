package ch.threema.app.setupwizard

import ch.threema.app.backupcenter.models.LocalDataBackupPassword
import ch.threema.app.backuprestore.libthreema.BackupRestoreService
import ch.threema.app.backuprestore.libthreema.BackupRestoreState
import ch.threema.app.backuprestore.libthreema.BackupRestoreStateManager
import ch.threema.app.framework.BaseViewModel
import ch.threema.app.setupwizard.usecases.GetRestoreProgressUseCase
import ch.threema.base.utils.getThreemaLogger
import java.io.File
import kotlinx.coroutines.awaitCancellation
import org.koin.core.annotation.InjectedParam

private val logger = getThreemaLogger("RestoreLocalDataBackupViewModel")

class RestoreLocalDataBackupViewModel(
    private val backupRestoreStateManager: BackupRestoreStateManager,
    private val backupRestoreServiceScheduler: BackupRestoreService.Scheduler,
    private val getRestoreProgressUseCase: GetRestoreProgressUseCase,
    @InjectedParam private val initialBackupFile: File?,
) : BaseViewModel<RestoreLocalDataBackupViewState, RestoreLocalDataBackupViewModelEvent>() {

    private lateinit var backupFile: File
    private var password: LocalDataBackupPassword? = null

    override suspend fun initialize(): RestoreLocalDataBackupViewState {
        when (val backupRestoreState = backupRestoreStateManager.backupRestoreState.value) {
            BackupRestoreState.Initial -> {
                if (initialBackupFile == null) {
                    emitEvent(RestoreLocalDataBackupViewModelEvent.ReturnToBackupSelection)
                    awaitCancellation()
                }
                backupFile = initialBackupFile
            }
            is BackupRestoreState.InProgress -> {
                backupFile = backupRestoreState.backupFile
            }
            BackupRestoreState.Done.Success -> {
                emitEvent(RestoreLocalDataBackupViewModelEvent.RestartApp)
                awaitCancellation()
            }
            is BackupRestoreState.Done.Failure -> {
                backupFile = backupRestoreState.backupFile
            }
        }

        runWhenActive {
            backupRestoreStateManager.backupRestoreState.collect { restoreState ->
                when (restoreState) {
                    BackupRestoreState.Initial -> Unit
                    is BackupRestoreState.InProgress -> {
                        backupFile = restoreState.backupFile
                    }
                    BackupRestoreState.Done.Success -> Unit
                    is BackupRestoreState.Done.Failure -> {
                        backupFile = restoreState.backupFile
                    }
                }
            }
        }
        runWhenActive {
            backupRestoreStateManager.backupRestoreState.collect { restoreState ->
                updateViewState {
                    toViewState(restoreState, this)
                }
            }
        }
        return toViewState(backupRestoreStateManager.backupRestoreState.value)
    }

    private fun toViewState(
        restoreState: BackupRestoreState,
        previousState: RestoreLocalDataBackupViewState? = null,
    ): RestoreLocalDataBackupViewState =
        when (restoreState) {
            BackupRestoreState.Initial -> {
                getEnterPasswordState()
            }
            is BackupRestoreState.InProgress -> {
                val progress = getRestoreProgressUseCase.call(restoreState.step)
                (previousState as? RestoreLocalDataBackupViewState.Restoring)
                    ?.copy(progress = progress)
                    ?: RestoreLocalDataBackupViewState.Restoring(progress)
            }
            BackupRestoreState.Done.Success -> {
                RestoreLocalDataBackupViewState.Done
            }
            is BackupRestoreState.Done.Failure -> {
                RestoreLocalDataBackupViewState.Failure(
                    errorMessage = restoreState.errorMessage,
                )
            }
        }

    private fun getEnterPasswordState() =
        RestoreLocalDataBackupViewState.EnterPassword(
            passwordInput = password?.passwordString ?: "",
        )

    fun onClickBack() = runAction {
        when (val currentState = currentViewState) {
            is RestoreLocalDataBackupViewState.EnterPassword -> {
                emitEvent(RestoreLocalDataBackupViewModelEvent.Finish)
            }
            is RestoreLocalDataBackupViewState.Restoring -> {
                updateViewState {
                    currentState.copy(showAbortDialog = true)
                }
            }
            RestoreLocalDataBackupViewState.Done -> {
                emitEvent(RestoreLocalDataBackupViewModelEvent.RestartApp)
            }
            is RestoreLocalDataBackupViewState.Failure -> {
                returnToInitialState()
            }
        }
    }

    fun onClickProceed() = runAction {
        when (val currentState = currentViewState) {
            is RestoreLocalDataBackupViewState.EnterPassword -> {
                val password = try {
                    LocalDataBackupPassword(currentState.passwordInput)
                } catch (_: IllegalArgumentException) {
                    logger.error("Unexpectedly invalid password")
                    // don't proceed if the password is invalid
                    return@runAction
                }
                this@RestoreLocalDataBackupViewModel.password = password
                logger.info("Password was entered, requesting notification permission")
                emitEvent(RestoreLocalDataBackupViewModelEvent.RequestNotificationPermission)
            }
            RestoreLocalDataBackupViewState.Done -> {
                emitEvent(RestoreLocalDataBackupViewModelEvent.RestartApp)
            }
            is RestoreLocalDataBackupViewState.Failure,
            is RestoreLocalDataBackupViewState.Restoring,
            -> {
                // not possible
            }
        }
    }

    fun onChangePasswordInput(passwordInput: String) = runAction {
        val currentState = currentViewState as? RestoreLocalDataBackupViewState.EnterPassword
            ?: return@runAction
        updateViewState {
            currentState.copy(
                passwordInput = passwordInput,
            )
        }
    }

    fun onDismissAbortDialog() = runAction {
        updateViewState {
            (this as? RestoreLocalDataBackupViewState.Restoring)
                ?.copy(showAbortDialog = false)
                ?: this
        }
    }

    fun onConfirmAbortDialog() = runAction {
        logger.info("Aborting restore")
        backupRestoreServiceScheduler.stop()
        returnToInitialState()
    }

    fun onClickTryAgain() = runAction {
        if (currentViewState !is RestoreLocalDataBackupViewState.Failure) {
            return@runAction
        }
        logger.info("Retry clicked")
        returnToInitialState()
    }

    private suspend fun returnToInitialState() {
        backupRestoreStateManager.updateState(BackupRestoreState.Initial)
        if (!backupFile.exists()) {
            // If the backup file does not exist, we can not return to the initial state,
            // so instead we return to the backup selection screen. This mainly happens when a restore fails halfway through,
            // as in that case all app files are deleted, including the backup file.
            emitEvent(RestoreLocalDataBackupViewModelEvent.ReturnToBackupSelection)
            return
        }
        updateViewState {
            getEnterPasswordState()
        }
    }

    fun onNotificationPermissionRequestReturned() = runAction {
        if (currentViewState !is RestoreLocalDataBackupViewState.EnterPassword) {
            return@runAction
        }
        logger.info("Starting restore")
        updateViewState {
            RestoreLocalDataBackupViewState.Restoring(
                progress = RestoreLocalDataBackupViewState.Restoring.Progress(
                    preparingStatus = RestoreLocalDataBackupViewState.Restoring.Status.WAITING,
                    chatsStatus = RestoreLocalDataBackupViewState.Restoring.Status.WAITING,
                    mediaFilesStatus = RestoreLocalDataBackupViewState.Restoring.Status.WAITING,
                    finalizingStatus = RestoreLocalDataBackupViewState.Restoring.Status.WAITING,
                ),
            )
        }
        backupRestoreServiceScheduler.start(
            file = backupFile,
            password = password!!,
        )
    }
}
