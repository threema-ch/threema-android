package ch.threema.app.conversation.messages

import ch.threema.base.utils.getThreemaLogger
import ch.threema.common.DispatcherProvider
import ch.threema.data.datatypes.ContactConversationId
import ch.threema.data.datatypes.ConversationId
import ch.threema.data.datatypes.DistributionListConversationId
import ch.threema.data.datatypes.GroupConversationId
import ch.threema.storage.factories.ContactMessageModelFactory
import ch.threema.storage.factories.DistributionListMessageModelFactory
import ch.threema.storage.factories.GroupMessageModelFactory
import ch.threema.storage.models.MessageModel
import kotlinx.coroutines.withContext

private val logger = getThreemaLogger("ConversationMessageRepository")

/**
 * Reads pages of conversation messages from the database and maps them into *immutable* UI items.
 *
 * Each conversation type lives in its own table (`message`, `m_group_message`, `distribution_list_message`), each with its own
 * `AUTOINCREMENT` id sequence. A single conversation therefore only ever reads from one table, which is what makes the message id usable as
 * a paging key - see [ConversationMessagePagingSource].
 */
class ConversationMessageRepository(
    private val contactMessageModelFactory: ContactMessageModelFactory,
    private val groupMessageModelFactory: GroupMessageModelFactory,
    private val distributionListMessageModelFactory: DistributionListMessageModelFactory,
    private val dispatcherProvider: DispatcherProvider,
) {

    /**
     * Loads up to [limit] older messages for [conversationId], ordered newest first.
     *
     * @param boundId the message id to page from, or `null` to start at the newest message.
     * @param inclusive whether [boundId] itself is part of the result.
     */
    suspend fun loadPageOlder(
        conversationId: ConversationId,
        boundId: Int?,
        inclusive: Boolean,
        limit: Int,
    ): List<ConversationMessageItem.Message> =
        withContext(dispatcherProvider.io) {
            logger.debug("Loading older message page (boundId={}, limit={}, inclusive={})", boundId, limit, inclusive)
            val messageModels: List<MessageModel> = when (conversationId) {
                is ContactConversationId ->
                    contactMessageModelFactory.getConversationPageOlder(
                        conversationId.identity,
                        boundId,
                        inclusive,
                        limit,
                    )

                is GroupConversationId ->
                    groupMessageModelFactory.getConversationPageOlder(
                        conversationId.groupDatabaseId.toString(),
                        boundId,
                        inclusive,
                        limit,
                    )

                is DistributionListConversationId ->
                    distributionListMessageModelFactory.getConversationPageOlder(
                        conversationId.distributionListId.toString(),
                        boundId,
                        inclusive,
                        limit,
                    )
            }
            messageModels.map(MessageModel::toConversationMessageItem)
        }

    /**
     * Loads up to [limit] newer messages for [conversationId], ordered newest first.
     *
     * @param boundId the message id to page from.
     * @param inclusive whether [boundId] itself is part of the result.
     */
    suspend fun loadPageNewer(
        conversationId: ConversationId,
        boundId: Int,
        inclusive: Boolean,
        limit: Int,
    ): List<ConversationMessageItem.Message> =
        withContext(dispatcherProvider.io) {
            logger.debug("Loading newer message page (boundId={}, limit={}, inclusive={})", boundId, limit, inclusive)
            val messageModels: List<MessageModel> = when (conversationId) {
                is ContactConversationId ->
                    contactMessageModelFactory.getConversationPageNewer(
                        conversationId.identity,
                        boundId,
                        inclusive,
                        limit,
                    )

                is GroupConversationId ->
                    groupMessageModelFactory.getConversationPageNewer(
                        conversationId.groupDatabaseId.toString(),
                        boundId,
                        inclusive,
                        limit,
                    )

                is DistributionListConversationId ->
                    distributionListMessageModelFactory.getConversationPageNewer(
                        conversationId.distributionListId.toString(),
                        boundId,
                        inclusive,
                        limit,
                    )
            }
            messageModels.map(MessageModel::toConversationMessageItem)
        }
}
