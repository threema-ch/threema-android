package ch.threema.app.libthreema.provider.iterators

import ch.threema.app.libthreema.helper.BatchCursor
import ch.threema.base.crypto.HashedNonce
import ch.threema.base.crypto.NonceFactory
import ch.threema.base.crypto.NonceScope
import ch.threema.base.utils.getThreemaLogger
import ch.threema.base.utils.withTimeMeasurement
import ch.threema.common.takeUnlessEmpty
import ch.threema.libthreema.HashedNonce as LibthreemaHashedNonce
import ch.threema.libthreema.NonceIterator as LibthreemaNonceIterator

private val logger = getThreemaLogger("NonceIterator")

class NonceIterator(
    private val nonceScope: NonceScope,
    nonceFactory: NonceFactory,
) : LibthreemaNonceIterator {

    private val cursor = BatchCursor { batchIndex ->
        val noncesList = ArrayList<HashedNonce>(NONCES_BATCH_SIZE)
        nonceFactory.addHashedNoncesChunk(
            scope = nonceScope,
            chunkSize = NONCES_BATCH_SIZE,
            offset = batchIndex * NONCES_BATCH_SIZE,
            nonces = noncesList,
        )
        logger.info(
            "Get {} nonces for batchIndex={} and scope={}",
            noncesList.size,
            batchIndex,
            nonceScope,
        )
        noncesList.takeUnlessEmpty()
    }

    override fun next(): List<LibthreemaHashedNonce>? = withTimeMeasurement(logger, "next") {
        cursor.nextBatch()?.map(HashedNonce::bytes)
    }

    private companion object {
        /**
         * To balance function call overhead with memory pressure, a batch of about 1 MiB is recommended. A hashed nonce is 32 bytes.
         */
        private const val NONCES_BATCH_SIZE = 32768
    }
}
