package ch.threema.storage

import ch.threema.localcrypto.MasterKey
import java.nio.ByteBuffer

/**
 * Derives the database password from the master key in such a way that it is never kept in memory as a string,
 * to allow explicitly clearing it from memory when closing the database by filling it with zeroes.
 *
 * For historic reasons, this derived password is the byte representation of the string `x"[lowercase hex encoded master key]"`
 */
class DatabasePasswordProvider {
    fun get(masterKey: MasterKey): ByteArray {
        val digits = "0123456789abcdef"
        val masterKeyData = masterKey.value
        return ByteBuffer.allocate(masterKeyData.size * 2 + 3)
            .apply {
                put('x'.code.toByte())
                put('"'.code.toByte())
                masterKey.value.forEach { byte ->
                    val value = byte.toInt()
                    put(digits[(value shr 4) and 0xF].code.toByte())
                    put(digits[value and 0xF].code.toByte())
                }
                put('"'.code.toByte())
            }
            .array()
    }
}
