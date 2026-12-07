package ch.threema.domain.protocol.csp.messages

import ch.threema.domain.models.GroupId
import ch.threema.domain.protocol.csp.ProtocolDefines
import ch.threema.domain.protocol.csp.messages.GroupReactionMessage.Companion.fromByteArray
import ch.threema.domain.protocol.csp.messages.GroupReactionMessage.Companion.fromReflected
import ch.threema.domain.protocol.csp.messages.protobuf.AbstractProtobufGroupMessage
import ch.threema.protobuf.csp.e2e.fs.Version
import ch.threema.protobuf.d2d.IncomingMessage
import ch.threema.protobuf.d2d.OutgoingMessage
import java.nio.charset.StandardCharsets

class GroupReactionMessage(
    payloadData: ReactionMessageData,
) : AbstractProtobufGroupMessage<ReactionMessageData>(
    ProtocolDefines.MSGTYPE_GROUP_REACTION,
    payloadData,
) {
    override fun getMinimumRequiredForwardSecurityVersion() = Version.V1_2

    override fun allowUserProfileDistribution() = true

    override fun exemptFromBlocking() = ExemptFromBlocking.NO

    override fun createImplicitlyDirectContact() = false

    override fun protectAgainstReplay() = true

    override fun reflectIncoming() = true

    override fun reflectOutgoing() = true

    override fun sendAutomaticDeliveryReceipt() = false

    override fun bumpLastUpdate() = false

    override fun flagSendPush() = true

    override fun reflectSentUpdate() = false

    companion object {
        /**
         *  When the message bytes come from sync (reflected), they do not contain the one extra byte at the beginning.
         *  So we set the offset in [fromByteArray] to zero.
         *
         *  In addition, the common message model properties ([fromIdentity], [messageId] and [com.google.protobuf.timestamp]) get set.
         *
         *  @param message the MdD2D message representing the group reaction message
         *  @return Instance of [GroupReactionMessage]
         *  @see fromByteArray
         */
        @JvmStatic
        fun fromReflected(message: IncomingMessage): GroupReactionMessage {
            val groupReactionMessage = fromByteArray(message.body.toByteArray())
            groupReactionMessage.initializeCommonProperties(message)
            return groupReactionMessage
        }

        @JvmStatic
        fun fromReflected(message: OutgoingMessage): GroupReactionMessage {
            val groupReactionMessage = fromByteArray(message.body.toByteArray())
            groupReactionMessage.initializeCommonProperties(message)
            return groupReactionMessage
        }

        @JvmStatic
        @Throws(BadMessageException::class)
        private fun fromByteArray(data: ByteArray): GroupReactionMessage = fromByteArray(
            data = data,
            offset = 0,
            length = data.size,
        )

        /**
         * Build an instance of [GroupReactionMessage] from the given [data] bytes. Note that
         * the common message model properties ([fromIdentity], [messageId] and [timestamp]) will **not** be set.
         *
         * The [data] byte array consists of:
         *  - header field: group-creator (identity, length 8)
         *  - header field: api-group-id (id, length 8)
         *  - body protobuf bytes of [ReactionMessageData]
         *
         * @param data   the data that represents the group reaction message
         * @param offset the offset where the actual data starts (inclusive)
         * @param length the length of the data (needed to ignore the padding)
         * @return Instance of [GroupReactionMessage]
         * @throws BadMessageException if the length or the offset is invalid
         * @see fromReflected
         */
        @JvmStatic
        @Throws(BadMessageException::class)
        fun fromByteArray(data: ByteArray, offset: Int, length: Int): GroupReactionMessage {
            if (length < ProtocolDefines.IDENTITY_LEN + ProtocolDefines.GROUP_ID_LEN) {
                throw BadMessageException("Bad length ($length) for group reaction message")
            } else if (offset < 0) {
                throw BadMessageException("Bad offset ($offset) for group reaction message")
            } else if (data.size < length + offset) {
                throw BadMessageException("Invalid byte array length (${data.size}) for offset $offset and length $length")
            }

            var positionIndex = offset
            val groupCreator =
                String(data, positionIndex, ProtocolDefines.IDENTITY_LEN, StandardCharsets.US_ASCII)
            positionIndex += ProtocolDefines.IDENTITY_LEN

            val apiGroupId = GroupId(data, positionIndex)
            positionIndex += ProtocolDefines.GROUP_ID_LEN

            val reactionMessageData = ReactionMessageData.fromProtobuf(
                data.copyOfRange(positionIndex, length + offset),
            )
            return GroupReactionMessage(
                payloadData = reactionMessageData,
            ).apply {
                this.groupCreator = groupCreator
                this.apiGroupId = apiGroupId
            }
        }
    }
}
