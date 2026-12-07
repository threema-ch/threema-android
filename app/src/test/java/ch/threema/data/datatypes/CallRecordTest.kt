package ch.threema.data.datatypes

import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import testdata.TestData

class CallRecordTest {

    private val t0 = Instant.parse("2026-01-01T00:00:00Z")
    private val t1 = t0.plusSeconds(1)
    private val t2 = t0.plusSeconds(2)
    private val t3 = t0.plusSeconds(3)
    private val peerIdentity = TestData.Identities.OTHER_1.value

    @Test
    fun `offer sets the initiator based on the origin`() {
        assertEquals(CallInitiator.PEER, createRecord().apply(createOfferEvent(), CallMessageOrigin.RECEIVED).initiator)
        assertEquals(CallInitiator.ME, createRecord().apply(createOfferEvent(), CallMessageOrigin.SENT_HERE).initiator)
        assertEquals(
            CallInitiator.ME,
            createRecord().apply(createOfferEvent(), CallMessageOrigin.REFLECTED_OUTGOING).initiator,
        )
    }

    @Test
    fun `offer keeps an already set initiator`() {
        assertEquals(
            CallInitiator.PEER,
            createRecord(initiator = CallInitiator.PEER).apply(createOfferEvent(), CallMessageOrigin.SENT_HERE).initiator,
        )
        assertEquals(CallInitiator.ME, createRecord(initiator = CallInitiator.ME).apply(createOfferEvent(), CallMessageOrigin.RECEIVED).initiator)
    }

    @Test
    fun `ringing sets the ringing date from the event date, first value wins`() {
        assertEquals(t1, createRecord().apply(createRingingEvent(t1), CallMessageOrigin.RECEIVED).ringingAt)
        assertEquals(t1, createRecord(ringingAt = t1).apply(createRingingEvent(t2), CallMessageOrigin.SENT_HERE).ringingAt)
    }

    @Test
    fun `accept sets the answered date from the event date, first value wins`() {
        assertEquals(t2, createRecord().apply(createAcceptEvent(t2), CallMessageOrigin.RECEIVED).answeredAt)
        assertEquals(t1, createRecord(answeredAt = t1).apply(createAcceptEvent(t2), CallMessageOrigin.SENT_HERE).answeredAt)
    }

    @Test
    fun `reject closes the record with the outcome derived from the reason`() {
        assertEquals(CallOutcome.REJECTED, createRecord().apply(createRejectEvent(CallRejectReason.REJECTED), CallMessageOrigin.SENT_HERE).outcome)
        assertEquals(
            CallOutcome.REJECTED_TIMEOUT,
            createRecord().apply(createRejectEvent(CallRejectReason.TIMEOUT), CallMessageOrigin.RECEIVED).outcome,
        )
        assertEquals(
            CallOutcome.REJECTED_UNKNOWN,
            createRecord().apply(createRejectEvent(CallRejectReason.UNKNOWN), CallMessageOrigin.SENT_HERE).outcome,
        )
    }

    @Test
    fun `hangup closes the record with the outcome derived from its facts`() {
        assertEquals(CallOutcome.ENDED, createRecord(answeredAt = t2).apply(createHangupEvent(t3), CallMessageOrigin.RECEIVED).outcome)
        assertEquals(CallOutcome.ENDED, createRecord(initiator = CallInitiator.ME).apply(createHangupEvent(t3), CallMessageOrigin.SENT_HERE).outcome)
        assertEquals(
            CallOutcome.MISSED,
            createRecord(initiator = CallInitiator.PEER).apply(createHangupEvent(t3), CallMessageOrigin.RECEIVED).outcome,
        )
        assertEquals(CallOutcome.MISSED, createRecord().apply(createHangupEvent(t3), CallMessageOrigin.RECEIVED).outcome)
    }

    @Test
    fun `a closed record ignores all events`() {
        val closed = createRecord(outcome = CallOutcome.MISSED)
        assertEquals(closed, closed.apply(createOfferEvent(t1), CallMessageOrigin.RECEIVED))
        assertEquals(closed, closed.apply(createRingingEvent(t1), CallMessageOrigin.RECEIVED))
        assertEquals(closed, closed.apply(createAcceptEvent(t1), CallMessageOrigin.SENT_HERE))
        assertEquals(closed, closed.apply(createRejectEvent(CallRejectReason.REJECTED, t1), CallMessageOrigin.SENT_HERE))
        assertEquals(closed, closed.apply(createHangupEvent(t1), CallMessageOrigin.RECEIVED))
    }

    @Test
    fun `incoming call answered on a linked device`() {
        val initial = createRecord()
        val afterOffer = initial.apply(createOfferEvent(t0), CallMessageOrigin.RECEIVED)
        val afterRinging = afterOffer.apply(createRingingEvent(t1), CallMessageOrigin.REFLECTED_OUTGOING)
        val afterAccept = afterRinging.apply(createAcceptEvent(t2), CallMessageOrigin.REFLECTED_OUTGOING)
        val ended = afterAccept.apply(createHangupEvent(t3), CallMessageOrigin.RECEIVED)

        assertEquals(CallInitiator.PEER, ended.initiator)
        assertEquals(t1, ended.ringingAt)
        assertEquals(t2, ended.answeredAt)
        assertEquals(CallOutcome.ENDED, ended.outcome)
    }

    @Test
    fun `outgoing call declined by the peer`() {
        val afterOffer = createRecord().apply(createOfferEvent(t0), CallMessageOrigin.REFLECTED_OUTGOING)
        val afterRinging = afterOffer.apply(createRingingEvent(t1), CallMessageOrigin.RECEIVED)
        val rejected = afterRinging.apply(createRejectEvent(CallRejectReason.REJECTED, t2), CallMessageOrigin.RECEIVED)

        assertEquals(CallInitiator.ME, rejected.initiator)
        assertEquals(t1, rejected.ringingAt)
        assertNull(rejected.answeredAt)
        assertEquals(CallOutcome.REJECTED, rejected.outcome)
    }

    @Test
    fun `hangup before the offer is a missed call, the offer afterwards is ignored`() {
        val missed = createRecord().apply(createHangupEvent(t0), CallMessageOrigin.RECEIVED)
        assertEquals(CallOutcome.MISSED, missed.outcome)
        assertEquals(missed, missed.apply(createOfferEvent(t1), CallMessageOrigin.RECEIVED))
    }

    @Test
    fun `a call that was offered by the peer and is offered or ringing can still be answered`() {
        assertTrue(createRecord(initiator = CallInitiator.PEER).canBeAnswered)
        assertTrue(createRecord(initiator = CallInitiator.PEER, ringingAt = t1).canBeAnswered)
    }

    @Test
    fun `a call initiated by the user can not be answered`() {
        assertFalse(createRecord(initiator = CallInitiator.ME).canBeAnswered)
        assertFalse(createRecord(initiator = CallInitiator.ME, ringingAt = t1).canBeAnswered)
    }

    @Test
    fun `an answered call can no longer be answered, also after it ended`() {
        assertFalse(createRecord(answeredAt = t1).canBeAnswered)
        assertFalse(createRecord(initiator = CallInitiator.ME, answeredAt = t1, outcome = CallOutcome.ENDED).canBeAnswered)
    }

    @Test
    fun `a rejected call can no longer be answered, independently of the reason`() {
        assertFalse(createRecord(outcome = CallOutcome.REJECTED).canBeAnswered)
        assertFalse(createRecord(outcome = CallOutcome.REJECTED_TIMEOUT).canBeAnswered)
        assertFalse(createRecord(outcome = CallOutcome.REJECTED_UNKNOWN).canBeAnswered)
    }

    @Test
    fun `a call that ended without being answered can no longer be answered`() {
        assertFalse(createRecord(initiator = CallInitiator.PEER, outcome = CallOutcome.MISSED).canBeAnswered)
        assertFalse(createRecord(initiator = CallInitiator.ME, outcome = CallOutcome.ENDED).canBeAnswered)
    }

    @Test
    fun `a call with an unknown initiator can not be answered`() {
        assertFalse(createRecord().canBeAnswered)
    }

    @Test
    fun `a closed, an answered, or a call with an unknown initiator never times out`() {
        assertNull(createRecord(outcome = CallOutcome.ENDED).timeout)
        assertNull(createRecord(initiator = CallInitiator.PEER, answeredAt = t1).timeout)
        assertNull(createRecord().timeout)
    }

    @Test
    fun `the timeout depends on the initiator and the ringing date`() {
        assertEquals(t0.plusSeconds(60), createRecord(initiator = CallInitiator.PEER).timeout)
        assertEquals(t0.plusSeconds(60), createRecord(initiator = CallInitiator.ME).timeout)
        assertEquals(t1.plusSeconds(50), createRecord(initiator = CallInitiator.ME, ringingAt = t1).timeout)
    }

    @Test
    fun `the expiry is the timeout plus the grace`() {
        assertEquals(t0.plusSeconds(90), createRecord(initiator = CallInitiator.PEER).expiresAt)
        assertEquals(t1.plusSeconds(80), createRecord(initiator = CallInitiator.ME, ringingAt = t1).expiresAt)
        assertNull(createRecord(outcome = CallOutcome.MISSED).expiresAt)
    }

    @Test
    fun `an expired call is closed with the outcome derived from the initiator`() {
        val peer = createRecord(initiator = CallInitiator.PEER)
        assertEquals(CallOutcome.MISSED, peer.expire(peer.expiresAt!!).outcome)
        val mine = createRecord(initiator = CallInitiator.ME, ringingAt = t1)
        assertEquals(CallOutcome.ENDED, mine.expire(mine.expiresAt!!).outcome)
    }

    @Test
    fun `a call that is not expired yet or never expires is not changed`() {
        val peer = createRecord(initiator = CallInitiator.PEER)
        assertEquals(peer, peer.expire(peer.expiresAt!!.minusSeconds(1)))
        val closed = createRecord(outcome = CallOutcome.MISSED)
        assertEquals(closed, closed.expire(Instant.MAX))
        assertEquals(createRecord(), createRecord().expire(Instant.MAX))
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
    private fun createAcceptEvent(date: Instant = t0) = CallMessageEvent.Accept(CALL_ID, peerIdentity, date)
    private fun createRejectEvent(reason: CallRejectReason, date: Instant = t0) =
        CallMessageEvent.Reject(CALL_ID, peerIdentity, date, reason)

    private fun createHangupEvent(date: Instant = t0) = CallMessageEvent.Hangup(CALL_ID, peerIdentity, date)

    companion object {
        private const val CALL_ID = 42L
    }
}
