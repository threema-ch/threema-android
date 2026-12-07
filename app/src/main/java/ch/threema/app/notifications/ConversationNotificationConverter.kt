package ch.threema.app.notifications

import ch.threema.app.preference.service.PreferenceService
import ch.threema.app.services.ContactService
import ch.threema.app.services.GroupService
import ch.threema.app.services.notification.ConversationMessageNotification
import ch.threema.app.services.notification.ConversationReactionNotification
import ch.threema.app.usecases.groups.GetGroupDisplayNameUseCase
import ch.threema.app.utils.ConversationNotificationUtil
import ch.threema.data.IdentityProvider
import ch.threema.data.repositories.ContactModelRepository
import ch.threema.data.repositories.EmojiReactionsRepository
import ch.threema.data.repositories.GroupModelRepository
import ch.threema.storage.models.ContactMessageModel
import ch.threema.storage.models.DistributionListMessageModel
import ch.threema.storage.models.GroupMessageModel
import ch.threema.storage.models.MessageModel
import org.koin.core.component.KoinComponent

// TODO(ANDR-4691): This class needs refactoring
class ConversationNotificationConverter(
    private val preferenceService: PreferenceService,
    private val identityProvider: IdentityProvider,
    private val contactModelRepository: ContactModelRepository,
    private val groupModelRepository: GroupModelRepository,
    private val contactService: ContactService,
    private val groupService: GroupService,
    private val getGroupDisplayNameUseCase: GetGroupDisplayNameUseCase,
    private val emojiReactionsRepository: EmojiReactionsRepository,
) : KoinComponent {

    fun convertMessageNotification(message: MessageModel): ConversationMessageNotification? =
        ConversationNotificationUtil.convertMessageNotification(
            /* messageModel = */
            message,
            /* contactModelRepository = */
            contactModelRepository,
            /* groupModelRepository = */
            groupModelRepository,
            /* contactService = */
            contactService,
            /* groupService = */
            groupService,
            /* contactNameFormat = */
            preferenceService.getContactNameFormat(),
            /* getGroupDisplayNameUseCase = */
            getGroupDisplayNameUseCase,
        )

    fun convertReactionNotification(targetMessage: MessageModel): ConversationReactionNotification? =
        when (targetMessage) {
            is ContactMessageModel -> ConversationNotificationUtil.createContactReactionNotification(
                /* targetMessage = */
                targetMessage,
                /* emojiReactionsRepository = */
                emojiReactionsRepository,
                /* contactModelRepository = */
                contactModelRepository,
                /* contactService = */
                contactService,
                /* contactNameFormat = */
                preferenceService.getContactNameFormat(),
                /* identityProvider = */
                identityProvider,
            )
            is GroupMessageModel -> ConversationNotificationUtil.createGroupReactionNotification(
                /* targetMessage = */
                targetMessage,
                /* emojiReactionsRepository = */
                emojiReactionsRepository,
                /* groupModelRepository = */
                groupModelRepository,
                /* getGroupDisplayNameUseCase = */
                getGroupDisplayNameUseCase,
                /* contactNameFormat = */
                preferenceService.getContactNameFormat(),
                /* groupService = */
                groupService,
                /* identityProvider = */
                identityProvider,
            )
            is DistributionListMessageModel -> null
        }
}
