package ch.threema.data.datatypes

/**
 * The change an event caused on a [CallRecord].
 */
enum class CallRecordChange {
    /**
     * A fact that was not set yet has been set.
     */
    UPDATED,

    /**
     * The record is unchanged, as all affected facts were already set.
     */
    UNCHANGED,

    /**
     * The record has been closed, i.e. its [CallRecord.outcome] has been set.
     */
    CLOSED,

    /**
     * The record was already closed and the event has been ignored.
     */
    IGNORED_CLOSED,
    ;

    companion object {
        /**
         * Classifies the change between the [oldRecord] and the [newRecord] resulting from applying an event to it.
         */
        fun classify(oldRecord: CallRecord, newRecord: CallRecord): CallRecordChange =
            when {
                oldRecord.outcome != null -> IGNORED_CLOSED
                newRecord.outcome != null -> CLOSED
                newRecord != oldRecord -> UPDATED
                else -> UNCHANGED
            }
    }
}
