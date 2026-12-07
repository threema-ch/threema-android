package ch.threema.app.notifications

import org.koin.dsl.bind
import org.koin.dsl.module
import org.koin.plugin.module.dsl.factory

val notificationModule = module {
    factory<CallNotificationManagerImpl>() bind CallNotificationManager::class
    factory<ConversationNotificationUpdaterMonitor>()
    factory<ConversationNotificationConverter>()
    factory<ForwardSecurityNotificationService>()
}
