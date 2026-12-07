package ch.threema.domain.protocol.csp.messages

import ch.threema.domain.models.GroupId
import ch.threema.domain.protocol.csp.ProtocolDefines
import ch.threema.domain.protocol.csp.messages.DeleteMessageData.Companion.fromProtobuf
import ch.threema.domain.protocol.csp.messages.GroupDeleteMessage.Companion.fromByteArray
import ch.threema.domain.protocol.csp.messages.GroupDeleteMessage.Companion.fromReflected
import ch.threema.domain.protocol.csp.messages.protobuf.AbstractProtobufGroupMessage
import ch.threema.protobuf.csp.e2e.fs.Version
import ch.threema.protobuf.d2d.IncomingMessage
import ch.threema.protobuf.d2d.OutgoingMessage
import java.nio.charset.StandardCharsets

/**
 *  This does **not** delete groups.
 *  It deletes messages within a group chat.
 */
class GroupDeleteMessage(payloadData: DeleteMessageData) :
    AbstractProtobufGroupMessage<DeleteMessageData>(
        ProtocolDefines.MSGTYPE_GROUP_DELETE_MESSAGE,
        payloadData,
    ) {
    override fun getMinimumRequiredForwardSecurityVersion() = Version.V1_2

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
        /**
         *  When the message bytes come from sync (reflected), they do not contain the one extra byte at the beginning.
         *  So we set the offset in [fromByteArray] to zero.
         *
         *  In addition, the common message model properties ([fromIdentity], [messageId] and [timestamp]) get set.
         *
         *  @param message the MdD2D message representing the group delete message
         *  @return Instance of [GroupDeleteMessage]
         *  @see fromByteArray
         */
        @JvmStatic
        fun fromReflected(message: IncomingMessage): GroupDeleteMessage {
            val groupDeleteMessage = fromByteArray(message.body.toByteArray())
            groupDeleteMessage.initializeCommonProperties(message)
            return groupDeleteMessage
        }

        @JvmStatic
        fun fromReflected(message: OutgoingMessage): GroupDeleteMessage {
            val groupDeleteMessage = fromByteArray(message.body.toByteArray())
            groupDeleteMessage.initializeCommonProperties(message)
            return groupDeleteMessage
        }

        @JvmStatic
        @Throws(BadMessageException::class)
        private fun fromByteArray(data: ByteArray): GroupDeleteMessage = fromByteArray(
            data = data,
            offset = 0,
            length = data.size,
        )

        /**
         * Build an instance of [GroupDeleteMessage] from the given [data] bytes. Note that
         * the common message model properties ([fromIdentity], [messageId] and [timestamp]) will **not** be set.
         *
         * The [data] byte array consists of:
         *  - header field: group-creator (identity, length 8)
         *  - header field: api-group-id (id, length 8)
         *  - body field: message-id (length 8, see [DeleteMessageData.fromProtobuf])
         *
         * @param data   the data that represents the group-delete message
         * @param offset the offset where the actual data starts (inclusive)
         * @param length the length of the data (needed to ignore the padding)
         * @return Instance of [GroupDeleteMessage]
         * @throws BadMessageException if the length or the offset is invalid
         * @see fromReflected
         */
        @JvmStatic
        @Throws(BadMessageException::class)
        fun fromByteArray(data: ByteArray, offset: Int, length: Int): GroupDeleteMessage {
            when {
                length < ProtocolDefines.IDENTITY_LEN + ProtocolDefines.GROUP_ID_LEN + ProtocolDefines.MESSAGE_ID_LEN -> {
                    throw BadMessageException("Bad length ($length) for group-delete-message")
                }

                offset < 0 -> throw BadMessageException("Bad offset ($offset) for group-delete-message")
                data.size < length + offset -> throw BadMessageException(
                    "Invalid byte array length (${data.size}) for offset $offset and length $length",
                )
            }
            var positionIndex = offset
            val groupCreator =
                String(data, positionIndex, ProtocolDefines.IDENTITY_LEN, StandardCharsets.US_ASCII)
            positionIndex += ProtocolDefines.IDENTITY_LEN

            val apiGroupId = GroupId(data, positionIndex)
            positionIndex += ProtocolDefines.GROUP_ID_LEN

            val protobufPayload: ByteArray = data.copyOfRange(positionIndex, offset + length)
            val deleteMessageData: DeleteMessageData = fromProtobuf(protobufPayload)
            return GroupDeleteMessage(deleteMessageData).apply {
                this.groupCreator = groupCreator
                this.apiGroupId = apiGroupId
            }
        }
    }
}
