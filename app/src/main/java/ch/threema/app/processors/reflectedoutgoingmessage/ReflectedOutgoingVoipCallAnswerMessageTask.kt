package ch.threema.app.processors.reflectedoutgoingmessage

import ch.threema.app.managers.ServiceManager
import ch.threema.app.voip.CallTracker
import ch.threema.app.voip.activities.CallActivity
import ch.threema.app.voip.services.VoipStateService
import ch.threema.app.voip.toCallMessageEvent
import ch.threema.base.utils.getThreemaLogger
import ch.threema.data.datatypes.CallMessageOrigin
import ch.threema.domain.protocol.csp.messages.voip.VoipCallAnswerMessage
import ch.threema.protobuf.common.CspE2eMessageType
import ch.threema.protobuf.d2d.OutgoingMessage
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

private val logger = getThreemaLogger("ReflectedOutgoingVoipCallAnswerMessageTask")

internal class ReflectedOutgoingVoipCallAnswerMessageTask(
    outgoingMessage: OutgoingMessage,
    serviceManager: ServiceManager,
) : ReflectedOutgoingContactMessageTask<VoipCallAnswerMessage>(
    outgoingMessage = outgoingMessage,
    message = VoipCallAnswerMessage.fromReflected(outgoingMessage, serviceManager.identityStore.requireIdentityString()),
    type = CspE2eMessageType.CALL_ANSWER,
    serviceManager = serviceManager,
),
    KoinComponent {
    private val voipStateService: VoipStateService by inject()
    private val callTracker: CallTracker by inject()

    override suspend fun processOutgoingMessage() {
        logger.info("Processing outgoing reflected voip-call-answer message")

        val voipCallAnswerData = message.data
            ?: run {
                logger.warn("No voip call answer data available")
                return
            }
        val callId = voipCallAnswerData.callId
            ?: run {
                logger.warn("Ignoring reflected outgoing voip call answer message without call id")
                return
            }

        val peerIdentity = outgoingMessage.conversation.contact

        val callStateSnapshot = voipStateService.callState
        if (callStateSnapshot.isRinging && callStateSnapshot.callId == callId) {
            logger.info("Voip call answer message matches currently ringing call")
            // As we received a reflected outgoing voip call answer message that matches the currently ringing call, we need to stop ringing as the
            // call has either been accepted or rejected on a sibling device.
            voipStateService.setStateIdle()
            voipStateService.cancelCallNotification(peerIdentity, CallActivity.ACTION_CANCELLED)
            voipStateService.clearCandidatesCache(peerIdentity)
        }

        val event = voipCallAnswerData.toCallMessageEvent(outgoingMessage.conversation.contact, message.timestamp)
            ?: run {
                logger.warn(
                    "Reflected outgoing call answer to {} with call ID {} could not be converted to a call message event and won't be tracked",
                    outgoingMessage.conversation.contact,
                    voipCallAnswerData.callId,
                )
                return
            }
        callTracker.record(event, CallMessageOrigin.REFLECTED_OUTGOING)
    }
}
