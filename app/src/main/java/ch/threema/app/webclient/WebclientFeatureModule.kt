package ch.threema.app.webclient

import android.content.Context
import ch.threema.app.di.sessionAware
import ch.threema.app.preference.service.PreferenceService
import ch.threema.app.restrictions.AppRestrictions
import ch.threema.app.services.BlockedIdentitiesService
import ch.threema.app.services.ContactService
import ch.threema.app.services.ConversationService
import ch.threema.app.services.ConversationTagService
import ch.threema.app.services.DistributionListService
import ch.threema.app.services.FileService
import ch.threema.app.services.GroupFlowDispatcher
import ch.threema.app.services.GroupService
import ch.threema.app.services.LifetimeService
import ch.threema.app.services.MessageService
import ch.threema.app.services.UserService
import ch.threema.app.services.license.LicenseService
import ch.threema.app.services.messageplayer.MessageFileDecryptionHelper
import ch.threema.app.services.notification.NotificationService
import ch.threema.app.webclient.activities.SessionsViewModel
import ch.threema.app.webclient.manager.WebClientServiceManager
import ch.threema.app.webclient.services.ServicesContainer
import ch.threema.app.webclient.services.SessionWakeUpService
import ch.threema.app.webclient.services.WebClientSessionService
import ch.threema.app.webclient.usecases.DetectBrowserUseCase
import ch.threema.data.repositories.ContactModelRepository
import ch.threema.data.repositories.GroupModelRepository
import ch.threema.storage.factories.ContactModelFactory
import ch.threema.storage.factories.WebClientSessionModelFactory
import org.koin.dsl.module
import org.koin.plugin.module.dsl.factory
import org.koin.plugin.module.dsl.viewModel

val webclientFeatureModule = module {
    single {
        sessionAware(
            WebClientServiceManager(
                ServicesContainer(
                    get<Context>(),
                    get<LifetimeService>(),
                    get<ContactService>(),
                    get<GroupService>(),
                    get<DistributionListService>(),
                    get<ConversationService>(),
                    get<ConversationTagService>(),
                    get<MessageService>(),
                    get<NotificationService>(),
                    get<ContactModelFactory>(),
                    get<WebClientSessionModelFactory>(),
                    get<BlockedIdentitiesService>(),
                    get<PreferenceService>(),
                    get<UserService>(),
                    get<FileService>(),
                    get<MessageFileDecryptionHelper>(),
                    get<LicenseService<*>>(),
                    get<SessionWakeUpService>(),
                    get<ContactModelRepository>(),
                    get<GroupModelRepository>(),
                    get<GroupFlowDispatcher>(),
                    get<AppRestrictions>(),
                ),
            ),
        )
    }

    viewModel<SessionsViewModel>()
    factory<DetectBrowserUseCase>()
    factory<WebClientSessionService> { get<WebClientServiceManager>().webClientSessionService }
}
