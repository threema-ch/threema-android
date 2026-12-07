package ch.threema.app.libthreema.provider.iterators

import ch.threema.app.libthreema.provider.GuaranteedIdentityProvider
import ch.threema.data.datatypes.GroupIdentity
import ch.threema.libthreema.ConversationId as LibthreemaConversationId
import ch.threema.libthreema.GroupIdentity as LibthreemaGroupIdentity
import ch.threema.libthreema.Poll as LibthreemaPoll
import ch.threema.storage.factories.GroupPollModelFactory
import ch.threema.storage.factories.IdentityPollModelFactory
import ch.threema.storage.factories.PollChoiceModelFactory
import ch.threema.storage.factories.PollModelFactory
import ch.threema.storage.factories.PollVoteModelFactory
import ch.threema.storage.models.poll.PollModel
import ch.threema.test.TestIdentityProvider
import ch.threema.testhelpers.utcDate
import io.mockk.every
import io.mockk.mockk
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import testdata.TestData

class PollIteratorTest {

    private lateinit var pollModelFactoryMock: PollModelFactory
    private lateinit var identityPollModelFactoryMock: IdentityPollModelFactory
    private lateinit var groupPollModelFactoryMock: GroupPollModelFactory
    private lateinit var pollChoiceModelFactoryMock: PollChoiceModelFactory
    private lateinit var pollVoteModelFactoryMock: PollVoteModelFactory
    private lateinit var pollIterator: PollIterator

    private fun createPoll(id: Int, apiPollId: String): PollModel = PollModel(
        id = id,
        apiPollId = apiPollId,
        creatorIdentity = TestData.Identities.OTHER_1.value,
        name = "Poll $id",
        state = PollModel.State.OPEN,
        assessment = PollModel.Assessment.SINGLE_CHOICE,
        type = PollModel.Type.INTERMEDIATE,
        choiceType = PollModel.ChoiceType.TEXT,
        displayType = PollModel.DisplayType.LIST_MODE,
        createdAt = utcDate(2026, 1, 1),
        modifiedAt = utcDate(2026, 1, 2),
        lastViewedAt = null,
    )

    @BeforeTest
    fun setUp() {
        pollModelFactoryMock = mockk()
        identityPollModelFactoryMock = mockk()
        groupPollModelFactoryMock = mockk()
        pollChoiceModelFactoryMock = mockk()
        pollVoteModelFactoryMock = mockk()
    }

    @Test
    fun `next yields consecutive batches with increasing offsets and terminates`() {
        val firstBatchPolls = listOf(createPoll(1, "0100000000000000"), createPoll(2, "0200000000000000"))
        val secondBatchPolls = listOf(createPoll(3, "0300000000000000"))
        every { pollModelFactoryMock.getBatch(2048, 0) } returns firstBatchPolls
        every { pollModelFactoryMock.getBatch(2048, 2048) } returns secondBatchPolls
        every { pollModelFactoryMock.getBatch(2048, 4096) } returns emptyList()
        every { identityPollModelFactoryMock.getIdentitiesByPollIds(any()) } returns mapOf(
            1 to TestData.Identities.OTHER_1.value,
            3 to TestData.Identities.OTHER_2.value,
        )
        every { groupPollModelFactoryMock.getGroupIdentitiesByPollIds(any()) } returns mapOf(
            2 to GroupIdentity(
                creatorIdentity = TestData.Identities.OTHER_2.value,
                groupId = 1000L,
            ),
        )
        every { pollChoiceModelFactoryMock.getByPollIds(any()) } returns emptyMap()
        every { pollVoteModelFactoryMock.getByPollIds(any()) } returns emptyMap()

        pollIterator = createPollIterator()

        val firstBatch = assertNotNull(pollIterator.next())
        val secondBatch = assertNotNull(pollIterator.next())
        assertNull(pollIterator.next())

        assertEquals(
            listOf(
                LibthreemaConversationId.Contact(TestData.Identities.OTHER_1.value),
                LibthreemaConversationId.Group(
                    LibthreemaGroupIdentity(
                        groupId = 1000UL,
                        creatorIdentity = TestData.Identities.OTHER_2.value,
                    ),
                ),
            ),
            firstBatch.map(LibthreemaPoll::conversationId),
        )
        assertEquals(
            listOf(LibthreemaConversationId.Contact(TestData.Identities.OTHER_2.value)),
            secondBatch.map(LibthreemaPoll::conversationId),
        )
    }

    @Test
    fun `next yields an empty batch when a whole batch contains only detached polls and continues with the next batch`() {
        val detachedPolls = listOf(createPoll(4, "0400000000000000"), createPoll(5, "0500000000000000"))
        val poll = createPoll(3, "0300000000000000")
        every { pollModelFactoryMock.getBatch(2048, 0) } returns detachedPolls
        every { pollModelFactoryMock.getBatch(2048, 2048) } returns listOf(poll)
        every { pollModelFactoryMock.getBatch(2048, 4096) } returns emptyList()
        every { identityPollModelFactoryMock.getIdentitiesByPollIds(any()) } returns mapOf(
            3 to TestData.Identities.OTHER_1.value,
        )
        every { groupPollModelFactoryMock.getGroupIdentitiesByPollIds(any()) } returns emptyMap()
        every { pollChoiceModelFactoryMock.getByPollIds(any()) } returns emptyMap()
        every { pollVoteModelFactoryMock.getByPollIds(any()) } returns emptyMap()

        pollIterator = createPollIterator()

        val firstBatch = assertNotNull(pollIterator.next())
        val secondBatch = assertNotNull(pollIterator.next())
        assertNull(pollIterator.next())

        assertEquals(emptyList(), firstBatch)
        assertEquals(
            listOf(LibthreemaConversationId.Contact(TestData.Identities.OTHER_1.value)),
            secondBatch.map(LibthreemaPoll::conversationId),
        )
    }

    @Test
    fun `next returns null immediately if there are no polls`() {
        every { pollModelFactoryMock.getBatch(2048, 0) } returns emptyList()

        pollIterator = createPollIterator()

        assertNull(pollIterator.next())
    }

    private fun createPollIterator(): PollIterator = PollIterator(
        pollModelFactory = pollModelFactoryMock,
        identityPollModelFactory = identityPollModelFactoryMock,
        groupPollModelFactory = groupPollModelFactoryMock,
        pollChoiceModelFactory = pollChoiceModelFactoryMock,
        pollVoteModelFactory = pollVoteModelFactoryMock,
        guaranteedIdentityProvider = GuaranteedIdentityProvider(
            TestIdentityProvider(TestData.Identities.ME),
        ),
    )
}
