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
import ch.threema.domain.protocol.csp.messages.voip.VoipCallRingingMessage
import ch.threema.domain.taskmanager.ActiveTaskCodec
import ch.threema.domain.taskmanager.TriggerSource
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

private val logger = getThreemaLogger("IncomingCallRingingTask")

class IncomingCallRingingTask(
    message: VoipCallRingingMessage,
    triggerSource: TriggerSource,
    serviceManager: ServiceManager,
) : IncomingCspMessageSubTask<VoipCallRingingMessage>(message, triggerSource, serviceManager), KoinComponent {
    private val voipStateService: VoipStateService by inject()
    private val callTracker: CallTracker by inject()

    override suspend fun executeMessageStepsFromRemote(handle: ActiveTaskCodec): ReceiveStepsResult =
        processCallRinging()

    override suspend fun executeMessageStepsFromSync(): ReceiveStepsResult = processCallRinging()

    private suspend fun processCallRinging(): ReceiveStepsResult {
        callTracker.record(
            event = getCallMessageEvent() ?: return ReceiveStepsResult.DISCARD,
            origin = CallMessageOrigin.RECEIVED,
        )
        voipStateService.handleCallRinging(message)
        return ReceiveStepsResult.SUCCESS
    }

    private fun getCallMessageEvent(): CallMessageEvent? {
        val data = message.data
            ?: run {
                logger.warn("Call ringing received from {} without data, discarding", message.fromIdentity)
                return null
            }
        return data.toCallMessageEvent(message.fromIdentity, message.timestamp)
            ?: run {
                logger.warn("Call ringing received from {} could not be converted to a call message event, discarding", message.fromIdentity)
                return null
            }
    }
}
