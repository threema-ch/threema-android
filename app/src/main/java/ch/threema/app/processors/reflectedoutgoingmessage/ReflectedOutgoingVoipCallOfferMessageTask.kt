package ch.threema.app.processors.reflectedoutgoingmessage

import ch.threema.app.managers.ServiceManager
import ch.threema.app.voip.CallTracker
import ch.threema.app.voip.toCallMessageEvent
import ch.threema.base.utils.getThreemaLogger
import ch.threema.data.datatypes.CallMessageOrigin
import ch.threema.domain.protocol.csp.messages.voip.VoipCallOfferMessage
import ch.threema.protobuf.common.CspE2eMessageType
import ch.threema.protobuf.d2d.OutgoingMessage
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

private val logger = getThreemaLogger("ReflectedOutgoingVoipCallOfferMessageTask")

internal class ReflectedOutgoingVoipCallOfferMessageTask(
    outgoingMessage: OutgoingMessage,
    serviceManager: ServiceManager,
) : ReflectedOutgoingContactMessageTask<VoipCallOfferMessage>(
    outgoingMessage = outgoingMessage,
    message = VoipCallOfferMessage.fromReflected(outgoingMessage, serviceManager.identityStore.requireIdentityString()),
    type = CspE2eMessageType.CALL_OFFER,
    serviceManager = serviceManager,
),
    KoinComponent {
    private val callTracker: CallTracker by inject()

    override suspend fun processOutgoingMessage() {
        val voipCallOfferData = message.data
            ?: run {
                logger.warn(
                    "Reflected outgoing call offer to {} does not contain offer data and won't be tracked",
                    outgoingMessage.conversation.contact,
                )
                return
            }
        val event = voipCallOfferData.toCallMessageEvent(outgoingMessage.conversation.contact, message.timestamp)
            ?: run {
                logger.warn(
                    "Reflected outgoing call offer to {} with call ID {} could not be converted to a call message event and won't be tracked",
                    outgoingMessage.conversation.contact,
                    voipCallOfferData.callId,
                )
                return
            }
        callTracker.record(event, CallMessageOrigin.REFLECTED_OUTGOING)
    }
}
