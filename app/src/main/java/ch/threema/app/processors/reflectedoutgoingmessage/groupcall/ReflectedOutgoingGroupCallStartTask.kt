package ch.threema.app.processors.reflectedoutgoingmessage.groupcall

import ch.threema.app.managers.ServiceManager
import ch.threema.app.processors.reflectedoutgoingmessage.ReflectedOutgoingGroupMessageTask
import ch.threema.base.utils.getThreemaLogger
import ch.threema.domain.protocol.csp.messages.groupcall.GroupCallStartMessage
import ch.threema.protobuf.common.CspE2eMessageType
import ch.threema.protobuf.d2d.OutgoingMessage

private val logger = getThreemaLogger("ReflectedOutgoingGroupCallStartTask")

internal class ReflectedOutgoingGroupCallStartTask(
    outgoingMessage: OutgoingMessage,
    serviceManager: ServiceManager,
) : ReflectedOutgoingGroupMessageTask<GroupCallStartMessage>(
    outgoingMessage = outgoingMessage,
    message = GroupCallStartMessage.fromReflected(
        message = outgoingMessage,
        myIdentity = serviceManager.identityStore.requireIdentityString(),
    ),
    type = CspE2eMessageType.GROUP_CALL_START,
    serviceManager = serviceManager,
) {
    private val groupCallManager = serviceManager.groupCallManager

    override suspend fun processOutgoingMessage() {
        logger.info(
            "Processing outgoing reflected group call start message (groupCreator = {}, apiGroupId = {})",
            message.groupCreator,
            message.apiGroupId,
        )
        groupCallManager.handleControlMessage(message)
    }
}
