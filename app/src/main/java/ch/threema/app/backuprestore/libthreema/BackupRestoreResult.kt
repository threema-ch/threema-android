package ch.threema.app.backuprestore.libthreema

sealed interface BackupRestoreResult {
    data object Success : BackupRestoreResult
    data class Failure(val shouldResetApp: Boolean) : BackupRestoreResult
}
