package ch.threema.app.processors.incomingcspmessage.conversation

import ch.threema.app.managers.ServiceManager
import ch.threema.app.processors.incomingcspmessage.IncomingCspMessageSubTask
import ch.threema.app.processors.incomingcspmessage.ReceiveStepsResult
import ch.threema.app.processors.incomingcspmessage.groupcontrol.runCommonGroupReceiveSteps
import ch.threema.app.tasks.runCommonDeleteMessageReceiveSteps
import ch.threema.base.utils.getThreemaLogger
import ch.threema.domain.protocol.csp.messages.GroupDeleteMessage
import ch.threema.domain.taskmanager.ActiveTaskCodec
import ch.threema.domain.taskmanager.TriggerSource
import ch.threema.storage.factories.OutgoingGroupSyncRequestLogModelFactory
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

private val logger = getThreemaLogger("IncomingGroupDeleteMessageTask")

class IncomingGroupDeleteMessageTask(
    message: GroupDeleteMessage,
    triggerSource: TriggerSource,
    serviceManager: ServiceManager,
) : IncomingCspMessageSubTask<GroupDeleteMessage>(message, triggerSource, serviceManager), KoinComponent {
    private val outgoingGroupSyncRequestLogModelFactory: OutgoingGroupSyncRequestLogModelFactory by inject()
    private val messageService = serviceManager.messageService
    private val groupService = serviceManager.groupService

    private val identityStore by lazy { serviceManager.identityStore }

    override suspend fun executeMessageStepsFromRemote(handle: ActiveTaskCodec): ReceiveStepsResult {
        if (runCommonGroupReceiveSteps(message, handle, outgoingGroupSyncRequestLogModelFactory, serviceManager) == null) {
            logger.info("Could not find group for delete message")
            return ReceiveStepsResult.DISCARD
        }

        return processGroupDeleteMessage()
    }

    override suspend fun executeMessageStepsFromSync() = processGroupDeleteMessage()

    private fun processGroupDeleteMessage(): ReceiveStepsResult {
        logger.debug("IncomingGroupDeleteMessageTask id: {}", message.data.messageId)
        val myIdentity = identityStore.getIdentityString()
            ?: throw IllegalStateException("Cannot apply edit when no identity is available")

        val groupModel =
            groupService.getByGroupMessage(message) ?: return ReceiveStepsResult.DISCARD

        val receiver = groupService.createReceiver(groupModel)
        val messageModel = runCommonDeleteMessageReceiveSteps(
            myIdentity = myIdentity,
            deleteMessageSenderIdentity = message.fromIdentity,
            deleteMessageCreatedAt = message.timestamp,
            messageId = message.data.messageId,
            receiver = receiver,
            messageService = messageService,
        )
            ?: return ReceiveStepsResult.DISCARD

        messageService.deleteMessageContentsAndRelatedData(messageModel, message.timestamp)

        return ReceiveStepsResult.SUCCESS
    }
}
