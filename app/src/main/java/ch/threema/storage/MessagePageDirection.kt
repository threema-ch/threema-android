package ch.threema.storage

/**
 * The direction in which a page of conversation messages is loaded, relative to a bound message id.
 */
enum class MessagePageDirection {
    /**
     * Load messages *older* than the bound, i.e. `id < bound` (or `id <= bound` when loading inclusively).
     *
     * This is the direction used when the user scrolls up through the conversation history.
     */
    OLDER,

    /**
     * Load messages *newer* than the bound, i.e. `id > bound`.
     *
     * Needed whenever a refresh is anchored somewhere in the middle of the conversation: everything below the anchor has to be loaded back
     * in, which the legacy message filter has no way of asking for.
     */
    NEWER,
}
