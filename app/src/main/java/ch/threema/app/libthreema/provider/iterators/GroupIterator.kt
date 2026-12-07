package ch.threema.app.libthreema.provider.iterators

import ch.threema.app.libthreema.conversion.toLibthreemaGroup
import ch.threema.app.libthreema.extensions.getLibthreemaGroupProfilePicture
import ch.threema.app.libthreema.helper.BatchCursor
import ch.threema.app.services.FileService
import ch.threema.base.utils.getThreemaLogger
import ch.threema.base.utils.withTimeMeasurement
import ch.threema.data.models.GroupModel
import ch.threema.data.repositories.GroupModelRepository
import ch.threema.libthreema.GroupIterator as LibthreemaGroupIterator
import ch.threema.libthreema.GroupWithProfilePicture as LibthreemaGroupWithProfilePicture
import ch.threema.libthreema.ProviderException

private val logger = getThreemaLogger("GroupIterator")

class GroupIterator(
    private val groupModelRepository: GroupModelRepository,
    private val fileService: FileService,
) : LibthreemaGroupIterator {

    /**
     * All group models. Loaded lazily on the first batch request and released once all batches have been
     * yielded, so they do not stay in memory for the whole duration of the iteration.
     */
    private var allGroups: Collection<GroupModel>? = null
    private var isExhausted = false

    private val cursor = BatchCursor(::loadGroupBatch)

    override fun next(): List<LibthreemaGroupWithProfilePicture>? = withTimeMeasurement(logger, "next") {
        cursor.nextBatch()?.let { groupModels ->
            val groupModelDataList = groupModels.map { groupModel ->
                val groupModelData = groupModel.data
                    ?: throw ProviderException.ContractViolation("Group with identity ${groupModel.groupIdentity} has no data")
                groupModel to groupModelData
            }
            groupModelDataList
                .map { (groupModel, groupModelData) ->
                    LibthreemaGroupWithProfilePicture(
                        group = groupModelData.toLibthreemaGroup(),
                        profilePicture = fileService.getLibthreemaGroupProfilePicture(groupModel.getDatabaseId()),
                    )
                }
        }
    }

    private fun loadGroupBatch(batchIndex: Int): List<GroupModel>? {
        if (isExhausted) {
            return null
        }
        val groups = allGroups ?: groupModelRepository.getAll().also { allGroups = it }
        val groupModels = groups
            .drop(batchIndex * GROUPS_BATCH_SIZE)
            .take(GROUPS_BATCH_SIZE)
        if (groupModels.isEmpty()) {
            // All group models have been requested: release them so they can be garbage-collected.
            isExhausted = true
            allGroups = null
            return null
        }
        logger.info("Get {} groups for batchIndex={}", groupModels.size, batchIndex)
        return groupModels
    }

    private companion object {
        /**
         * To balance function call overhead with memory pressure, a batch of about 1 MiB is recommended. Since group sizes are
         * dominated by the profile picture with 512x512 pixels, the batch size is small.
         */
        private const val GROUPS_BATCH_SIZE = 8
    }
}
