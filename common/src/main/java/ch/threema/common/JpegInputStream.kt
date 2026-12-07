package ch.threema.common

import java.io.FilterInputStream
import java.io.InputStream

/**
 * Wraps an [inputStream] and reads it as-is if it is a JPEG, based on the first 3 bytes. If it is not a JPEG, the stream ends immediately
 * and produces zero bytes.
 */
class JpegInputStream(
    private val inputStream: InputStream,
) : FilterInputStream(inputStream) {

    private val buffer = ByteArray(JPEG_SIGNATURE.size)
    private var bufferedBytesReturned = 0
    private var checkCompleted = false

    override fun read(): Int {
        if (!checkCompleted) {
            val bytesRead = inputStream.read(buffer, 0, buffer.size)
            if (bytesRead < buffer.size || !buffer.contentEquals(JPEG_SIGNATURE)) {
                // input is not a valid JPEG
                return -1
            }
            checkCompleted = true
        }

        if (bufferedBytesReturned < buffer.size) {
            val bufferedByte = buffer[bufferedBytesReturned++]
            return bufferedByte.toUByte().toInt()
        }

        return inputStream.read()
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (!checkCompleted) {
            val bytesRead = inputStream.read(buffer, 0, buffer.size)
            if (bytesRead < buffer.size || !buffer.contentEquals(JPEG_SIGNATURE)) {
                // input is not a valid JPEG
                return -1
            }
            checkCompleted = true
        }

        if (bufferedBytesReturned < buffer.size) {
            val lenFromBuffer = len.coerceAtMost(buffer.size - bufferedBytesReturned)
            buffer.copyInto(
                destination = b,
                destinationOffset = off,
                startIndex = bufferedBytesReturned,
                endIndex = off + lenFromBuffer,
            )
            bufferedBytesReturned += lenFromBuffer
            if (len <= lenFromBuffer) {
                return lenFromBuffer
            }
            val result = inputStream.read(b, off + lenFromBuffer, len - lenFromBuffer)
            if (result == -1) {
                return lenFromBuffer
            }
            return result + lenFromBuffer
        }

        return inputStream.read(b, off, len)
    }

    override fun skip(n: Long): Long {
        throw UnsupportedOperationException()
    }

    companion object {
        private val JPEG_SIGNATURE = byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte())
    }
}
