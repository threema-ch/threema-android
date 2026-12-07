package ch.threema.app.usecases.conversation

import ch.threema.app.routines.MarkAsReadRoutine
import ch.threema.app.services.ConversationService
import ch.threema.app.services.MessageService
import ch.threema.app.services.notification.NotificationService
import ch.threema.data.datatypes.ContactConversationId
import ch.threema.data.datatypes.ConversationId
import ch.threema.domain.types.Identity
import ch.threema.storage.factories.ContactMessageModelFactory
import ch.threema.storage.models.ContactMessageModel
import ch.threema.testhelpers.testDispatcherProvider
import io.mockk.called
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.verify
import kotlinx.coroutines.test.runTest
import org.junit.Test
import testdata.TestData
import testdata.TestData.Identities

class MarkConversationAsReadUseCaseTest {

    @Test
    fun `does nothing if conversation does not exist`() = runTest {
        // arrange
        val conversationServiceMock = mockk<ConversationService> {
            every { this@mockk.get(any<ConversationId>()) } returns null
        }
        val messageServiceMock = mockk<MessageService>()
        val notificationServiceMock = mockk<NotificationService>()
        val markAsReadRoutineMock = mockk<MarkAsReadRoutine>()
        val useCase = MarkConversationAsReadUseCase(
            conversationService = conversationServiceMock,
            notificationService = notificationServiceMock,
            markAsReadRoutine = markAsReadRoutineMock,
            dispatcherProvider = testDispatcherProvider(),
        )

        // act
        val conversationId = ContactConversationId(identity = Identities.OTHER_1.value)
        useCase.call(conversationId)

        // assert
        verify(exactly = 1) {
            conversationServiceMock.get(conversationId)
        }
        verify { messageServiceMock wasNot called }
        verify { notificationServiceMock wasNot called }
    }

    @Test
    fun `marks everything as read and cancels notification`() = runTest {
        // arrange
        val conversationId = ContactConversationId(identity = Identities.OTHER_1.value)
        val contactMessageModelFactoryMock = mockk<ContactMessageModelFactory> {
            every { getUnreadMessages(conversationId.identity) } returns emptyList<ContactMessageModel>()
        }
        val conversationModel = TestData.createContactConversationModel(
            identity = Identity(conversationId.identity),
            contactMessageModelFactoryMock = contactMessageModelFactoryMock,
        )
        val conversationServiceMock = mockk<ConversationService> {
            every { this@mockk.get(conversationId) } returns conversationModel
            every { markConversationAsRead(conversationId) } just runs
        }
        val notificationServiceMock = mockk<NotificationService>(relaxed = true)
        val markAsReadRoutine = MarkAsReadRoutine(
            conversationService = conversationServiceMock,
            messageService = mockk(),
            notificationService = notificationServiceMock,
        )
        val useCase = MarkConversationAsReadUseCase(
            conversationService = conversationServiceMock,
            notificationService = notificationServiceMock,
            markAsReadRoutine = markAsReadRoutine,
            dispatcherProvider = testDispatcherProvider(),
        )

        // act
        useCase.call(conversationId)

        // assert
        verify(exactly = 1) {
            conversationServiceMock.get(conversationId)
            conversationServiceMock.markConversationAsRead(conversationId)
        }
        verify(exactly = 1) {
            notificationServiceMock.cancelAllConversationNotifications(conversationId)
        }
    }
}
