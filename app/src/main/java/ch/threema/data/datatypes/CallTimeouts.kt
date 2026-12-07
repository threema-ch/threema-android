package ch.threema.data.datatypes

import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds

/**
 * The time-based constants for calls: the timeouts for calls that are not terminated by a message, and the retention before calls are deleted.
 */
object CallTimeouts {
    /**
     * The duration an incoming call rings before it is considered timed out.
     */
    val incomingRinging: Duration = 60.seconds

    /**
     * The duration an outgoing call is offered before it is considered timed out, if the peer did not ring.
     */
    val outgoingOffer: Duration = 60.seconds

    /**
     * The duration an outgoing call rings before it is considered timed out.
     */
    val outgoingRinging: Duration = 50.seconds

    /**
     * The java compatibility version of [outgoingRinging].
     */
    @JvmField
    val outgoingRingingJavaCompatMs = outgoingRinging.inWholeMilliseconds.toInt()

    /**
     * The grace after the timeout during which a real terminal message may still close the call first.
     */
    val expiryGrace: Duration = 30.seconds

    /**
     * The duration calls are retained before they are deleted, regardless of their outcome.
     */
    val retention: Duration = 14.days
}
