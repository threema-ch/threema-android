package ch.threema.data.datatypes

/**
 * @param serializedValue Is used to serialize this type locally. Note that there is no value for `0` as an open call has no outcome.
 */
enum class CallOutcome(
    val serializedValue: Int,
) {
    /**
     * The call was ended normally.
     */
    ENDED(
        serializedValue = 1,
    ),

    /**
     * The call was missed.
     */
    MISSED(
        serializedValue = 2,
    ),

    /**
     * The call was rejected.
     */
    REJECTED(
        serializedValue = 3,
    ),

    /**
     * The call was rejected because the user did not answer in time.
     */
    REJECTED_TIMEOUT(
        serializedValue = 4,
    ),

    /**
     * The call was rejected, but the reason is unknown.
     */
    REJECTED_UNKNOWN(
        serializedValue = 5,
    ),
    ;

    companion object {
        @JvmStatic
        fun deserialize(serializedValue: Int): CallOutcome? =
            entries.find { it.serializedValue == serializedValue }
    }
}
