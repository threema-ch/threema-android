package ch.threema.app.activities.directory

import ch.threema.app.framework.BaseViewModel
import ch.threema.app.work.WorkContactPersister
import ch.threema.base.utils.getThreemaLogger
import ch.threema.data.datatypes.ContactCreateReason
import ch.threema.domain.protocol.api.work.WorkDirectoryContact

private val logger = getThreemaLogger("DirectoryViewModel")

class DirectoryViewModel(
    private val workContactPersister: WorkContactPersister,
) : BaseViewModel<Unit, DirectoryScreenEvent>() {

    override suspend fun initialize() = Unit

    fun addContact(
        workDirectoryContact: WorkDirectoryContact,
        changedAdapterPosition: Int,
        openOnSuccess: Boolean,
    ) = runAction {
        logger.info("Add new work contact")
        val contactAdded = workContactPersister.addOrUpdateWithIdentityData(
            workContact = workDirectoryContact,
            reason = ContactCreateReason.WORK_DIRECTORY,
        ).contactModel != null
        emitEvent(
            if (contactAdded) {
                DirectoryScreenEvent.WorkContactAdded(
                    workDirectoryContact = workDirectoryContact,
                    changedAdapterPosition = changedAdapterPosition,
                    openOnSuccess = openOnSuccess,
                )
            } else {
                DirectoryScreenEvent.Error
            },
        )
    }
}
