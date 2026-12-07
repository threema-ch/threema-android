package ch.threema.app.libthreema.provider.iterators

import ch.threema.app.libthreema.helper.MessageStateDatabaseReader
import ch.threema.libthreema.ConversationType as LibthreemaConversationType
import ch.threema.libthreema.MessageState as LibthreemaMessageState
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class MessageIteratorTest {

    private val messageStateDatabaseReader = mockk<MessageStateDatabaseReader>()

    @Test
    fun `next yields consecutive contact message batches and terminates`() {
        val firstBatch = listOf(mockk<LibthreemaMessageState>(), mockk<LibthreemaMessageState>())
        val secondBatch = listOf(mockk<LibthreemaMessageState>())
        every { messageStateDatabaseReader.readContactMessageBatch(0UL, any()) } returns firstBatch
        every { messageStateDatabaseReader.readContactMessageBatch(1UL, any()) } returns secondBatch
        every { messageStateDatabaseReader.readContactMessageBatch(2UL, any()) } returns null

        val messageIterator = MessageIterator(
            conversationType = LibthreemaConversationType.CONTACT,
            messageStateDatabaseReader = messageStateDatabaseReader,
        )

        assertEquals(firstBatch, messageIterator.next())
        assertEquals(secondBatch, messageIterator.next())
        assertNull(messageIterator.next())
    }

    @Test
    fun `next yields group message batches`() {
        val firstBatch = listOf(mockk<LibthreemaMessageState>())
        val secondBatch = listOf(mockk<LibthreemaMessageState>())
        every { messageStateDatabaseReader.readGroupMessageBatch(0UL, any()) } returns firstBatch
        every { messageStateDatabaseReader.readGroupMessageBatch(1UL, any()) } returns secondBatch
        every { messageStateDatabaseReader.readGroupMessageBatch(2UL, any()) } returns null

        val messageIterator = MessageIterator(
            conversationType = LibthreemaConversationType.GROUP,
            messageStateDatabaseReader = messageStateDatabaseReader,
        )

        assertEquals(firstBatch, messageIterator.next())
        assertEquals(secondBatch, messageIterator.next())
        assertNull(messageIterator.next())
    }

    @Test
    fun `next yields distribution list message batches`() {
        val firstBatch = listOf(mockk<LibthreemaMessageState>())
        every { messageStateDatabaseReader.readDistributionListMessageBatch(0UL, any()) } returns firstBatch
        every { messageStateDatabaseReader.readDistributionListMessageBatch(1UL, any()) } returns null

        val messageIterator = MessageIterator(
            conversationType = LibthreemaConversationType.DISTRIBUTION_LIST,
            messageStateDatabaseReader = messageStateDatabaseReader,
        )

        assertEquals(firstBatch, messageIterator.next())
        assertNull(messageIterator.next())

        verify(exactly = 1) { messageStateDatabaseReader.readDistributionListMessageBatch(0UL, any()) }
        verify(exactly = 1) { messageStateDatabaseReader.readDistributionListMessageBatch(1UL, any()) }
    }

    @Test
    fun `next yields an empty batch as is when a batch is fully skipped during conversion and terminates when there are no messages left`() {
        val batch = listOf(mockk<LibthreemaMessageState>())
        every { messageStateDatabaseReader.readContactMessageBatch(0UL, any()) } returns emptyList()
        every { messageStateDatabaseReader.readContactMessageBatch(1UL, any()) } returns batch
        every { messageStateDatabaseReader.readContactMessageBatch(2UL, any()) } returns null

        val messageIterator = MessageIterator(
            conversationType = LibthreemaConversationType.CONTACT,
            messageStateDatabaseReader = messageStateDatabaseReader,
        )

        assertEquals(emptyList(), messageIterator.next())
        assertEquals(batch, messageIterator.next())
        assertNull(messageIterator.next())

        verify(exactly = 1) { messageStateDatabaseReader.readContactMessageBatch(0UL, any()) }
        verify(exactly = 1) { messageStateDatabaseReader.readContactMessageBatch(1UL, any()) }
        verify(exactly = 1) { messageStateDatabaseReader.readContactMessageBatch(2UL, any()) }
    }
}
