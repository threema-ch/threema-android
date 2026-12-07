package ch.threema.app.services;

import android.content.Context;
import android.database.sqlite.SQLiteException;
import android.location.Location;
import android.net.Uri;

import java.io.IOException;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Set;

import androidx.annotation.AnyThread;
import androidx.annotation.IntDef;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.WorkerThread;
import ch.threema.app.messagereceiver.GroupMessageReceiver;
import ch.threema.app.messagereceiver.MessageReceiver;
import ch.threema.app.services.notification.NotificationService;
import ch.threema.app.ui.MediaItem;
import ch.threema.app.voip.groupcall.GroupCallDescription;
import ch.threema.base.ProgressListener;
import ch.threema.base.ThreemaException;
import ch.threema.data.datatypes.MessageIdentifier;
import ch.threema.domain.models.GroupId;
import ch.threema.domain.models.MessageId;
import ch.threema.domain.protocol.csp.MessageTooLongException;
import ch.threema.domain.protocol.csp.messages.AbstractGroupMessage;
import ch.threema.domain.protocol.csp.messages.AbstractMessage;
import ch.threema.domain.protocol.csp.messages.BadMessageException;
import ch.threema.domain.protocol.csp.messages.poll.PollSetupInterface;
import ch.threema.domain.protocol.csp.messages.file.FileData;
import ch.threema.domain.protocol.csp.messages.fs.ForwardSecurityMode;
import ch.threema.domain.taskmanager.TriggerSource;
import ch.threema.protobuf.csp.e2e.Reaction;
import ch.threema.storage.models.MessageModel;
import ch.threema.storage.models.DistributionListMessageModel;
import ch.threema.storage.models.GroupMessageModel;
import ch.threema.storage.models.ContactMessageModel;
import ch.threema.storage.models.MessageState;
import ch.threema.storage.models.MessageType;
import ch.threema.storage.models.poll.PollModel;
import ch.threema.storage.models.data.DisplayTag;
import ch.threema.storage.models.data.MessageContentsType;
import ch.threema.storage.models.data.status.ForwardSecurityStatusDataModel;
import ch.threema.storage.models.data.status.GroupCallStatusDataModel;
import ch.threema.storage.models.data.status.GroupStatusDataModel;
import ch.threema.storage.models.data.status.VoipStatusDataModel;

/**
 * Handling methods for messages
 */
public interface MessageService {
    int FILTER_CHATS = 1;
    int FILTER_GROUPS = 1 << 1;
    int FILTER_INCLUDE_ARCHIVED = 1 << 2;
    int FILTER_STARRED_ONLY = 1 << 3;

    @IntDef(
        flag = true,
        value = {
            FILTER_CHATS,
            FILTER_GROUPS,
            FILTER_INCLUDE_ARCHIVED,
            FILTER_STARRED_ONLY
        }
    )
    @Retention(RetentionPolicy.SOURCE)
    @interface MessageFilterFlags {
    }

    interface CompletionHandler {
        void sendComplete(MessageModel messageModel);

        void sendQueued(MessageModel messageModel);

        void sendError(int reason);
    }

    interface MessageFilter {
        /**
         * Max number of messages that are returned with a response
         */
        long getPageSize();

        /**
         * If this returns a non-null value, then only messages with a message id smaller than the
         * reference id will be returned.
         */
        Integer getPageReferenceId();

        boolean withStatusMessages();

        boolean withUnsaved();

        boolean onlyUnread();

        boolean onlyDownloaded();

        MessageType[] types();

        @MessageContentsType
        int[] contentTypes();

        /* Messages can be tagged with a star or other attributes that affect how they are displayed.
        If the implementation returns an array of tags, the result will be filtered to contain only messages that have one or more of the specified tags set.
        If this method returns null, no filtering for display tags will be performed */
        @DisplayTag
        int[] displayTags();
    }

    class MessageString {
        @Nullable
        private final String message;
        @Nullable
        private final String rawMessage;

        public MessageString(@Nullable String message) {
            this.message = message;
            this.rawMessage = message;
        }

        MessageString(@Nullable String message, @Nullable String rawMessage) {
            this.message = message;
            this.rawMessage = rawMessage;
        }

        @Nullable
        public String getMessage() {
            return message;
        }

        @Nullable
        public String getRawMessage() {
            return rawMessage;
        }
    }

    MessageModel createVoipStatus(VoipStatusDataModel data,
                                  MessageReceiver receiver,
                                  boolean isOutbox,
                                  boolean isRead);

    MessageModel createGroupCallStatus(@NonNull GroupCallStatusDataModel data,
                                       @NonNull MessageReceiver receiver,
                                       @Nullable GroupCallDescription call,
                                       boolean isOutbox,
                                       Instant postedDate);

    MessageModel createForwardSecurityStatus(
        @NonNull MessageReceiver receiver,
        @ForwardSecurityStatusDataModel.ForwardSecurityStatusType int type,
        int quantity,
        @Nullable String staticText);

    /**
     * Create and save a group status message.
     *
     * @param receiver     the receiver
     * @param type         the type
     * @param identity     the identity that will be included in the message (needed for
     *                     MEMBER_ADDED, MEMBER_LEFT, MEMBER_KICKED, FIRST_VOTE, and RECEIVED_VOTE)
     * @param pollName     the name of the poll (needed for FIRST_VOTE, MODIFIED_VOTE,
     *                     RECEIVED_VOTE, and VOTES_COMPLETE)
     * @param newGroupName the new group name (needed for RENAMED)
     * @return the group status message model
     */
    MessageModel createGroupStatus(
        @NonNull GroupMessageReceiver receiver,
        @NonNull GroupStatusDataModel.GroupStatusType type,
        @Nullable String identity,
        @Nullable String pollName,
        @Nullable String newGroupName
    );

    MessageModel sendText(String message, MessageReceiver receiver) throws Exception;

    MessageModel sendLocation(@NonNull Location location, @Nullable String poiName, MessageReceiver receiver, CompletionHandler completionHandler) throws ThreemaException;

    /**
     * Edit a message's text, send it to a receiver and save the edited message as described in saveEditedMessageText.
     *
     * @param message original message to edit
     * @param newText new message text
     */
    void sendEditedMessageText(@NonNull MessageModel message, @NonNull String newText, @NonNull Instant editedAt, @NonNull MessageReceiver receiver) throws Exception;

    /**
     * Save the edited text of a message. Note that this should only be called if the message hasn't been sent yet.
     * Note that this functionality is questionable as it might introduce race conditions where the old message is being sent to receivers.
     *
     * @param message Message model containing the previous text of the message
     * @param text    the new text for this message
     */
    void saveLocallyEditedMessageText(@NonNull MessageModel message, String text);

    /**
     * Save the edited text of a message that already has been sent. Therefore, this will also create an edit entry.
     *
     * @param messageModel The message model that has been edited.
     * @param text         The new text for this message.
     * @param editedAt     The timestamp when the message has been edited.
     */
    void saveEditedMessageText(
        @NonNull MessageModel messageModel,
        @NonNull String text,
        @NonNull Instant editedAt
    );

    /**
     * Save a reaction message
     *
     * @param targetMessage  Message model this reaction refers to
     * @param senderIdentity Identity of the sender of this message
     * @param actionCase     The action to take
     * @param emojiSequence  The emoji for the reaction
     * @param createdAt      The timestamp when the reaction was created/withdrawn.
     * @return True if the reaction message was saved successfully
     */
    boolean saveEmojiReactionMessage(
        @NonNull MessageModel targetMessage,
        @NonNull String senderIdentity,
        @Nullable Reaction.ActionCase actionCase,
        @NonNull String emojiSequence,
        @NonNull Instant createdAt
    );

    /**
     * Clear the MessageState of the supplied message if the current state is either USERACK or USERDEC
     *
     * @param targetMessage Message to clear the state for
     */
    // TODO(ANDR-3325): Remove ACK/DEC compatibility
    void clearMessageState(@NonNull MessageModel targetMessage);

    /**
     * Send an emoji reaction to a receiver and save it locally.
     * If the emoji reaction is not a fully-qualified emoji sequence, nothing is sent and `true` is returned
     * Performs "Legacy Reaction Mapping Steps" and sends an ack / dec message to some or all receivers instead if applicable.
     *
     * @param message       message to react to
     * @param emojiSequence emoji sequence of the reaction
     * @param receiver      receiver to send the reaction to
     * @param markAsRead    true if the message should be marked as read
     * @return false if and only if sending failed for compatibility reasons
     * true if the reaction has been sent, or the emojiSequence is not a fully-qualified emoji sequence
     */
    @WorkerThread
    boolean sendEmojiReaction(@NonNull MessageModel message, @NonNull String emojiSequence, @NonNull MessageReceiver receiver, boolean markAsRead) throws ThreemaException;

    /**
     * Delete a message's content and any related data (e.g. edit history, emoji reactions)
     *
     * @param message original message to delete
     */
    void deleteMessageContentsAndRelatedData(@NonNull MessageModel message, Instant deletedAt);

    String getCorrelationId();

    @AnyThread
    void sendMediaAsync(@NonNull List<MediaItem> mediaItems, @NonNull List<MessageReceiver> messageReceivers);

    @AnyThread
    void sendMediaAsync(@NonNull List<MediaItem> mediaItems, @NonNull List<MessageReceiver> messageReceivers, @Nullable MessageServiceImpl.SendResultListener sendResultListener);

    @AnyThread
    void sendMediaSingleThread(
        @NonNull List<MediaItem> mediaItems,
        @NonNull List<MessageReceiver> messageReceivers
    );

    @WorkerThread
    MessageModel sendMedia(@NonNull List<MediaItem> mediaItems, @NonNull List<MessageReceiver> messageReceivers, @Nullable MessageServiceImpl.SendResultListener sendResultListener);

    /**
     * Resend the message. Note that this is always triggered by a user interaction and therefore
     * creates a new task.
     *
     * @param messageModel      the message model of the failed message
     * @param receiver          the receiver of the message
     * @param completionHandler the completion handler that is triggered on completion
     */
    void resendMessage(
        @NonNull MessageModel messageModel,
        @NonNull MessageReceiver<MessageModel> receiver,
        @Nullable CompletionHandler completionHandler,
        @NonNull Collection<String> recipientIdentities,
        @NonNull MessageId messageId,
        @NonNull TriggerSource triggerSource
    ) throws Exception;

    MessageModel sendPollMessage(
        @NonNull PollModel pollModel,
        @NonNull MessageId messageId,
        @NonNull TriggerSource triggerSource
    ) throws MessageTooLongException;

    /**
     * Update message state of an outgoing message. Note that the state is only changed if it is a
     * legal transition. E.g. a message's state won't be changed from read to delivered. See
     * {@link ch.threema.app.utils.MessageUtil#canChangeToState(MessageState, MessageState, boolean)}
     * for possible state transitions.
     * <p>
     * The corresponding timestamps are changed in any case. E.g. the delivered at timestamp will be
     * saved even if the message has already been marked as read.
     * <p>
     * Do not use this method for reactions: Use
     * {@link #addMessageReaction(MessageModel, MessageState, String, Instant)} instead.
     *
     * @param messageModel the message model that should be updated
     * @param state        the mew state
     * @param date         the date of the state change
     */
    void updateOutgoingMessageState(
        @NonNull final MessageModel messageModel,
        @NonNull MessageState state,
        @NonNull Instant date
    );

    /**
     * Add a reaction to a contact or group message.
     *
     * @param messageModel the message model that should be updated
     * @param state        the reaction (as state, but only ACK and DEC allowed)
     * @param fromIdentity the identity that reacted to the message
     * @param date         the date of the state change
     */
    void addMessageReaction(
        @NonNull MessageModel messageModel,
        @NonNull MessageState state,
        @NonNull String fromIdentity,
        @NonNull Instant date
    );

    boolean markAsRead(MessageModel message, boolean silent);

    @WorkerThread
    boolean markAsConsumed(MessageModel message) throws ThreemaException;

    void remove(MessageModel messageModel);

    /**
     * if silent is true, no event will be fired on delete
     */
    void remove(MessageModel messageModel, boolean silent);

    /**
     * Delete a message's content and send a delete message to a receiver. Any edit history entries
     * belonging to this message will also be deleted.
     */
    void sendDeleteMessage(@NonNull MessageModel messageModel, @NonNull MessageReceiver receiver) throws Exception;

    /**
     * Process an incoming contact message. Note that this method must not be used for voip and poll
     * vote messages.
     *
     * @param message       the received contact message
     * @param triggerSource the trigger source
     * @return true if processing the message was successful, false if the message should be discarded
     * @throws Exception if processing the message failed
     */
    boolean processIncomingContactMessage(AbstractMessage message, @NonNull TriggerSource triggerSource) throws Exception;

    /**
     * Process an incoming group message. Note that this method must not be used for group control
     * messages. Additionally, the common group receive steps must be executed before calling this
     * method.
     *
     * @param message       the received group message
     * @param triggerSource the trigger source of the incoming message
     * @return true if processing the message was successful, false if the message should be discarded
     * @throws Exception if processing the message failed
     */
    boolean processIncomingGroupMessage(
        @NonNull AbstractGroupMessage message,
        @NonNull TriggerSource triggerSource
    ) throws Exception;

    @WorkerThread
    @NonNull
    List<MessageModel> getMessagesForReceiver(@NonNull MessageReceiver receiver, MessageFilter messageFilter, boolean appendUnreadMessage);

    @WorkerThread
    @NonNull
    List<MessageModel> getMessagesForReceiver(@NonNull MessageReceiver receiver, MessageFilter messageFilter);

    @WorkerThread
    List<MessageModel> getMessagesForReceiver(@NonNull MessageReceiver receiver);

    List<MessageModel> getMessageForPoll(PollModel pollModel);

    @Nullable
    ContactMessageModel getContactMessageModel(final Integer id);

    @Nullable
    ContactMessageModel getContactMessageModel(String uid);

    @Nullable
    GroupMessageModel getGroupMessageModel(final Integer id);

    @Nullable
    GroupMessageModel getGroupMessageModel(String uid);

    @Nullable
    DistributionListMessageModel getDistributionListMessageModel(long id);

    @Nullable
    DistributionListMessageModel getDistributionListMessageModel(@NonNull MessageId messageId, long distributionListId);

    /**
     * Get the contact message model by message id and identity.
     */
    @Nullable
    ContactMessageModel getContactMessageModel(
        @NonNull final MessageId messageId,
        @NonNull final String identity
    );

    /**
     * Returns {@code true} if any of the given messages exist locally.
     */
    boolean anyExists(@NonNull Set<MessageIdentifier> messageIdentifiers);

    /**
     * Get the group message model by message id, creator identity, and group id.
     */
    @Nullable
    GroupMessageModel getGroupMessageModel(
        @NonNull MessageId messageId,
        @NonNull String creatorIdentity,
        @NonNull GroupId groupId
    );

    MessageString getMessageString(MessageModel messageModel, int maxLength);

    MessageString getMessageString(MessageModel messageModel, int maxLength, boolean withPrefix);

    boolean downloadThumbnailIfPresent(@NonNull FileData fileData, @NonNull MessageModel messageModel) throws Exception;

    boolean shouldAutoDownload(@NonNull MessageModel messageModel);

    @WorkerThread
    boolean downloadMediaMessage(MessageModel mediaMessageModel, ProgressListener progressListener) throws Exception;

    boolean cancelMessageDownload(MessageModel messageModel);

    void cancelMessageUpload(MessageModel messageModel);

    MessageModel savePollCreateMessage(
        @NonNull MessageReceiver<?> receiver,
        @NonNull MessageId messageId,
        @NonNull PollSetupInterface message,
        @Nullable MessageModel messageModel,
        int messageFlags,
        @Nullable ForwardSecurityMode forwardSecurityMode,
        @NonNull TriggerSource triggerSource
    ) throws ThreemaException, BadMessageException;

    /**
     * Get all messages in any chat that match the specified criteria - excluding distribution lists
     *
     * @param queryString   Substring to match or null to match all messages
     * @param filterFlags   @MessageFilterFlags for this query
     * @param sortAscending Date sort order of results. true = oldest messages first, false = newest messages first
     * @return A list of matching message models
     */
    @NonNull
    List<MessageModel> getMessagesForText(@Nullable String queryString, @MessageService.MessageFilterFlags int filterFlags, boolean sortAscending);


    /**
     * Remove the "star" display tag from all messages
     *
     * @return number of affected messages
     */
    @WorkerThread
    int unstarAllMessages();

    @WorkerThread
    long countStarredMessages() throws SQLiteException;

    void removeAll() throws SQLException, IOException, ThreemaException;

    void save(@Nullable MessageModel messageModel);

    void markConversationAsRead(
        MessageReceiver messageReceiver,
        @NonNull ConversationService conversationService,
        @NonNull NotificationService notificationService
    );

    /**
     * count all message records (normal, group and distribution lists)
     */
    long getTotalMessageCount();

    boolean shareMediaMessages(Context context, ArrayList<MessageModel> models, ArrayList<Uri> shareFileUris, String caption);

    boolean viewMediaMessage(Context context, MessageModel model, Uri uri);

    boolean shareTextMessage(Context context, MessageModel model);

    @Nullable
    MessageModel getMessageModelFromId(int id, @Nullable String type);

    @Nullable
    MessageModel getMessageModelByApiMessageIdAndReceiver(@Nullable String id, @NonNull MessageReceiver messageReceiver);

    void cancelVideoTranscoding(MessageModel messageModel);

    /**
     * Create a message receiver for the specified message model
     *
     * @param messageModel MessageModel to create a receiver for
     * @throws ThreemaException in case no MessageReceiver could be created or the MessageModel is none of the three possible message types
     */
    @NonNull
    MessageReceiver getMessageReceiver(MessageModel messageModel) throws ThreemaException;
}
