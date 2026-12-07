package ch.threema.app.androidcontactsync.usecases

import ch.threema.app.androidcontactsync.ContactSyncService
import ch.threema.app.preference.service.PreferenceService
import ch.threema.base.utils.getThreemaLogger
import ch.threema.common.DispatcherProvider
import ch.threema.data.models.ContactModel
import kotlinx.coroutines.withContext

private val logger = getThreemaLogger("RemoveDuplicateContactNamesUseCase")

/**
 * Removes the first and last name from the given contacts.
 * Aborts if any of the given contacts has a different name.
 * Contact sync is disabled while the names are removed and restored afterward.
 */
class RemoveDuplicateContactNamesUseCase(
    private val contactSyncService: ContactSyncService,
    private val preferenceService: PreferenceService,
    private val dispatcherProvider: DispatcherProvider,
) {
    suspend fun call(contactModels: Set<ContactModel>) {
        if (contactModels.isEmpty()) {
            logger.warn("Called with zero contacts")
            return
        }
        val contactNames = contactModels.map { contactModel ->
            val contactName = contactModel.data?.let { data -> data.firstName to data.lastName }
            if (contactName == null) {
                logger.error("Aborting duplicate removal: contact model data is null")
                return
            }
            if (contactName.first.isBlank() && contactName.second.isBlank()) {
                logger.warn("Aborting duplicate removal: contact with blank name provided")
                return
            }
            contactName
        }
        if (contactNames.distinct().size > 1) {
            logger.warn("Aborting, as not all given contacts have the same name")
            return
        }
        logger.info("Removing duplicate contact names of {} contacts", contactModels.size)

        val isContactSyncEnabled = preferenceService.isContactSyncEnabled()

        try {
            if (isContactSyncEnabled) {
                logger.info("Temporarily disabling contact sync")
                contactSyncService.suppressSync(true)
                contactSyncService.disableSyncFromLocal()
            }

            withContext(dispatcherProvider.io) {
                contactModels.forEach { contactModel ->
                    contactModel.setNameFromLocal(
                        firstName = "",
                        lastName = "",
                    )
                }
            }
            logger.info("Removed the name from {} contacts", contactModels.size)
        } finally {
            if (isContactSyncEnabled) {
                logger.info("Re-enabling contact synchronization")
                contactSyncService.suppressSync(false)
                if (!contactSyncService.enableSyncFromLocal()) {
                    logger.warn("Could not enable android contact sync")
                }
            }
        }
    }
}
