package ch.threema.app

import ch.threema.base.crypto.NonceFactoryNonceBytesProvider

object TestNonceBytesProvider : NonceFactoryNonceBytesProvider {
    override fun next(length: Int): ByteArray =
        ByteArray(length) { it.toByte() }
}
