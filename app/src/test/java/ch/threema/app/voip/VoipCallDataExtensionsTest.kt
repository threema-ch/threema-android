package ch.threema.app.voip

import ch.threema.data.datatypes.CallMessageEvent
import ch.threema.data.datatypes.CallRejectReason
import ch.threema.domain.protocol.csp.messages.voip.VoipCallAnswerData
import ch.threema.domain.protocol.csp.messages.voip.VoipCallHangupData
import ch.threema.domain.protocol.csp.messages.voip.VoipCallOfferData
import ch.threema.domain.protocol.csp.messages.voip.VoipCallRingingData
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import testdata.TestData

class VoipCallDataExtensionsTest {

    private val date = Instant.parse("2026-01-01T00:00:00Z")
    private val peerIdentity = TestData.Identities.OTHER_1.value

    @Test
    fun `an offer with a call id is an offer event`() {
        assertEquals(CallMessageEvent.Offer(CALL_ID, peerIdentity, date), createOfferData().toCallMessageEvent(peerIdentity, date))
    }

    @Test
    fun `an offer without a call id is not an event`() {
        assertNull(createOfferData(null).toCallMessageEvent(peerIdentity, date))
    }

    @Test
    fun `an accept answer is an accept event`() {
        val data = createAnswerData(action = VoipCallAnswerData.Action.ACCEPT)

        assertEquals(CallMessageEvent.Accept(CALL_ID, peerIdentity, date), data.toCallMessageEvent(peerIdentity, date))
    }

    @Test
    fun `a reject answer with the rejected reason is a reject event with the reason`() {
        val data = createAnswerData(reason = VoipCallAnswerData.RejectReason.REJECTED)

        assertEquals(
            CallMessageEvent.Reject(CALL_ID, peerIdentity, date, CallRejectReason.REJECTED),
            data.toCallMessageEvent(peerIdentity, date),
        )
    }

    @Test
    fun `a reject answer with a deprecated or missing reason is a reject event with an unknown reason`() {
        val reasons = listOf(
            VoipCallAnswerData.RejectReason.UNKNOWN,
            VoipCallAnswerData.RejectReason.BUSY,
            VoipCallAnswerData.RejectReason.TIMEOUT,
            VoipCallAnswerData.RejectReason.DISABLED,
            VoipCallAnswerData.RejectReason.OFF_HOURS,
            null,
        )

        reasons.forEach { reason ->
            val data = createAnswerData(reason = reason)
            assertEquals(
                CallMessageEvent.Reject(CALL_ID, peerIdentity, date, CallRejectReason.UNKNOWN),
                data.toCallMessageEvent(peerIdentity, date),
            )
        }
    }

    @Test
    fun `an answer without a call id or with an unknown action is not an event`() {
        assertNull(createAnswerData(null).toCallMessageEvent(peerIdentity, date))
        assertNull(createAnswerData(action = 42).toCallMessageEvent(peerIdentity, date))
    }

    @Test
    fun `a ringing with a call id is a ringing event`() {
        assertEquals(CallMessageEvent.Ringing(CALL_ID, peerIdentity, date), createRingingData().toCallMessageEvent(peerIdentity, date))
    }

    @Test
    fun `a ringing without a call id is not an event`() {
        assertNull(createRingingData(null).toCallMessageEvent(peerIdentity, date))
    }

    @Test
    fun `a hangup with a call id is a hangup event`() {
        assertEquals(CallMessageEvent.Hangup(CALL_ID, peerIdentity, date), createHangupData().toCallMessageEvent(peerIdentity, date))
    }

    @Test
    fun `a hangup without a call id is not an event`() {
        assertNull(createHangupData(null).toCallMessageEvent(peerIdentity, date))
    }

    private fun createOfferData(callId: Long? = CALL_ID) =
        if (callId != null) VoipCallOfferData().setCallId(callId) else VoipCallOfferData()

    private fun createAnswerData(callId: Long? = CALL_ID, action: Byte = VoipCallAnswerData.Action.REJECT, reason: Byte? = null) =
        VoipCallAnswerData().apply {
            if (callId != null) {
                setCallId(callId)
            }
            setAction(action)
            reason?.let {
                setRejectReason(it)
            }
        }

    private fun createRingingData(callId: Long? = CALL_ID) =
        if (callId != null) VoipCallRingingData().setCallId(callId) else VoipCallRingingData()

    private fun createHangupData(callId: Long? = CALL_ID) =
        if (callId != null) VoipCallHangupData().setCallId(callId) else VoipCallHangupData()

    companion object {
        private const val CALL_ID = 42L
    }
}
