package ch.threema.app.libthreema.helper

/**
 * Sequentially loads batches of elements from a source identified by a batch index.
 *
 * The source must return the next, non-overlapping batch of elements in order for the given batch index, and
 * `null` from [loadBatch] once nothing is left to load.
 *
 * Yields the source's batches in order and returns `null` once the source is exhausted.
 */
class BatchCursor<T : Any>(
    private val loadBatch: (batchIndex: Int) -> List<T>?,
) {

    private var batchIndex = 0

    /**
     * Returns the next batch of elements, or `null` if the iteration is complete.
     */
    fun nextBatch(): List<T>? {
        val batch = loadBatch(batchIndex) ?: return null
        batchIndex++
        return batch
    }
}
