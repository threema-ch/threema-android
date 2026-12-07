package ch.threema.app.processors.reflectedoutgoingmessage

import ch.threema.app.managers.ServiceManager
import ch.threema.app.voip.CallTracker
import ch.threema.app.voip.toCallMessageEvent
import ch.threema.base.utils.getThreemaLogger
import ch.threema.data.datatypes.CallMessageOrigin
import ch.threema.domain.protocol.csp.messages.voip.VoipCallRingingMessage
import ch.threema.protobuf.common.CspE2eMessageType
import ch.threema.protobuf.d2d.OutgoingMessage
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

private val logger = getThreemaLogger("ReflectedOutgoingVoipCallRingingMessageTask")

internal class ReflectedOutgoingVoipCallRingingMessageTask(
    outgoingMessage: OutgoingMessage,
    serviceManager: ServiceManager,
) : ReflectedOutgoingContactMessageTask<VoipCallRingingMessage>(
    outgoingMessage = outgoingMessage,
    message = VoipCallRingingMessage.fromReflected(outgoingMessage, serviceManager.identityStore.requireIdentityString()),
    type = CspE2eMessageType.CALL_RINGING,
    serviceManager = serviceManager,
),
    KoinComponent {
    private val callTracker: CallTracker by inject()

    override suspend fun processOutgoingMessage() {
        val voipCallRingingData = message.data
            ?: run {
                logger.warn(
                    "Reflected outgoing call ringing to {} does not contain ringing data and won't be tracked",
                    outgoingMessage.conversation.contact,
                )
                return
            }
        val event = voipCallRingingData.toCallMessageEvent(outgoingMessage.conversation.contact, message.timestamp)
            ?: run {
                logger.warn(
                    "Reflected outgoing call ringing to {} with call ID {} could not be converted to a call message event and won't be tracked",
                    outgoingMessage.conversation.contact,
                    voipCallRingingData.callId,
                )
                return
            }
        callTracker.record(event, CallMessageOrigin.REFLECTED_OUTGOING)
    }
}
