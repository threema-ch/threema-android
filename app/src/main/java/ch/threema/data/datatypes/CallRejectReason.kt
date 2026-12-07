package ch.threema.data.datatypes

/**
 * The reason a call was rejected, as reported by the rejecting side.
 *
 * @see CallMessageEvent.Reject
 */
enum class CallRejectReason {
    /**
     * The call was rejected by the user.
     */
    REJECTED,

    /**
     * The call was rejected because the user did not answer in time.
     */
    TIMEOUT,

    /**
     * The reason for the rejection is unknown.
     */
    UNKNOWN,
}
