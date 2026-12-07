package ch.threema.data

import ch.threema.app.di.sessionAware
import ch.threema.data.repositories.ContactModelRepository
import ch.threema.data.repositories.EditHistoryRepository
import ch.threema.data.repositories.EmojiReactionsRepository
import ch.threema.data.repositories.GroupModelRepository
import ch.threema.data.repositories.ModelRepositories
import ch.threema.data.storage.DatabaseBackend
import ch.threema.data.storage.EditHistoryDaoImpl
import ch.threema.data.storage.EmojiReactionsDaoImpl
import ch.threema.data.storage.SqliteDatabaseBackend
import org.koin.dsl.bind
import org.koin.dsl.module
import org.koin.plugin.module.dsl.factory
import org.koin.plugin.module.dsl.single

val dataModule = module {
    single<ModelCache> {
        sessionAware(
            ModelCache(),
        )
    }
    single<SqliteDatabaseBackend>() bind DatabaseBackend::class

    single<ContactModelRepository> {
        sessionAware(
            ContactModelRepository(
                cache = get<ModelCache>().contacts,
                databaseBackend = get(),
                identityProvider = get(),
                multiDeviceManager = get(),
                taskManager = get(),
                nonceFactory = get(),
                globalEventBuses = get(),
                globalEventFlows = get(),
                dispatcherProvider = get(),
            ),
        )
    }
    single<GroupModelRepository> {
        sessionAware(
            GroupModelRepository(
                cache = get<ModelCache>().groups,
                databaseBackend = get(),
                identityProvider = get(),
                multiDeviceManager = get(),
                taskManager = get(),
                globalEventBuses = get(),
                globalEventFlows = get(),
                dispatcherProvider = get(),
            ),
        )
    }
    factory<EditHistoryRepository> {
        EditHistoryRepository(
            cache = get<ModelCache>().editHistory,
            editHistoryDao = EditHistoryDaoImpl(
                databaseProvider = get(),
            ),
            multiDeviceManager = get(),
            taskManager = get(),
        )
    }
    factory<EmojiReactionsRepository> {
        EmojiReactionsRepository(
            cache = get<ModelCache>().emojiReaction,
            emojiReactionDao = EmojiReactionsDaoImpl(
                databaseProvider = get(),
            ),
            identityProvider = get(),
            multiDeviceManager = get(),
            taskManager = get(),
            timeProvider = get(),
        )
    }

    factory<ModelRepositories>()
}
