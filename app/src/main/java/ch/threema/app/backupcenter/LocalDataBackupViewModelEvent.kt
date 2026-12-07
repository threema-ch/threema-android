package ch.threema.app.backupcenter

import android.net.Uri

sealed interface LocalDataBackupViewModelEvent {
    data object ProceedToBackupCreation : LocalDataBackupViewModelEvent

    data class ShareBackup(val uri: Uri, val mimeType: String) : LocalDataBackupViewModelEvent
}
