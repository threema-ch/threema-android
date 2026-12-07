package ch.threema.common

import java.io.ByteArrayInputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import org.junit.jupiter.api.Assertions.*

class JpegInputStreamTest {

    @Test
    fun `read jpeg byte-by-byte`() {
        with(JpegInputStream(ByteArrayInputStream(JPEG_DATA))) {
            assertEquals(0xff, read())
            assertEquals(0xd8, read())
            assertEquals(0xff, read())
            assertEquals(1, read())
            assertEquals(2, read())
            assertEquals(3, read())
            assertEquals(4, read())
            assertEquals(-1, read())
        }
    }

    @Test
    fun `read jpeg multiple bytes at a time`() {
        with(JpegInputStream(ByteArrayInputStream(JPEG_DATA))) {
            val target = ByteArray(JPEG_DATA.size)
            assertEquals(2, read(target, 0, 2))
            assertEquals(2, read(target, 2, 2))
            assertEquals(2, read(target, 4, 2))
            assertEquals(1, read(target, 6, 1))
            assertContentEquals(JPEG_DATA, target)
        }
    }

    @Test
    fun `reading non-jpeg byte-by-byte yields nothing`() {
        with(JpegInputStream(ByteArrayInputStream(NOT_QUITE_JPEG_DATA))) {
            assertEquals(-1, read())
        }
        with(JpegInputStream(ByteArrayInputStream(DEFINITELY_NOT_JPEG_DATA))) {
            assertEquals(-1, read())
        }
    }

    @Test
    fun `reading non-jpeg multiple bytes at a time yields nothing`() {
        with(JpegInputStream(ByteArrayInputStream(DEFINITELY_NOT_JPEG_DATA))) {
            val target = ByteArray(DEFINITELY_NOT_JPEG_DATA.size)
            assertEquals(-1, read(target, 0, 2))
            assertContentEquals(ByteArray(DEFINITELY_NOT_JPEG_DATA.size), target)
        }
        with(JpegInputStream(ByteArrayInputStream(NOT_QUITE_JPEG_DATA))) {
            val target = ByteArray(NOT_QUITE_JPEG_DATA.size)
            assertEquals(-1, read(target, 0, 2))
            assertContentEquals(ByteArray(NOT_QUITE_JPEG_DATA.size), target)
        }
    }

    @Test
    fun `reading extra short input`() {
        with(JpegInputStream(ByteArrayInputStream(byteArrayOf(0xff.toByte())))) {
            assertEquals(-1, read())
        }
        with(JpegInputStream(ByteArrayInputStream(byteArrayOf(0xff.toByte())))) {
            val target = ByteArray(2)
            assertEquals(-1, read(target, 0, 2))
        }
    }

    companion object {
        private val JPEG_DATA = byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte(), 1, 2, 3, 4)
        private val DEFINITELY_NOT_JPEG_DATA = byteArrayOf(1, 2, 3, 4)
        private val NOT_QUITE_JPEG_DATA = byteArrayOf(0xff.toByte(), 1, 2, 3, 4)
    }
}
