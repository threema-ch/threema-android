package ch.threema.app.backuprestore.libthreema

import ch.threema.android.ResolvableString
import java.io.File

sealed interface BackupRestoreState {
    data object Initial : BackupRestoreState

    data class InProgress(
        val backupFile: File,
        val step: BackupRestoreStep? = null,
    ) : BackupRestoreState

    sealed interface Done : BackupRestoreState {
        data object Success : Done

        data class Failure(
            val errorMessage: ResolvableString? = null,
            val backupFile: File,
            val shouldResetApp: Boolean,
        ) : Done
    }
}
