package ch.threema.app.compose.preview

import androidx.compose.runtime.Composable
import androidx.paging.PagingData
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.collectAsLazyPagingItems
import ch.threema.android.ResolvableString
import ch.threema.android.ResolvedString
import ch.threema.android.ResourceIdString
import ch.threema.app.R
import ch.threema.app.compose.conversation.models.ConversationUiModel
import ch.threema.app.conversation.messages.ConversationMessageItem
import ch.threema.domain.types.Identity
import ch.threema.domain.types.Mention
import ch.threema.storage.models.MessageState
import ch.threema.storage.models.MessageType
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/**
 *  Often used values for Compose `@Preview`s.
 *
 *  Do **not** use values elsewhere.
 */
object PreviewData {

    val IDENTITY_ME = Identity("12345678")

    val IDENTITY_OTHER_1 = Identity("11111111")
    val IDENTITY_OTHER_2 = Identity("22222222")
    val IDENTITY_OTHER_3 = Identity("33333333")

    val IDENTITY_BROADCAST = Identity("*0000000")

    val publicKey: ByteArray = ByteArray(32)

    const val LOREM_IPSUM_WORDS_50 =
        "Lorem ipsum dolor sit amet, consetetur sadipscing elitr, sed diam nonumy eirmod tempor invidunt ut labore et dolore magna aliquyam erat, " +
            "sed diam voluptua. At vero eos et accusam et justo duo dolores et ea rebum. Stet clita kasd gubergren, no sea takimata sanctus est " +
            "Lorem ipsum dolor sit amet."

    val mentionNames = mapOf(
        Mention.AllUsers to ResourceIdString(R.string.all),
        Mention.Identity(IDENTITY_ME) to ResourceIdString(R.string.me_myself_and_i),
        Mention.Identity(IDENTITY_OTHER_1) to ResolvedString("Roberto Diaz"),
        Mention.Identity(IDENTITY_OTHER_2) to ResolvedString("Lisa Goldman"),
        Mention.Identity(IDENTITY_BROADCAST) to ResolvedString("Broadcast"),
    )

    val INSTANT_1 = Instant.ofEpochMilli(1_766_682_905_000L)

    object LatestMessageData {

        fun incomingTextMessage(
            body: String?,
            postedAt: Instant = Instant.now(),
            modifiedAt: Instant = Instant.now(),
            mentionNames: Map<Mention, ResolvableString> = PreviewData.mentionNames,
        ) = ConversationUiModel.LatestMessageData(
            type = MessageType.TEXT,
            body = body,
            caption = null,
            isOutbox = false,
            isDeleted = false,
            postedAt = postedAt,
            modifiedAt = modifiedAt,
            mentionNames = mentionNames,
        )

        fun incomingFileMessage(
            caption: String?,
            postedAt: Instant = Instant.now(),
            modifiedAt: Instant = Instant.now(),
            mentionNames: Map<Mention, ResolvableString> = PreviewData.mentionNames,
        ) = ConversationUiModel.LatestMessageData(
            type = MessageType.FILE,
            body = "[\"\",\"\",\"application/octet-stream\",1,\"filename.bin\",0,true,\"$caption\",null,{}]",
            caption = caption,
            isOutbox = false,
            isDeleted = false,
            postedAt = postedAt,
            modifiedAt = modifiedAt,
            mentionNames = mentionNames,
        )

        fun incomingDeletedTextMessage() = ConversationUiModel.LatestMessageData(
            type = MessageType.TEXT,
            body = null,
            caption = null,
            isOutbox = false,
            isDeleted = true,
            postedAt = Instant.now(),
            modifiedAt = Instant.now(),
            mentionNames = mentionNames,
        )
    }

    /**
     * Static sample data so that the previews above can render the list without a database.
     */
    @Composable
    fun previewConversationMessages(): LazyPagingItems<ConversationMessageItem> =
        previewConversationMessagesFlow.collectAsLazyPagingItems()

    /**
     * The same sample data for previews of composables that take the uncollected pages.
     */
    val previewConversationMessagesFlow: Flow<PagingData<ConversationMessageItem>> =
        flowOf(
            PagingData.from(
                listOf(
                    ConversationMessageItem.Message(
                        id = 7,
                        text = "This message is incoming unread also.",
                        messageType = MessageType.TEXT,
                        isOutbox = false,
                        identity = PreviewData.IDENTITY_OTHER_1.value,
                        state = null,
                        createdAt = Instant.EPOCH,
                        isEdited = false,
                        isDeleted = false,
                    ),
                    ConversationMessageItem.Message(
                        id = 6,
                        text = "This message is incoming unread.",
                        messageType = MessageType.TEXT,
                        isOutbox = false,
                        identity = PreviewData.IDENTITY_OTHER_1.value,
                        state = null,
                        createdAt = Instant.EPOCH,
                        isEdited = false,
                        isDeleted = false,
                    ),
                    ConversationMessageItem.UnreadSeparator(
                        unreadCount = 2,
                    ),
                    ConversationMessageItem.Message(
                        id = 5,
                        text = "And this one is outgoing again again.",
                        messageType = MessageType.TEXT,
                        isOutbox = true,
                        identity = null,
                        state = MessageState.READ,
                        createdAt = Instant.EPOCH,
                        isEdited = false,
                        isDeleted = false,
                    ),
                    ConversationMessageItem.Message(
                        id = 4,
                        text = "And this one is outgoing again.",
                        messageType = MessageType.TEXT,
                        isOutbox = true,
                        identity = null,
                        state = MessageState.READ,
                        createdAt = Instant.EPOCH,
                        isEdited = false,
                        isDeleted = false,
                    ),
                    ConversationMessageItem.Message(
                        id = 3,
                        text = "And this one is outgoing.",
                        messageType = MessageType.TEXT,
                        isOutbox = true,
                        identity = null,
                        state = MessageState.READ,
                        createdAt = Instant.EPOCH,
                        isEdited = false,
                        isDeleted = false,
                    ),
                    ConversationMessageItem.DateSeparator(
                        date = LocalDate.of(2026, 10, 9),
                        anchorMessageId = 3,
                    ),
                    ConversationMessageItem.Message(
                        id = 2,
                        text = "This message is incoming again.",
                        messageType = MessageType.TEXT,
                        isOutbox = false,
                        identity = PreviewData.IDENTITY_OTHER_1.value,
                        state = null,
                        createdAt = Instant.EPOCH,
                        isEdited = false,
                        isDeleted = false,
                    ),
                    ConversationMessageItem.Message(
                        id = 1,
                        text = "This message is incoming.",
                        messageType = MessageType.TEXT,
                        isOutbox = false,
                        identity = PreviewData.IDENTITY_OTHER_1.value,
                        state = null,
                        createdAt = Instant.EPOCH,
                        isEdited = false,
                        isDeleted = false,
                    ),
                    ConversationMessageItem.DateSeparator(
                        date = LocalDate.of(2026, 10, 8),
                        anchorMessageId = 1,
                    ),
                ),
            ),
        )
}
