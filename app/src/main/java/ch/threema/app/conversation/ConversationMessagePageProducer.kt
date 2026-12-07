package ch.threema.app.conversation

import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.cachedIn
import androidx.paging.insertSeparators
import androidx.paging.map
import ch.threema.app.conversation.messages.ConversationMessageItem
import ch.threema.app.conversation.messages.ConversationMessagePagingSource
import ch.threema.app.conversation.messages.ConversationMessageRepository
import ch.threema.app.conversation.messages.toConversationMessageItem
import ch.threema.app.eventbus.GlobalEventBuses
import ch.threema.app.eventbus.events.MessageEvent
import ch.threema.base.utils.getThreemaLogger
import ch.threema.data.datatypes.ConversationId
import ch.threema.storage.models.MessageModel
import ch.threema.storage.models.belongsTo
import ch.threema.storage.models.getConversationId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private val logger = getThreemaLogger("ConversationMessagePageProducer")

/**
 * Produces the paged, live-updating content of *one* conversation.
 *
 * To save on database reads (through paging source invalidations) on message updates, these updates are processed using an overlay list item
 * (see [overlay]). Only structural changes to the list of messages invalidate the paging source.
 */
class ConversationMessagePageProducer(
    private val conversationMessageRepository: ConversationMessageRepository,
    private val globalEventBuses: GlobalEventBuses,
    private val conversationId: ConversationId,
) {
    /**
     * Fresh snapshots taken from message events, keyed by message id, laid over the paged database rows.
     */
    private val overlay = MutableStateFlow<Map<Int, ConversationMessageItem.Message>>(emptyMap())

    @Volatile
    private var pagingSource: ConversationMessagePagingSource? = null

    private var syncJob: Job? = null

    /**
     * Creates a *cold* flow of message paging data.
     *
     * @param conversationUnreadState Describes where the unread separator belongs, for as long as there is one to draw. `null` means that
     *   the caller has not captured it yet, which is a state the first page load waits out: it needs the capture to anchor its window.
     * @param onStructuralChange called when messages are added to or removed from the list
     * @param coroutineScope owns the page cache and the event subscription, and therefore the lifetime of this instance. `cachedIn` keeps
     *   the pager alive in this scope even while nobody collects, which is what lets a configuration change replay the loaded pages.
     * @throws IllegalStateException if this function is called more than once
     */
    @Throws(IllegalStateException::class)
    fun call(
        conversationUnreadState: StateFlow<ConversationUnreadState?>,
        onStructuralChange: () -> Unit,
        coroutineScope: CoroutineScope,
    ): Flow<PagingData<ConversationMessageItem>> {
        check(syncJob == null) { "Producer was called more than once" }
        syncJob = coroutineScope.launch {
            syncOverlay(onStructuralChange)
        }

        return flow {
            // Built inside the flow builder, so that the anchor is resolved when the pages are first collected rather than when this
            // function is called. Collecting may well start before the caller has captured the unread state, hence the wait: a `null`
            // means "not captured yet", and reading it as "nothing unread" would leave the separator's anchor row unloaded.
            val initialKey = when (val capture = conversationUnreadState.filterNotNull().first()) {
                is ConversationUnreadState.Unread -> capture.firstUnreadMessageId
                is ConversationUnreadState.Read -> null
            }
            emitAll(
                Pager(
                    config = PagingConfig(
                        pageSize = MESSAGE_PAGE_SIZE,
                        initialLoadSize = MESSAGE_PAGE_SIZE,
                        prefetchDistance = MESSAGE_PAGE_SIZE,
                        maxSize = MESSAGE_PAGE_SIZE * 4,
                        enablePlaceholders = false,
                    ),
                    // Anchor the first page on the oldest unread message, so the row the unread separator attaches to is part of the
                    // initial window. Without this, a conversation with more unread messages than fit into one page would show no
                    // separator at all until the user happened to scroll back far enough to load its anchor.
                    initialKey = initialKey,
                    pagingSourceFactory = {
                        ConversationMessagePagingSource(
                            repository = conversationMessageRepository,
                            conversationId = conversationId,
                        ).also { pagingSource = it }
                    },
                ).flow,
            )
        }
            // Must sit *before* the overlay combine. `cachedIn` makes the stream replayable, which is what allows an overlay
            // change to re-emit the already-loaded pages instead of re-running the page load. Without it, every state change
            // would hit the database again - exactly what this design exists to avoid.
            //
            // Everything *below* it stays cold and is re-run by every collector. That is required for `insertSeparators`, which carries
            // state across page events: handing an already consumed paging data to a second presenter would leave it without separators.
            .cachedIn(coroutineScope)
            .combine(overlay) { pagingData, currentOverlay ->
                if (currentOverlay.isEmpty()) {
                    pagingData
                } else {
                    pagingData.map { message -> currentOverlay[message.id] ?: message }
                }
            }
            .combine(conversationUnreadState) { pagingData, currentConversationUnreadState ->
                insertSeparators(
                    pagingData = pagingData,
                    conversationUnreadState = currentConversationUnreadState,
                )
            }
    }

    /**
     * Keeps the overlay and the paging source current for as long as [call]'s scope lives.
     *
     * Note that the overlay is not cleared when the paging source is invalidated due to a structural event. Clearing the overlay
     * would result in a retrigger of the old loaded pre-overlay message items before the new fresh load is completed (see combine call).
     * Skipping the overlay clearing relies on the app always publishing changes to messages via events.
     */
    private suspend fun syncOverlay(
        onStructuralChange: () -> Unit,
    ) {
        globalEventBuses.messages
            .filter { event -> event.affects(conversationId) }
            .collect { event ->
                if (event.isStructural) {
                    onStructuralChange()
                    pagingSource?.invalidate()
                } else {
                    applyToOverlay(event.affectedMessages)
                }
            }
    }

    /**
     * Snapshots the payload of a non-structural event into the overlay.
     */
    private fun applyToOverlay(updatedMessages: List<MessageModel>) {
        val snapshots: Map<Int, ConversationMessageItem.Message> = updatedMessages
            .filter { message -> message.belongsTo(conversationId) }
            .associate { message -> message.id to message.toConversationMessageItem() }
        if (snapshots.isEmpty()) {
            return
        }
        logger.debug("Applying {} message item overlay(s)", snapshots.size)
        overlay.update {
            it + snapshots
        }
    }

    /**
     * Inserts all date separators and one optional unread separator.
     */
    private fun insertSeparators(
        pagingData: PagingData<ConversationMessageItem.Message>,
        conversationUnreadState: ConversationUnreadState?,
    ): PagingData<ConversationMessageItem> {
        val pagingDataContainingDateSeparators = pagingData.insertDateSeparators()
        return if (conversationUnreadState is ConversationUnreadState.Unread) {
            pagingDataContainingDateSeparators.insertUnreadSeparator(conversationUnreadState)
        } else {
            pagingDataContainingDateSeparators
        }
    }

    /**
     * Inserts a date separator above each day's first message.
     *
     * The list runs newest -> oldest and `reverseLayout` draws index 0 at the bottom, so "visually above" means "later in the
     * list". A header therefore belongs *after* the newest message of a day and carries that message's date.
     */
    private fun PagingData<ConversationMessageItem.Message>.insertDateSeparators(): PagingData<ConversationMessageItem> =
        insertSeparators { newer, older ->
            when {
                // Bottom edge of the list: nothing below to label.
                newer == null -> null
                // Start of the conversation: label the oldest group.
                older == null -> newer.toDateSeparator()
                // Day boundary: label the newer group.
                newer.date != older.date -> newer.toDateSeparator()
                else -> null
            }
        }

    private fun PagingData<ConversationMessageItem>.insertUnreadSeparator(
        conversationUnreadState: ConversationUnreadState.Unread,
    ): PagingData<ConversationMessageItem> =
        insertSeparators { newer, _ ->
            if (newer is ConversationMessageItem.Message && newer.id == conversationUnreadState.firstUnreadMessageId) {
                ConversationMessageItem.UnreadSeparator(conversationUnreadState.unreadCount)
            } else {
                null
            }
        }

    private fun ConversationMessageItem.Message.toDateSeparator(): ConversationMessageItem.DateSeparator? =
        date?.let { date ->
            ConversationMessageItem.DateSeparator(
                date = date,
                anchorMessageId = id,
            )
        }

    private val MessageEvent.isStructural: Boolean
        get() = this is MessageEvent.NewMessage || this is MessageEvent.MessageRemovedLocally

    private fun MessageEvent.affects(conversationId: ConversationId): Boolean =
        affectedMessages.any { message -> message.getConversationId() == conversationId }

    private val MessageEvent.affectedMessages: List<MessageModel>
        get() = when (this) {
            is MessageEvent.NewMessage -> listOf(message)
            is MessageEvent.MessageEdited -> listOf(message)
            is MessageEvent.MessagesUpdated -> messages
            is MessageEvent.MessageRemovedLocally -> listOf(message)
            is MessageEvent.MessageDeletedForAll -> listOf(message)
        }

    private companion object {
        const val MESSAGE_PAGE_SIZE = 100
    }
}
