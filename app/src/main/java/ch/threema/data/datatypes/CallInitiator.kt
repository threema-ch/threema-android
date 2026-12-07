package ch.threema.data.datatypes

/**
 * @param serializedValue Is used to serialize this type locally.
 */
enum class CallInitiator(
    val serializedValue: Int,
) {
    /**
     * It is unknown who initiated the call.
     */
    UNKNOWN(
        serializedValue = 0,
    ),

    /**
     * The call was initiated by the user.
     */
    ME(
        serializedValue = 1,
    ),

    /**
     * The call was initiated by the peer.
     */
    PEER(
        serializedValue = 2,
    ),
    ;

    companion object {
        @JvmStatic
        fun deserialize(serializedValue: Int): CallInitiator? =
            entries.find { it.serializedValue == serializedValue }
    }
}
