package ch.threema.data.datatypes

/**
 * The origin of a [CallMessageEvent].
 */
enum class CallMessageOrigin {
    /**
     * The message was sent by this device.
     */
    SENT_HERE,

    /**
     * The message was received and was sent by one of the user's other (linked) devices.
     */
    REFLECTED_OUTGOING,

    /**
     * The message was received and was sent by the peer.
     */
    RECEIVED,
}
