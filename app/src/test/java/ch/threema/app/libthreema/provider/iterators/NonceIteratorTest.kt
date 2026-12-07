package ch.threema.app.libthreema.provider.iterators

import ch.threema.base.crypto.HashedNonce
import ch.threema.base.crypto.NonceFactory
import ch.threema.base.crypto.NonceScope
import ch.threema.common.toByteArray
import ch.threema.domain.helpers.InMemoryNonceStore
import ch.threema.libthreema.HashedNonce as HashedLibthreemaNonce
import java.nio.ByteOrder.BIG_ENDIAN
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNull

class NonceIteratorTest {

    private val nonceStore = InMemoryNonceStore()
    private val nonceFactory = NonceFactory(
        nonceStore = nonceStore,
        nonceBytesProvider = { length ->
            ByteArray(length) { it.toByte() }
        },
    )

    @Test
    fun `next returns null for empty scope`() {
        val nonceIterator = createNonceIterator(NonceScope.CSP)

        assertNull(nonceIterator.next())
        assertNull(nonceIterator.next())
    }

    @Test
    fun `next yields consecutive non-overlapping batches and terminates with null`() {
        val allNonces = (0..32777).map { n -> createHashedNonce(0x01, n) }
        nonceStore.insertHashedNonces(NonceScope.CSP, allNonces)

        val nonceIterator = createNonceIterator(NonceScope.CSP)

        val firstBatch = nonceIterator.next()!!
        val secondBatch = nonceIterator.next()!!
        assertNull(nonceIterator.next())
        assertNull(nonceIterator.next())

        assertSameNonces(allNonces.take(32768), firstBatch)
        assertSameNonces(allNonces.drop(32768), secondBatch)

        val allYieldedNonces = firstBatch + secondBatch
        assertEquals(allYieldedNonces.distinct().size, allYieldedNonces.size)
    }

    @Test
    fun `next yields all batches when nonce count is a multiple of the batch size`() {
        val allNonces = (0..65535).map { n -> createHashedNonce(0x01, n) }
        nonceStore.insertHashedNonces(NonceScope.CSP, allNonces)

        val nonceIterator = createNonceIterator(NonceScope.CSP)

        val firstBatch = nonceIterator.next()!!
        val secondBatch = nonceIterator.next()!!
        assertNull(nonceIterator.next())

        assertSameNonces(allNonces.take(32768), firstBatch)
        assertSameNonces(allNonces.drop(32768), secondBatch)
    }

    @Test
    fun `next only yields nonces of the iterator scope`() {
        val cspNonces = (0..2).map { n -> createHashedNonce(0x01, n) }
        val d2dNonces = (0..2).map { n -> createHashedNonce(0x02, n) }
        nonceStore.insertHashedNonces(NonceScope.CSP, cspNonces)
        nonceStore.insertHashedNonces(NonceScope.D2D, d2dNonces)

        val cspNonceIterator = createNonceIterator(NonceScope.CSP)
        val d2dNonceIterator = createNonceIterator(NonceScope.D2D)

        assertSameNonces(cspNonces, cspNonceIterator.next()!!)
        assertNull(cspNonceIterator.next())

        assertSameNonces(d2dNonces, d2dNonceIterator.next()!!)
        assertNull(d2dNonceIterator.next())
    }

    private fun createNonceIterator(scope: NonceScope): NonceIterator =
        NonceIterator(
            nonceScope = scope,
            nonceFactory = nonceFactory,
        )

    private fun createHashedNonce(prefix: Int, index: Int): HashedNonce =
        HashedNonce(ByteArray(28) { prefix.toByte() } + index.toByteArray(BIG_ENDIAN))

    private fun assertSameNonces(hashedNonces: List<HashedNonce>, hashedLibthreemaNonces: List<HashedLibthreemaNonce>) {
        assertEquals(hashedNonces.size, hashedLibthreemaNonces.size)
        hashedNonces.forEachIndexed { index, nonce ->
            assertContentEquals(nonce.bytes, hashedLibthreemaNonces[index])
        }
    }
}
