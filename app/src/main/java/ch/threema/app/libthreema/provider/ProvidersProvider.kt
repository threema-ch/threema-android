package ch.threema.app.libthreema.provider

import ch.threema.libthreema.DataBackupProviders

class ProvidersProvider(
    private val userProfileProvider: UserProfileProvider,
    private val settingsProvider: SettingsProvider,
    private val contactProvider: ContactProvider,
    private val groupProvider: GroupProvider,
    private val distributionListProvider: DistributionListProvider,
    private val cspNoncesProvider: CspNonceProvider,
    private val d2dNonceProvider: D2dNonceProvider,
    private val pollProvider: PollProvider,
    private val conversationProvider: ConversationProvider,
) {

    fun createBackupRestoreProviders(): DataBackupProviders = DataBackupProviders(
        userProfile = userProfileProvider,
        settings = settingsProvider,
        contacts = contactProvider,
        groups = groupProvider,
        distributionLists = distributionListProvider,
        cspNonces = cspNoncesProvider,
        d2dNonces = d2dNonceProvider,
        polls = pollProvider,
        conversations = conversationProvider,
    )
}
