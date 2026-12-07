package ch.threema.app.conversation

import ch.threema.app.conversation.messages.ConversationMessageRepository
import ch.threema.app.eventbus.GlobalEventBuses
import ch.threema.data.datatypes.ConversationId

class ConversationMessagePageProducerFactory(
    private val conversationMessageRepository: ConversationMessageRepository,
    private val globalEventBuses: GlobalEventBuses,
) {
    fun create(conversationId: ConversationId) =
        ConversationMessagePageProducer(
            conversationMessageRepository = conversationMessageRepository,
            globalEventBuses = globalEventBuses,
            conversationId = conversationId,
        )
}
