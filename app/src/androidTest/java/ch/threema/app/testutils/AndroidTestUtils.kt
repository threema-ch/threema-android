package ch.threema.app.testutils

import ch.threema.android.runTransaction
import ch.threema.app.services.ContactService
import ch.threema.app.services.ConversationService
import ch.threema.app.services.GroupService
import ch.threema.data.IdentityProvider
import ch.threema.data.datatypes.GroupIdentity
import ch.threema.data.models.ContactModel
import ch.threema.data.repositories.ContactModelRepository
import ch.threema.data.repositories.GroupModelRepository
import ch.threema.domain.stores.DHSessionStoreProvider
import ch.threema.storage.DatabaseProvider
import ch.threema.storage.factories.GroupModelFactory
import org.koin.mp.KoinPlatform

fun clearDatabaseAndCaches() {
    val koin = KoinPlatform.getKoin()

    // First get all available contacts and groups
    val contactIdentities = koin.get<ContactModelRepository>()
        .getAll()
        .map(ContactModel::identity)
    val groupModelRepository = koin.get<GroupModelRepository>()
    val groups = koin.get<GroupModelFactory>().all
        .map { group ->
            GroupIdentity(group.creatorIdentity, group.apiGroupId.toLong())
        }.onEach {
            // Because the column id is lazily loaded, we need to access it at least once
            // before the group model is deleted below
            groupModelRepository.getByGroupIdentity(it)?.getDatabaseId()
        }

    // Clear entire database
    koin.get<DatabaseProvider>().writableDatabase.runTransaction {
        rawExecSQL("PRAGMA foreign_keys = OFF;")

        query("SELECT name FROM sqlite_schema WHERE type = 'table' AND name NOT LIKE 'sqlite_%'").use { cursor ->
            while (cursor.moveToNext()) {
                rawExecSQL("DELETE FROM ${cursor.getString(0)};")
            }
        }

        rawExecSQL("PRAGMA foreign_keys = ON;")
    }

    // Clear caches in services and trigger listeners to refresh the new models from database
    val dhSessionStore = koin.get<DHSessionStoreProvider>().dhSessionStore
    val contactService = koin.get<ContactService>()
    val myIdentity = koin.get<IdentityProvider>().getIdentityString()
    contactIdentities.forEach { identity ->
        contactService.invalidateCache(identity)
        dhSessionStore.deleteAllDHSessions(myIdentity, identity)
    }
    val groupService = koin.get<GroupService>()
    groupService.removeAll()
    groups.forEach { groupIdentity ->
        groupService.removeFromCache(groupIdentity)
        groupModelRepository.persistRemovedGroup(groupIdentity)
    }
    koin.get<ConversationService>().reset()
}
