package ch.threema.app.backuprestore.libthreema

import android.net.Uri
import ch.threema.common.ByteSize

sealed interface BackupCreateResult {
    data class Success(
        val fileSize: ByteSize,
        val filename: String,
        val includesMedia: Boolean,
        val directoryUri: Uri,
    ) : BackupCreateResult
    data object Failure : BackupCreateResult
}
