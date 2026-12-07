package ch.threema.app.di.modules

import android.content.Context
import android.media.AudioManager
import android.os.PowerManager
import androidx.core.app.NotificationManagerCompat
import ch.threema.app.BuildFlavor
import ch.threema.app.GlobalAppState
import ch.threema.app.connection.CspD2mDualConnectionSupplier
import ch.threema.app.connection.LoggedInConnectionRequester
import ch.threema.app.connection.ServerConnectionManager
import ch.threema.app.di.MasterKeyLockStateChangeHandler
import ch.threema.app.di.Qualifiers
import ch.threema.app.di.ServiceManagerProvider
import ch.threema.app.di.sessionAware
import ch.threema.app.emojis.EmojiService
import ch.threema.app.emojis.RecentEmojiStore
import ch.threema.app.emojis.search.EmojiSearchIndex
import ch.threema.app.eventbus.GlobalEventBuses
import ch.threema.app.eventbus.GlobalEventBusesImpl
import ch.threema.app.eventbus.GlobalEventFlows
import ch.threema.app.files.AppDirectoryProvider
import ch.threema.app.monitors.MonitorController
import ch.threema.app.monitors.MonitorProvider
import ch.threema.app.multidevice.MultiDeviceManager
import ch.threema.app.multidevice.MultiDeviceManagerImpl
import ch.threema.app.notifications.CallNotificationManager
import ch.threema.app.preference.service.PreferenceService
import ch.threema.app.preference.service.PreferenceServiceImpl
import ch.threema.app.preference.service.SynchronizedSettingsService
import ch.threema.app.preference.service.SynchronizedSettingsServiceImpl
import ch.threema.app.processors.IncomingMessageProcessorImpl
import ch.threema.app.protocolsteps.ValidContactsLookupSteps
import ch.threema.app.restrictions.AppRestrictions
import ch.threema.app.services.ActivityService
import ch.threema.app.services.ApiService
import ch.threema.app.services.ApiServiceImpl
import ch.threema.app.services.BlockedIdentitiesService
import ch.threema.app.services.BlockedIdentitiesServiceImpl
import ch.threema.app.services.CacheService
import ch.threema.app.services.ContactService
import ch.threema.app.services.ContactServiceImpl
import ch.threema.app.services.ConversationService
import ch.threema.app.services.ConversationServiceImpl
import ch.threema.app.services.ConversationTagService
import ch.threema.app.services.ConversationTagServiceImpl
import ch.threema.app.services.DeviceService
import ch.threema.app.services.DistributionListService
import ch.threema.app.services.DistributionListServiceImpl
import ch.threema.app.services.DownloadService
import ch.threema.app.services.DownloadServiceImpl
import ch.threema.app.services.ExcludedSyncIdentitiesService
import ch.threema.app.services.ExcludedSyncIdentitiesServiceImpl
import ch.threema.app.services.FileService
import ch.threema.app.services.FileServiceImpl
import ch.threema.app.services.GroupFlowDispatcher
import ch.threema.app.services.GroupService
import ch.threema.app.services.GroupServiceImpl
import ch.threema.app.services.LifetimeService
import ch.threema.app.services.LifetimeServiceImpl
import ch.threema.app.services.LocaleService
import ch.threema.app.services.LocaleServiceImpl
import ch.threema.app.services.LockAppAlarmScheduler
import ch.threema.app.services.LockAppService
import ch.threema.app.services.LockAppServiceImpl
import ch.threema.app.services.LockAppTimer
import ch.threema.app.services.MessageService
import ch.threema.app.services.MessageServiceImpl
import ch.threema.app.services.NotificationPreferenceService
import ch.threema.app.services.NotificationPreferenceServiceImpl
import ch.threema.app.services.ProfilePictureRecipientsService
import ch.threema.app.services.ProfilePictureRecipientsServiceImpl
import ch.threema.app.services.RingtoneService
import ch.threema.app.services.RingtoneServiceImpl
import ch.threema.app.services.SensorService
import ch.threema.app.services.SensorServiceImpl
import ch.threema.app.services.UserService
import ch.threema.app.services.UserServiceImpl
import ch.threema.app.services.avatarcache.AvatarCacheService
import ch.threema.app.services.avatarcache.AvatarCacheServiceImpl
import ch.threema.app.services.license.LicenseService
import ch.threema.app.services.license.LicenseServiceNoOp
import ch.threema.app.services.license.LicenseServiceSerial
import ch.threema.app.services.license.LicenseServiceUser
import ch.threema.app.services.messageplayer.MessageFileDecryptionHelper
import ch.threema.app.services.messageplayer.MessagePlayerService
import ch.threema.app.services.messageplayer.MessagePlayerServiceImpl
import ch.threema.app.services.notification.BadgeUpdater
import ch.threema.app.services.notification.NotificationService
import ch.threema.app.services.notification.NotificationServiceImpl
import ch.threema.app.services.notification.PassphraseNotificationService
import ch.threema.app.services.poll.PollService
import ch.threema.app.services.poll.PollServiceImpl
import ch.threema.app.startup.AppStartupMonitor
import ch.threema.app.startup.AppStartupMonitorImpl
import ch.threema.app.stores.DatabaseContactStore
import ch.threema.app.stores.EncryptedPreferenceStore
import ch.threema.app.stores.EncryptedPreferenceStoreImpl
import ch.threema.app.stores.IdentityProviderImpl
import ch.threema.app.stores.IdentityStoreImpl
import ch.threema.app.stores.MutableIdentityProvider
import ch.threema.app.stores.PreferenceStore
import ch.threema.app.stores.PreferenceStoreImpl
import ch.threema.app.tasks.TaskCreator
import ch.threema.app.tasks.archive.TaskArchiverImpl
import ch.threema.app.tasks.archive.recovery.TaskRecoveryManagerImpl
import ch.threema.app.tasks.getDebugString
import ch.threema.app.threemasafe.ThreemaSafeBackupCreator
import ch.threema.app.threemasafe.ThreemaSafeService
import ch.threema.app.threemasafe.ThreemaSafeServiceImpl
import ch.threema.app.typingindicator.TypingIndicatorManager
import ch.threema.app.usecases.conversation.GetConversationCategoryUseCase
import ch.threema.app.utils.AppVersionProvider.appVersion
import ch.threema.app.utils.ConnectionIndicatorUtil
import ch.threema.app.utils.DeviceCookieManagerImpl
import ch.threema.app.utils.DeviceIdProvider
import ch.threema.app.utils.DoNotDisturbUtil
import ch.threema.app.utils.ForwardSecurityStatusSender
import ch.threema.app.utils.StateBitmapUtil
import ch.threema.app.voip.groupcall.GroupCallManager
import ch.threema.app.voip.groupcall.GroupCallManagerImpl
import ch.threema.app.voip.groupcall.sfu.SfuConnection
import ch.threema.app.voip.groupcall.sfu.SfuConnectionImpl
import ch.threema.app.voip.services.VoipStateService
import ch.threema.app.voip.util.VoipMessageSender
import ch.threema.app.wallpapers.WallpaperService
import ch.threema.app.wallpapers.WallpaperServiceImpl
import ch.threema.app.webclient.services.SessionWakeUpService
import ch.threema.app.webclient.services.SessionWakeUpServiceImpl
import ch.threema.app.work.LegacyWorkPropertiesUpdater
import ch.threema.base.HAS_DEV_FEATURES
import ch.threema.base.crypto.NonceFactory
import ch.threema.base.crypto.SymmetricEncryptionService
import ch.threema.common.DispatcherProvider
import ch.threema.data.IdentityProvider
import ch.threema.data.repositories.ContactModelRepository
import ch.threema.data.repositories.EditHistoryRepository
import ch.threema.data.repositories.EmojiReactionsRepository
import ch.threema.data.repositories.GroupModelRepository
import ch.threema.data.repositories.ServerMessageModelRepository
import ch.threema.domain.protocol.ChallengeResponseHelper
import ch.threema.domain.protocol.ServerAddressProvider
import ch.threema.domain.protocol.Version
import ch.threema.domain.protocol.api.APIAuthenticator
import ch.threema.domain.protocol.api.APIConnector
import ch.threema.domain.protocol.connection.ConvertibleServerConnection
import ch.threema.domain.protocol.connection.ServerConnection
import ch.threema.domain.protocol.connection.csp.DeviceCookieManager
import ch.threema.domain.protocol.csp.fs.ForwardSecurityMessageProcessor
import ch.threema.domain.stores.ContactStore
import ch.threema.domain.stores.DHSessionStoreProvider
import ch.threema.domain.stores.IdentityStore
import ch.threema.domain.stores.OnPremApiAuthTokenStore
import ch.threema.domain.taskmanager.TaskManager
import ch.threema.domain.taskmanager.TaskManagerConfiguration
import ch.threema.domain.taskmanager.TaskManagerProvider
import ch.threema.localcrypto.MasterKeyManager
import ch.threema.localcrypto.MasterKeyProvider
import ch.threema.storage.DatabaseProvider
import ch.threema.storage.factories.ContactMessageModelFactory
import ch.threema.storage.factories.ContactModelFactory
import ch.threema.storage.factories.DistributionListMemberModelFactory
import ch.threema.storage.factories.DistributionListMessageModelFactory
import ch.threema.storage.factories.DistributionListModelFactory
import ch.threema.storage.factories.GroupCallModelFactory
import ch.threema.storage.factories.GroupMemberModelFactory
import ch.threema.storage.factories.GroupMessageModelFactory
import ch.threema.storage.factories.GroupModelFactory
import ch.threema.storage.factories.GroupPollModelFactory
import ch.threema.storage.factories.IdentityPollModelFactory
import ch.threema.storage.factories.IncomingGroupSyncRequestLogModelFactory
import ch.threema.storage.factories.OutgoingGroupSyncRequestLogModelFactory
import ch.threema.storage.factories.PollChoiceModelFactory
import ch.threema.storage.factories.PollModelFactory
import ch.threema.storage.factories.PollVoteModelFactory
import ch.threema.storage.factories.RejectedGroupMessageFactory
import java.util.Locale
import java.util.function.Supplier
import kotlin.time.TimeSource
import okhttp3.OkHttpClient
import org.koin.dsl.bind
import org.koin.dsl.module
import org.koin.plugin.module.dsl.single

/**
 * Provides access to all the singleton components, i.e., the ones that exist throughout the app's entire lifecycle.
 * These components may hold global state and as such it is important that they are treated as singletons.
 */
val singletonsModule = module {
    single<AppStartupMonitorImpl>() bind AppStartupMonitor::class

    single<MasterKeyLockStateChangeHandler>()

    single<PreferenceStore> {
        PreferenceStoreImpl(
            sharedPreferences = get(),
            commit = false,
        )
    }
    single<EncryptedPreferenceStore> {
        EncryptedPreferenceStoreImpl(
            directory = get<AppDirectoryProvider>().appDataDirectory,
            masterKeyProvider = get(),
            dispatcherProvider = get(),
        )
    }
    single<ActivityService>()
    single<AvatarCacheService> {
        sessionAware(
            AvatarCacheServiceImpl(get()),
        )
    }
    single { LocaleServiceImpl(get()) } bind LocaleService::class
    single { ConversationTagServiceImpl(get()) } bind ConversationTagService::class
    single<FileServiceImpl>() bind FileService::class
    single<PassphraseNotificationService> {
        sessionAware(
            PassphraseNotificationService(
                appContext = get(),
                notificationManagerCompat = get(),
                notificationPreferenceService = get(),
            ),
        )
    }
    single<IdentityProviderImpl>() bind IdentityProvider::class
    factory<MutableIdentityProvider> { get<IdentityProviderImpl>() }
    single<LockAppService> {
        LockAppServiceImpl(
            lockAppTimer = LockAppTimer(
                preferencesService = get(),
                timeSource = get(),
                lockAppAlarmScheduler = LockAppAlarmScheduler(
                    appContext = get(),
                ),
            ),
            preferencesService = get(),
            identityProvider = get(),
        )
    }
    single<NotificationService> {
        sessionAware(
            NotificationServiceImpl(
                appContext = get(),
                notificationManagerCompat = get(),
                getConversationCategoryUseCase = get(),
                lockAppService = get(),
                notificationPreferenceService = get(),
                contactModelRepository = get(),
                ringtoneService = get(),
                preferenceService = get(),
                identityProvider = get(),
                badgeUpdater = get(),
                doNotDisturbUtil = get(),
                timeProvider = get(),
                widgetUpdater = get(),
                contactService = get(),
                groupService = get(),
            ),
        )
    }
    single<UserService> {
        sessionAware(
            UserServiceImpl(
                get<Context>(),
                get<PreferenceStore>(),
                get<LocaleService>(),
                get<APIConnector>(),
                get<ApiService>(),
                get<FileService>(),
                get<IdentityStore>(),
                get<PreferenceService>(),
                get<SynchronizedSettingsService>(),
                get<TaskManager>(),
                get<TaskCreator>(),
                get<MultiDeviceManager>(),
                get<DeviceIdProvider>(),
                get<GlobalEventBuses>(),
                get<LegacyWorkPropertiesUpdater>(),
            ),
        )
    }
    single<ContactService> {
        sessionAware(
            ContactServiceImpl(
                get<Context>(),
                get<DatabaseContactStore>(),
                get<AvatarCacheService>(),
                get<ContactModelFactory>(),
                get<ContactMessageModelFactory>(),
                get<TaskManager>(),
                get<DatabaseProvider>(),
                get<UserService>(),
                get<IdentityStore>(),
                get<PreferenceService>(),
                get<SynchronizedSettingsService>(),
                get<BlockedIdentitiesService>(),
                get<ProfilePictureRecipientsService>(),
                get<FileService>(),
                get<CacheService>(),
                get<APIConnector>(),
                get<ContactModelRepository>(),
                get<TaskCreator>(),
                get<MultiDeviceManager>(),
                get<GlobalEventBuses>(),
            ),
        )
    }
    single<GroupService> {
        sessionAware(
            GroupServiceImpl(
                get<Context>(),
                get<CacheService>(),
                get<UserService>(),
                get<ContactService>(),
                get<GroupModelFactory>(),
                get<GroupMessageModelFactory>(),
                get<GroupMemberModelFactory>(),
                get<OutgoingGroupSyncRequestLogModelFactory>(),
                get<IncomingGroupSyncRequestLogModelFactory>(),
                get<RejectedGroupMessageFactory>(),
                get<AvatarCacheService>(),
                get<FileService>(),
                get<WallpaperService>(),
                get<RingtoneService>(),
                get<ConversationTagService>(),
                get<PreferenceService>(),
                get<ContactModelRepository>(),
                get<GroupModelRepository>(),
                get<GlobalEventBuses>(),
                get<TaskManager>(),
                get<MultiDeviceManager>(),
            ),
        )
    }
    single<DistributionListService> {
        DistributionListServiceImpl(
            get<Context>(),
            get<AvatarCacheService>(),
            get<DistributionListMessageModelFactory>(),
            get<DistributionListModelFactory>(),
            get<DistributionListMemberModelFactory>(),
            get<ContactService>(),
            get<ConversationTagService>(),
            get<PreferenceService>(),
            get<GlobalEventBuses>(),
        )
    }
    single<MessageService> {
        sessionAware(
            MessageServiceImpl(
                get<Context>(),
                get<CacheService>(),
                get<ContactMessageModelFactory>(),
                get<GroupMessageModelFactory>(),
                get<DistributionListMessageModelFactory>(),
                get<ContactService>(),
                get<FileService>(),
                get<IdentityStore>(),
                get<SymmetricEncryptionService>(),
                get<PreferenceService>(),
                get<SynchronizedSettingsService>(),
                get<PollService>(),
                get<GroupService>(),
                get<ApiService>(),
                get<DownloadService>(),
                get<GetConversationCategoryUseCase>(),
                get<BlockedIdentitiesService>(),
                get<MultiDeviceManager>(),
                get<EditHistoryRepository>(),
                get<EmojiReactionsRepository>(),
                get<ContactModelRepository>(),
                get<GlobalEventBuses>(),
            ),
        )
    }
    single<LifetimeService>(createdAtStart = true) {
        sessionAware(
            LifetimeServiceImpl(
                appContext = get<Context>(),
                serverConnectionManager = get<ServerConnectionManager>(),
                downloadService = get<DownloadService>(),
                taskManager = get<TaskManager>(),
                globalAppState = get<GlobalAppState>(),
                timeSource = get<TimeSource.WithComparableMarks>(),
                dispatcherProvider = get<DispatcherProvider>(),
            ),
        )
    }
    single<ConvertibleServerConnection> {
        val connectionSupplier: Supplier<ServerConnection> = CspD2mDualConnectionSupplier(
            powerManager = get<PowerManager>(),
            multiDeviceManager = get<MultiDeviceManager>(),
            incomingMessageProcessor = IncomingMessageProcessorImpl(
                serverMessageModelRepository = get<ServerMessageModelRepository>(),
                globalEventBuses = get<GlobalEventBuses>(),
                typingIndicatorManager = get<TypingIndicatorManager>(),
                serviceManagerProvider = get<ServiceManagerProvider>(),
            ),
            taskManager = get<TaskManager>(),
            deviceCookieManager = get<DeviceCookieManager>(),
            serverAddressProvider = get<ServerAddressProvider>(),
            identityStore = get<IdentityStore>(),
            version = get<Version>(),
            okHttpClient = get<OkHttpClient>(),
            appStartupMonitor = get<AppStartupMonitor>(),
            isDevBuild = HAS_DEV_FEATURES,
        )
        ConvertibleServerConnection(connectionSupplier)
    } bind ServerConnection::class
    single<ServerConnectionManager>()
    single<VoipStateService> {
        sessionAware(
            VoipStateService(
                get<Context>(),
                get<ContactService>(),
                get<ContactModelRepository>(),
                get<CallNotificationManager>(),
                get<ContactMessageModelFactory>(),
                get<LifetimeService>(),
                get<GlobalEventBuses>(),
                get<DoNotDisturbUtil>(),
                get<AudioManager>(),
                get<NotificationManagerCompat>(),
                get<VoipMessageSender>(),
            ),
        )
    }
    single<GroupFlowDispatcher>()

    single { BadgeUpdater(get()) }
    single<NotificationPreferenceServiceImpl>() bind NotificationPreferenceService::class
    single<PreferenceServiceImpl>() bind PreferenceService::class
    single { RingtoneServiceImpl(get()) } bind RingtoneService::class
    single { SessionWakeUpServiceImpl(get()) } bind SessionWakeUpService::class
    single<SymmetricEncryptionService>()
    single<WallpaperServiceImpl>() bind WallpaperService::class
    single<DeviceCookieManagerImpl>() bind DeviceCookieManager::class
    single<DeviceService>()
    single<MonitorProvider>()
    single<MonitorController>()
    single<GlobalEventBusesImpl>() bind GlobalEventBuses::class
    factory<GlobalEventFlows> { get<GlobalEventBusesImpl>() }

    single<DatabaseContactStore> {
        sessionAware(
            DatabaseContactStore(
                get<ContactModelFactory>(),
            ),
        )
    } bind ContactStore::class

    single<APIConnector> {
        APIConnector(
            get<ServerAddressProvider>(),
            get<ChallengeResponseHelper>(),
            BuildFlavor.IS_WORK,
            get<OkHttpClient>(),
            appVersion,
            Locale.getDefault().language,
            getOrNull<APIAuthenticator>(),
        )
    }
    single<SfuConnection> {
        sessionAware(
            SfuConnectionImpl(
                apiConnector = get<APIConnector>(),
                identityStore = get<IdentityStore>(),
                okHttpClient = get<OkHttpClient>(),
                version = appVersion,
                dispatcherProvider = get<DispatcherProvider>(),
            ),
        )
    }

    // we set createdAtStart = true to ensure that MultiDeviceManagerImpl's internal state can be loaded proactively
    // on a background thread instead of lazily at instantiation time
    single<MultiDeviceManagerImpl>(createdAtStart = true) {
        sessionAware(
            MultiDeviceManagerImpl(
                preferenceStore = get<PreferenceStore>(),
                encryptedPreferenceStore = get<EncryptedPreferenceStore>(),
                serverMessageModelRepository = get<ServerMessageModelRepository>(),
                version = get<Version>(),
                dispatcherProvider = get<DispatcherProvider>(),
            ),
        )
    } bind MultiDeviceManager::class

    single<ServerMessageModelRepository>()

    factory<MasterKeyProvider> { get<MasterKeyManager>().masterKeyProvider }

    single { StateBitmapUtil(get()) }
    single { ConnectionIndicatorUtil(get()) }

    single<GlobalAppState>()
    single<LoggedInConnectionRequester>()
    single<ChallengeResponseHelper>()

    single<ProfilePictureRecipientsService> {
        sessionAware(
            ProfilePictureRecipientsServiceImpl(get()),
        )
    }
    single<IdentityStore>(createdAtStart = true) {
        sessionAware(
            IdentityStoreImpl(
                identityProvider = get<MutableIdentityProvider>(),
                preferenceStore = get<PreferenceStore>(),
                encryptedPreferenceStore = get<EncryptedPreferenceStore>(),
                dispatcherProvider = get(),
                globalEventBuses = get(),
            ),
        )
    }

    single<TaskManager> {
        val taskArchiver by lazy {
            TaskArchiverImpl(
                taskArchiveFactory = get(),
                taskRecoveryManager = TaskRecoveryManagerImpl(),
                getDebugString = getDebugString,
            )
        }
        TaskManagerProvider.getTaskManager(
            TaskManagerConfiguration(
                taskArchiver = { taskArchiver },
                deviceCookieManager = get(),
                assertContext = HAS_DEV_FEATURES,
                getDebugString = getDebugString,
            ),
        )
    }

    single<ApiService> {
        ApiServiceImpl(
            get<APIConnector>(),
            getOrNull<OnPremApiAuthTokenStore>(),
            get<ServerAddressProvider>(),
            get<MultiDeviceManager>(),
            get<OkHttpClient>(qualifier = Qualifiers.okHttpBlobDownload),
            get<OkHttpClient>(qualifier = Qualifiers.okHttpBlobUpload),
        )
    }

    single<SynchronizedSettingsServiceImpl>() bind SynchronizedSettingsService::class

    single<BlockedIdentitiesService> {
        sessionAware(
            BlockedIdentitiesServiceImpl(
                preferenceService = get<PreferenceService>(),
                multiDeviceManager = get<MultiDeviceManager>(),
                taskCreator = get<TaskCreator>(),
                globalEventBuses = get<GlobalEventBuses>(),
            ),
        )
    }
    single<ExcludedSyncIdentitiesService> {
        sessionAware(
            ExcludedSyncIdentitiesServiceImpl(
                preferenceService = get<PreferenceService>(),
                multiDeviceManager = get<MultiDeviceManager>(),
                taskCreator = get<TaskCreator>(),
            ),
        )
    }

    single<DownloadService> {
        sessionAware(
            DownloadServiceImpl(
                get<Context>(),
                get<ApiService>(),
            ),
        )
    }
    single<SensorService> {
        sessionAware(
            SensorServiceImpl(
                get<Context>(),
            ),
        )
    }
    single<CacheService> {
        sessionAware(
            CacheService(),
        )
    }
    single<PollService> {
        sessionAware(
            PollServiceImpl(
                get<CacheService>().pollModelCache,
                get<CacheService>().linkPollModelCache,
                get<PollModelFactory>(),
                get<PollChoiceModelFactory>(),
                get<PollVoteModelFactory>(),
                get<IdentityPollModelFactory>(),
                get<GroupPollModelFactory>(),
                get<UserService>(),
                get<GroupService>(),
                get<ContactService>(),
                get<GlobalEventBuses>(),
                inject<MessageService>(),
            ),
        )
    }
    single<ConversationService> {
        sessionAware(
            ConversationServiceImpl(
                get<CacheService>(),
                get<ContactMessageModelFactory>(),
                get<GroupMessageModelFactory>(),
                get<DistributionListMessageModelFactory>(),
                get<DatabaseProvider>(),
                get<ContactService>(),
                get<GroupService>(),
                get<DistributionListService>(),
                get<MessageService>(),
                get<BlockedIdentitiesService>(),
                get<ConversationTagService>(),
                get<PreferenceService>(),
                get<GlobalEventBuses>(),
            ),
        )
    }
    single<MessageFileDecryptionHelper> {
        sessionAware(
            MessageFileDecryptionHelper(
                fileService = get(),
                dispatcherProvider = get(),
            ),
        )
    }
    single<MessagePlayerService> {
        sessionAware(
            MessagePlayerServiceImpl(
                get<Context>(),
                get<MessageService>(),
                get<PreferenceService>(),
                get<NotificationPreferenceService>(),
                get<GlobalEventBuses>(),
                get<MessageFileDecryptionHelper>(),
            ),
        )
    }
    single<ThreemaSafeService> {
        ThreemaSafeServiceImpl(
            get<Context>(),
            get<PreferenceService>(),
            get<SynchronizedSettingsService>(),
            get<UserService>(),
            get<ContactService>(),
            get<LocaleService>(),
            get<BlockedIdentitiesService>(),
            get<ExcludedSyncIdentitiesService>(),
            get<ProfilePictureRecipientsService>(),
            get<DistributionListModelFactory>(),
            get<DistributionListMemberModelFactory>(),
            get<IdentityStore>(),
            get<ApiService>(),
            get<APIConnector>(),
            get<ContactModelRepository>(),
            get<GroupModelRepository>(),
            get<OkHttpClient>(),
            get<AppRestrictions>(),
            get<ValidContactsLookupSteps>(),
            get<ThreemaSafeBackupCreator>(),
        )
    }
    single<RecentEmojiStore> {
        sessionAware(
            RecentEmojiStore(get<PreferenceService>()),
        )
    }
    single<EmojiService> {
        EmojiService(
            preferenceService = get<PreferenceService>(),
            searchIndex = EmojiSearchIndex(
                context = get<Context>(),
                preferenceService = get<PreferenceService>(),
            ),
            recentEmojiStore = get<RecentEmojiStore>(),
            dispatcherProvider = get(),
        )
    }
    single<ForwardSecurityMessageProcessor> {
        ForwardSecurityMessageProcessor(
            dhSessionStoreProvider = get<DHSessionStoreProvider>(),
            contactStore = get<ContactStore>(),
            identityStore = get<IdentityStore>(),
            nonceFactory = get<NonceFactory>(),
            statusListener = ForwardSecurityStatusSender(
                get<ContactService>(),
                get<MessageService>(),
                get<APIConnector>(),
                get<UserService>(),
                get<ContactModelRepository>(),
            ),
        )
    }
    single<GroupCallManager>(createdAtStart = true) {
        sessionAware(
            GroupCallManagerImpl(
                appContext = get<Context>(),
                taskManager = get<TaskManager>(),
                groupCallModelFactory = get<GroupCallModelFactory>(),
                groupService = get<GroupService>(),
                contactService = get<ContactService>(),
                contactModelRepository = get<ContactModelRepository>(),
                identityProvider = get<IdentityProvider>(),
                preferenceService = get<PreferenceService>(),
                messageService = get<MessageService>(),
                notificationService = get<NotificationService>(),
                sfuConnection = get<SfuConnection>(),
            ),
        )
    }

    when (BuildFlavor.licenseType) {
        BuildFlavor.LicenseType.SERIAL,
        -> single<LicenseServiceSerial> {
            LicenseServiceSerial(
                get<APIConnector>(),
                get<PreferenceService>(),
                get<DeviceIdProvider>().getDeviceId(),
            )
        }
        BuildFlavor.LicenseType.WORK,
        -> single<LicenseServiceUser> {
            LicenseServiceUser(
                get<APIConnector>(),
                get<PreferenceService>(),
                get<DeviceIdProvider>().getDeviceId(),
            )
        }
        BuildFlavor.LicenseType.GOOGLE,
        BuildFlavor.LicenseType.HMS,
        BuildFlavor.LicenseType.NONE,
        -> single<LicenseServiceNoOp>()
    } bind LicenseService::class

    includes(okHttpClientsModule)
}
