package ch.threema.app.processors.incomingcspmessage.calls

import ch.threema.app.managers.ServiceManager
import ch.threema.app.processors.incomingcspmessage.IncomingCspMessageSubTask
import ch.threema.app.processors.incomingcspmessage.ReceiveStepsResult
import ch.threema.app.voip.CallTracker
import ch.threema.app.voip.services.VoipStateService
import ch.threema.app.voip.toCallMessageEvent
import ch.threema.base.utils.getThreemaLogger
import ch.threema.data.datatypes.CallMessageEvent
import ch.threema.data.datatypes.CallMessageOrigin
import ch.threema.domain.protocol.csp.messages.voip.VoipCallOfferMessage
import ch.threema.domain.taskmanager.ActiveTaskCodec
import ch.threema.domain.taskmanager.TriggerSource
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

private val logger = getThreemaLogger("IncomingCallOfferTask")

class IncomingCallOfferTask(
    message: VoipCallOfferMessage,
    triggerSource: TriggerSource,
    serviceManager: ServiceManager,
) : IncomingCspMessageSubTask<VoipCallOfferMessage>(message, triggerSource, serviceManager), KoinComponent {
    private val voipStateService: VoipStateService by inject()
    private val callTracker: CallTracker by inject()

    override suspend fun executeMessageStepsFromRemote(handle: ActiveTaskCodec): ReceiveStepsResult =
        processCallOffer()

    override suspend fun executeMessageStepsFromSync(): ReceiveStepsResult = processCallOffer()

    private suspend fun processCallOffer(): ReceiveStepsResult {
        callTracker.record(
            event = getCallMessageEvent() ?: return ReceiveStepsResult.DISCARD,
            origin = CallMessageOrigin.RECEIVED,
        )
        return if (voipStateService.handleCallOffer(message)) {
            ReceiveStepsResult.SUCCESS
        } else {
            ReceiveStepsResult.DISCARD
        }
    }

    private fun getCallMessageEvent(): CallMessageEvent? {
        val data = message.data
            ?: run {
                logger.warn("Call offer received from {} without data, discarding", message.fromIdentity)
                return null
            }
        return data.toCallMessageEvent(message.fromIdentity, message.timestamp)
            ?: run {
                logger.warn("Call offer received from {} could not be converted to a call message event, discarding", message.fromIdentity)
                return null
            }
    }
}
