package ch.threema.app.glide

import ch.threema.common.JpegInputStream
import java.io.ByteArrayInputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertIs
import kotlin.test.assertSame

class EnforceJpegIfNotGatewayTest {

    @Test
    fun `stream of gateway identity is returned as-is`() {
        val stream = ByteArrayInputStream(NON_JPEG_DATA)
        assertSame(stream, stream.enforceJpegIfNotGateway(GATEWAY_IDENTITY))
    }

    @Test
    fun `stream of non-gateway identity is wrapped in a jpeg input stream`() {
        val stream = ByteArrayInputStream(NON_JPEG_DATA)
        assertIs<JpegInputStream>(stream.enforceJpegIfNotGateway(REGULAR_IDENTITY))
    }

    @Test
    fun `stream of gateway identity produces bytes even if the content is not a jpeg`() {
        val result = ByteArrayInputStream(NON_JPEG_DATA).enforceJpegIfNotGateway(GATEWAY_IDENTITY)
        assertContentEquals(NON_JPEG_DATA, result.readBytes())
    }

    @Test
    fun `stream of non-gateway identity produces no bytes if the content is not a jpeg`() {
        val result = ByteArrayInputStream(NON_JPEG_DATA).enforceJpegIfNotGateway(REGULAR_IDENTITY)
        assertContentEquals(ByteArray(0), result.readBytes())
    }

    @Test
    fun `stream of non-gateway identity produces bytes if the content is a jpeg`() {
        val result = ByteArrayInputStream(JPEG_DATA).enforceJpegIfNotGateway(REGULAR_IDENTITY)
        assertContentEquals(JPEG_DATA, result.readBytes())
    }

    private companion object {
        private const val GATEWAY_IDENTITY = "*GATEWAY"
        private const val REGULAR_IDENTITY = "ECHOECHO"
        private val JPEG_DATA = byteArrayOf(0xff.toByte(), 0xd8.toByte(), 0xff.toByte(), 1, 2, 3, 4)
        private val NON_JPEG_DATA = byteArrayOf(1, 2, 3, 4)
    }
}
