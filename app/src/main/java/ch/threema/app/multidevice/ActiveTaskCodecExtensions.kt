package ch.threema.app.multidevice

import ch.threema.base.utils.getThreemaLogger
import ch.threema.domain.protocol.multidevice.MultiDeviceKeys
import ch.threema.domain.taskmanager.ActiveTaskCodec
import ch.threema.domain.taskmanager.createTransaction
import ch.threema.protobuf.d2d.TransactionScope

private val logger = getThreemaLogger("ActiveTaskCodecExtensions")

/**
 * Runs the [block] in a transaction if multi device is enabled, otherwise runs it without a transaction.
 */
suspend fun <R> ActiveTaskCodec.runInTransactionIfMdEnabled(
    multiDeviceManager: MultiDeviceManager,
    scope: TransactionScope.Scope,
    ttl: UInt,
    precondition: (suspend () -> Boolean)? = null,
    block: (suspend () -> R),
): Result<R> = if (multiDeviceManager.isMultiDeviceActive) {
    runInTransaction(
        keys = multiDeviceManager.propertiesProvider.get().keys,
        scope = scope,
        ttl = ttl,
        precondition = precondition,
        block = block,
    )
} else {
    runWithoutTransaction(block)
}

private suspend fun <R> ActiveTaskCodec.runInTransaction(
    keys: MultiDeviceKeys,
    scope: TransactionScope.Scope,
    ttl: UInt,
    precondition: (suspend () -> Boolean)? = null,
    block: (suspend () -> R),
): Result<R> = try {
    val result = createTransaction(
        keys = keys,
        scope = scope,
        ttl = ttl,
        precondition = precondition,
    ).execute(block)
    Result.success(result)
} catch (e: Exception) {
    logger.warn("Could not run block inside of the transaction", e)
    Result.failure(e)
}

private suspend fun <R> runWithoutTransaction(block: (suspend () -> R)) = try {
    Result.success(block())
} catch (e: Exception) {
    logger.warn("Could not run block outside of the transaction")
    Result.failure(e)
}
