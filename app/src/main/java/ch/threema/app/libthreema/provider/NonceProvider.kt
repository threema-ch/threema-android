package ch.threema.app.libthreema.provider

import ch.threema.app.libthreema.provider.iterators.NonceIterator
import ch.threema.base.crypto.HashedNonce
import ch.threema.base.crypto.NonceFactory
import ch.threema.base.crypto.NonceScope
import ch.threema.base.utils.getThreemaLogger
import ch.threema.base.utils.withTimeMeasurement
import ch.threema.libthreema.HashedNonce as LibthreemaHashedNonce
import ch.threema.libthreema.NonceIterator as LibthreemaNonceIterator
import ch.threema.libthreema.NonceProvider as LibthreemaNonceProvider

class CspNonceProvider(
    nonceFactory: NonceFactory,
) : NonceProvider(
    nonceScope = NonceScope.CSP,
    nonceFactory = nonceFactory,
)

class D2dNonceProvider(
    nonceFactory: NonceFactory,
) : NonceProvider(
    nonceScope = NonceScope.D2D,
    nonceFactory = nonceFactory,
)

private val logger = getThreemaLogger("NonceProvider")

sealed class NonceProvider(
    private val nonceScope: NonceScope,
    private val nonceFactory: NonceFactory,
) : LibthreemaNonceProvider {

    override fun has(hashedNonce: LibthreemaHashedNonce): Boolean = nonceFactory.exists(
        scope = nonceScope,
        hashedNonce = HashedNonce(hashedNonce),
    )

    override fun addMany(hashedNonces: List<LibthreemaHashedNonce>): Unit =
        withTimeMeasurement(logger, "addMany", hashedNonces.size) {
            logger.info("Add {} nonces for scope={}", hashedNonces.size, nonceScope)
            nonceFactory.insertHashedNonces(
                scope = nonceScope,
                nonces = hashedNonces.map(::HashedNonce),
            )
        }

    override fun getIterator(): LibthreemaNonceIterator = NonceIterator(
        nonceScope = nonceScope,
        nonceFactory = nonceFactory,
    )
}
