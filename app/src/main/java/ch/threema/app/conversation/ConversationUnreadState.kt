package ch.threema.app.conversation

sealed interface ConversationUnreadState {

    /**
     * @property firstUnreadMessageId the id of the oldest unread message, i.e. of the message the unread separator belongs above
     */
    data class Unread(
        val unreadCount: Long,
        val firstUnreadMessageId: Int,
    ) : ConversationUnreadState

    data object Read : ConversationUnreadState
}
