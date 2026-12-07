package ch.threema.app.routines

import androidx.annotation.AnyThread
import androidx.annotation.WorkerThread
import ch.threema.app.eventbus.GlobalEventBuses
import ch.threema.app.eventbus.events.MessageEvent
import ch.threema.app.services.ConversationService
import ch.threema.app.services.MessageService
import ch.threema.app.services.notification.NotificationService
import ch.threema.app.utils.MessageUtil
import ch.threema.base.ThreemaException
import ch.threema.base.utils.getThreemaLogger
import ch.threema.common.DispatcherProvider
import ch.threema.data.datatypes.ConversationId
import ch.threema.data.repositories.EmojiReactionsRepository
import ch.threema.storage.models.MessageModel
import ch.threema.storage.models.requireConversationId
import kotlinx.coroutines.withContext
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

private val logger = getThreemaLogger("MarkAsReadRoutine")

/**
 * Marks all the messages as read, as well as the corresponding conversation, by resetting its unread counter
 * and removing the 'unread' tag. Additionally, all unread emoji reactions of the conversation are marked as read.
 * If there are notifications for these messages, they are dismissed.
 */
class MarkAsReadRoutine(
    private val conversationService: ConversationService,
    private val messageService: MessageService,
    private val notificationService: NotificationService,
) : KoinComponent {
    private val globalEventBuses: GlobalEventBuses by inject()
    private val emojiReactionsRepository: EmojiReactionsRepository by inject()
    private val dispatcherProvider: DispatcherProvider by inject()

    suspend fun run(message: MessageModel, conversationId: ConversationId) =
        withContext(dispatcherProvider.io) {
            runSynchronously(
                message = message,
                conversationId = conversationId,
            )
        }

    @WorkerThread
    fun runSynchronously(message: MessageModel, conversationId: ConversationId) =
        runSynchronously(
            messages = listOf(message),
            conversationId = conversationId,
        )

    @WorkerThread
    fun runSynchronously(
        messages: List<MessageModel>,
        conversationId: ConversationId,
    ): Boolean {
        logger.debug("Running routine")
        var success = true

        val modifiedMessageModels = mutableListOf<MessageModel>()
        if (messages.isNotEmpty()) {
            // It is possible that the list gets modified while we're iterating. In that case,
            // we repeat the operation on exception (to avoid the overhead of copying the whole
            // list before we start).
            repeatOnException {
                success = true
                messages.forEach { messageModel ->
                    if (MessageUtil.canMarkAsRead(messageModel)) {
                        try {
                            if (messageService.markAsRead(messageModel, true)) {
                                modifiedMessageModels.add(messageModel)
                            }
                        } catch (e: ThreemaException) {
                            logger.error("Exception", e)
                            success = false
                        }
                    }
                }
            }
        }

        conversationService.markConversationAsRead(conversationId)

        try {
            emojiReactionsRepository.markConversationReactionsAsRead(conversationId)
        } catch (e: Exception) {
            logger.error("Failed to mark reactions of conversation {} as read", conversationId, e)
        }

        if (modifiedMessageModels.isNotEmpty()) {
            globalEventBuses.messages.emit(MessageEvent.MessagesUpdated(modifiedMessageModels))
            val conversationIds = modifiedMessageModels.map(MessageModel::requireConversationId).toSet()
            notificationService.cancelAllConversationNotifications(conversationIds)
        }

        return success
    }

    private fun repeatOnException(maxTries: Int = 10, block: () -> Unit) {
        repeat(maxTries) {
            try {
                block()
                return
            } catch (e: ConcurrentModificationException) {
                logger.error("Failed to mark message as read", e)
            }
        }
    }

    @AnyThread
    @JvmOverloads
    @Deprecated("Use suspend function")
    fun runAsync(
        messages: List<MessageModel>,
        conversationId: ConversationId,
        onSuccess: () -> Unit = {},
    ) {
        Thread {
            val success = runSynchronously(messages, conversationId)
            if (success) {
                onSuccess()
            }
        }.start()
    }
}
