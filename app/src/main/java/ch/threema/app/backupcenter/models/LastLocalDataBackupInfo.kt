package ch.threema.app.backupcenter.models

import android.net.Uri
import ch.threema.android.serializers.UriSerializer
import ch.threema.common.ByteSize
import ch.threema.common.serializers.ByteSizeSerializer
import ch.threema.common.serializers.InstantSerializer
import java.time.Instant
import kotlinx.serialization.Serializable

/**
 * Used for persisting information about the most recently created backup.
 *
 * @param location A human-readable representation of where the backup file was stored
 * @param fileUri A [androidx.documentfile.provider.DocumentFile] URI of the created backup file. Note that the file may no longer exist.
 */
@Serializable
data class LastLocalDataBackupInfo(
    @Serializable(with = InstantSerializer::class)
    val createdAt: Instant,
    @Serializable(with = ByteSizeSerializer::class)
    val size: ByteSize,
    val mediaIncluded: Boolean,
    val location: String,
    @Serializable(with = UriSerializer::class)
    val fileUri: Uri,
)
