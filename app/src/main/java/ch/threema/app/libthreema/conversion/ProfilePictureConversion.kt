package ch.threema.app.libthreema.conversion

import ch.threema.app.profilepicture.ProfilePicture
import ch.threema.app.profilepicture.RawProfilePicture
import ch.threema.libthreema.ProfilePicture as LibthreemaProfilePicture
import ch.threema.libthreema.ProfilePictureMediaType

/**
 * Profile picture data coming from libthreema must be treated as-is,
 * so this must always use [RawProfilePicture].
 */
fun LibthreemaProfilePicture.toProfilePicture(): ProfilePicture {
    checkMediaType(this)
    return RawProfilePicture.getFromBytes(data)
}

/**
 * Verifies that the [profilePicture] is of a supported type.
 *
 * Currently, this does nothing, as we only support JPEGs, but since the `when` statement has to be exhaustive, this will explicitly fail at compile
 * time if libthreema introduces new values for [ProfilePictureMediaType]. This way, we reduce the risk of unintentionally treating a non-JPEG as a
 * JPEG.
 */
private fun checkMediaType(profilePicture: LibthreemaProfilePicture) {
    when (profilePicture.mediaType) {
        ProfilePictureMediaType.JPEG -> Unit
    }
}
