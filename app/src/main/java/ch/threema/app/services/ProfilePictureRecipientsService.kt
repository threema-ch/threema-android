package ch.threema.app.services

import ch.threema.domain.types.IdentityString

interface ProfilePictureRecipientsService {
    fun add(id: IdentityString)

    fun has(id: IdentityString): Boolean

    fun remove(id: IdentityString)

    fun getAll(): Array<IdentityString>

    fun replaceAll(ids: Array<IdentityString>)
}
