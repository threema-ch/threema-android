package ch.threema.app.processors.incomingcspmessage.fs

import ch.threema.app.managers.ServiceManager
import ch.threema.app.notifications.ForwardSecurityNotificationService
import ch.threema.app.processors.incomingcspmessage.groupcontrol.handleIncomingGroupSyncRequest
import ch.threema.app.processors.incomingcspmessage.groupcontrol.runCommonGroupReceiveSteps
import ch.threema.base.utils.getThreemaLogger
import ch.threema.data.datatypes.GroupIdentity
import ch.threema.data.models.GroupModel
import ch.threema.domain.models.BasicContact
import ch.threema.domain.models.Contact
import ch.threema.domain.protocol.csp.fs.ForwardSecurityDecryptionResult
import ch.threema.domain.protocol.csp.messages.fs.ForwardSecurityDataReject
import ch.threema.domain.taskmanager.ActiveTaskCodec
import ch.threema.domain.types.IdentityString
import ch.threema.storage.factories.ContactMessageModelFactory
import ch.threema.storage.factories.IncomingGroupSyncRequestLogModelFactory
import ch.threema.storage.factories.OutgoingGroupSyncRequestLogModelFactory
import ch.threema.storage.factories.RejectedGroupMessageFactory
import ch.threema.storage.models.ContactMessageModel
import ch.threema.storage.models.DistributionListMessageModel
import ch.threema.storage.models.GroupMessageModel
import ch.threema.storage.models.MessageModel
import ch.threema.storage.models.MessageState
import ch.threema.storage.models.MessageType
import java.time.Instant
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

private val logger = getThreemaLogger("IncomingForwardSecurityRejectTask")

class IncomingForwardSecurityRejectTask(
    private val sender: Contact,
    private val data: ForwardSecurityDataReject,
    private val serviceManager: ServiceManager,
) : IncomingForwardSecurityEnvelopeTask, KoinComponent {
    private val outgoingGroupSyncRequestLogModelFactory: OutgoingGroupSyncRequestLogModelFactory by inject()
    private val forwardSecurityMessageProcessor by lazy { serviceManager.forwardSecurityMessageProcessor }
    private val messageService by lazy { serviceManager.messageService }
    private val voipStateService by lazy { serviceManager.voipStateService }
    private val userService by lazy { serviceManager.userService }
    private val contactService by lazy { serviceManager.contactService }
    private val contactStore by lazy { serviceManager.contactStore }
    private val contactModelRepository by lazy { serviceManager.modelRepositories.contacts }
    private val groupService by lazy { serviceManager.groupService }
    private val forwardSecurityNotificationService: ForwardSecurityNotificationService by inject()
    private val contactMessageModelFactory: ContactMessageModelFactory by inject()
    private val rejectedGroupMessageFactory: RejectedGroupMessageFactory by inject()
    private val incomingGroupSyncRequestLogModelFactory: IncomingGroupSyncRequestLogModelFactory by inject()

    override suspend fun run(handle: ActiveTaskCodec): ForwardSecurityDecryptionResult {
        logger.info("Received a reject message for message {}", data.rejectedApiMessageId)
        // TODO(ANDR-2519): Remove when md allows fs
        // Note that in this case we should not send a terminate if we do not support fs. Sending a
        // terminate could trigger the sender to respond with a terminate again.
        if (!forwardSecurityMessageProcessor.canForwardSecurityMessageBeProcessed(
                sender = sender,
                sessionId = data.sessionId,
                sendTerminate = false,
                handle = handle,
            )
        ) {
            return ForwardSecurityDecryptionResult.NONE
        }

        forwardSecurityMessageProcessor.processReject(sender, data, handle)

        val groupIdentityProto = data.groupIdentity
        if (groupIdentityProto == null || groupIdentityProto.isEmpty()) {
            handleContactMessageReject()
        } else {
            handleGroupMessageReject(groupIdentityProto.convert(), handle)
        }

        return ForwardSecurityDecryptionResult.NONE
    }

    private fun handleContactMessageReject() {
        when (val messageModel = getContactMessageModel()) {
            is ContactMessageModel -> {
                handleReject(messageModel)
            }

            null -> {
                voipStateService.handlePotentialCallMessageReject(data.rejectedApiMessageId)
            }

            else -> {
                logger.warn(
                    "Invalid message model found for rejected message id {}",
                    data.rejectedApiMessageId,
                )
            }
        }
    }

    private suspend fun handleGroupMessageReject(
        groupIdentity: GroupIdentity,
        handle: ActiveTaskCodec,
    ) {
        // 1. Run the common group receive steps and abort if the group is not found
        val group = runCommonGroupReceiveSteps(
            groupIdentity,
            sender.identity,
            handle,
            outgoingGroupSyncRequestLogModelFactory,
            serviceManager,
        )

        // TODO(ANDR-3565): Fix protocol step numbers
        // 2. Lookup the group and 3. abort if not defined
        if (group == null) {
            logger.warn("Received reject of a group message of unknown group")
            return
        }

        // 4. Look up the message for the message id
        val messageModel = getGroupMessageModel(group)

        // 5. If the message is not defined
        if (messageModel == null) {
            // 5.1 If the user is the creator of the group, assume that a group sync request has
            // been received
            if (groupIdentity.creatorIdentity == userService.identity) {
                val senderContact = getBasicContact(sender.identity)
                if (senderContact == null) {
                    logger.error("Could not get cached sender contact")
                    return
                }
                handleIncomingGroupSyncRequest(group, senderContact, handle, incomingGroupSyncRequestLogModelFactory, serviceManager)
            }
            // 5.2 Abort these steps
            return
        }

        // 6. If the user is not the sender of the message, abort these steps
        if (!messageModel.isOutbox) {
            logger.warn("Received reject of a message where the user is not the sender")
            return
        }

        // 7. If the reject logic of the message type allows re-send, mark the message with
        // 're-send requested' and add the sender to the list of receivers requesting a re-send
        handleReject(messageModel, group)
    }

    private fun getContactMessageModel(): MessageModel? =
        contactMessageModelFactory.getByApiMessageIdAndIdentityAndIsOutbox(
            data.rejectedApiMessageId,
            sender.identity,
            true,
        )

    private fun getGroupMessageModel(group: GroupModel): GroupMessageModel? {
        val messageReceiver = groupService.createReceiver(group) ?: return null
        val messageModel = messageService.getMessageModelByApiMessageIdAndReceiver(
            data.rejectedApiMessageId.toString(),
            messageReceiver,
        )
        return when (messageModel) {
            is GroupMessageModel -> {
                messageModel
            }
            is ContactMessageModel,
            is DistributionListMessageModel,
            -> {
                logger.warn("Rejected message model is not a group message model even though the group identity is set")
                null
            }
            null -> {
                logger.info("Rejected message model is not found. Handling reject as incoming group sync request.")
                null
            }
        }
    }

    private fun handleReject(messageModel: ContactMessageModel) {
        val type = messageModel.type ?: return
        when (type) {
            MessageType.TEXT,
            MessageType.LOCATION,
            MessageType.FILE,
            MessageType.POLL,
            -> {
                // Mark the message with 're-send requested'. Note that we use the fs key mismatch
                // state to represent the 're-send requested'-mark.
                messageService.updateOutgoingMessageState(
                    messageModel,
                    MessageState.FS_KEY_MISMATCH,
                    Instant.now(),
                )

                // Show a notification that a reject was received (if the contact is known)
                contactService.getByIdentity(messageModel.identity)
                    ?.let { contactService.createReceiver(it) }?.let { receiver ->
                        forwardSecurityNotificationService.showForwardSecurityMessageRejectedNotification(receiver)
                    }
            }

            MessageType.STATUS,
            MessageType.VOIP_STATUS,
            MessageType.VIRTUAL,
            MessageType.GROUP_CALL_STATUS,
            MessageType.FORWARD_SECURITY_STATUS,
            MessageType.GROUP_STATUS,
            -> logger.warn("Received a reject for a status message")
        }
    }

    private fun handleReject(messageModel: GroupMessageModel, group: GroupModel) {
        val type = messageModel.type ?: return
        when (type) {
            MessageType.TEXT,
            MessageType.LOCATION,
            MessageType.FILE,
            MessageType.POLL,
            -> {
                // Mark the message with 're-send requested'. Note that we use the fs key mismatch
                // state to represent the 're-send requested'-mark.
                messageService.updateOutgoingMessageState(
                    messageModel,
                    MessageState.FS_KEY_MISMATCH,
                    Instant.now(),
                )

                // Add the sender to the list of recipients requesting a re-send
                rejectedGroupMessageFactory.insertMessageReject(
                    messageModel.messageId!!,
                    sender.identity,
                    group.getDatabaseId(),
                )

                // Show a notification that a reject was received
                groupService.createReceiver(group)?.let {
                    forwardSecurityNotificationService.showForwardSecurityMessageRejectedNotification(it)
                }
            }

            MessageType.STATUS,
            MessageType.VOIP_STATUS,
            MessageType.VIRTUAL,
            MessageType.GROUP_CALL_STATUS,
            MessageType.FORWARD_SECURITY_STATUS,
            MessageType.GROUP_STATUS,
            -> logger.warn("Received a reject for a status message")
        }
    }

    private fun ch.threema.protobuf.common.GroupIdentity.isEmpty() = groupId == 0L && creatorIdentity == ""

    private fun ch.threema.protobuf.common.GroupIdentity.convert() = GroupIdentity(creatorIdentity, groupId)

    private fun getBasicContact(identity: IdentityString): BasicContact? =
        contactStore.getCachedContact(identity)
            ?: contactModelRepository.getByIdentity(identity)?.data?.toBasicContact()
}
