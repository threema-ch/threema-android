package ch.threema.app.libthreema.provider.iterators

import ch.threema.app.libthreema.conversion.toLibthreemaGroupIdentity
import ch.threema.app.libthreema.conversion.toLibthreemaPollAnnounceType
import ch.threema.app.libthreema.conversion.toLibthreemaPollAnswerType
import ch.threema.app.libthreema.conversion.toLibthreemaPollDisplayMode
import ch.threema.app.libthreema.conversion.toLibthreemaPollState
import ch.threema.app.libthreema.helper.BatchCursor
import ch.threema.app.libthreema.provider.GuaranteedIdentityProvider
import ch.threema.base.utils.getThreemaLogger
import ch.threema.base.utils.withTimeMeasurement
import ch.threema.common.hexStringToULong
import ch.threema.common.takeUnlessEmpty
import ch.threema.data.datatypes.GroupIdentity
import ch.threema.data.datatypes.LocalPollId
import ch.threema.domain.types.Identity
import ch.threema.domain.types.IdentityString
import ch.threema.libthreema.ConversationId as LibthreemaConversationId
import ch.threema.libthreema.Poll as LibthreemaPoll
import ch.threema.libthreema.PollChoice as LibthreemaPollChoice
import ch.threema.libthreema.PollIterator as LibthreemaPollIterator
import ch.threema.libthreema.PollVote as LibthreemaPollVote
import ch.threema.libthreema.PollVotes as LibthreemaPollVotes
import ch.threema.libthreema.PollVotesSummary as LibthreemaPollVotesSummary
import ch.threema.storage.factories.GroupPollModelFactory
import ch.threema.storage.factories.IdentityPollModelFactory
import ch.threema.storage.factories.PollChoiceModelFactory
import ch.threema.storage.factories.PollModelFactory
import ch.threema.storage.factories.PollVoteModelFactory
import ch.threema.storage.models.poll.PollChoiceModel
import ch.threema.storage.models.poll.PollModel
import ch.threema.storage.models.poll.PollVoteModel
import java.nio.ByteOrder

private val logger = getThreemaLogger("PollIterator")

class PollIterator(
    private val pollModelFactory: PollModelFactory,
    private val identityPollModelFactory: IdentityPollModelFactory,
    private val groupPollModelFactory: GroupPollModelFactory,
    private val pollChoiceModelFactory: PollChoiceModelFactory,
    private val pollVoteModelFactory: PollVoteModelFactory,
    private val guaranteedIdentityProvider: GuaranteedIdentityProvider,
) : LibthreemaPollIterator {

    private val cursor = BatchCursor { batchIndex ->
        val polls = pollModelFactory.getBatch(
            count = POLL_BATCH_SIZE,
            offset = batchIndex * POLL_BATCH_SIZE,
        )
        logger.info("Get {} polls for batchIndex={}", polls.size, batchIndex)
        polls.takeUnlessEmpty()
    }

    override fun next(): List<LibthreemaPoll>? = withTimeMeasurement(logger, "next") {
        cursor.nextBatch()?.let { polls ->
            val pollIds = polls.map(PollModel::id).toSet()
            val identitiesByPollIds = identityPollModelFactory.getIdentitiesByPollIds(pollIds)
            val groupIdentitiesByPollIds = groupPollModelFactory.getGroupIdentitiesByPollIds(pollIds)
            val choicesByPollIds = pollChoiceModelFactory.getByPollIds(pollIds)
            val votesByPollIds = pollVoteModelFactory.getByPollIds(pollIds)
            val userIdentity = guaranteedIdentityProvider.getIdentity()

            polls
                .mapNotNull { poll ->
                    conversationOf(poll, identitiesByPollIds, groupIdentitiesByPollIds)
                        ?.let { conversation -> poll to conversation }
                }
                .map { (poll, conversation) ->
                    toLibthreemaPoll(
                        poll = poll,
                        conversation = conversation,
                        choices = choicesByPollIds[poll.id] ?: emptyList(),
                        votesByPollIds = votesByPollIds,
                        userIdentity = userIdentity,
                    )
                }
        }
    }

    private fun conversationOf(
        poll: PollModel,
        identitiesByPollIds: Map<LocalPollId, IdentityString>,
        groupIdentitiesByPollIds: Map<LocalPollId, GroupIdentity>,
    ): LibthreemaConversationId? {
        val conversation = identitiesByPollIds[poll.id]
            ?.let { identity -> LibthreemaConversationId.Contact(identity) }
            ?: groupIdentitiesByPollIds[poll.id]
                ?.let { groupIdentity -> LibthreemaConversationId.Group(groupIdentity.toLibthreemaGroupIdentity()) }
        if (conversation == null) {
            logger.warn("Skipping detached poll (poll id={}, api poll id={})", poll.id, poll.apiPollId)
        }
        return conversation
    }

    private fun toLibthreemaPoll(
        poll: PollModel,
        conversation: LibthreemaConversationId,
        choices: List<PollChoiceModel>,
        votesByPollIds: Map<LocalPollId, List<PollVoteModel>>,
        userIdentity: Identity,
    ): LibthreemaPoll {
        val displayType = poll.displayType ?: PollModel.DisplayType.LIST_MODE
        val apiPollChoiceIdByLocalPollChoiceId = choices.associate {
            it.id to it.apiPollChoiceId
        }
        val votesByIdentity = votesByPollIds[poll.id]
            ?.filter { it.votingIdentity != null }
            ?.groupBy { it.votingIdentity!! }
            ?: emptyMap()

        return LibthreemaPoll(
            id = poll.apiPollId.hexStringToULong(order = ByteOrder.LITTLE_ENDIAN),
            conversationId = conversation,
            creatorIdentity = poll.creatorIdentity,
            createdAt = poll.createdAt.toEpochMilli().toULong(),
            state = poll.state.toLibthreemaPollState(),
            description = poll.name ?: "",
            answerType = poll.assessment.toLibthreemaPollAnswerType(),
            announceType = poll.type.toLibthreemaPollAnnounceType(),
            displayMode = displayType.toLibthreemaPollDisplayMode(),
            choices = choices
                .map { pollChoice ->
                    LibthreemaPollChoice(
                        id = pollChoice.apiPollChoiceId.toUInt(),
                        description = pollChoice.name ?: "",
                    )
                },
            votes = if (
                poll.creatorIdentity == userIdentity.value ||
                displayType == PollModel.DisplayType.LIST_MODE
            ) {
                LibthreemaPollVotes.Votes(
                    v1 = votesByIdentity.mapValues { (_, votes) ->
                        LibthreemaPollVote(
                            choices = votes
                                .filter(PollVoteModel::selected)
                                .mapNotNull { apiPollChoiceIdByLocalPollChoiceId[it.pollChoiceId]?.toUInt() }
                                .toSet(),
                            createdAt = votes.minOf { it.createdAt }.toEpochMilli().toULong(),
                            modifiedAt = votes.maxOf { it.modifiedAt }.toEpochMilli().toULong(),
                        )
                    },
                )
            } else {
                LibthreemaPollVotes.Summary(
                    v1 = LibthreemaPollVotesSummary(
                        summary = choices.associate { choice ->
                            choice.apiPollChoiceId.toUInt() to choice.voteCount.toUShort()
                        },
                        userChoices = votesByIdentity[userIdentity.value]
                            ?.filter(PollVoteModel::selected)
                            ?.mapNotNull { apiPollChoiceIdByLocalPollChoiceId[it.pollChoiceId]?.toUInt() }
                            ?.toSet()
                            ?: emptySet(),
                    ),
                )
            },
        )
    }

    private companion object {
        /**
         * To balance function call overhead with memory pressure, a batch of about 1 MiB is recommended.
         */
        private const val POLL_BATCH_SIZE = 2048
    }
}
