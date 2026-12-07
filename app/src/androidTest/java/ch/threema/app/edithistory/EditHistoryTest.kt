package ch.threema.app.edithistory

import androidx.test.core.app.launchActivity
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.LargeTest
import ch.threema.app.DangerousTest
import ch.threema.app.asynctasks.AndroidContactLinkPolicy
import ch.threema.app.asynctasks.ContactSyncPolicy
import ch.threema.app.asynctasks.DeleteContactServices
import ch.threema.app.asynctasks.MarkContactAsDeletedBackgroundTask
import ch.threema.app.di.injectNonBinding
import ch.threema.app.groupflows.GroupLeaveIntent
import ch.threema.app.home.HomeActivity
import ch.threema.app.processors.MessageProcessorProvider
import ch.threema.app.services.ContactService
import ch.threema.app.services.GroupFlowDispatcher
import ch.threema.app.services.GroupService
import ch.threema.app.services.MessageService
import ch.threema.app.usecases.conversations.EmptyOrDeleteConversationsUseCase
import ch.threema.app.utils.executor.BackgroundExecutor
import ch.threema.data.datatypes.EditHistoryType
import ch.threema.data.datatypes.GroupIdentity
import ch.threema.data.repositories.ContactModelRepository
import ch.threema.data.repositories.GroupModelRepository
import ch.threema.data.storage.DbEditHistoryEntry
import ch.threema.data.storage.EditHistoryDao
import ch.threema.data.storage.EditHistoryDaoImpl
import ch.threema.domain.models.MessageId
import ch.threema.domain.protocol.csp.messages.DeleteMessage
import ch.threema.domain.protocol.csp.messages.DeleteMessageData
import ch.threema.domain.protocol.csp.messages.EditMessage
import ch.threema.domain.protocol.csp.messages.EditMessageData
import ch.threema.domain.protocol.csp.messages.GroupDeleteMessage
import ch.threema.domain.protocol.csp.messages.GroupTextMessage
import ch.threema.domain.protocol.csp.messages.TextMessage
import ch.threema.storage.factories.ContactMessageModelFactory
import ch.threema.storage.factories.GroupMessageModelFactory
import ch.threema.storage.models.ContactMessageModel
import ch.threema.storage.models.DistributionListMessageModel
import ch.threema.storage.models.GroupMessageModel
import ch.threema.storage.models.MessageModel
import ch.threema.storage.models.requireConversationId
import java.time.Instant
import kotlin.test.Ignore
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.koin.core.component.KoinComponent
import org.koin.core.component.get

@Ignore("ANDR-4336")
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@LargeTest
@DangerousTest
class EditHistoryTest : MessageProcessorProvider(), KoinComponent {
    private val groupModelRepository: GroupModelRepository by injectNonBinding()
    private val groupFlowDispatcher: GroupFlowDispatcher by injectNonBinding()
    private val messageService: MessageService by injectNonBinding()
    private val contactService: ContactService by injectNonBinding()
    private val groupService: GroupService by injectNonBinding()
    private val contactMessageModelFactory: ContactMessageModelFactory by injectNonBinding()
    private val groupMessageModelFactory: GroupMessageModelFactory by injectNonBinding()
    private val editHistoryDao: EditHistoryDao
        get() = EditHistoryDaoImpl(databaseProvider = get())
    private val contactModelRepository: ContactModelRepository by injectNonBinding()
    private val emptyOrDeleteConversationsUseCase: EmptyOrDeleteConversationsUseCase by injectNonBinding()
    private val deleteContactServices: DeleteContactServices
        get() = DeleteContactServices(
            userService = get(),
            contactService = get(),
            conversationService = get(),
            ringtoneService = get(),
            profilePictureRecipientsService = get(),
            wallpaperService = get(),
            fileService = get(),
            excludedSyncIdentitiesService = get(),
            dhSessionStore = get(),
            notificationService = get(),
            contactModelFactory = get(),
        )

    @Test
    fun testHistoryDeletedOnContactMessageDelete() = runTest {
        launchActivity<HomeActivity>()

        val messageModel = receiveTextMessage()

        messageModel.assertHistorySize(0)

        createEditEntryForMessageModel(messageModel)

        messageModel.assertHistorySize(1)

        messageService.remove(messageModel)

        messageModel.assertHistorySize(0)
    }

    @Test
    fun testHistoryDeletedOnGroupMessageDelete() = runTest {
        launchActivity<HomeActivity>()

        val messageModel = receiveGroupTextMessage()

        messageModel.assertHistorySize(0)

        createEditEntryForMessageModel(messageModel)

        messageModel.assertHistorySize(1)

        messageService.remove(messageModel)

        messageModel.assertHistorySize(0)
    }

    @Test
    fun testHistoryDeletedOnIncomingContactMessageRemoteDelete() = runTest {
        launchActivity<HomeActivity>()

        val messageModel = receiveTextMessage()

        messageModel.assertHistorySize(0)

        messageModel.receiveEdit()

        messageModel.assertHistorySize(1)

        messageModel.receiveDelete()

        messageModel.assertHistorySize(0)
    }

    @Test
    fun testHistoryDeletedOnIncomingGroupMessageRemoteDelete() = runTest {
        launchActivity<HomeActivity>()

        val messageModel = receiveGroupTextMessage()

        messageModel.assertHistorySize(0)

        createEditEntryForMessageModel(messageModel)

        messageModel.assertHistorySize(1)

        messageModel.receiveDelete()

        messageModel.assertHistorySize(0)
    }

    @Test
    fun testHistoryDeletedOnOutgoingContactMessageRemoteDelete() = runTest {
        launchActivity<HomeActivity>()

        val messageModel = sendContactTextMessage()

        messageModel.assertHistorySize(0)

        messageModel.sendEdit()
        advanceUntilIdle()

        messageModel.assertHistorySize(1)

        messageModel.sendDelete()
        advanceUntilIdle()

        messageModel.assertHistorySize(0)
    }

    @Test
    fun testHistoryDeletedOnOutgoingGroupMessageRemoteDelete() = runTest {
        launchActivity<HomeActivity>()

        val messageModel = sendGroupTextMessage()

        messageModel.assertHistorySize(0)

        messageModel.sendEdit()
        advanceUntilIdle()

        messageModel.assertHistorySize(1)

        messageModel.sendDelete()
        advanceUntilIdle()

        messageModel.assertHistorySize(0)
    }

    @Test
    fun testHistoryDeletedOnEmptyContactChat() = runTest {
        launchActivity<HomeActivity>()

        val messageModel = receiveTextMessage()

        messageModel.assertHistorySize(0)

        messageModel.receiveEdit()
        advanceUntilIdle()

        messageModel.assertHistorySize(1)

        messageModel.emptyOrDeleteChat(EmptyOrDeleteConversationsUseCase.Mode.EMPTY)
        advanceUntilIdle()

        messageModel.assertHistorySize(0)
    }

    @Test
    fun testHistoryDeletedOnEmptyGroupChat() = runTest {
        launchActivity<HomeActivity>()

        val messageModel = receiveGroupTextMessage()

        messageModel.assertHistorySize(0)

        createEditEntryForMessageModel(messageModel)

        messageModel.assertHistorySize(1)

        messageModel.emptyOrDeleteChat(EmptyOrDeleteConversationsUseCase.Mode.EMPTY)
        advanceUntilIdle()

        messageModel.assertHistorySize(0)
    }

    @Test
    fun testHistoryDeletedOnDeleteContactChat() = runTest {
        launchActivity<HomeActivity>()

        val messageModel = receiveTextMessage()

        messageModel.assertHistorySize(0)

        messageModel.receiveEdit()
        advanceUntilIdle()

        messageModel.assertHistorySize(1)

        messageModel.emptyOrDeleteChat(EmptyOrDeleteConversationsUseCase.Mode.DELETE)
        advanceUntilIdle()

        messageModel.assertHistorySize(0)
    }

    @Test
    fun testHistoryDeletedOnDeleteGroupChat() = runTest {
        launchActivity<HomeActivity>()

        val messageModel = receiveGroupTextMessage()

        messageModel.assertHistorySize(0)

        createEditEntryForMessageModel(messageModel)

        messageModel.assertHistorySize(1)

        messageModel.emptyOrDeleteChat(EmptyOrDeleteConversationsUseCase.Mode.DELETE)
        advanceUntilIdle()

        messageModel.assertHistorySize(0)
    }

    @Test
    fun testHistoryDeletedOnContactDelete() = runTest {
        launchActivity<HomeActivity>()

        val messageModel = receiveTextMessage()

        messageModel.assertHistorySize(0)

        messageModel.receiveEdit()
        advanceUntilIdle()

        messageModel.assertHistorySize(1)

        BackgroundExecutor().executeDeferred(
            MarkContactAsDeletedBackgroundTask(
                setOf(messageModel.identity!!),
                contactModelRepository,
                deleteContactServices,
                ContactSyncPolicy.INCLUDE,
                AndroidContactLinkPolicy.KEEP,
            ),
        ).await()

        messageModel.assertHistorySize(0)
    }

    @Test
    fun testHistoryDeletedOnGroupDelete() = runTest {
        launchActivity<HomeActivity>()

        val messageModel = receiveGroupTextMessage()

        messageModel.assertHistorySize(0)

        createEditEntryForMessageModel(messageModel)

        messageModel.assertHistorySize(1)

        val groupModel = groupModelRepository.getByGroupIdentity(
            GroupIdentity(
                creatorIdentity = groupA.groupCreator.identity,
                groupId = groupA.apiGroupId.toLong(),
            ),
        )
        assertNotNull(groupModel)
        groupFlowDispatcher.runLeaveGroupFlow(
            intent = GroupLeaveIntent.LEAVE_AND_REMOVE,
            groupModel = groupModel,
        ).await()

        messageModel.assertHistorySize(0)
    }

    private suspend fun MessageModel.emptyOrDeleteChat(mode: EmptyOrDeleteConversationsUseCase.Mode) {
        emptyOrDeleteConversationsUseCase.call(
            conversationIds = listOf(requireConversationId()),
            mode = mode,
        )
    }

    private suspend fun receiveTextMessage(): ContactMessageModel {
        val message = TextMessage().apply {
            text = "Original Text"
            fromIdentity = contactA.identity
            toIdentity = myContact.identity
            messageId = MessageId.random()
        }

        processMessage(message, contactA.identityStore)

        return contactMessageModelFactory.getByApiMessageIdAndIdentity(
            message.messageId,
            message.fromIdentity,
        )!!
    }

    private suspend fun ContactMessageModel.receiveEdit() {
        val editMessage = EditMessage(
            EditMessageData(
                messageId = messageId!!,
                text = "$body Edited",
            ),
        ).apply {
            fromIdentity = identity
            toIdentity = myContact.identity
        }
        processMessage(editMessage, contactA.identityStore)
    }

    private suspend fun ContactMessageModel.receiveDelete() {
        val deleteMessage = DeleteMessage(
            DeleteMessageData(messageId!!),
        ).apply {
            fromIdentity = identity
            toIdentity = myContact.identity
        }
        processMessage(deleteMessage, contactA.identityStore)
    }

    private suspend fun receiveGroupTextMessage(): GroupMessageModel {
        val message = GroupTextMessage().apply {
            text = "Original Text"
            apiGroupId = groupA.apiGroupId
            groupCreator = groupA.groupCreator.identity
            fromIdentity = contactA.identity
            toIdentity = myContact.identity
            messageId = MessageId.random()
        }

        processMessage(message, contactA.identityStore)

        return groupMessageModelFactory.getByApiMessageIdAndIdentity(
            message.messageId,
            message.fromIdentity,
        )!!
    }

    private suspend fun GroupMessageModel.receiveDelete() {
        val deleteMessage = GroupDeleteMessage(
            DeleteMessageData(messageId!!),
        ).apply {
            apiGroupId = groupA.apiGroupId
            groupCreator = groupA.groupCreator.identity
            fromIdentity = identity
            toIdentity = myContact.identity
        }
        processMessage(deleteMessage, contactA.identityStore)
    }

    private fun sendContactTextMessage(): ContactMessageModel {
        val receiver = contactService.createReceiver(contactA.contactModel)
        val message = messageService.sendText("Text", receiver) as ContactMessageModel
        return message
    }

    private fun MessageModel.sendEdit() {
        val receiver = messageService.getMessageReceiver(this)
        messageService.sendEditedMessageText(this, "$body Edited", Instant.now(), receiver)
    }

    private fun MessageModel.sendDelete() {
        val receiver = messageService.getMessageReceiver(this)
        messageService.sendDeleteMessage(this, receiver)
    }

    private fun sendGroupTextMessage(): GroupMessageModel {
        val receiver = groupService.createReceiver(groupA.groupModel)
        val message = messageService.sendText("Text", receiver) as GroupMessageModel

        return message
    }

    private fun createEditEntryForMessageModel(messageModel: MessageModel) {
        val dbEditHistoryEntry = DbEditHistoryEntry(
            uid = 42,
            messageUid = messageModel.uid!!,
            messageId = messageModel.id,
            text = messageModel.body + " edited",
            createdAt = Instant.ofEpochMilli(424242),
        )
        val editHistoryType = when (messageModel) {
            is ContactMessageModel -> EditHistoryType.CONTACT
            is GroupMessageModel -> EditHistoryType.GROUP
            is DistributionListMessageModel -> error("Unexpected message model")
        }

        editHistoryDao.create(
            dbEditHistoryEntry = dbEditHistoryEntry,
            editHistoryType = editHistoryType,
        )
    }

    private fun <T : MessageModel> T.assertHistorySize(size: Int) {
        assertEquals(
            size,
            editHistoryDao.findAllByMessageUid(uid!!).size,
        )
    }
}
