package ch.threema.app.services

import ch.threema.app.di.SessionAware
import ch.threema.app.preference.service.PreferenceService
import ch.threema.domain.types.IdentityString

class ProfilePictureRecipientsServiceImpl(
    private val preferenceService: PreferenceService,
) : ProfilePictureRecipientsService, SessionAware {
    private val lock = Any()

    private var _ids: Array<IdentityString>? = null

    private var ids: Array<IdentityString>
        get() = synchronized(lock) {
            _ids
                ?: preferenceService.getEncryptedList(LIST_NAME).also { _ids = it }
        }
        set(value) = synchronized(lock) {
            _ids = value
            preferenceService.setEncryptedList(LIST_NAME, value)
        }

    override fun has(id: IdentityString): Boolean =
        id in ids

    override fun remove(id: IdentityString) {
        synchronized(lock) {
            if (id !in ids) {
                return
            }
            ids = ids.filter { it != id }.toTypedArray()
        }
    }

    override fun add(id: IdentityString) {
        synchronized(lock) {
            val ids = ids
            if (id in ids) {
                return
            }
            this.ids = ids.plus(id)
        }
    }

    override fun getAll() =
        ids

    override fun replaceAll(ids: Array<IdentityString>) {
        this.ids = ids
    }

    override suspend fun onSessionEnded() {
        _ids = null
    }

    companion object {
        private const val LIST_NAME = "identity_list_profilepics"
    }
}
