package ch.threema.app.libthreema.extensions

import ch.threema.app.libthreema.conversion.toProfilePicture
import ch.threema.app.services.FileService
import ch.threema.data.models.GroupModel
import ch.threema.domain.types.GroupDatabaseId
import ch.threema.domain.types.Identity
import ch.threema.domain.types.IdentityString
import ch.threema.libthreema.ProfilePicture as LibthreemaProfilePicture
import ch.threema.libthreema.ProfilePictureMediaType as LibthreemaProfilePictureMediaType

fun FileService.getContactDefinedLibthreemaProfilePicture(identity: IdentityString): LibthreemaProfilePicture? =
    getContactDefinedProfilePicture(identity)?.use { inputStream ->
        LibthreemaProfilePicture(
            mediaType = LibthreemaProfilePictureMediaType.JPEG,
            data = inputStream.readBytes(),
        )
    }

fun FileService.getUserDefinedLibthreemaProfilePicture(identity: IdentityString): LibthreemaProfilePicture? =
    getUserDefinedProfilePicture(identity)?.use { inputStream ->
        LibthreemaProfilePicture(
            mediaType = LibthreemaProfilePictureMediaType.JPEG,
            data = inputStream.readBytes(),
        )
    }

fun FileService.getLibthreemaGroupProfilePicture(groupDatabaseId: GroupDatabaseId): LibthreemaProfilePicture? =
    getGroupProfilePictureBytes(groupDatabaseId)?.let { groupProfilePictureBytes ->
        LibthreemaProfilePicture(
            mediaType = LibthreemaProfilePictureMediaType.JPEG,
            data = groupProfilePictureBytes,
        )
    }

fun FileService.setLibthreemaGroupProfilePicture(groupModel: GroupModel, profilePicture: LibthreemaProfilePicture?) {
    val profilePicture = profilePicture?.toProfilePicture()
    if (profilePicture != null) {
        writeGroupProfilePicture(groupModel.groupIdentity, groupModel.getDatabaseId(), profilePicture)
    } else {
        removeGroupProfilePicture(groupModel)
    }
}

fun FileService.setLibthreemaUserProfilePicture(identity: Identity, profilePicture: LibthreemaProfilePicture?) {
    val profilePicture = profilePicture?.toProfilePicture()
    if (profilePicture != null) {
        writeUserDefinedProfilePicture(identity.value, profilePicture)
    } else {
        removeUserDefinedProfilePicture(identity.value)
    }
}
