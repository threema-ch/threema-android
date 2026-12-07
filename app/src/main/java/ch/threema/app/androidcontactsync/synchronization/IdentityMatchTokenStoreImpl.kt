package ch.threema.app.androidcontactsync.synchronization

import ch.threema.app.preference.service.PreferenceService
import ch.threema.domain.protocol.api.IdentityMatchTokenStore

class IdentityMatchTokenStoreImpl(
    private val preferenceService: PreferenceService,
) : IdentityMatchTokenStore {
    override var token: String?
        get() = preferenceService.getMatchToken()
        set(value) {
            preferenceService.setMatchToken(value)
        }
}
