package ch.threema.app.profilepicture

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import ch.threema.android.toJpegByteArray
import ch.threema.android.use
import ch.threema.app.utils.BitmapUtil
import ch.threema.app.utils.ExifInterface
import ch.threema.domain.protocol.csp.ProtocolDefines
import java.io.IOException
import java.io.InputStream
import kotlinx.serialization.Serializable

/**
 * This class represents a profile picture. It ensures that the profile picture is [ProtocolDefines.PROFILE_PICTURE_WIDTH_PX] pixels wide and
 * [ProtocolDefines.PROFILE_PICTURE_HEIGHT_PX] pixels high and that it is compressed as a jpeg.
 */
@Serializable
class CheckedProfilePicture private constructor(override val bytes: ByteArray) : ProfilePicture {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is CheckedProfilePicture) return false
        return bytes.contentEquals(other.bytes)
    }

    override fun hashCode() = bytes.contentHashCode()

    companion object {
        /**
         * The quality when compressing a bitmap.
         */
        private const val QUALITY = 100

        /**
         * Read the profile picture from the [uri]. The bytes are checked to be a valid profile picture. In case the bytes are not valid, they are
         * converted to a jpeg of the correct dimensions. If this fails, null is returned.
         */
        @JvmStatic
        fun getOrConvertFromUri(context: Context, uri: Uri?): CheckedProfilePicture? =
            try {
                context.contentResolver.openInputStream(uri ?: return null)?.use {
                    getOrConvertFromInputStream(it)
                }
            } catch (_: IOException) {
                null
            }

        /**
         * Read the profile picture from the [inputStream]. The bytes are checked to be a valid profile picture. In case the bytes are not valid,
         * they are converted to a jpeg of the correct dimensions. If this fails, null is returned.
         *
         * It is the responsibility of the caller to close the [inputStream]
         */
        @JvmStatic
        fun getOrConvertFromInputStream(inputStream: InputStream): CheckedProfilePicture? =
            try {
                inputStream.readBytes()
            } catch (_: IOException) {
                null
            }
                ?.let(::getOrConvertFromBytes)

        /**
         * Converts the [imageBytes] to a jpeg profile picture with the correct dimensions in case the [imageBytes] can be decoded as bitmap.
         */
        @JvmStatic
        fun getOrConvertFromBytes(imageBytes: ByteArray?): CheckedProfilePicture? {
            if (imageBytes == null) {
                return null
            }

            // We decode the byte array to a bitmap because this allows us to check the dimensions and convert it to a jpeg if required.
            val bitmap: Bitmap? = BitmapFactory.decodeByteArray(imageBytes, 0, imageBytes.size)

            return try {
                if (bitmap.isValidProfilePictureDimensions() && imageBytes.isJpeg()) {
                    // In case it is a jpeg and the dimensions are good, we directly use the provided bytes.
                    CheckedProfilePicture(imageBytes)
                } else {
                    // Otherwise, we compress the bitmap to a valid sized jpeg.
                    getOrConvertFromBitmap(bitmap)
                }
            } finally {
                bitmap?.recycle()
            }
        }

        /**
         * Read the profile picture from the bitmap. The bitmap will be resized if it is wider than [ProtocolDefines.PROFILE_PICTURE_WIDTH_PX] pixels
         * or higher than [ProtocolDefines.PROFILE_PICTURE_HEIGHT_PX] pixels.
         */
        @JvmStatic
        fun getOrConvertFromBitmap(bitmap: Bitmap?): CheckedProfilePicture? {
            if (bitmap == null) {
                return null
            }

            if (bitmap.isValidProfilePictureDimensions()) {
                return bitmap.toJpegByteArray(quality = QUALITY)?.let(::CheckedProfilePicture)
            }

            val resizedBitmap = BitmapUtil.resizeBitmap(
                bitmap,
                ProtocolDefines.PROFILE_PICTURE_WIDTH_PX,
                ProtocolDefines.PROFILE_PICTURE_HEIGHT_PX,
            )
            return resizedBitmap?.use { bitmap ->
                bitmap.toJpegByteArray(quality = QUALITY)
            }
                ?.let(::CheckedProfilePicture)
        }

        private fun ByteArray.isJpeg() = ExifInterface.isJpegFormat(this)

        private fun Bitmap?.isValidProfilePictureDimensions(): Boolean =
            this != null &&
                width <= ProtocolDefines.PROFILE_PICTURE_WIDTH_PX &&
                height <= ProtocolDefines.PROFILE_PICTURE_HEIGHT_PX
    }
}
