package ch.threema.app.tasks

import ch.threema.app.voip.CallTracker
import ch.threema.app.voip.toCallMessageEvent
import ch.threema.base.utils.getThreemaLogger
import ch.threema.data.datatypes.CallMessageOrigin
import ch.threema.domain.protocol.csp.messages.voip.VoipCallRingingData
import ch.threema.domain.protocol.csp.messages.voip.VoipCallRingingMessage
import ch.threema.domain.taskmanager.ActiveTaskCodec
import ch.threema.domain.types.IdentityString
import java.time.Instant
import org.koin.core.component.inject

private val logger = getThreemaLogger("OutgoingVoipCallRingingMessageTask")

class OutgoingVoipCallRingingMessageTask(
    private val voipCallRingingData: VoipCallRingingData,
    private val toIdentity: IdentityString,
) : OutgoingCspMessageTask<Unit>() {
    private val callTracker: CallTracker by inject()

    override val type: String = "OutgoingVoipCallRingingMessageTask"

    override val shortLogInfo: String = "cid=${voipCallRingingData.callId}"

    override suspend fun runSendingSteps(handle: ActiveTaskCodec) {
        val message = VoipCallRingingMessage()
        message.data = voipCallRingingData
        message.toIdentity = toIdentity

        voipStateService.addRequiredMessageId(voipCallRingingData.callId ?: 0, message.messageId)

        val createdAt = Instant.now()
        sendContactMessage(
            message = message,
            messageModel = null,
            toIdentity = toIdentity,
            messageId = message.messageId,
            createdAt = createdAt,
            handle = handle,
        )

        recordCallMessage(createdAt)
    }

    private suspend fun recordCallMessage(date: Instant) {
        val event = voipCallRingingData.toCallMessageEvent(toIdentity, date)
            ?: run {
                logger.warn(
                    "Outgoing voip call ringing with call ID {} could not be converted to a call message event",
                    voipCallRingingData.callId,
                )
                return
            }
        callTracker.record(event, CallMessageOrigin.SENT_HERE)
    }

    // We do not need to persist this message
    override fun serialize(): SerializableTaskData? = null
}
