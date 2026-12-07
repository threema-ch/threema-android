package ch.threema.app.tasks

import ch.threema.app.multidevice.runInTransactionIfMdEnabled
import ch.threema.app.voip.CallTracker
import ch.threema.app.voip.toCallMessageEvent
import ch.threema.base.utils.getThreemaLogger
import ch.threema.common.TimeProvider
import ch.threema.data.datatypes.CallMessageOrigin
import ch.threema.domain.protocol.csp.messages.voip.VoipCallAnswerData
import ch.threema.domain.protocol.csp.messages.voip.VoipCallAnswerMessage
import ch.threema.domain.taskmanager.ActiveTaskCodec
import ch.threema.domain.taskmanager.TRANSACTION_TTL_MAX
import ch.threema.domain.types.IdentityString
import ch.threema.protobuf.d2d.TransactionScope
import java.time.Instant
import org.koin.core.component.inject

private val logger = getThreemaLogger("OutgoingVoipCallAnswerMessageTask")

class OutgoingVoipCallAnswerMessageTask(
    private val voipCallAnswerData: VoipCallAnswerData,
    private val toIdentity: IdentityString,
) : OutgoingCspMessageTask<Boolean>() {
    private val callTracker: CallTracker by inject()
    private val timeProvider: TimeProvider by inject()

    override val type: String = "OutgoingVoipCallAnswerMessageTask"

    override val shortLogInfo: String = "cid=${voipCallAnswerData.callId}"

    override suspend fun runSendingSteps(handle: ActiveTaskCodec): Boolean {
        val message = VoipCallAnswerMessage()
        message.data = voipCallAnswerData

        val createdAt = timeProvider.get()

        val result = handle.runInTransactionIfMdEnabled(
            multiDeviceManager = multiDeviceManager,
            scope = TransactionScope.Scope.O2O_CALL,
            ttl = TRANSACTION_TTL_MAX,
            precondition = { callTracker.canBeAnswered(voipCallAnswerData.callId!!, toIdentity) },
        ) {
            sendContactMessage(
                message = message,
                messageModel = null,
                toIdentity = toIdentity,
                messageId = message.messageId,
                createdAt = createdAt,
                handle = handle,
            )
        }

        if (result.isFailure) {
            return false
        }

        voipStateService.addRequiredMessageId(voipCallAnswerData.callId ?: 0, message.messageId)

        recordCallMessage(createdAt)

        return true
    }

    private suspend fun recordCallMessage(date: Instant) {
        val event = voipCallAnswerData.toCallMessageEvent(toIdentity, date)
            ?: run {
                logger.warn(
                    "Outgoing voip call answer with call ID {} could not be converted to a call message event",
                    voipCallAnswerData.callId,
                )
                return
            }
        callTracker.record(event, CallMessageOrigin.SENT_HERE)
    }

    // We do not need to persist this message
    override fun serialize(): SerializableTaskData? = null
}
