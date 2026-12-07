package ch.threema.app.conversation.messages

import ch.threema.storage.models.MessageModel
import ch.threema.storage.models.MessageType

/**
 * Snapshots a [MessageModel] into the immutable item the conversation message list renders.
 */
fun MessageModel.toConversationMessageItem(): ConversationMessageItem.Message =
    ConversationMessageItem.Message(
        id = id,
        text = body.takeIf {
            type == MessageType.TEXT
        },
        messageType = type,
        isOutbox = isOutbox,
        identity = identity,
        state = state,
        createdAt = createdAt,
        isEdited = isEdited,
        isDeleted = isDeleted,
    )
