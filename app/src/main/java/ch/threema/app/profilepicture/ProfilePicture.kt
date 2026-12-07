package ch.threema.app.profilepicture

import kotlinx.serialization.Serializable

/**
 * Contains the bytes of a profile picture.
 */
@Serializable
sealed interface ProfilePicture {
    /**
     * The bytes that represent the profile picture.
     */
    val bytes: ByteArray

    /**
     * Checks whether the two profile pictures are *structurally* equal to one another.
     *
     * Two profile pictures are considered structurally equal if their byte arrays have the same size, and elements at corresponding indices are
     * equal.
     */
    fun contentEquals(profilePicture: ProfilePicture): Boolean =
        bytes.contentEquals(profilePicture.bytes)
}
