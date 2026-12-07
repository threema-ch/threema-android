package ch.threema.app.conversation.messages

import androidx.paging.PagingSource
import androidx.paging.PagingState
import ch.threema.base.utils.getThreemaLogger
import ch.threema.data.datatypes.ConversationId

private val logger = getThreemaLogger("ConversationMessagePagingSource")

/**
 * Keyset-paginated source of conversation messages.
 *
 * #### Stable key
 *
 * Keyed on [ch.threema.storage.models.MessageModel.id]. Note that ids are unique *per table*, not globally, so this key is only meaningful within
 * a single conversation.
 *
 * #### Ordering
 * Items are paginated newest-first (index 0 == newest message).
 *
 * The UI is responsible to reverse the rendering of this list to achieve chat-like order. If the user "scrolls up for history", this paging source
 * sees this action as an APPEND.
 */
class ConversationMessagePagingSource(
    private val repository: ConversationMessageRepository,
    private val conversationId: ConversationId,
) : PagingSource<Int, ConversationMessageItem.Message>() {

    /**
     * Anchors a refresh on the message the user is currently looking at.
     */
    override fun getRefreshKey(state: PagingState<Int, ConversationMessageItem.Message>): Int? =
        state.anchorPosition
            ?.let(state::closestItemToPosition)
            ?.id

    override suspend fun load(params: LoadParams<Int>): LoadResult<Int, ConversationMessageItem.Message> =
        try {
            when (params) {
                is LoadParams.Refresh -> loadRefresh(anchorId = params.key, limit = params.loadSize)
                is LoadParams.Append -> loadOlder(oldestLoadedId = params.key, limit = params.loadSize)
                is LoadParams.Prepend -> loadNewer(newestLoadedId = params.key, limit = params.loadSize)
            }
        } catch (e: Exception) {
            logger.error("Failed to load conversation page", e)
            LoadResult.Error(e)
        }

    /**
     * Loads the window the user should see after an invalidation.
     *
     * With no anchor (first open) this is simply the newest page. With an anchor the window deliberately *straddles* it: roughly half newer,
     * half older. Loading only "anchor and older" would leave nothing below the anchor, and since the newest item is drawn at the bottom the
     * content would visibly jump until the prepend prefetch caught up.
     */
    private suspend fun loadRefresh(
        anchorId: Int?,
        limit: Int,
    ): LoadResult<Int, ConversationMessageItem.Message> {
        if (anchorId == null) {
            val newest = repository.loadPageOlder(
                conversationId = conversationId,
                boundId = null,
                inclusive = false,
                limit = limit,
            )
            return LoadResult.Page(
                data = newest,
                // Nothing is newer than the newest message, so there is nothing to prepend.
                prevKey = null,
                nextKey = newest.appendKeyOrNull(requested = limit),
            )
        }

        val newerLimit = limit / 2
        val newer = repository.loadPageNewer(
            conversationId = conversationId,
            boundId = anchorId,
            inclusive = false,
            limit = newerLimit,
        )
        val olderLimit = limit - newer.size
        val older = repository.loadPageOlder(
            conversationId = conversationId,
            boundId = anchorId,
            // The anchor itself belongs to the window.
            inclusive = true,
            limit = olderLimit,
        )

        val window = newer + older
        return LoadResult.Page(
            data = window,
            // Fewer "newer" rows than asked for means we reached the newest message, so prepending has to stop.
            prevKey = if (newer.size < newerLimit) null else window.firstOrNull()?.id,
            nextKey = older.appendKeyOrNull(requested = olderLimit),
        )
    }

    /**
     * Scrolling up through history.
     */
    private suspend fun loadOlder(
        oldestLoadedId: Int,
        limit: Int,
    ): LoadResult<Int, ConversationMessageItem.Message> {
        val olderPage = repository.loadPageOlder(
            conversationId = conversationId,
            boundId = oldestLoadedId,
            inclusive = false,
            limit = limit,
        )
        return LoadResult.Page(
            data = olderPage,
            // Keep a usable prepend key even on an append page: `maxSize` lets Paging drop pages, after which this page can become the
            // newest one still loaded and its `prevKey` is what a later prepend will start from.
            prevKey = olderPage.firstOrNull()?.id,
            nextKey = olderPage.appendKeyOrNull(requested = limit),
        )
    }

    /**
     * Filling the gap below a refresh anchor, or re-loading pages that [androidx.paging.PagingConfig.maxSize] previously dropped.
     */
    private suspend fun loadNewer(
        newestLoadedId: Int,
        limit: Int,
    ): LoadResult<Int, ConversationMessageItem.Message> {
        val newerPage = repository.loadPageNewer(
            conversationId = conversationId,
            boundId = newestLoadedId,
            inclusive = false,
            limit = limit,
        )
        return LoadResult.Page(
            data = newerPage,
            // A short page means nothing newer is left. Returning a non-null key here would make Paging prepend forever against an empty
            // result.
            prevKey = if (newerPage.size < limit) null else newerPage.firstOrNull()?.id,
            // Fall back to the bound so that a later append from this edge still has a valid starting point.
            nextKey = newerPage.lastOrNull()?.id ?: newestLoadedId,
        )
    }

    /**
     * A page shorter than requested means the database had nothing more to give, i.e. we reached the beginning of the conversation and
     * appending must stop.
     */
    private fun List<ConversationMessageItem.Message>.appendKeyOrNull(requested: Int): Int? =
        if (size < requested) null else lastOrNull()?.id
}
