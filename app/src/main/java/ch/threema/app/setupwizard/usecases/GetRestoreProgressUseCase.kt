package ch.threema.app.setupwizard.usecases

import ch.threema.app.backuprestore.libthreema.BackupRestoreStep
import ch.threema.app.setupwizard.RestoreLocalDataBackupViewState
import ch.threema.app.setupwizard.RestoreLocalDataBackupViewState.Restoring.Status

class GetRestoreProgressUseCase {
    fun call(restoreStep: BackupRestoreStep?): RestoreLocalDataBackupViewState.Restoring.Progress =
        RestoreLocalDataBackupViewState.Restoring.Progress(
            preparingStatus = when {
                restoreStep == null -> Status.WAITING
                restoreStep <= BackupRestoreStep.CONTACTS -> Status.IN_PROGRESS
                else -> Status.DONE
            },
            chatsStatus = when {
                restoreStep == null -> Status.WAITING
                restoreStep < BackupRestoreStep.DISTRIBUTION_LISTS -> Status.WAITING
                else -> Status.IN_PROGRESS
            },
            mediaFilesStatus = Status.WAITING,
            finalizingStatus = Status.WAITING,
        )
}
