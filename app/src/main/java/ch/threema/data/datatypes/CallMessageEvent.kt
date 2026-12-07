package ch.threema.data.datatypes

import java.time.Instant

/**
 * An event derived from a voip call message.
 *
 * @property callId       The unique id of the call.
 * @property peerIdentity The identity of the peer the call is held with.
 * @property date         The date of the event: the date of the voip call message, or the current time if the message has no date.
 */
sealed class CallMessageEvent {
    abstract val callId: Long
    abstract val peerIdentity: String
    abstract val date: Instant

    /**
     * The call offer was seen.
     */
    data class Offer(
        override val callId: Long,
        override val peerIdentity: String,
        override val date: Instant,
    ) : CallMessageEvent()

    /**
     * A ringing was seen.
     */
    data class Ringing(
        override val callId: Long,
        override val peerIdentity: String,
        override val date: Instant,
    ) : CallMessageEvent()

    /**
     * The call was accepted.
     */
    data class Accept(
        override val callId: Long,
        override val peerIdentity: String,
        override val date: Instant,
    ) : CallMessageEvent()

    /**
     * The call was rejected.
     *
     * @property reason The reason for the rejection.
     */
    data class Reject(
        override val callId: Long,
        override val peerIdentity: String,
        override val date: Instant,
        val reason: CallRejectReason,
    ) : CallMessageEvent()

    /**
     * The call was hung up.
     */
    data class Hangup(
        override val callId: Long,
        override val peerIdentity: String,
        override val date: Instant,
    ) : CallMessageEvent()
}
