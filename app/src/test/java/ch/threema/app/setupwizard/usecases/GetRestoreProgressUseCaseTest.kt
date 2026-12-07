package ch.threema.app.setupwizard.usecases

import ch.threema.app.backuprestore.libthreema.BackupRestoreStep
import ch.threema.app.setupwizard.RestoreLocalDataBackupViewState
import ch.threema.app.setupwizard.RestoreLocalDataBackupViewState.Restoring.Status
import kotlin.test.Test
import kotlin.test.assertEquals

class GetRestoreProgressUseCaseTest {
    @Test
    fun `step is null`() {
        assertEquals(
            RestoreLocalDataBackupViewState.Restoring.Progress(
                preparingStatus = Status.WAITING,
                chatsStatus = Status.WAITING,
                mediaFilesStatus = Status.WAITING,
                finalizingStatus = Status.WAITING,
            ),
            GetRestoreProgressUseCase().call(null),
        )
    }

    @Test
    fun `step is user-date`() {
        assertEquals(
            RestoreLocalDataBackupViewState.Restoring.Progress(
                preparingStatus = Status.IN_PROGRESS,
                chatsStatus = Status.WAITING,
                mediaFilesStatus = Status.WAITING,
                finalizingStatus = Status.WAITING,
            ),
            GetRestoreProgressUseCase().call(BackupRestoreStep.USER_DATA),
        )
    }

    @Test
    fun `step is contacts`() {
        assertEquals(
            RestoreLocalDataBackupViewState.Restoring.Progress(
                preparingStatus = Status.IN_PROGRESS,
                chatsStatus = Status.WAITING,
                mediaFilesStatus = Status.WAITING,
                finalizingStatus = Status.WAITING,
            ),
            GetRestoreProgressUseCase().call(BackupRestoreStep.CONTACTS),
        )
    }

    @Test
    fun `step is distribution-lists`() {
        assertEquals(
            RestoreLocalDataBackupViewState.Restoring.Progress(
                preparingStatus = Status.DONE,
                chatsStatus = Status.IN_PROGRESS,
                mediaFilesStatus = Status.WAITING,
                finalizingStatus = Status.WAITING,
            ),
            GetRestoreProgressUseCase().call(BackupRestoreStep.DISTRIBUTION_LISTS),
        )
    }

    @Test
    fun `step is groups`() {
        assertEquals(
            RestoreLocalDataBackupViewState.Restoring.Progress(
                preparingStatus = Status.DONE,
                chatsStatus = Status.IN_PROGRESS,
                mediaFilesStatus = Status.WAITING,
                finalizingStatus = Status.WAITING,
            ),
            GetRestoreProgressUseCase().call(BackupRestoreStep.GROUPS),
        )
    }

    @Test
    fun `step is csp-nonces`() {
        assertEquals(
            RestoreLocalDataBackupViewState.Restoring.Progress(
                preparingStatus = Status.DONE,
                chatsStatus = Status.IN_PROGRESS,
                mediaFilesStatus = Status.WAITING,
                finalizingStatus = Status.WAITING,
            ),
            GetRestoreProgressUseCase().call(BackupRestoreStep.CSP_NONCES),
        )
    }

    @Test
    fun `step is polls`() {
        assertEquals(
            RestoreLocalDataBackupViewState.Restoring.Progress(
                preparingStatus = Status.DONE,
                chatsStatus = Status.IN_PROGRESS,
                mediaFilesStatus = Status.WAITING,
                finalizingStatus = Status.WAITING,
            ),
            GetRestoreProgressUseCase().call(BackupRestoreStep.POLLS),
        )
    }

    @Test
    fun `step is messages`() {
        assertEquals(
            RestoreLocalDataBackupViewState.Restoring.Progress(
                preparingStatus = Status.DONE,
                chatsStatus = Status.IN_PROGRESS,
                mediaFilesStatus = Status.WAITING,
                finalizingStatus = Status.WAITING,
            ),
            GetRestoreProgressUseCase().call(BackupRestoreStep.MESSAGES),
        )
    }
}
