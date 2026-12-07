package ch.threema.app.backupcenter

sealed interface BackupCenterViewModelEvent {
    data object ProceedToDataBackup : BackupCenterViewModelEvent

    data object ProceedToBackupCreation : BackupCenterViewModelEvent

    data object GoToThreemaSafeDetails : BackupCenterViewModelEvent

    data object GoToThreemaSafeSettings : BackupCenterViewModelEvent

    data object ThreemaSafeDisabled : BackupCenterViewModelEvent

    data object ThreemaSafeDisablingFailed : BackupCenterViewModelEvent
}
