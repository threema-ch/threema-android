package ch.threema.app.services.notification

import android.app.UiModeManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import androidx.annotation.StringRes
import androidx.annotation.WorkerThread
import androidx.core.app.RemoteInput
import androidx.core.content.getSystemService
import ch.threema.android.ToastDuration
import ch.threema.android.buildBroadcastReceiverIntent
import ch.threema.android.goAsync
import ch.threema.android.showToast
import ch.threema.app.AppConstants
import ch.threema.app.BuildConfig
import ch.threema.app.R
import ch.threema.app.emojis.EmojiUtil
import ch.threema.app.messagereceiver.MessageReceiver
import ch.threema.app.services.ConversationService
import ch.threema.app.services.LifetimeService
import ch.threema.app.services.MessageService
import ch.threema.app.services.withConnection
import ch.threema.app.startup.awaitAppReadyWithTimeout
import ch.threema.app.utils.IntentDataUtil
import ch.threema.base.utils.getThreemaLogger
import ch.threema.common.takeUnlessBlank
import ch.threema.data.datatypes.ConversationId
import ch.threema.storage.models.MessageModel
import ch.threema.storage.models.requireConversationId
import kotlin.time.Duration.Companion.seconds
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

private val logger = getThreemaLogger("NotificationActionReceiver")

class NotificationActionReceiver : BroadcastReceiver(), KoinComponent {
    private val messageService: MessageService by inject()
    private val lifetimeService: LifetimeService by inject()
    private val notificationService: NotificationService by inject()
    private val conversationService: ConversationService by inject()

    override fun onReceive(context: Context, intent: Intent) = goAsync {
        awaitAppReadyWithTimeout(5.seconds)
            ?: return@goAsync
        handleIntent(context, intent)
    }

    private fun handleIntent(context: Context, intent: Intent) {
        val messageReceiver = IntentDataUtil.getMessageReceiverFromIntent(context, intent)
        if (messageReceiver == null) {
            showToast(context, R.string.verify_failed)
            logger.error("Failed to handle notification action - no message receiver")
            return
        }

        val messageModel = IntentDataUtil.getMessageModelFromReceiver(intent, messageReceiver)
        when (val action = intent.action) {
            ACTION_REPLY -> if (reply(context, messageReceiver, intent)) {
                return
            }
            ACTION_MARK_AS_READ -> {
                markAsRead(messageReceiver)
                return
            }
            ACTION_ACK -> if (messageModel != null) {
                ack(context, messageReceiver, messageModel)
                return
            }
            ACTION_DEC -> if (messageModel != null) {
                dec(context, messageReceiver, messageModel)
                return
            }
            else -> logger.warn("Unknown action {}", action)
        }

        showToast(context, R.string.verify_failed)
        logger.error("Failed to handle notification action")
    }

    @WorkerThread
    private fun ack(
        context: Context,
        messageReceiver: MessageReceiver<*>,
        messageModel: MessageModel,
    ) {
        sendEmojiReaction(
            context = context,
            messageReceiver = messageReceiver,
            messageModel = messageModel,
            emojiSequence = EmojiUtil.THUMBS_UP_SEQUENCE,
            toastMessage = R.string.message_acknowledged,
        )
    }

    @WorkerThread
    private fun dec(
        context: Context,
        messageReceiver: MessageReceiver<*>,
        messageModel: MessageModel,
    ) {
        sendEmojiReaction(
            context = context,
            messageReceiver = messageReceiver,
            messageModel = messageModel,
            emojiSequence = EmojiUtil.THUMBS_DOWN_SEQUENCE,
            toastMessage = R.string.message_declined,
        )
    }

    private fun sendEmojiReaction(
        context: Context,
        messageReceiver: MessageReceiver<*>,
        messageModel: MessageModel,
        emojiSequence: String,
        @StringRes toastMessage: Int,
    ) {
        lifetimeService.withConnection(TAG, linger = NOTIFICATION_ACTION_CONNECTION_LINGER) {
            try {
                messageService.markConversationAsRead(messageReceiver, conversationService, notificationService)
                messageService.sendEmojiReaction(
                    messageModel,
                    emojiSequence,
                    messageReceiver,
                    false,
                )
                notificationService.cancelAllConversationNotifications(messageModel.requireConversationId())
                showToast(context, toastMessage)
            } catch (e: Exception) {
                logger.error("Failed to send emoji reaction", e)
            }
        }
    }

    private fun reply(context: Context, messageReceiver: MessageReceiver<*>, intent: Intent): Boolean {
        val message = RemoteInput.getResultsFromIntent(intent)
            ?.getCharSequence(AppConstants.EXTRA_VOICE_REPLY)
            ?.toString()
            ?.takeUnlessBlank()
            ?: return false

        lifetimeService.withConnection(TAG, linger = NOTIFICATION_ACTION_CONNECTION_LINGER) {
            try {
                messageService.sendText(message, messageReceiver)
                messageService.markConversationAsRead(messageReceiver, conversationService, notificationService)
                notificationService.cancelAllConversationNotifications(messageReceiver.getConversationId())

                showToast(context, R.string.message_sent)
                return true
            } catch (e: Exception) {
                logger.error("Failed to send message", e)
            }
        }
        return false
    }

    private fun markAsRead(messageReceiver: MessageReceiver<*>) {
        lifetimeService.withConnection(TAG, linger = NOTIFICATION_ACTION_CONNECTION_LINGER) {
            messageService.markConversationAsRead(messageReceiver, conversationService, notificationService)
        }
        notificationService.cancelAllConversationNotifications(messageReceiver.getConversationId())
    }

    private fun showToast(context: Context, @StringRes stringRes: Int) {
        val uiModeManager = context.getSystemService<UiModeManager>()
        if (uiModeManager?.currentModeType == Configuration.UI_MODE_TYPE_CAR) {
            logger.info("Toast suppressed due to car connection: {}", context.getString(stringRes))
        } else {
            context.showToast(stringRes, ToastDuration.LONG)
        }
    }

    companion object {
        private const val ACTION_REPLY = BuildConfig.APPLICATION_ID + ".REPLY"
        private const val ACTION_MARK_AS_READ = BuildConfig.APPLICATION_ID + ".MARK_AS_READ"
        private const val ACTION_ACK = BuildConfig.APPLICATION_ID + ".ACK"
        private const val ACTION_DEC = BuildConfig.APPLICATION_ID + ".DEC"

        fun createReplyIntent(context: Context, conversationId: ConversationId): Intent =
            buildBroadcastReceiverIntent<NotificationActionReceiver>(context) {
                action = ACTION_REPLY
                IntentDataUtil.addConversationIdToIntent(this, conversationId)
            }

        fun createMarkAsReadIntent(context: Context, conversationId: ConversationId): Intent =
            buildBroadcastReceiverIntent<NotificationActionReceiver>(context) {
                action = ACTION_MARK_AS_READ
                IntentDataUtil.addConversationIdToIntent(this, conversationId)
            }

        fun createAckIntent(context: Context, conversationId: ConversationId, messageId: Int): Intent =
            buildBroadcastReceiverIntent<NotificationActionReceiver>(context) {
                action = ACTION_ACK
                IntentDataUtil.addConversationIdToIntent(this, conversationId)
                putExtra(AppConstants.INTENT_DATA_MESSAGE_ID, messageId)
            }

        fun createDecIntent(context: Context, conversationId: ConversationId, messageId: Int): Intent =
            buildBroadcastReceiverIntent<NotificationActionReceiver>(context) {
                action = ACTION_DEC
                IntentDataUtil.addConversationIdToIntent(this, conversationId)
                putExtra(AppConstants.INTENT_DATA_MESSAGE_ID, messageId)
            }

        private const val TAG = "notificationAction"
        private val NOTIFICATION_ACTION_CONNECTION_LINGER = 5.seconds
    }
}
