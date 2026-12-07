package ch.threema.app.services.notification

import android.annotation.TargetApi
import android.net.Uri
import android.os.Build
import ch.threema.data.datatypes.ConversationId
import ch.threema.data.datatypes.LocalGroupId
import ch.threema.data.models.ContactModel
import ch.threema.data.models.ContactModelData
import ch.threema.domain.types.MessageUid
import ch.threema.storage.models.MessageModel
import ch.threema.storage.models.group.GroupModelOld

interface NotificationService {
    interface FetchCacheUri {
        fun fetch(): Uri?
    }

    @TargetApi(Build.VERSION_CODES.O)
    fun recreateNotificationChannels()

    /**
     * Set the currently visible conversation (there can only be one at any given time).
     * No notifications will be created for messages for this conversation.
     */
    fun setVisibleConversation(conversationId: ConversationId?)

    fun showGroupCallNotification(group: GroupModelOld, contactModelData: ContactModelData)

    fun showConversationNotification(messageNotification: ConversationMessageNotification, updateExisting: Boolean)

    fun showServerMessageNotification()

    /**
     * Show a notification that a message could not be sent. Note that this is should not be used
     * for messages that were rejected because of forward security.
     *
     * @param failedMessages the failed message models
     */
    fun showUnsentMessageNotification(failedMessages: List<MessageModel>)

    /**
     * Shows a notification that the safe backup has failed for the provided number of days. Note
     * that this method should only be called if safe backups are enabled and the number of days
     * that the backup has failed is at least one. Otherwise, the notification may not make sense.
     *
     * @param fullDaysSinceLastBackup the number of days on which a safe backup failed
     */
    fun showSafeBackupFailed(fullDaysSinceLastBackup: Int)

    /**
     * Cancels *all* message- and reaction-notifications of the given [conversationId].
     */
    fun cancelAllConversationNotifications(conversationId: ConversationId)

    /**
     * Cancels *all* message- and reaction-notifications of the given [conversationIds].
     */
    fun cancelAllConversationNotifications(conversationIds: Set<ConversationId>)

    /**
     * Cancels *all* message-notifications of the given [conversationId].
     */
    fun cancelConversationMessageNotifications(conversationId: ConversationId)

    fun showNewSyncedContactsNotification(contactModels: Set<ContactModel>)

    fun showWebclientResumeFailed(message: String)

    fun showEmojiReactionNotification(reactionNotification: ConversationReactionNotification)

    fun cancelEmojiReactionNotification(conversationId: ConversationId, messageUid: MessageUid)

    fun cancelGroupCallNotification(groupId: LocalGroupId)

    fun cancelConversationNotificationsOnLockApp()

    fun cancelServerMessageNotification()

    fun cancelAppLockedNewMessagesNotification()

    fun cancelSafeBackupFailed()

    fun cancelWorkSyncProgress()

    fun cancelRestartNotification()

    fun cancelRestoreCompletionNotification()

    fun cancelBackupCompletionNotification()

    fun onConversationNotificationDismissed()
}
