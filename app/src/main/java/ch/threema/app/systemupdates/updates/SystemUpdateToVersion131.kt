package ch.threema.app.systemupdates.updates

import ch.threema.app.multidevice.MultiDeviceManager
import ch.threema.app.profilepicture.CheckedProfilePicture
import ch.threema.app.services.FileService
import ch.threema.app.services.UserService
import ch.threema.app.tasks.ConvertGroupProfilePictureTask
import ch.threema.app.tasks.TaskCreator
import ch.threema.base.utils.getThreemaLogger
import ch.threema.data.models.GroupModel
import ch.threema.data.repositories.ContactModelRepository
import ch.threema.data.repositories.GroupModelRepository
import ch.threema.domain.taskmanager.TaskManager
import ch.threema.domain.taskmanager.TriggerSource
import ch.threema.domain.types.IdentityString
import org.koin.core.component.inject

private val logger = getThreemaLogger("SystemUpdateToVersion131")

/**
 * - convert user profile picture to jpeg (formerly in `SystemUpdateToVersion112`)
 * - convert user defined profile pictures to jpeg
 * - schedule converting group profile pictures to jpeg (formerly in `SystemUpdateToVersion113`)
 */
class SystemUpdateToVersion131 : SystemUpdate {

    private val userService: UserService by inject()
    private val contactModelRepository: ContactModelRepository by inject()
    private val groupModelRepository: GroupModelRepository by inject()
    private val taskManager: TaskManager by inject()
    private val fileService: FileService by inject()
    private val taskCreator: TaskCreator by inject()
    private val multiDeviceManager: MultiDeviceManager by inject()

    override fun run() {
        if (!userService.hasIdentity()) {
            return
        }
        convertUserProfilePictureIfNeeded()
        scheduleUserDefinedProfilePictureUpdate()
        scheduleGroupProfilePictureUpdate()
    }

    private fun convertUserProfilePictureIfNeeded() {
        val userProfilePicture = userService.userProfilePicture
        if (userProfilePicture == null) {
            logger.info("No user profile picture is set")
            return
        }

        val checkedProfilePicture = CheckedProfilePicture.getOrConvertFromBytes(userProfilePicture.bytes)
        if (checkedProfilePicture == null) {
            logger.warn("Profile picture could not be converted. Removing profile picture.")
            userService.removeUserProfilePicture(TriggerSource.LOCAL)
            return
        }

        if (checkedProfilePicture.contentEquals(userProfilePicture)) {
            logger.info("No migration required as profile picture is already a valid jpeg.")
        } else {
            val success = userService.setUserProfilePicture(checkedProfilePicture, TriggerSource.LOCAL)
            if (success) {
                logger.info("Converted profile picture successfully set")
            } else {
                logger.warn("Could not set converted profile picture")
            }
        }
    }

    private fun scheduleUserDefinedProfilePictureUpdate() {
        contactModelRepository.getAll()
            .forEach { contactModel ->
                convertUserDefinedProfilePictureIfNeeded(contactModel.identity)
            }
    }

    private fun convertUserDefinedProfilePictureIfNeeded(contactIdentity: IdentityString) {
        val profilePictureBytes = try {
            fileService.getUserDefinedProfilePicture(contactIdentity)
                ?.use { inputStream ->
                    inputStream.readBytes()
                }
        } catch (e: Exception) {
            logger.error("Failed to read user-defined profile picture. Ignoring.", e)
            null
        }
            ?: return

        val convertedProfilePicture = CheckedProfilePicture.getOrConvertFromBytes(profilePictureBytes)

        if (convertedProfilePicture?.bytes?.contentEquals(profilePictureBytes) == true) {
            return
        }

        if (convertedProfilePicture != null) {
            logger.info("Updating contact profile picture")
            fileService.writeUserDefinedProfilePicture(contactIdentity, convertedProfilePicture)
        } else {
            logger.warn("Cannot convert profile picture. Removing instead.")
            fileService.removeUserDefinedProfilePicture(contactIdentity)
        }
        if (multiDeviceManager.isMultiDeviceActive) {
            taskCreator.scheduleUserDefinedProfilePictureUpdate(contactIdentity)
        }
    }

    private fun scheduleGroupProfilePictureUpdate() {
        groupModelRepository.getAll()
            .filter(GroupModel::isCreator)
            .forEach(::scheduleGroupUpdate)
    }

    private fun scheduleGroupUpdate(groupModel: GroupModel) {
        taskManager.schedule(
            task = ConvertGroupProfilePictureTask(
                groupIdentity = groupModel.groupIdentity,
            ),
        )
    }

    override val version = 131
}
