package ch.threema.app.libthreema.provider.iterators

import ch.threema.app.libthreema.conversion.DistributionListModelConverter
import ch.threema.app.libthreema.helper.BatchCursor
import ch.threema.app.services.DistributionListService
import ch.threema.base.utils.getThreemaLogger
import ch.threema.base.utils.withTimeMeasurement
import ch.threema.libthreema.DistributionList as LibthreemaDistributionList
import ch.threema.libthreema.DistributionListIterator as LibthreemaDistributionListIterator
import ch.threema.storage.models.DistributionListModel

private val logger = getThreemaLogger("DistributionListIterator")

class DistributionListIterator(
    private val distributionListService: DistributionListService,
    private val distributionListModelConverter: DistributionListModelConverter,
) : LibthreemaDistributionListIterator {

    /**
     * All non-ad-hoc distribution list ids, sorted. Loaded lazily on the first batch request and released once
     * all batches have been yielded, so they do not stay in memory for the whole duration of the iteration.
     */
    private var distributionListIds: List<Long>? = null
    private var isExhausted = false

    private val cursor = BatchCursor(::loadDistributionListIdsBatch)

    override fun next(): List<LibthreemaDistributionList>? = withTimeMeasurement(logger, "next") {
        cursor.nextBatch()?.let { batchIds ->
            distributionListService
                .getByIds(batchIds)
                .sortedBy(DistributionListModel::getId)
                .map(distributionListModelConverter::toLibthreemaDistributionList)
        }
    }

    private fun loadDistributionListIdsBatch(batchIndex: Int): List<Long>? {
        if (isExhausted) {
            return null
        }
        val ids = distributionListIds ?: distributionListService.getAllNonAdHocIds().sorted().also { distributionListIds = it }
        val batchIds = ids
            .drop(batchIndex * DISTRIBUTION_LISTS_BATCH_SIZE)
            .take(DISTRIBUTION_LISTS_BATCH_SIZE)
        if (batchIds.isEmpty()) {
            // All distribution list ids have been requested: release them so they can be garbage-collected.
            isExhausted = true
            distributionListIds = null
            return null
        }
        logger.info("Get {} distribution list ids for batchIndex={}", batchIds.size, batchIndex)
        return batchIds
    }

    private companion object {
        private const val DISTRIBUTION_LISTS_BATCH_SIZE = 2048
    }
}
