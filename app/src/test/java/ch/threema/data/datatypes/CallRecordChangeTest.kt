package ch.threema.data.datatypes

import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import testdata.TestData

class CallRecordChangeTest {

    private val t0 = Instant.parse("2026-01-01T00:00:00Z")
    private val t1 = t0.plusSeconds(1)
    private val t2 = t0.plusSeconds(2)
    private val t3 = t0.plusSeconds(3)
    private val peerIdentity = TestData.Identities.OTHER_1.value

    @Test
    fun `the change is updated when a fact was not set yet`() {
        val open = createRecord()
        val offered = open.apply(createOfferEvent(t0), CallMessageOrigin.RECEIVED)
        assertEquals(CallRecordChange.UPDATED, CallRecordChange.classify(open, offered))
    }

    @Test
    fun `the change is unchanged when all affected facts were already set`() {
        val ringing = createRecord(ringingAt = t1)
        val unchanged = ringing.apply(createRingingEvent(t2), CallMessageOrigin.RECEIVED)
        assertEquals(CallRecordChange.UNCHANGED, CallRecordChange.classify(ringing, unchanged))
    }

    @Test
    fun `the change is closed when the event closed the record`() {
        val answered = createRecord(initiator = CallInitiator.PEER, answeredAt = t1)
        val closed = answered.apply(createHangupEvent(t3), CallMessageOrigin.RECEIVED)
        assertEquals(CallRecordChange.CLOSED, CallRecordChange.classify(answered, closed))
    }

    @Test
    fun `the change is ignored closed when the record was already closed`() {
        val closed = createRecord(outcome = CallOutcome.MISSED)
        val ignored = closed.apply(createOfferEvent(t0), CallMessageOrigin.RECEIVED)
        assertEquals(CallRecordChange.IGNORED_CLOSED, CallRecordChange.classify(closed, ignored))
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

    private fun createOfferEvent(date: Instant = t0) = CallMessageEvent.Offer(CALL_ID, peerIdentity, date)
    private fun createRingingEvent(date: Instant = t0) = CallMessageEvent.Ringing(CALL_ID, peerIdentity, date)
    private fun createHangupEvent(date: Instant = t0) = CallMessageEvent.Hangup(CALL_ID, peerIdentity, date)

    companion object {
        private const val CALL_ID = 42L
    }
}
