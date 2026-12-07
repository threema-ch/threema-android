package ch.threema.app.conversation.messages

import androidx.compose.runtime.Immutable
import ch.threema.domain.types.IdentityString
import ch.threema.storage.models.MessageState
import ch.threema.storage.models.MessageType
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

@Immutable
sealed interface ConversationMessageItem {

    /**
     * Stable key for `LazyColumn`.
     */
    val key: Any

    /**
     * Content type for `LazyColumn`.
     */
    val contentType: String

    /**
     * @param id is a [ch.threema.storage.models.MessageModel.id]
     */
    @Immutable
    data class Message(
        val id: Int,
        val text: String?,
        val messageType: MessageType?,
        val isOutbox: Boolean,
        val identity: IdentityString?,
        val state: MessageState?,
        val createdAt: Instant?,
        val isEdited: Boolean,
        val isDeleted: Boolean,
    ) : ConversationMessageItem {

        override val key: Any
            get() = id

        override val contentType: String
            get() = "conversation-message"

        /**
         * Captures the local date derived from [createdAt] eagerly
         */
        val date: LocalDate? =
            createdAt?.atZone(ZoneId.systemDefault())?.toLocalDate()
    }

    /**
     * @param anchorMessageId It is only used to construct a strictly distinct [key] for the lazy column.
     */
    @Immutable
    data class DateSeparator(
        val date: LocalDate,
        private val anchorMessageId: Int,
    ) : ConversationMessageItem {

        override val key: Any
            get() = "date-separator-$anchorMessageId"

        override val contentType: String
            get() = "conversation-date-separator"
    }

    @Immutable
    data class UnreadSeparator(val unreadCount: Long) : ConversationMessageItem {

        /**
         * A fixed key can be used for every instance, as there can only be one unread separator in the list.
         */
        override val key: Any
            get() = "unread-separator"

        override val contentType: String
            get() = "conversation-unread-separator"
    }
}

fun List<ConversationMessageItem>.dateOf(index: Int): LocalDate? =
    when (val item = getOrNull(index)) {
        is ConversationMessageItem.DateSeparator -> item.date
        is ConversationMessageItem.Message -> item.date
        // The item right above it, which is either the day header of the first unread message or, if there is none,
        // an older message of that very same day.
        is ConversationMessageItem.UnreadSeparator -> dateOf(index + 1)
        null -> null
    }
