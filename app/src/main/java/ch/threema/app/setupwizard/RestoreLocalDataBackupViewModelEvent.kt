package ch.threema.app.setupwizard

sealed interface RestoreLocalDataBackupViewModelEvent {
    data object Finish : RestoreLocalDataBackupViewModelEvent

    data object ReturnToBackupSelection : RestoreLocalDataBackupViewModelEvent

    data object RequestNotificationPermission : RestoreLocalDataBackupViewModelEvent

    data object RestartApp : RestoreLocalDataBackupViewModelEvent
}
