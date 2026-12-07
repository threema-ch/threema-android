package ch.threema.data.datatypes

/**
 * The state derived from the facts of a [CallRecord].
 */
sealed class CallRecordState {
    /**
     * The call is over.
     *
     * @property outcome The closing outcome.
     */
    data class Ended(val outcome: CallOutcome) : CallRecordState()

    /**
     * The call was accepted and is ongoing.
     */
    data object Answered : CallRecordState()

    /**
     * The call is ringing.
     */
    data object Ringing : CallRecordState()

    /**
     * The call was offered, but has not yet rung.
     */
    data object Offered : CallRecordState()

    /**
     * No facts are known about the call yet.
     */
    data object Unknown : CallRecordState()
}

/**
 * The [CallRecordState] derived from the facts of this record:
 * - [CallRecordState.Ended] if the [CallRecord.outcome] is set.
 * - [CallRecordState.Answered] if the [CallRecord.answeredAt] is set.
 * - [CallRecordState.Ringing] if the [CallRecord.ringingAt] is set.
 * - [CallRecordState.Offered] if the [CallRecord.initiator] is known.
 * - [CallRecordState.Unknown] otherwise.
 */
val CallRecord.state: CallRecordState
    get() {
        val outcome = outcome
        return when {
            outcome != null -> CallRecordState.Ended(outcome)
            answeredAt != null -> CallRecordState.Answered
            ringingAt != null -> CallRecordState.Ringing
            initiator != CallInitiator.UNKNOWN -> CallRecordState.Offered
            else -> CallRecordState.Unknown
        }
    }
