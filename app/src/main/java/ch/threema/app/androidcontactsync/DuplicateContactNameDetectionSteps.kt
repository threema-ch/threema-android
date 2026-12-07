package ch.threema.app.androidcontactsync

import ch.threema.common.DispatcherProvider
import ch.threema.data.models.ContactModel
import ch.threema.data.models.ContactModelData
import ch.threema.data.repositories.ContactModelRepository
import ch.threema.domain.models.AcquaintanceLevel
import ch.threema.domain.models.IdentityState
import ch.threema.domain.models.WorkVerificationLevel
import kotlinx.coroutines.withContext

/**
 * Finds contacts that share the same first- and lastname.
 *
 * Only active, direct contacts with a non-blank name are considered.
 * Contacts with a work subscription verification level are ignored.
 * Of all names used by more than one contact, the contacts with the most frequent name are returned.
 */
class DuplicateContactNameDetectionSteps(
    private val contactModelRepository: ContactModelRepository,
    private val dispatcherProvider: DispatcherProvider,
) {
    /**
     * Returns the largest group of active, direct, not work-verified contacts that share the same non-blank name.
     * Returns an empty set if no two such contacts share a name.
     */
    suspend fun run(): Set<ContactModel> = withContext(dispatcherProvider.io) {
        contactModelRepository
            .getAll()
            .filterByData { contactModelData ->
                when (contactModelData.activityState) {
                    IdentityState.ACTIVE -> true
                    IdentityState.INACTIVE -> false
                    IdentityState.INVALID -> false
                }
            }
            .filterByData { contactModelData ->
                when (contactModelData.acquaintanceLevel) {
                    AcquaintanceLevel.DIRECT -> true
                    AcquaintanceLevel.GROUP_OR_DELETED -> false
                }
            }
            .filterByData { contactModelData -> contactModelData.firstName.isNotBlank() || contactModelData.lastName.isNotBlank() }
            .filterByData { contactModelData ->
                when (contactModelData.workVerificationLevel) {
                    WorkVerificationLevel.NONE -> true
                    WorkVerificationLevel.WORK_SUBSCRIPTION_VERIFIED -> false
                }
            }
            .groupBy(ContactName::fromContactModel)
            .filter { (contactName, contactModels) ->
                when {
                    contactName == null -> false
                    contactModels.size <= 1 -> false
                    else -> true
                }
            }
            .maxByOrNull { (_, contactModels) -> contactModels.size }
            ?.value
            ?.toSet()
            .orEmpty()
    }

    private inline fun Iterable<ContactModel>.filterByData(predicate: (ContactModelData) -> Boolean): List<ContactModel> = filter { contactModel ->
        contactModel.data?.let(predicate) ?: false
    }

    private data class ContactName(
        private val firstName: String,
        private val lastName: String,
    ) {
        companion object {
            fun fromContactModel(contactModel: ContactModel): ContactName? {
                val contactModelData = contactModel.data
                    ?: return null

                return ContactName(
                    firstName = contactModelData.firstName,
                    lastName = contactModelData.lastName,
                )
            }
        }
    }
}
