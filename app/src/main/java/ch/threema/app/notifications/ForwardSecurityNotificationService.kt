package ch.threema.app.notifications

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationManagerCompat
import ch.threema.android.buildNotification
import ch.threema.android.getPendingIntentForActivity
import ch.threema.app.R
import ch.threema.app.activities.ComposeMessageActivity
import ch.threema.app.messagereceiver.ContactMessageReceiver
import ch.threema.app.messagereceiver.GroupMessageReceiver
import ch.threema.app.messagereceiver.MessageReceiver
import ch.threema.app.preference.service.PreferenceService
import ch.threema.app.services.notification.BaseNotificationService
import ch.threema.base.utils.getThreemaLogger
import ch.threema.data.datatypes.ConversationCategory
import ch.threema.data.datatypes.ConversationId

private val logger = getThreemaLogger("ForwardSecurityNotificationService")

class ForwardSecurityNotificationService(
    appContext: Context,
    notificationManagerCompat: NotificationManagerCompat,
    private val preferenceService: PreferenceService,
) : BaseNotificationService(appContext, notificationManagerCompat) {

    /**
     * Show a forward security message rejected notification for the given receiver. Note that for
     * every receiver only one notification is shown. If a notification is already shown, this call
     * has no effect. The notification remains visible until the user cancels (or clicks) it.
     */
    @SuppressLint("MissingPermission")
    fun showForwardSecurityMessageRejectedNotification(messageReceiver: MessageReceiver<*>) {
        if (!hasNotificationPermission()) {
            logger.warn("Cannot show forward security notification due to missing permission")
            return
        }

        val conversationId = messageReceiver.conversationId
        val contentText = getNotificationContextText(messageReceiver)

        val notification = buildNotification(appContext, NotificationChannels.NOTIFICATION_CHANNEL_FORWARD_SECURITY) {
            setContentTitle(appContext.getString(R.string.forward_security_notification_rejected_title))
            setContentText(contentText)
            setSmallIcon(R.drawable.ic_key_off)
            setLocalOnly(true)
            setContentIntent(getIntent(conversationId))
            setAutoCancel(true)
            setOnlyAlertOnce(true)
            setOngoing(false)
        }

        val notificationId = getNotificationId(conversationId)
        logger.info("Displaying fs reject notification with id {}", notificationId)
        notify(notificationId, notification)
    }

    private fun getNotificationId(conversationId: ConversationId): Int =
        NotificationIDs.getNotificationIdForConversation(
            conversationId = conversationId,
            offset = NotificationIDs.Offset.FORWARD_SECURITY_NOTIFICATION,
        )

    private fun getIntent(conversationId: ConversationId): PendingIntent {
        val intent = ComposeMessageActivity.createIntent(
            context = appContext,
            conversationId = conversationId,
        )
        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        val requestCode = NotificationRequestCodes.getRequestCodeForConversationNotification(
            conversationId = conversationId,
            action = NotificationRequestCodes.ConversationNotificationAction.FORWARD_SECURITY,
        )
        return getPendingIntentForActivity(
            context = appContext,
            requestCode = requestCode,
            intent = intent,
            flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun getNotificationContextText(messageReceiver: MessageReceiver<*>): String = when (messageReceiver.conversationCategory) {
        ConversationCategory.DEFAULT -> {
            when (messageReceiver) {
                is ContactMessageReceiver -> appContext.getString(
                    R.string.forward_security_notification_rejected_text_contact,
                    messageReceiver.getDisplayName(preferenceService.getContactNameFormat()),
                )

                is GroupMessageReceiver -> appContext.getString(
                    R.string.forward_security_notification_rejected_text_group,
                    messageReceiver.getDisplayName(preferenceService.getContactNameFormat()),
                )

                // Note that messages in distribution lists are rejected in the corresponding 1:1
                // conversation and therefore handled via contact message receiver.
                else -> throw IllegalArgumentException("Cannot show notification for unexpected receiver type: " + messageReceiver.type)
            }
        }

        ConversationCategory.PROTECTED -> {
            // Do not include name in case of a protected contact. The intent remains the same, so clicking
            // the notification will still result in opening the correct conversation.
            appContext.getString(R.string.forward_security_notification_rejected_text_generic)
        }
    }
}
