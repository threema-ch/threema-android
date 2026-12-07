package ch.threema.data.storage

import java.time.Instant

data class DbCallRecord(
    /** The unique id of the call. Note that the same call id may occur for calls held with different peers. */
    val callId: Long,
    /** The identity of the peer the call was held with. */
    val peerIdentity: String,
    /** The date the call was first seen. */
    val date: Instant,
    /** The serialized value of the call initiator, see [ch.threema.data.datatypes.CallInitiator.serializedValue]. */
    val initiator: Int,
    /** The date the first ringing was seen, or `null` if none was seen. */
    val ringingAt: Instant?,
    /** The date the first accept was seen, or `null` if none was seen. */
    val answeredAt: Instant?,
    /** The serialized value of the call outcome, see [ch.threema.data.datatypes.CallOutcome.serializedValue]. `null` if the call is still open. */
    val outcome: Int?,
) {
    companion object {
        const val TABLE = "call_record"
        const val COLUMN_CALL_ID = "callId"
        const val COLUMN_PEER_IDENTITY = "peerIdentity"
        const val COLUMN_DATE = "date"
        const val COLUMN_INITIATOR = "initiator"
        const val COLUMN_RINGING_AT = "ringingAt"
        const val COLUMN_ANSWERED_AT = "answeredAt"
        const val COLUMN_OUTCOME = "outcome"
    }
}
