package ch.threema.app.conversation

import ch.threema.common.DispatcherProvider
import ch.threema.data.datatypes.ContactConversationId
import ch.threema.data.datatypes.ConversationId
import ch.threema.data.datatypes.DistributionListConversationId
import ch.threema.data.datatypes.GroupConversationId
import ch.threema.storage.factories.ContactMessageModelFactory
import ch.threema.storage.factories.GroupMessageModelFactory
import kotlinx.coroutines.withContext

class GetConversationUnreadStateUseCase(
    private val contactMessageModelFactory: ContactMessageModelFactory,
    private val groupMessageModelFactory: GroupMessageModelFactory,
    private val dispatcherProvider: DispatcherProvider,
) {

    suspend fun call(conversationId: ConversationId): ConversationUnreadState {
        if (conversationId is DistributionListConversationId) {
            return ConversationUnreadState.Read
        }
        return withContext(dispatcherProvider.io) {
            val unreadCount = when (conversationId) {
                is ContactConversationId -> contactMessageModelFactory.countUnreadMessages(conversationId.identity)
                is GroupConversationId -> groupMessageModelFactory.countUnreadMessages(conversationId.groupDatabaseId.toInt())
            }
            if (unreadCount <= 0L) {
                return@withContext ConversationUnreadState.Read
            }
            val firstUnreadMessageId = when (conversationId) {
                is ContactConversationId -> contactMessageModelFactory.getFirstUnreadMessageId(conversationId.identity)
                is GroupConversationId -> groupMessageModelFactory.getFirstUnreadMessageId(conversationId.groupDatabaseId.toInt())
            } ?: return@withContext ConversationUnreadState.Read
            ConversationUnreadState.Unread(
                unreadCount = unreadCount,
                firstUnreadMessageId = firstUnreadMessageId,
            )
        }
    }
}
