package ch.threema.data.datatypes

import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import testdata.TestData

class CallRecordStateTest {

    private val t0 = Instant.parse("2026-01-01T00:00:00Z")
    private val t1 = t0.plusSeconds(1)
    private val t2 = t0.plusSeconds(2)
    private val peerIdentity = TestData.Identities.OTHER_1.value

    @Test
    fun `the state is derived from the facts of the record`() {
        assertEquals(CallRecordState.Unknown, createRecord().state)
        assertEquals(CallRecordState.Offered, createRecord(initiator = CallInitiator.ME).state)
        assertEquals(CallRecordState.Offered, createRecord(initiator = CallInitiator.PEER).state)
        assertEquals(CallRecordState.Ringing, createRecord(initiator = CallInitiator.PEER, ringingAt = t1).state)
        assertEquals(CallRecordState.Answered, createRecord(initiator = CallInitiator.PEER, ringingAt = t1, answeredAt = t2).state)
        assertEquals(CallRecordState.Ended(CallOutcome.MISSED), createRecord(outcome = CallOutcome.MISSED).state)
        assertEquals(
            CallRecordState.Ended(CallOutcome.ENDED),
            createRecord(initiator = CallInitiator.ME, ringingAt = t1, answeredAt = t2, outcome = CallOutcome.ENDED).state,
        )
    }

    private fun createRecord(
        initiator: CallInitiator = CallInitiator.UNKNOWN,
        ringingAt: Instant? = null,
        answeredAt: Instant? = null,
        outcome: CallOutcome? = null,
    ) = CallRecord(
        callId = CALL_ID,
        peerIdentity = peerIdentity,
        date = t0,
        initiator = initiator,
        ringingAt = ringingAt,
        answeredAt = answeredAt,
        outcome = outcome,
    )

    companion object {
        private const val CALL_ID = 42L
    }
}
