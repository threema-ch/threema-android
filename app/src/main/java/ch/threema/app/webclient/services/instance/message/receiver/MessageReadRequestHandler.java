package ch.threema.app.webclient.services.instance.message.receiver;

import org.msgpack.core.MessagePackException;
import org.msgpack.value.Value;
import org.slf4j.Logger;

import java.util.List;
import java.util.Map;

import androidx.annotation.AnyThread;
import androidx.annotation.NonNull;
import androidx.annotation.WorkerThread;
import ch.threema.app.routines.MarkAsReadRoutine;
import ch.threema.app.services.ContactService;
import ch.threema.app.services.ConversationService;
import ch.threema.app.services.GroupService;
import ch.threema.app.services.MessageService;
import ch.threema.app.services.notification.NotificationService;
import ch.threema.app.webclient.Protocol;
import ch.threema.app.webclient.converter.Receiver;
import ch.threema.app.webclient.services.instance.MessageReceiver;

import static ch.threema.base.utils.LoggingKt.getThreemaLogger;

import ch.threema.data.datatypes.ConversationId;
import ch.threema.storage.models.MessageModel;
import ch.threema.storage.models.ContactModel;
import ch.threema.storage.models.group.GroupModelOld;
import ch.threema.storage.models.MessageType;

/**
 * Mark all message (id <= requested message id) as read
 */
@WorkerThread
public class MessageReadRequestHandler extends MessageReceiver {
    private static final Logger logger = getThreemaLogger("MessageReadRequestHandler");

    private final ContactService contactService;
    private final GroupService groupService;
    private final MessageService messageService;
    private final ConversationService conversationService;
    private final NotificationService notificationService;

    @AnyThread
    public MessageReadRequestHandler(
        ContactService contactService,
        GroupService groupService,
        MessageService messageService,
        ConversationService conversationService,
        NotificationService notificationService
    ) {
        super(Protocol.SUB_TYPE_READ);
        this.contactService = contactService;
        this.groupService = groupService;
        this.messageService = messageService;
        this.conversationService = conversationService;
        this.notificationService = notificationService;
    }

    @Override
    protected void receive(Map<String, Value> message) throws MessagePackException {
        logger.debug("Received message read");
        final Map<String, Value> args = this.getArguments(message, false);

        final String type = args.get(Protocol.ARGUMENT_RECEIVER_TYPE).asStringValue().asString();
        final String receiverId = args.get(Protocol.ARGUMENT_RECEIVER_ID).asStringValue().asString();

        ch.threema.app.messagereceiver.MessageReceiver receiver = null;
        switch (type) {
            case Receiver.Type.CONTACT:
                ContactModel contactModel = contactService.getByIdentity(receiverId);
                if (contactModel != null) {
                    receiver = contactService.createReceiver(contactModel);
                }
                break;
            case Receiver.Type.GROUP:
                GroupModelOld groupModel = groupService.getById(Integer.valueOf(receiverId));
                if (groupModel != null) {
                    receiver = groupService.createReceiver(groupModel);
                }
                break;
        }

        if (receiver != null) {
            final MessageService.MessageFilter filter = new MessageService.MessageFilter() {
                @Override
                public long getPageSize() {
                    return 0;
                }

                @Override
                public Integer getPageReferenceId() {
                    return null;
                }

                @Override
                public boolean withStatusMessages() {
                    return false;
                }

                @Override
                public boolean withUnsaved() {
                    return false;
                }

                @Override
                public boolean onlyUnread() {
                    return true;
                }

                @Override
                public boolean onlyDownloaded() {
                    return false;
                }

                @Override
                public MessageType[] types() {
                    return new MessageType[0];
                }

                @Override
                public int[] contentTypes() {
                    return null;
                }

                @Override
                public int[] displayTags() {
                    return null;
                }
            };
            final @NonNull List<MessageModel> messages = receiver.loadMessages(filter);
            final ConversationId conversationId = receiver.getConversationId();
            new MarkAsReadRoutine(
                conversationService,
                messageService,
                notificationService
            ).runSynchronously(
                messages,
                conversationId
            );
            notificationService.cancelAllConversationNotifications(conversationId);
        }
    }

    @Override
    protected boolean maybeNeedsConnection() {
        return true;
    }
}

