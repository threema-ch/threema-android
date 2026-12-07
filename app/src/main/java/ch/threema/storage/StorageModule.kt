package ch.threema.storage

import android.content.Context
import ch.threema.android.ToastDuration
import ch.threema.android.showToast
import ch.threema.base.crypto.NonceFactory
import ch.threema.base.crypto.NonceStore
import ch.threema.common.generateRandomBytes
import ch.threema.domain.stores.DHSessionStoreProvider
import ch.threema.storage.factories.AppTaskPersistenceFactory
import ch.threema.storage.factories.CallRecordFactory
import ch.threema.storage.factories.ContactEditHistoryEntryModelFactory
import ch.threema.storage.factories.ContactEmojiReactionModelFactory
import ch.threema.storage.factories.ContactMessageModelFactory
import ch.threema.storage.factories.ContactModelFactory
import ch.threema.storage.factories.ConversationTagFactory
import ch.threema.storage.factories.DistributionListMemberModelFactory
import ch.threema.storage.factories.DistributionListMessageModelFactory
import ch.threema.storage.factories.DistributionListModelFactory
import ch.threema.storage.factories.GroupCallModelFactory
import ch.threema.storage.factories.GroupEditHistoryEntryModelFactory
import ch.threema.storage.factories.GroupEmojiReactionModelFactory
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
import ch.threema.storage.factories.ServerMessageModelFactory
import ch.threema.storage.factories.TaskArchiveFactory
import ch.threema.storage.factories.WebClientSessionModelFactory
import java.security.SecureRandom
import kotlin.system.exitProcess
import org.koin.core.module.dsl.singleOf
import org.koin.dsl.bind
import org.koin.dsl.module
import org.koin.plugin.module.dsl.factory
import org.koin.plugin.module.dsl.single

val storageModule = module {
    factory<DatabaseDowngradeHelperImpl>() bind DatabaseDowngradeHelper::class
    single<DatabaseProviderImpl> {
        DatabaseProviderImpl(
            databaseOpenHelperFactory = { masterKey ->
                val appContext = get<Context>()
                DatabaseOpenHelper(
                    appContext = appContext,
                    password = DatabasePasswordProvider().get(masterKey),
                    onDatabaseCorrupted = {
                        appContext.showToast("Database corrupted. Please restart your device and try again.", ToastDuration.LONG)
                        exitProcess(2)
                    },
                    downgradeHelper = get(),
                )
            },
        )
    } bind DatabaseProvider::class
    single<DHSessionStoreProviderImpl>() bind DHSessionStoreProvider::class
    single<NonceStore> {
        DatabaseNonceStore(
            appContext = get(),
            identityStore = get(),
        )
    }
    single<NonceFactory> {
        val secureRandom = get<SecureRandom>()
        NonceFactory(
            nonceStore = get(),
            nonceBytesProvider = secureRandom::generateRandomBytes,
        )
    }

    single<AppTaskPersistenceFactory>()
    single<CallRecordFactory>()
    single<ContactEditHistoryEntryModelFactory>()
    single<ContactEmojiReactionModelFactory>()
    single<GroupEditHistoryEntryModelFactory>()
    single<GroupEmojiReactionModelFactory>()
    single<GroupPollModelFactory>()
    single<IdentityPollModelFactory>()
    single<IncomingGroupSyncRequestLogModelFactory>()
    single<PollChoiceModelFactory>()
    single<PollModelFactory>()
    single<PollVoteModelFactory>()
    single<RejectedGroupMessageFactory>()
    single<ServerMessageModelFactory>()
    single<TaskArchiveFactory>()

    // single<T> does not work with Java classes, so we have to use singleOf(::T) instead
    singleOf(::ContactMessageModelFactory)
    singleOf(::ContactModelFactory)
    singleOf(::ConversationTagFactory)
    singleOf(::DistributionListMemberModelFactory)
    singleOf(::DistributionListMessageModelFactory)
    singleOf(::DistributionListModelFactory)
    singleOf(::GroupCallModelFactory)
    singleOf(::GroupMemberModelFactory)
    singleOf(::GroupMessageModelFactory)
    singleOf(::GroupModelFactory)
    singleOf(::OutgoingGroupSyncRequestLogModelFactory)
    singleOf(::WebClientSessionModelFactory)
}
