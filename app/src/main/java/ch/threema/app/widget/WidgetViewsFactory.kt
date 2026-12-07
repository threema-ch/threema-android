package ch.threema.app.widget

import android.content.Context
import android.graphics.Bitmap
import android.os.Bundle
import android.widget.RemoteViews
import android.widget.RemoteViewsService.RemoteViewsFactory
import ch.threema.android.buildIntent
import ch.threema.app.AppConstants
import ch.threema.app.R
import ch.threema.app.preference.service.PreferenceService
import ch.threema.app.services.ContactService
import ch.threema.app.services.ConversationService
import ch.threema.app.services.DistributionListService
import ch.threema.app.services.GroupService
import ch.threema.app.services.LockAppService
import ch.threema.app.services.MessageService
import ch.threema.app.services.NotificationPreferenceService
import ch.threema.app.startup.AppStartupMonitor
import ch.threema.app.utils.LocaleUtil
import ch.threema.app.utils.MessageUtil
import ch.threema.base.utils.getThreemaLogger
import ch.threema.data.datatypes.ConversationCategory
import ch.threema.localcrypto.MasterKeyManager
import ch.threema.storage.models.ConversationModel
import java.time.Instant
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

private val logger = getThreemaLogger("WidgetViewsFactory")

class WidgetViewsFactory(private val context: Context) : RemoteViewsFactory, KoinComponent {

    private val appStartupMonitor: AppStartupMonitor by inject()
    private val conversationService: ConversationService by inject()
    private val preferenceService: PreferenceService by inject()
    private val lockAppService: LockAppService by inject()
    private val contactService: ContactService by inject()
    private val groupService: GroupService by inject()
    private val distributionListService: DistributionListService by inject()
    private val messageService: MessageService by inject()
    private val notificationPreferenceService: NotificationPreferenceService by inject()
    private val masterKeyManager: MasterKeyManager by inject()

    private var conversations: List<ConversationModel>? = null

    override fun onCreate() {}

    override fun onDataSetChanged() {
        logger.info("onDataSetChanged called")
        if (!appStartupMonitor.isReady()) {
            logger.warn("App not ready")
            return
        }

        try {
            if (masterKeyManager.isProtectedWithRemoteSecret() == true) {
                // While Remote Secret protection is active, the widget is fully disabled to avoid the risk of leaking chat content
                conversations = emptyList()
                return
            }

            conversations = conversationService.getAll(
                /* forceReloadFromDatabase = */
                false,
                /* filter = */
                object : ConversationService.Filter {
                    override fun onlyUnread() = true

                    override fun noHiddenConversations() = preferenceService.arePrivateChatsHidden()
                },
            )
            logger.info("Conversations updated")
        } catch (e: Exception) {
            logger.error("Failed to get conversations for widget", e)
            conversations = emptyList()
        }
    }

    override fun getCount(): Int {
        if (!appStartupMonitor.isReady()) {
            return 0
        }
        return try {
            if (!lockAppService.isLocked && notificationPreferenceService.isShowMessagePreview()) {
                conversations?.size ?: 0
            } else {
                0
            }
        } catch (e: Exception) {
            logger.error("Failed to get count for widget", e)
            0
        }
    }

    override fun getViewAt(position: Int): RemoteViews? {
        if (!appStartupMonitor.isReady()) {
            return null
        }
        val conversation = conversations?.getOrNull(position) ?: return null

        var sender: String
        var message: String? = null
        var date: Instant? = null
        var count: Long? = null
        var profilePicture: Bitmap? = null
        val extras = Bundle()

        if (!lockAppService.isLocked && notificationPreferenceService.isShowMessagePreview()) {
            sender = conversation.messageReceiver.getDisplayName(preferenceService.getContactNameFormat())

            profilePicture = when {
                conversation.isContactConversation -> {
                    contactService.getAvatar(conversation.contact?.identity, false)
                }
                conversation.isGroupConversation -> {
                    groupService.getAvatar(conversation.group, false)
                }
                conversation.isDistributionListConversation -> {
                    distributionListService.getAvatar(conversation.distributionList!!.id, false)
                }
                else -> null
            }

            extras.putParcelable(AppConstants.INTENT_DATA_CONVERSATION_ID, conversation.id)

            count = conversation.unreadCount

            if (conversation.conversationCategory == ConversationCategory.PROTECTED) {
                message = context.getString(R.string.private_chat_subject)
            } else {
                conversation.latestMessage?.let { latestMessage ->
                    message = messageService.getMessageString(latestMessage, 200).message
                    date = MessageUtil.getDisplayInstant(
                        /* postedAt = */
                        latestMessage.postedAt,
                        /* isOutbox = */
                        latestMessage.isOutbox,
                        /* modifiedAt = */
                        latestMessage.modifiedAt,
                    )
                }
            }
        } else {
            sender = context.getString(R.string.new_unprocessed_messages)
            message = context.getString(R.string.new_unprocessed_messages_description)
            conversation.latestMessage?.let { latestMessage ->
                date = MessageUtil.getDisplayInstant(
                    /* postedAt = */
                    latestMessage.postedAt,
                    /* isOutbox = */
                    latestMessage.isOutbox,
                    /* modifiedAt = */
                    latestMessage.modifiedAt,
                )
            }
        }

        return createItemView(
            sender = sender,
            message = message,
            date = date,
            count = count,
            profilePicture = profilePicture,
            extras = extras,
        )
    }

    private fun createItemView(
        sender: String,
        message: String?,
        date: Instant?,
        count: Long?,
        profilePicture: Bitmap?,
        extras: Bundle,
    ): RemoteViews =
        RemoteViews(context.packageName, R.layout.item_widget)
            .apply {
                setTextViewText(R.id.sender_text, sender)
                setTextViewText(R.id.message_text, message ?: "")
                setTextViewText(
                    R.id.msg_date,
                    if (date != null) {
                        LocaleUtil.formatTimeStampString(context, date, false)
                    } else {
                        ""
                    },
                )
                setTextViewText(R.id.message_count, count?.toString() ?: "")
                if (profilePicture != null) {
                    setImageViewBitmap(R.id.avatar, profilePicture)
                } else {
                    setImageViewResource(R.id.avatar, R.drawable.ic_contact)
                }
                setOnClickFillInIntent(R.id.item_layout, buildIntent { putExtras(extras) })
            }

    override fun getLoadingView() = null

    override fun getViewTypeCount() = 1

    override fun getItemId(position: Int) = position.toLong()

    override fun hasStableIds() = true

    override fun onDestroy() {}
}
