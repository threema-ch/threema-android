package ch.threema.domain.protocol.csp.messages.voip

import ch.threema.base.utils.getThreemaLogger
import ch.threema.domain.protocol.csp.ProtocolDefines
import ch.threema.domain.protocol.csp.messages.BadMessageException
import ch.threema.domain.protocol.csp.messages.ExemptFromBlocking
import ch.threema.domain.types.IdentityString
import ch.threema.protobuf.d2d.IncomingMessage
import ch.threema.protobuf.d2d.OutgoingMessage
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets

private val logger = getThreemaLogger("VoipCallOfferMessage")

class VoipCallOfferMessage : VoipMessage() {
    var data: VoipCallOfferData? = null

    override fun getType(): Int = ProtocolDefines.MSGTYPE_VOIP_CALL_OFFER

    override fun allowUserProfileDistribution(): Boolean = true

    override fun exemptFromBlocking(): ExemptFromBlocking = ExemptFromBlocking.NO

    override fun createImplicitlyDirectContact(): Boolean = true

    override fun protectAgainstReplay(): Boolean = true

    override fun reflectIncoming(): Boolean = true

    override fun reflectOutgoing(): Boolean = true

    override fun reflectSentUpdate(): Boolean = false

    override fun sendAutomaticDeliveryReceipt(): Boolean = false

    override fun bumpLastUpdate(): Boolean = true

    override fun getBody(): ByteArray? {
        return try {
            val bos = ByteArrayOutputStream()
            data!!.write(bos)
            bos.toByteArray()
        } catch (exception: Exception) {
            logger.error(exception.message)
            null
        }
    }

    companion object {
        /**
         *  When the message bytes come from sync (reflected), they do not contain the one extra byte at the beginning.
         *  So we set the offset in [fromByteArray] to zero.
         *
         *  In addition, the common message model properties ([fromIdentity], [messageId] and [timestamp]) get set.
         *
         *  @param message the MdD2D message representing the voip-call-offer message
         *  @return Instance of [VoipCallOfferMessage]
         *  @see fromByteArray
         */
        @JvmStatic
        fun fromReflected(message: IncomingMessage): VoipCallOfferMessage {
            val bodyBytes: ByteArray = message.body.toByteArray()
            val voipCallOfferMessage = fromByteArray(bodyBytes, 0, bodyBytes.size)
            voipCallOfferMessage.initializeCommonProperties(message)
            return voipCallOfferMessage
        }

        /**
         *  When the message bytes come from sync (reflected), they do not contain the one extra byte at the beginning.
         *  So we set the offset in [fromByteArray] to zero.
         *
         *  In addition, the common message model properties ([fromIdentity], [messageId] and [timestamp]) get set.
         *
         *  @param message the MdD2D message representing the voip-call-offer message
         *  @return Instance of [VoipCallOfferMessage]
         *  @see fromByteArray
         */
        @JvmStatic
        fun fromReflected(
            message: OutgoingMessage,
            myIdentity: IdentityString,
        ): VoipCallOfferMessage {
            val bodyBytes: ByteArray = message.body.toByteArray()
            val voipCallOfferMessage = fromByteArray(bodyBytes, 0, bodyBytes.size)
            voipCallOfferMessage.initializeCommonProperties(message)
            voipCallOfferMessage.fromIdentity = myIdentity
            return voipCallOfferMessage
        }

        /**
         * Build an instance of [VoipCallOfferMessage] from the given [data] bytes. Note that
         * the common message model properties ([fromIdentity], [messageId] and [timestamp]) will **not** be set.
         *
         * The [data] byte array consists of:
         *  - body json bytes of [VoipCallOfferData]
         *
         * @param data   the data that represents the voip-call-offer message
         * @param offset the offset where the actual data starts (inclusive)
         * @param length the length of the data (needed to ignore the padding)
         * @return Instance of [VoipCallOfferMessage]
         * @throws BadMessageException if the length or the offset is invalid
         * @see fromReflected
         */
        @JvmStatic
        @Throws(BadMessageException::class)
        fun fromByteArray(data: ByteArray, offset: Int, length: Int): VoipCallOfferMessage {
            if (length < 1) {
                throw BadMessageException("Bad length ($length) for voip-call-offer message")
            } else if (offset < 0) {
                throw BadMessageException("Bad offset ($offset) for voip-call-offer message")
            } else if (data.size < length + offset) {
                throw BadMessageException("Invalid byte array length (${data.size}) for offset $offset and length $length")
            }
            return VoipCallOfferMessage().apply {
                val json = String(data, offset, length, StandardCharsets.UTF_8)
                this.data = VoipCallOfferData.parse(json)
            }
        }
    }
}
