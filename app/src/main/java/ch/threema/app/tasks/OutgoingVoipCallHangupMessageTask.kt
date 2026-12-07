package ch.threema.app.tasks

import ch.threema.app.voip.CallTracker
import ch.threema.app.voip.toCallMessageEvent
import ch.threema.base.utils.getThreemaLogger
import ch.threema.data.datatypes.CallMessageOrigin
import ch.threema.domain.models.MessageId
import ch.threema.domain.protocol.csp.messages.voip.VoipCallHangupData
import ch.threema.domain.protocol.csp.messages.voip.VoipCallHangupMessage
import ch.threema.domain.taskmanager.ActiveTaskCodec
import ch.threema.domain.types.IdentityString
import java.time.Instant
import org.koin.core.component.inject

private val logger = getThreemaLogger("OutgoingVoipCallHangupMessageTask")

class OutgoingVoipCallHangupMessageTask(
    private val voipCallHangupData: VoipCallHangupData,
    private val toIdentity: IdentityString,
) : OutgoingCspMessageTask<Unit>() {
    private val callTracker: CallTracker by inject()

    override val type: String = "OutgoingVoipCallHangupMessageTask"

    override val shortLogInfo: String = "cid=${voipCallHangupData.callId}"

    override suspend fun runSendingSteps(handle: ActiveTaskCodec) {
        val message = VoipCallHangupMessage().apply {
            this.data = voipCallHangupData
        }

        val createdAt = Instant.now()
        sendContactMessage(
            message = message,
            messageModel = null,
            toIdentity = toIdentity,
            messageId = MessageId.random(),
            createdAt = createdAt,
            handle = handle,
        )

        recordCallMessage(createdAt)
    }

    private suspend fun recordCallMessage(date: Instant) {
        val event = voipCallHangupData.toCallMessageEvent(toIdentity, date)
            ?: run {
                logger.warn(
                    "Outgoing voip call hangup with call ID {} could not be converted to a call message event",
                    voipCallHangupData.callId,
                )
                return
            }
        callTracker.record(event, CallMessageOrigin.SENT_HERE)
    }

    // We do not need to persist this message
    override fun serialize(): SerializableTaskData? = null
}
