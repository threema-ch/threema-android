package ch.threema.app.conversation.messages

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import ch.threema.common.minus
import ch.threema.storage.models.MessageType
import kotlin.time.Duration.Companion.minutes

private val SPACING_DEFAULT = 8.dp
private val SPACING_CLOSE = 1.dp

private val CORNER_RADIUS = 16.dp
private val CORNER_RADIUS_SHARP = 3.dp

/**
 * Two messages that are further apart than this are never drawn as one bubble group, even when they are from the same sender.
 */
private val MAX_GROUPING_TIME_DIFFERENCE = 30.minutes

@Immutable
sealed interface BubbleGroupingState {

    val spacingBottom: Dp

    fun getShape(isOutbox: Boolean): Shape

    @Immutable
    data object Single : BubbleGroupingState {

        override val spacingBottom: Dp
            get() = SPACING_DEFAULT

        override fun getShape(isOutbox: Boolean): Shape =
            bubbleShape(isOutbox = isOutbox, sharpenTop = false, sharpenBottom = false)
    }

    @Immutable
    data object GroupTop : BubbleGroupingState {

        override val spacingBottom: Dp
            get() = SPACING_CLOSE

        override fun getShape(isOutbox: Boolean): Shape =
            bubbleShape(isOutbox = isOutbox, sharpenTop = false, sharpenBottom = true)
    }

    @Immutable
    data object GroupMiddle : BubbleGroupingState {

        override val spacingBottom: Dp
            get() = SPACING_CLOSE

        override fun getShape(isOutbox: Boolean): Shape =
            bubbleShape(isOutbox = isOutbox, sharpenTop = true, sharpenBottom = true)
    }

    @Immutable
    data object GroupBottom : BubbleGroupingState {

        override val spacingBottom: Dp
            get() = SPACING_DEFAULT

        override fun getShape(isOutbox: Boolean): Shape =
            bubbleShape(isOutbox = isOutbox, sharpenTop = true, sharpenBottom = false)
    }

    companion object {

        /**
         * Derives the grouping state of [currentMessage] from its two rendered neighbors.
         *
         * Pass `null` for a neighbor that is absent or is not a message, as date and unread separators break a group apart.
         *
         * @param [previousMessage] is the message rendered *above* (the older one),
         * @param [nextMessage] the one rendered *below* (the newer one).
         */
        fun determine(
            previousMessage: ConversationMessageItem.Message?,
            currentMessage: ConversationMessageItem.Message,
            nextMessage: ConversationMessageItem.Message?,
        ): BubbleGroupingState {
            if (!currentMessage.canBeGrouped) {
                return Single
            }
            val groupsWithPrevious = currentMessage.isConsecutiveMessage(previousMessage)
            val groupsWithNext = currentMessage.isConsecutiveMessage(nextMessage)
            return when {
                groupsWithPrevious && groupsWithNext -> GroupMiddle
                groupsWithPrevious -> GroupBottom
                groupsWithNext -> GroupTop
                else -> Single
            }
        }
    }
}

/**
 * Builds a bubble shape, sharpening the corners that face an adjacent message of the same bubble group.
 */
private fun bubbleShape(
    isOutbox: Boolean,
    sharpenTop: Boolean,
    sharpenBottom: Boolean,
): Shape =
    if (isOutbox) {
        RoundedCornerShape(
            topStart = CORNER_RADIUS,
            topEnd = if (sharpenTop) CORNER_RADIUS_SHARP else CORNER_RADIUS,
            bottomEnd = if (sharpenBottom) CORNER_RADIUS_SHARP else CORNER_RADIUS,
            bottomStart = CORNER_RADIUS,
        )
    } else {
        RoundedCornerShape(
            topStart = if (sharpenTop) CORNER_RADIUS_SHARP else CORNER_RADIUS,
            topEnd = CORNER_RADIUS,
            bottomEnd = CORNER_RADIUS,
            bottomStart = if (sharpenBottom) CORNER_RADIUS_SHARP else CORNER_RADIUS,
        )
    }

/**
 * Whether [other] is close enough to this message to be drawn as part of the same bubble group.
 */
private fun ConversationMessageItem.Message.isConsecutiveMessage(
    other: ConversationMessageItem.Message?,
): Boolean =
    other != null &&
        other.canBeGrouped &&
        isOutbox == other.isOutbox &&
        identity == other.identity &&
        isWithinGroupingTimeDifference(other)

/**
 * Whether this message and [other] were created no more than [MAX_GROUPING_TIME_DIFFERENCE] apart.
 *
 * A message without a creation timestamp is never grouped, as there is no way to tell whether it belongs to the group next to it.
 */
private fun ConversationMessageItem.Message.isWithinGroupingTimeDifference(
    other: ConversationMessageItem.Message,
): Boolean {
    val ownCreatedAt = createdAt ?: return false
    val otherCreatedAt = other.createdAt ?: return false
    return (ownCreatedAt - otherCreatedAt).absoluteValue <= MAX_GROUPING_TIME_DIFFERENCE
}

/**
 * Whether this message takes part in bubble grouping at all.
 * Status-like entries are always drawn standalone and additionally break up a group.
 *
 * Note that [MessageType.VOIP_STATUS] intentionally *does* take part.
 *
 * Deleted messages take part as well.
 */
private val ConversationMessageItem.Message.canBeGrouped: Boolean
    get() = when (messageType) {
        MessageType.STATUS, MessageType.GROUP_STATUS, MessageType.GROUP_CALL_STATUS, MessageType.FORWARD_SECURITY_STATUS, MessageType.VIRTUAL -> false
        else -> true
    }
