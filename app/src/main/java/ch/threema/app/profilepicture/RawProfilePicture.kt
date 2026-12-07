package ch.threema.app.profilepicture

import java.io.IOException
import java.io.InputStream
import kotlinx.serialization.Serializable

/**
 * This class represents a profile picture. Its byte representation is not guaranteed to be a valid profile picture - let alone a picture at all.
 * This class should be used whenever we can or must assume that we have a valid profile picture.
 */
@Serializable
class RawProfilePicture private constructor(override val bytes: ByteArray) : ProfilePicture {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is RawProfilePicture) return false
        return bytes.contentEquals(other.bytes)
    }

    override fun hashCode() = bytes.contentHashCode()

    companion object {
        @JvmStatic
        fun getFromInputStream(inputStream: InputStream): RawProfilePicture? =
            try {
                inputStream.readBytes()
            } catch (_: IOException) {
                null
            }
                ?.let(::getFromBytes)

        @JvmStatic
        fun getFromBytes(imageBytes: ByteArray): RawProfilePicture =
            RawProfilePicture(imageBytes)
    }
}
