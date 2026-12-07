package ch.threema.data.datatypes

import ch.threema.common.plus
import java.time.Instant

/**
 * A call record.
 *
 * @property callId       The unique id of the call.
 * @property peerIdentity The identity of the peer the call was held with.
 * @property date         The date the call was first seen. Also drives the two-week prune.
 * @property initiator    Who initiated the call, [CallInitiator.UNKNOWN] if it is unknown.
 * @property ringingAt    The date the first ringing was seen, or null if none was seen.
 * @property answeredAt   The date the first accept was seen, or null if none was seen.
 * @property outcome      The outcome of the call, or null if the call is still open.
 */
data class CallRecord(
    val callId: Long,
    val peerIdentity: String,
    val date: Instant,
    val initiator: CallInitiator,
    val ringingAt: Instant?,
    val answeredAt: Instant?,
    val outcome: CallOutcome?,
) {
    /**
     * Applies the [event] observed from the [origin] and returns the resulting record.
     *
     * A record whose [outcome] is set is closed and ignores the [event]: it is returned unchanged.
     * Otherwise, the first value of each field wins:
     * - [CallMessageEvent.Offer] sets the [initiator] if it is still [CallInitiator.UNKNOWN], to [CallInitiator.PEER] if the [origin] is
     *   [CallMessageOrigin.RECEIVED], otherwise to [CallInitiator.ME].
     * - [CallMessageEvent.Ringing] sets the [ringingAt] to the [CallMessageEvent.date] if it is still unset.
     * - [CallMessageEvent.Accept] sets the [answeredAt] to the [CallMessageEvent.date] if it is still unset.
     * - [CallMessageEvent.Reject] closes the record with the [outcome] derived from its reason.
     * - [CallMessageEvent.Hangup] closes the record with [CallOutcome.ENDED] if the call was answered or was initiated by the user,
     *   otherwise with [CallOutcome.MISSED].
     */
    fun apply(event: CallMessageEvent, origin: CallMessageOrigin): CallRecord {
        if (outcome != null) {
            return this
        }

        return when (event) {
            is CallMessageEvent.Offer -> {
                val newInitiator =
                    if (initiator == CallInitiator.UNKNOWN) {
                        if (origin == CallMessageOrigin.RECEIVED) {
                            CallInitiator.PEER
                        } else {
                            CallInitiator.ME
                        }
                    } else {
                        initiator
                    }
                copy(initiator = newInitiator)
            }

            is CallMessageEvent.Ringing -> copy(ringingAt = ringingAt ?: event.date)

            is CallMessageEvent.Accept -> copy(answeredAt = answeredAt ?: event.date)

            is CallMessageEvent.Reject -> copy(outcome = event.reason.toOutcome())

            is CallMessageEvent.Hangup -> copy(outcome = outcomeOnHangup())
        }
    }

    /**
     * The instant this call is considered timed out, or null if the call never times out.
     *
     * A call that is closed or was answered never times out, and neither does a call whose [initiator] is [CallInitiator.UNKNOWN].
     * A call initiated by the peer times out [CallTimeouts.incomingRinging] after its [date].
     * A call initiated by the user times out [CallTimeouts.outgoingOffer] after its [date], or
     * [CallTimeouts.outgoingRinging] after its [ringingAt], if it rang.
     */
    val timeout: Instant?
        get() {
            if (outcome != null || answeredAt != null) {
                return null
            }
            return when (initiator) {
                CallInitiator.PEER -> date + CallTimeouts.incomingRinging
                CallInitiator.ME -> ringingAt?.plus(CallTimeouts.outgoingRinging) ?: (date + CallTimeouts.outgoingOffer)
                CallInitiator.UNKNOWN -> null
            }
        }

    /**
     * The instant this call may be expired, i.e. the [timeout] plus [CallTimeouts.expiryGrace],
     * or null if the call never times out.
     */
    val expiresAt: Instant?
        get() = timeout?.plus(CallTimeouts.expiryGrace)

    /**
     * Whether the call can still be answered, i.e. accepted or rejected, meaning whether it was offered by the peer and is still
     * [CallRecordState.Offered] or [CallRecordState.Ringing].
     *
     * A call that was initiated by the user, or that has already been answered or rejected (here or on a sibling device), or that has otherwise ended
     * (e.g. the caller hung up), or that is still [CallRecordState.Unknown], cannot be answered.
     */
    val canBeAnswered: Boolean
        get() = initiator == CallInitiator.PEER && (state is CallRecordState.Offered || state is CallRecordState.Ringing)

    /**
     * Returns this call expired if [now] is at or after the [expiresAt], otherwise returns it unchanged.
     *
     * An expired call is closed with [CallOutcome.MISSED] if it was initiated by the peer,
     * otherwise with [CallOutcome.ENDED].
     */
    fun expire(now: Instant): CallRecord {
        val expiresAt = expiresAt ?: return this
        if (now < expiresAt) {
            return this
        }
        return copy(
            outcome = if (initiator == CallInitiator.PEER) {
                CallOutcome.MISSED
            } else {
                CallOutcome.ENDED
            },
        )
    }

    /**
     * The [CallOutcome] when a [CallMessageEvent.Hangup] is observed.
     */
    private fun outcomeOnHangup(): CallOutcome =
        if (answeredAt != null || initiator == CallInitiator.ME) {
            CallOutcome.ENDED
        } else {
            CallOutcome.MISSED
        }
}

private fun CallRejectReason.toOutcome(): CallOutcome =
    when (this) {
        CallRejectReason.REJECTED -> CallOutcome.REJECTED
        CallRejectReason.TIMEOUT -> CallOutcome.REJECTED_TIMEOUT
        CallRejectReason.UNKNOWN -> CallOutcome.REJECTED_UNKNOWN
    }
