package ch.threema.domain.protocol.csp.messages

import ch.threema.domain.protocol.csp.ProtocolDefines
import ch.threema.domain.protocol.csp.messages.EditMessage.Companion.fromByteArray
import ch.threema.domain.protocol.csp.messages.EditMessage.Companion.fromReflected
import ch.threema.domain.protocol.csp.messages.protobuf.AbstractProtobufMessage
import ch.threema.protobuf.csp.e2e.fs.Version
import ch.threema.protobuf.d2d.IncomingMessage
import ch.threema.protobuf.d2d.OutgoingMessage
import kotlin.time.Duration.Companion.hours

class EditMessage(payloadData: EditMessageData) : AbstractProtobufMessage<EditMessageData>(
    ProtocolDefines.MSGTYPE_EDIT_MESSAGE,
    payloadData,
) {
    override fun getMinimumRequiredForwardSecurityVersion() = Version.V1_1

    override fun allowUserProfileDistribution() = false

    override fun exemptFromBlocking() = ExemptFromBlocking.NO

    override fun createImplicitlyDirectContact() = false

    override fun protectAgainstReplay() = true

    override fun reflectIncoming() = true

    override fun reflectOutgoing() = true

    override fun reflectSentUpdate() = false

    override fun sendAutomaticDeliveryReceipt() = false

    override fun bumpLastUpdate() = false

    override fun flagSendPush() = true

    companion object {
        val EDIT_MESSAGES_MAX_AGE = 6.hours

        /**
         *  When the message bytes come from sync (reflected), they do not contain the one extra byte at the beginning.
         *  So we set the offset in [fromByteArray] to zero.
         *
         *  In addition, the common message model properties ([fromIdentity], [messageId] and [timestamp]) get set.
         *
         *  @param message the MdD2D message representing the edit message
         *  @return Instance of [EditMessage]
         *  @see fromByteArray
         */
        @JvmStatic
        fun fromReflected(message: IncomingMessage): EditMessage {
            val editMessage = fromByteArray(message.body.toByteArray())
            editMessage.initializeCommonProperties(message)
            return editMessage
        }

        @JvmStatic
        fun fromReflected(message: OutgoingMessage): EditMessage {
            val editMessage = fromByteArray(message.body.toByteArray())
            editMessage.initializeCommonProperties(message)
            return editMessage
        }

        @JvmStatic
        @Throws(BadMessageException::class)
        private fun fromByteArray(data: ByteArray): EditMessage = fromByteArray(
            data = data,
            offset = 0,
            length = data.size,
        )

        /**
         * Build an instance of [EditMessage] from the given [data] bytes. Note that
         * the common message model properties ([fromIdentity], [messageId] and [timestamp]) will **not** be set.
         *
         * The [data] byte array consists of:
         *  - see [EditMessageData.fromProtobuf]
         *
         * @param data   the data that represents the edit message
         * @param offset the offset where the actual data starts (inclusive)
         * @param length the length of the data (needed to ignore the padding)
         * @return Instance of [EditMessage]
         * @throws BadMessageException if the length or the offset is invalid
         * @see fromReflected
         */
        @JvmStatic
        @Throws(BadMessageException::class)
        fun fromByteArray(data: ByteArray, offset: Int, length: Int): EditMessage {
            when {
                length < ProtocolDefines.MESSAGE_ID_LEN -> throw BadMessageException("Bad length ($length) for edit message")
                offset < 0 -> throw BadMessageException("Bad offset ($offset) for edit message")
                data.size < length + offset -> throw BadMessageException(
                    "Invalid byte array length (${data.size}) for offset $offset and length $length",
                )
            }
            val protobufPayload: ByteArray = data.copyOfRange(offset, offset + length)
            val editMessageData: EditMessageData = EditMessageData.fromProtobuf(protobufPayload)
            return EditMessage(editMessageData)
        }
    }
}
