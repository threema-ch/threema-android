package ch.threema.app.backupcenter.usecases

import android.content.Context
import android.net.Uri
import androidx.core.net.toFile
import ch.threema.android.isFileUri
import ch.threema.android.toSingleDocumentFile
import ch.threema.app.preference.service.PreferenceService
import ch.threema.app.utils.FileProviderUtil
import ch.threema.app.utils.MimeUtil
import ch.threema.common.DispatcherProvider
import kotlinx.coroutines.withContext

class GetBackupFileForSharingUseCase(
    private val appContext: Context,
    private val preferenceService: PreferenceService,
    private val dispatcherProvider: DispatcherProvider,
) {
    suspend fun call(): BackupFileInfo? = withContext(dispatcherProvider.io) {
        val uri = preferenceService.getLastLocalDataBackupInfo()
            ?.fileUri
            ?: return@withContext null

        // If the URI is a file URL, it means that the backup was stored into the default location, which is the 'Documents' directory.
        if (uri.isFileUri()) {
            val file = uri.toFile()
            if (!file.isFile || file.length() <= 0) {
                return@withContext null
            }
            BackupFileInfo(
                uri = FileProviderUtil.getUriForFile(appContext, file),
                mimeType = MimeUtil.MIME_TYPE_DEFAULT,
            )
        } else {
            val documentFile = uri.toSingleDocumentFile(appContext)
            if (!documentFile.exists() || !documentFile.isFile || documentFile.length() <= 0L) {
                return@withContext null
            }
            BackupFileInfo(
                uri = documentFile.uri,
                mimeType = documentFile.type ?: MimeUtil.MIME_TYPE_DEFAULT,
            )
        }
    }

    data class BackupFileInfo(
        val uri: Uri,
        val mimeType: String,
    )
}
