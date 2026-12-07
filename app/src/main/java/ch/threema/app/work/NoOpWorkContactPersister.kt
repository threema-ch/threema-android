package ch.threema.app.work

import ch.threema.data.datatypes.ContactCreateReason
import ch.threema.domain.protocol.api.work.WorkContact

@Suppress("unused")
class NoOpWorkContactPersister : WorkContactPersister {
    override suspend fun addOrUpdate(
        workContact: WorkContact,
        reason: ContactCreateReason,
    ): WorkContactPersister.Result = WorkContactPersister.Result(null, null, null)

    override suspend fun addOrUpdateWithIdentityData(
        workContact: WorkContact,
        reason: ContactCreateReason,
    ): WorkContactPersister.Result = WorkContactPersister.Result(null, null, null)
}
