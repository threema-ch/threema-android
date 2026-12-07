package ch.threema.app.di.modules

import ch.threema.app.di.JavaDependencyContainer
import ch.threema.app.di.ServiceManagerProvider
import ch.threema.app.di.ServiceManagerProviderImpl
import ch.threema.app.utils.OutgoingCspMessageServices
import org.koin.dsl.bind
import org.koin.dsl.module
import org.koin.plugin.module.dsl.factory
import org.koin.plugin.module.dsl.single

/**
 * Provides components that help us deal with the transition towards using Koin for dependency injection everywhere.
 * In the long term, this module should be removed, and components in it should not be used for new development.
 */
val diHelpersModule = module {
    single<ServiceManagerProviderImpl>() bind ServiceManagerProvider::class
    factory<JavaDependencyContainer>()
    factory<OutgoingCspMessageServices>()
}
