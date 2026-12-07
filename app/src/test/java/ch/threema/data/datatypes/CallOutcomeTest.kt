package ch.threema.data.datatypes

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CallOutcomeTest {

    @Test
    fun `serialize call outcomes`() {
        assertEquals(1, CallOutcome.ENDED.serializedValue)
        assertEquals(2, CallOutcome.MISSED.serializedValue)
        assertEquals(3, CallOutcome.REJECTED.serializedValue)
        assertEquals(4, CallOutcome.REJECTED_TIMEOUT.serializedValue)
        assertEquals(5, CallOutcome.REJECTED_UNKNOWN.serializedValue)
    }

    @Test
    fun `deserialize call outcomes`() {
        assertEquals(CallOutcome.ENDED, CallOutcome.deserialize(1))
        assertEquals(CallOutcome.MISSED, CallOutcome.deserialize(2))
        assertEquals(CallOutcome.REJECTED, CallOutcome.deserialize(3))
        assertEquals(CallOutcome.REJECTED_TIMEOUT, CallOutcome.deserialize(4))
        assertEquals(CallOutcome.REJECTED_UNKNOWN, CallOutcome.deserialize(5))
    }

    @Test
    fun `deserialize invalid call outcome values returns null`() {
        assertNull(CallOutcome.deserialize(0))
        assertNull(CallOutcome.deserialize(-1))
        assertNull(CallOutcome.deserialize(6))
    }
}
