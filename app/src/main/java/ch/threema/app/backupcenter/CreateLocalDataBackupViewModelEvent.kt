package ch.threema.app.backupcenter

import android.net.Uri

sealed interface CreateLocalDataBackupViewModelEvent {
    data object PromptForBatteryOptimizationsDisabling : CreateLocalDataBackupViewModelEvent

    data class PickDirectory(
        val previousUri: Uri?,
    ) : CreateLocalDataBackupViewModelEvent

    data object Finish : CreateLocalDataBackupViewModelEvent

    data object GoToDataBackup : CreateLocalDataBackupViewModelEvent
}
