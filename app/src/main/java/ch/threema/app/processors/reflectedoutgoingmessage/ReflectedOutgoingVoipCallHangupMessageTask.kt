package ch.threema.app.processors.reflectedoutgoingmessage

import ch.threema.app.managers.ServiceManager
import ch.threema.app.voip.CallTracker
import ch.threema.app.voip.toCallMessageEvent
import ch.threema.base.utils.getThreemaLogger
import ch.threema.data.datatypes.CallMessageOrigin
import ch.threema.domain.protocol.csp.messages.voip.VoipCallHangupMessage
import ch.threema.protobuf.common.CspE2eMessageType
import ch.threema.protobuf.d2d.OutgoingMessage
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

private val logger = getThreemaLogger("ReflectedOutgoingVoipCallHangupMessageTask")

internal class ReflectedOutgoingVoipCallHangupMessageTask(
    outgoingMessage: OutgoingMessage,
    serviceManager: ServiceManager,
) : ReflectedOutgoingContactMessageTask<VoipCallHangupMessage>(
    outgoingMessage = outgoingMessage,
    message = VoipCallHangupMessage.fromReflected(outgoingMessage, serviceManager.identityStore.requireIdentityString()),
    type = CspE2eMessageType.CALL_HANGUP,
    serviceManager = serviceManager,
),
    KoinComponent {
    private val callTracker: CallTracker by inject()

    override suspend fun processOutgoingMessage() {
        logger.info("Processing outgoing reflected voip-call-hangup message")

        val voipCallHangupData = message.data
            ?: run {
                logger.warn(
                    "Reflected outgoing call hangup to {} does not contain hangup data and won't be tracked",
                    outgoingMessage.conversation.contact,
                )
                return
            }
        val event = voipCallHangupData.toCallMessageEvent(outgoingMessage.conversation.contact, message.timestamp)
            ?: run {
                logger.warn(
                    "Reflected outgoing call hangup to {} with call ID {} could not be converted to a call message event and won't be tracked",
                    outgoingMessage.conversation.contact,
                    voipCallHangupData.callId,
                )
                return
            }
        callTracker.record(event, CallMessageOrigin.REFLECTED_OUTGOING)
    }
}
