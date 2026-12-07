package ch.threema.app.work

import ch.threema.data.datatypes.AvailabilityStatus
import ch.threema.data.datatypes.ContactCreateReason
import ch.threema.data.models.ContactModel
import ch.threema.domain.protocol.api.work.WorkContact
import java.time.Instant

/**
 * Adds or updates work contacts, e.g., from the company directory or from the work sync.
 */
interface WorkContactPersister {
    data class Result(
        val contactModel: ContactModel?,
        val pendingWorkLastFullSyncAt: Instant?,
        val pendingAvailabilityStatus: AvailabilityStatus?,
    )

    /**
     * Adds the given work contact if it does not exist yet, otherwise updates it.
     *
     * Created contacts use default values for the identity data (activity state, identity type, feature mask). They should be updated after the
     * creation of the contact.
     */
    suspend fun addOrUpdate(
        workContact: WorkContact,
        reason: ContactCreateReason,
    ): Result

    /**
     * Same as [addOrUpdate], but if the contact has to be created, the identity data (activity state, identity type, feature mask) is fetched from
     * the server beforehand, so that the contact is complete from the beginning on.
     */
    suspend fun addOrUpdateWithIdentityData(
        workContact: WorkContact,
        reason: ContactCreateReason,
    ): Result
}
