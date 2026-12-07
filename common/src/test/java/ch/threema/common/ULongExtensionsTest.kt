package ch.threema.common

import java.nio.ByteOrder
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals

class ULongExtensionsTest {
    @Test
    fun `ulong to instant`() {
        assertEquals(
            Instant.ofEpochMilli(1234L),
            1234UL.toEpochMilliInstant(),
        )
    }

    @Test
    fun `ulong to hex string`() {
        assertEquals(
            "220f66cdff10a001",
            0x220f66cdff10a001UL.toHexString(order = ByteOrder.BIG_ENDIAN),
        )
        assertEquals(
            "01a010ffcd660f22",
            0x220f66cdff10a001UL.toHexString(order = ByteOrder.LITTLE_ENDIAN),
        )
    }
}
