package ch.threema.app.libthreema.provider.iterators

import ch.threema.app.libthreema.helper.BatchCursor
import ch.threema.app.libthreema.helper.MessageStateDatabaseReader
import ch.threema.base.utils.getThreemaLogger
import ch.threema.base.utils.withTimeMeasurement
import ch.threema.libthreema.ConversationType as LibthreemaConversationType
import ch.threema.libthreema.MessageIterator as LibthreemaMessageIterator
import ch.threema.libthreema.MessageState as LibthreemaMessageState

private val logger = getThreemaLogger("MessageIterator")

class MessageIterator(
    conversationType: LibthreemaConversationType,
    private val messageStateDatabaseReader: MessageStateDatabaseReader,
) : LibthreemaMessageIterator {
    private val cursor = when (conversationType) {
        LibthreemaConversationType.CONTACT -> BatchCursor { batchIndex ->
            val messageStates = messageStateDatabaseReader.readContactMessageBatch(batchIndex.toULong(), MESSAGE_BATCH_SIZE)
            logger.info("Get {} contact message states for batchIndex={}", messageStates?.size ?: 0, batchIndex)
            messageStates
        }
        LibthreemaConversationType.GROUP -> BatchCursor { batchIndex ->
            val messageStates = messageStateDatabaseReader.readGroupMessageBatch(batchIndex.toULong(), MESSAGE_BATCH_SIZE)
            logger.info("Get {} group message states for batchIndex={}", messageStates?.size ?: 0, batchIndex)
            messageStates
        }
        LibthreemaConversationType.DISTRIBUTION_LIST -> BatchCursor { batchIndex ->
            val messageStates = messageStateDatabaseReader.readDistributionListMessageBatch(batchIndex.toULong(), MESSAGE_BATCH_SIZE)
            logger.info("Get {} distribution list message states for batchIndex={}", messageStates?.size ?: 0, batchIndex)
            messageStates
        }
    }

    override fun next(): List<LibthreemaMessageState>? = withTimeMeasurement(logger, "next") {
        cursor.nextBatch()
    }

    private companion object {
        /**
         * The number of messages to load per batch.
         */
        private const val MESSAGE_BATCH_SIZE = 1000
    }
}
