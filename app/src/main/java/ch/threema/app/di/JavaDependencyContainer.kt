package ch.threema.app.di

import ch.threema.app.drafts.DraftManager
import ch.threema.app.emojis.EmojiService
import ch.threema.app.multidevice.MultiDeviceManager
import ch.threema.app.preference.service.PreferenceService
import ch.threema.app.preference.service.SynchronizedSettingsService
import ch.threema.app.protocolsteps.ApplicationSetupSteps
import ch.threema.app.protocolsteps.ValidContactsLookupSteps
import ch.threema.app.qrcodes.QrCodeGenerator
import ch.threema.app.restrictions.AppRestrictions
import ch.threema.app.services.BlockedIdentitiesService
import ch.threema.app.services.ContactService
import ch.threema.app.services.ConversationService
import ch.threema.app.services.DeviceService
import ch.threema.app.services.DistributionListService
import ch.threema.app.services.ExcludedSyncIdentitiesService
import ch.threema.app.services.FileService
import ch.threema.app.services.GroupFlowDispatcher
import ch.threema.app.services.GroupService
import ch.threema.app.services.LifetimeService
import ch.threema.app.services.LocaleService
import ch.threema.app.services.LockAppService
import ch.threema.app.services.MessageService
import ch.threema.app.services.ProfilePictureRecipientsService
import ch.threema.app.services.RingtoneService
import ch.threema.app.services.SensorService
import ch.threema.app.services.UserService
import ch.threema.app.services.license.LicenseService
import ch.threema.app.services.notification.NotificationService
import ch.threema.app.services.poll.PollService
import ch.threema.app.tasks.TaskCreator
import ch.threema.app.threemasafe.ThreemaSafeMDMConfig
import ch.threema.app.threemasafe.ThreemaSafeService
import ch.threema.app.utils.QuoteUtil
import ch.threema.app.voip.groupcall.GroupCallManager
import ch.threema.app.voip.services.VoipStateService
import ch.threema.app.wallpapers.WallpaperService
import ch.threema.app.webclient.manager.WebClientServiceManager
import ch.threema.app.webclient.services.WebClientSessionService
import ch.threema.data.IdentityProvider
import ch.threema.data.repositories.ContactModelRepository
import ch.threema.data.repositories.GroupModelRepository
import ch.threema.domain.protocol.ServerAddressProvider
import ch.threema.domain.protocol.api.APIConnector
import ch.threema.domain.protocol.connection.ServerConnection
import ch.threema.domain.stores.DHSessionStoreProvider
import ch.threema.domain.taskmanager.TaskManager
import ch.threema.storage.factories.ContactModelFactory
import ch.threema.storage.factories.WebClientSessionModelFactory
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

/**
 * This container can be used in Java activities (and potentially other Java classes with a limited lifecycle), to facilitate dependency injection.
 * Should not be used in Kotlin, use Koin directly instead.
 */
@Deprecated("Use Koin directly instead")
class JavaDependencyContainer : KoinComponent {
    val apiConnector: APIConnector by inject()
    val applicationSetupSteps: ApplicationSetupSteps by inject()
    val appRestrictions: AppRestrictions by inject()
    val blockedIdentitiesService: BlockedIdentitiesService by inject()
    val contactModelFactory: ContactModelFactory by inject()
    val contactModelRepository: ContactModelRepository by inject()
    val contactService: ContactService by inject()
    val conversationService: ConversationService by inject()
    val deviceService: DeviceService by inject()
    val dhSessionStoreProvider: DHSessionStoreProvider by inject()
    val distributionListService: DistributionListService by inject()
    val draftManager: DraftManager by inject()
    val emojiService: EmojiService by inject()
    val excludedSyncIdentitiesService: ExcludedSyncIdentitiesService by inject()
    val fileService: FileService by inject()
    val groupCallManager: GroupCallManager by inject()
    val groupFlowDispatcher: GroupFlowDispatcher by inject()
    val groupModelRepository: GroupModelRepository by inject()
    val groupService: GroupService by inject()
    val identityProvider: IdentityProvider by inject()
    val licenseService: LicenseService<*> by inject()
    val lifetimeService: LifetimeService by inject()
    val localeService: LocaleService by inject()
    val lockAppService: LockAppService by inject()
    val messageService: MessageService by inject()
    val multiDeviceManager: MultiDeviceManager by inject()
    val notificationService: NotificationService by inject()
    val pollService: PollService by inject()
    val preferenceService: PreferenceService by inject()
    val profilePictureRecipientsService: ProfilePictureRecipientsService by inject()
    val qrCodeGenerator: QrCodeGenerator by inject()
    val quoteUtil: QuoteUtil by inject()
    val ringtoneService: RingtoneService by inject()
    val sensorService: SensorService by inject()
    val serverAddressProvider: ServerAddressProvider by inject()
    val serverConnection: ServerConnection by inject()
    val webClientSessionService: WebClientSessionService by inject()
    val synchronizedSettingsService: SynchronizedSettingsService by inject()
    val taskCreator: TaskCreator by inject()
    val taskManager: TaskManager by inject()
    val threemaSafeMDMConfig: ThreemaSafeMDMConfig by inject()
    val threemaSafeService: ThreemaSafeService by inject()
    val userService: UserService by inject()
    val validContactsLookupSteps: ValidContactsLookupSteps by inject()
    val voipStateService: VoipStateService by inject()
    val wallpaperService: WallpaperService by inject()
    val webClientServiceManager: WebClientServiceManager by inject()
    val webClientSessionModelFactory: WebClientSessionModelFactory by inject()
}
