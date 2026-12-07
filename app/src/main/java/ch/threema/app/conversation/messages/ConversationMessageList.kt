package ch.threema.app.conversation.messages

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.interaction.collectIsDraggedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListItemInfo
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.dimensionResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.tooling.preview.PreviewWrapper
import androidx.compose.ui.unit.dp
import androidx.paging.LoadState
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.itemContentType
import androidx.paging.compose.itemKey
import ch.threema.app.R
import ch.threema.app.compose.common.colorReferenceResource
import ch.threema.app.compose.common.text.conversation.ConversationText
import ch.threema.app.compose.preview.PreviewData
import ch.threema.app.compose.theme.ThreemaPreviewWrapper
import ch.threema.app.compose.theme.dimens.GridUnit
import ch.threema.app.conversation.ConversationUnreadState
import ch.threema.base.utils.getThreemaLogger
import ch.threema.common.toIntCapped
import ch.threema.storage.models.MessageType
import java.time.Instant
import java.time.LocalDate
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first

private val HIDE_FLOATING_DATE_SEPARATOR_DELAY = 3.seconds

private val logger = getThreemaLogger("ConversationMessageList")

@Composable
fun ConversationMessageList(
    modifier: Modifier = Modifier,
    messages: LazyPagingItems<ConversationMessageItem>,
    conversationUnreadState: ConversationUnreadState?,
    contentPadding: PaddingValues,
    listState: LazyListState = rememberLazyListState(),
) {
    ScrollPositioning(
        messages = messages,
        listState = listState,
        conversationUnreadState = conversationUnreadState,
    )

    Box(
        modifier = modifier,
    ) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            state = listState,
            reverseLayout = true,
            contentPadding = contentPadding,
        ) {
            items(
                count = messages.itemCount,
                key = messages.itemKey(ConversationMessageItem::key),
                contentType = messages.itemContentType(ConversationMessageItem::contentType),
            ) { index ->
                when (val item = messages[index]) {
                    is ConversationMessageItem.Message -> {
                        MessageRow(
                            message = item,
                            bubbleGroupingState = BubbleGroupingState.determine(
                                // The list is reversed, so index 0 is the newest message and is drawn at the very bottom. A *higher* index is
                                // therefore rendered *above* the current item, which is what "previous" refers to here.
                                previousMessage = messages.peekMessageAt(index + 1),
                                currentMessage = item,
                                nextMessage = messages.peekMessageAt(index - 1),
                            ),
                        )
                    }
                    is ConversationMessageItem.DateSeparator -> {
                        DateSeparator(
                            modifier = Modifier
                                .padding(bottom = GridUnit.x1),
                            date = item.date,
                        )
                    }
                    is ConversationMessageItem.UnreadSeparator -> {
                        UnreadSeparator(
                            modifier = Modifier
                                .padding(bottom = GridUnit.x1),
                            unreadCount = item.unreadCount.toIntCapped(),
                        )
                    }
                    // Only reachable with placeholders enabled, which this screen deliberately does not use
                    null -> Unit
                }
            }
        }

        FloatingDateSeparator(
            messageItems = messages.itemSnapshotList.items,
            listState = listState,
        )
    }
}

@Composable
private fun BoxScope.FloatingDateSeparator(
    messageItems: List<ConversationMessageItem>,
    listState: LazyListState,
) {
    val floatingDateSeparatorState by rememberFloatingDateSeparatorState(
        messageItems = messageItems,
        listState = listState,
    )

    floatingDateSeparatorState?.let { state ->
        AnimatedVisibility(
            modifier = Modifier.align(Alignment.TopCenter),
            visible = state.visible,
            enter = fadeIn() + slideInVertically(),
            exit = fadeOut() + slideOutVertically(),
        ) {
            DateSeparator(
                modifier = Modifier.padding(top = GridUnit.x1),
                date = state.date,
                floating = true,
            )
        }
    }
}

/**
 * Determines the current date separator depending on the top-most visible list item of the current scroll frame.
 *
 * When the list stops being dragged for [HIDE_FLOATING_DATE_SEPARATOR_DELAY], this state flips to hide the floating separator.
 * The separator is set to visible when the user starts dragging again without any delay.
 */
@Composable
private fun rememberFloatingDateSeparatorState(
    messageItems: List<ConversationMessageItem>,
    listState: LazyListState,
): State<FloatingDateSeparatorState?> {
    val visible = remember(listState) { mutableStateOf(false) }
    val isDragged by listState.interactionSource.collectIsDraggedAsState()
    LaunchedEffect(listState, isDragged) {
        if (isDragged) {
            visible.value = true
        } else {
            delay(HIDE_FLOATING_DATE_SEPARATOR_DELAY)
            visible.value = false
        }
    }
    return remember(messageItems, listState) {
        derivedStateOf {
            listState.layoutInfo.visibleItemsInfo
                .maxByOrNull(LazyListItemInfo::index)
                ?.index
                ?.let(messageItems::dateOf)
                ?.let { date ->
                    FloatingDateSeparatorState(
                        date = date,
                        visible = visible.value,
                    )
                }
        }
    }
}

@Immutable
private data class FloatingDateSeparatorState(
    val date: LocalDate,
    val visible: Boolean,
)

/**
 * Owns where the list sits: first the position it opens at, then whether it follows the newest message.
 *
 * - Opened with unread messages, the list is positioned on the unread separator, so that the separator is the top-most visible row and
 *   the unread messages read downwards from there. The paging source makes this a single shot: it anchors the refresh on
 *   [ConversationUnreadState.Unread.firstUnreadMessageId] and loads a window *around* that message, so the separator is part of the
 *   very first page.
 * - Opened without unread messages, the list stays where a reversed lazy list starts out, which is at the newest message.
 * - From whichever of the two it ended up at, the list follows the newest message for as long as it is at the bottom. The explicit scroll
 *   is needed because a reversed [LazyColumn] re-anchors on item keys: a message inserted at index 0 leaves every visible row exactly
 *   where it is and comes to rest just off-screen.
 */
@Composable
private fun ScrollPositioning(
    messages: LazyPagingItems<ConversationMessageItem>,
    listState: LazyListState,
    conversationUnreadState: ConversationUnreadState?,
) {
    // TODO(#21): Handle correct initial list scroll position in combination with non settled ime padding

    val topInsetPx = with(LocalDensity.current) {
        GridUnit.x1.roundToPx()
    }

    val currentUnreadState = rememberUpdatedState(conversationUnreadState)
    var shouldFollowingNewestMessage by remember(listState) { mutableStateOf(false) }
    var isPositionedAtUnreadSeparator by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(listState, messages) {
        // Wait for a ConversationUnreadState to arrive
        val currentUnreadStateCapture = snapshotFlow { currentUnreadState.value }.filterNotNull().first()
        // Wait for the list to load
        snapshotFlow { messages.loadState.refresh }.first { refresh -> refresh !is LoadState.Loading }

        if (!isPositionedAtUnreadSeparator) {
            if (currentUnreadStateCapture is ConversationUnreadState.Unread) {
                messages.unreadSeparatorIndex?.let { itemIndex ->
                    listState.scrollToItemAtTopOfViewport(itemIndex, topInsetPx)
                }
            }
            isPositionedAtUnreadSeparator = true
        }

        // From here on it is the user's decision, re-taken whenever a scroll comes to rest.
        snapshotFlow { listState.isScrollInProgress }
            .collect { isScrollingInProgress ->
                if (!isScrollingInProgress) {
                    shouldFollowingNewestMessage = listState.isAtNewestMessage(messages)
                    logger.debug("Following newest message after list stopped scrolling: {}", shouldFollowingNewestMessage)
                }
            }
    }

    /**
     * Follow the latest message in the list
     */
    LaunchedEffect(listState, messages) {
        snapshotFlow { messages.itemSnapshotList.firstOrNull()?.key }
            .collect {
                if (shouldFollowingNewestMessage) {
                    listState.animateScrollToItem(index = 0)
                }
            }
    }
}

/**
 * Whether the list sits at the conversation's newest message and cannot move any further.
 *
 * Index 0 is only the *conversation's* newest message once there is nothing left to prepend. While the window is still anchored on the
 * unread separator, index 0 is merely the newest *loaded* message, and treating that as the bottom would make the list jump.
 */
private fun LazyListState.isAtNewestMessage(messages: LazyPagingItems<ConversationMessageItem>): Boolean =
    firstVisibleItemIndex == 0 &&
        firstVisibleItemScrollOffset == 0 &&
        messages.loadState.prepend.endOfPaginationReached

/**
 * The index of the unread separator in the currently loaded list, or `null` if there is none.
 *
 * Read this once, right after the refresh settled. The index is *not* stable afterwards: every page prepended on top shifts the separator
 * further up the list. What keeps the list in place regardless is that [LazyColumn] re-anchors on item keys once it has been positioned.
 */
private val LazyPagingItems<ConversationMessageItem>.unreadSeparatorIndex: Int?
    get() = itemSnapshotList.items
        .indexOfFirst { item -> item is ConversationMessageItem.UnreadSeparator }
        .takeIf { index -> index >= 0 }

/**
 * How far the item at [index] still has to travel for its top edge to come to rest [topInsetPx] below the top of the viewport, or `null`
 * if the item is not laid out at all.
 *
 * A value of zero or less means the item is already there.
 */
private fun LazyListState.distanceToTopOfViewport(index: Int, topInsetPx: Int): Int? {
    val item = layoutInfo.visibleItemsInfo.firstOrNull { it.index == index } ?: return null
    return layoutInfo.viewportEndOffset - (item.offset + item.size) - topInsetPx
}

/**
 * Scrolls the item at [index] so that its top edge comes to rest [topInsetPx] below the top of the viewport.
 *
 * The list is reversed, so `scrollToItem` aligns an item with the *bottom* edge. The item is therefore placed there first, measured, and
 * then moved by exactly the distance that is still missing to the opposite edge. Expressing the second step through the measured offset
 * rather than through the viewport height keeps it correct in the presence of content padding.
 *
 * If there are too few items below [index] to fill the viewport, the lazy list stops at the end of the list instead, which leaves the
 * conversation at its newest message. That is the best position available in that case.
 */
private suspend fun LazyListState.scrollToItemAtTopOfViewport(index: Int, topInsetPx: Int) {
    // `scrollToItem` forces a remeasure, so the layout info read afterward already describes the new position.
    scrollToItem(index)
    logger.debug("Scrolled list to index {}", index)

    val distance = distanceToTopOfViewport(index, topInsetPx) ?: return
    if (distance > 0) {
        // A negative scroll offset makes the lazy list pull in the items that follow this one visually, which pushes it up by that many
        // pixels.
        scrollToItem(index, -distance)
        logger.debug("Scrolled list to index {} with offset {}", index, -distance)
    }
}

@Composable
private fun MessageRow(
    message: ConversationMessageItem.Message,
    bubbleGroupingState: BubbleGroupingState,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = GridUnit.x1_5),
        horizontalArrangement = if (message.isOutbox) Arrangement.End else Arrangement.Start,
    ) {
        val containerColor = getMessageBubbleBackgroundColor(
            isOutbox = message.isOutbox,
        )
        val contentColor = getMessageBubbleContentColor(
            isOutbox = message.isOutbox,
        )
        Surface(
            modifier = Modifier
                .widthIn(
                    min = dimensionResource(R.dimen.chat_bubble_minwidth),
                    max = 280.dp,
                )
                .padding(
                    bottom = bubbleGroupingState.spacingBottom,
                ),
            color = containerColor,
            contentColor = contentColor,
            shape = bubbleGroupingState.getShape(isOutbox = message.isOutbox),
        ) {
            ConversationText(
                modifier = Modifier.padding(
                    horizontal = GridUnit.x1_5,
                    vertical = GridUnit.x1,
                ),
                rawInput = message.displayText(),
            )
        }
    }
}

/**
 * Reads the item at [index] without notifying Paging of the item access that would normally trigger page loads.
 *
 * Returns `null` when [index] is out of bounds or the item is not of type [ConversationMessageItem.Message].
 */
private fun LazyPagingItems<ConversationMessageItem>.peekMessageAt(index: Int): ConversationMessageItem.Message? =
    if (index in 0 until itemCount) {
        peek(index) as? ConversationMessageItem.Message
    } else {
        null
    }

@Composable
@ReadOnlyComposable
private fun getMessageBubbleBackgroundColor(isOutbox: Boolean): Color =
    colorReferenceResource(
        referenceId = if (isOutbox) R.attr.colorMessageBubbleSendContainer else R.attr.colorMessageBubbleReceiveContainer,
    )

@Composable
@ReadOnlyComposable
private fun getMessageBubbleContentColor(isOutbox: Boolean): Color =
    if (isOutbox) {
        colorReferenceResource(R.attr.colorOnMessageBubbleSendContainer)
    } else {
        colorReferenceResource(R.attr.colorOnMessageBubbleReceiveContainer)
    }

@Composable
@ReadOnlyComposable
private fun ConversationMessageItem.Message.displayText(): String =
    when {
        isDeleted -> stringResource(R.string.message_was_deleted)
        text != null -> text
        else -> messageType?.name.orEmpty()
    }

@PreviewLightDark
@PreviewWrapper(ThreemaPreviewWrapper::class)
@Composable
private fun MessageRow_Preview() {
    Box(
        modifier = Modifier.padding(GridUnit.x2),
    ) {
        MessageRow(
            message = ConversationMessageItem.Message(
                id = 0,
                text = "Lorem ipsum.",
                messageType = MessageType.TEXT,
                isOutbox = true,
                identity = null,
                state = null,
                createdAt = Instant.ofEpochMilli(1793110601248),
                isEdited = false,
                isDeleted = false,
            ),
            bubbleGroupingState = BubbleGroupingState.Single,
        )
    }
}

@PreviewLightDark
@PreviewWrapper(ThreemaPreviewWrapper::class)
@Composable
private fun ConversationMessageList_Preview() {
    ConversationMessageList(
        messages = PreviewData.previewConversationMessages(),
        conversationUnreadState = null,
        contentPadding = PaddingValues.Zero,
    )
}
