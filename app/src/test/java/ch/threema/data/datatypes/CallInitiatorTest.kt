package ch.threema.data.datatypes

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CallInitiatorTest {

    @Test
    fun `serialize call initiators`() {
        assertEquals(0, CallInitiator.UNKNOWN.serializedValue)
        assertEquals(1, CallInitiator.ME.serializedValue)
        assertEquals(2, CallInitiator.PEER.serializedValue)
    }

    @Test
    fun `deserialize call initiators`() {
        assertEquals(CallInitiator.UNKNOWN, CallInitiator.deserialize(0))
        assertEquals(CallInitiator.ME, CallInitiator.deserialize(1))
        assertEquals(CallInitiator.PEER, CallInitiator.deserialize(2))
    }

    @Test
    fun `deserialize invalid call initiator values returns null`() {
        assertNull(CallInitiator.deserialize(-1))
        assertNull(CallInitiator.deserialize(3))
    }
}
