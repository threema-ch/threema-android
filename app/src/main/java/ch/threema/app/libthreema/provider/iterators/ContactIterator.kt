package ch.threema.app.libthreema.provider.iterators

import ch.threema.app.libthreema.conversion.toLibthreemaContact
import ch.threema.app.libthreema.extensions.getContactDefinedLibthreemaProfilePicture
import ch.threema.app.libthreema.extensions.getUserDefinedLibthreemaProfilePicture
import ch.threema.app.libthreema.helper.BatchCursor
import ch.threema.app.services.FileService
import ch.threema.base.utils.getThreemaLogger
import ch.threema.base.utils.withTimeMeasurement
import ch.threema.data.models.ContactModel
import ch.threema.data.repositories.ContactModelRepository
import ch.threema.libthreema.ContactIterator as LibthreemaContactIterator
import ch.threema.libthreema.ContactWithProfilePictures as LibthreemaContactWithProfilePictures
import ch.threema.libthreema.ProviderException

private val logger = getThreemaLogger("ContactIterator")

class ContactIterator(
    private val contactModelRepository: ContactModelRepository,
    private val fileService: FileService,
) : LibthreemaContactIterator {

    /**
     * All contact models. Loaded lazily on the first batch request and released once all batches have been
     * yielded, so they do not stay in memory for the whole duration of the iteration.
     */
    private var allContacts: List<ContactModel>? = null
    private var isExhausted = false

    private val cursor = BatchCursor(::loadContactBatch)

    override fun next(): List<LibthreemaContactWithProfilePictures>? = withTimeMeasurement(logger, "next") {
        cursor.nextBatch()?.let { contactModels ->
            val contactModelDataList = contactModels.map { contactModel ->
                contactModel.data
                    ?: throw ProviderException.ContractViolation("Contact with identity ${contactModel.identity} has no data")
            }
            contactModelDataList
                .map { contactModelData ->
                    LibthreemaContactWithProfilePictures(
                        contact = contactModelData.toLibthreemaContact(),
                        contactDefinedProfilePicture = fileService.getContactDefinedLibthreemaProfilePicture(contactModelData.identity),
                        userDefinedProfilePicture = fileService.getUserDefinedLibthreemaProfilePicture(contactModelData.identity),
                    )
                }
        }
    }

    private fun loadContactBatch(batchIndex: Int): List<ContactModel>? {
        if (isExhausted) {
            return null
        }
        val contacts = allContacts ?: contactModelRepository.getAll().also { allContacts = it }
        val contactModels = contacts
            .drop(batchIndex * CONTACTS_BATCH_SIZE)
            .take(CONTACTS_BATCH_SIZE)
        if (contactModels.isEmpty()) {
            // All contact models have been requested: release them so they can be garbage-collected.
            isExhausted = true
            allContacts = null
            return null
        }
        logger.info("Get {} contacts for batchIndex={}", contactModels.size, batchIndex)
        return contactModels
    }

    private companion object {
        /**
         * To balance function call overhead with memory pressure, a batch of about 1 MiB is recommended. Since contact sizes are dominated by the
         * profile picture with 512x512 pixels and a contact can have at most two of them, the batch size is small.
         */
        private const val CONTACTS_BATCH_SIZE = 4
    }
}
