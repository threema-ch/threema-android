package ch.threema.app.voip

import ch.threema.base.utils.getThreemaLogger
import ch.threema.data.datatypes.CallMessageEvent
import ch.threema.data.datatypes.CallRejectReason
import ch.threema.domain.protocol.csp.messages.voip.VoipCallAnswerData
import ch.threema.domain.protocol.csp.messages.voip.VoipCallHangupData
import ch.threema.domain.protocol.csp.messages.voip.VoipCallOfferData
import ch.threema.domain.protocol.csp.messages.voip.VoipCallRingingData
import java.time.Instant

private val logger = getThreemaLogger("VoipCallDataExtensions")

/**
 * Creates the [CallMessageEvent] for the given voip call offer data, or `null` if the data does not map to an event.
 * If the data does not map to an event, the reason is logged.
 *
 * @param peerIdentity The identity of the peer the call is held with.
 * @param date         The date of the event: the date of the message, or the current time if the message has no date.
 */
internal fun VoipCallOfferData.toCallMessageEvent(peerIdentity: String, date: Instant): CallMessageEvent? {
    val callId = callId
        ?: run {
            logger.warn("Could not create call message event for call offer data, call ID is missing")
            return null
        }
    return CallMessageEvent.Offer(callId, peerIdentity, date)
}

/**
 * Creates the [CallMessageEvent] for the given voip call answer data, or `null` if the data does not map to an event.
 * If the data does not map to an event, the reason is logged.
 *
 * @param peerIdentity The identity of the peer the call is held with.
 * @param date         The date of the event: the date of the message, or the current time if the message has no date.
 */
internal fun VoipCallAnswerData.toCallMessageEvent(peerIdentity: String, date: Instant): CallMessageEvent? {
    val callId = callId
        ?: run {
            logger.warn("Could not create call message event for call answer data, call ID is missing")
            return null
        }
    return when (action) {
        VoipCallAnswerData.Action.ACCEPT -> CallMessageEvent.Accept(callId, peerIdentity, date)

        VoipCallAnswerData.Action.REJECT -> CallMessageEvent.Reject(
            callId = callId,
            peerIdentity = peerIdentity,
            date = date,
            reason = getCallRejectReason(rejectReason),
        )

        else -> {
            logger.warn("Could not create call message event, unknown action {}", action)
            null
        }
    }
}

/**
 * Creates the [CallMessageEvent] for the given voip call ringing data, or `null` if the data does not map to an event.
 * If the data does not map to an event, the reason is logged.
 *
 * @param peerIdentity The identity of the peer the call is held with.
 * @param date         The date of the event: the date of the message, or the current time if the message has no date.
 */
internal fun VoipCallRingingData.toCallMessageEvent(peerIdentity: String, date: Instant): CallMessageEvent? {
    val callId = callId
        ?: run {
            logger.warn("Could not create call message event for call ringing data, call ID is missing")
            return null
        }
    return CallMessageEvent.Ringing(callId, peerIdentity, date)
}

/**
 * Creates the [CallMessageEvent] for the given voip call hangup data, or `null` if the data does not map to an event.
 * If the data does not map to an event, the reason is logged.
 *
 * @param peerIdentity The identity of the peer the call is held with.
 * @param date         The date of the event: the date of the message, or the current time if the message has no date.
 */
internal fun VoipCallHangupData.toCallMessageEvent(peerIdentity: String, date: Instant): CallMessageEvent? {
    val callId = callId
        ?: run {
            logger.warn("Could not create call message event for call hangup data, call ID is missing")
            return null
        }
    return CallMessageEvent.Hangup(callId, peerIdentity, date)
}

private fun getCallRejectReason(rejectReason: Byte?): CallRejectReason =
    if (rejectReason == VoipCallAnswerData.RejectReason.REJECTED) {
        CallRejectReason.REJECTED
    } else {
        CallRejectReason.UNKNOWN
    }
