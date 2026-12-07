package ch.threema.app.voip

import ch.threema.app.startup.AppStartupMonitor
import ch.threema.base.utils.getThreemaLogger
import ch.threema.common.TimeProvider
import ch.threema.common.minus
import ch.threema.data.datatypes.CallInitiator
import ch.threema.data.datatypes.CallMessageEvent
import ch.threema.data.datatypes.CallMessageOrigin
import ch.threema.data.datatypes.CallRecord
import ch.threema.data.datatypes.CallRecordChange
import ch.threema.data.datatypes.CallTimeouts
import ch.threema.data.datatypes.state
import ch.threema.data.models.CallRecordDataFactory
import ch.threema.data.repositories.ContactModelRepository
import ch.threema.domain.types.IdentityString
import ch.threema.logging.logAndReportError
import ch.threema.storage.factories.CallRecordFactory
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private val logger = getThreemaLogger("CallTracker")

/**
 * Tracks calls and manages the voip call status messages based on its observations.
 */
class CallTracker(
    private val appStartupMonitor: AppStartupMonitor,
    private val callRecordFactory: CallRecordFactory,
    private val contactModelRepository: ContactModelRepository,
    private val voipStatusMessageWriter: VoipStatusMessageWriter,
    private val timeProvider: TimeProvider,
) {
    private val mutex = Mutex()

    /**
     * Records the given [event] observed from the [origin] and updates the [CallRecord] accordingly.
     *
     * Suspends until the app is ready, see [AppStartupMonitor.awaitAll].
     * If no contact with the [CallRecord.peerIdentity] exists, nothing is recorded and a warning is logged.
     * Events are processed one at a time, as the read-modify-write is protected by [mutex].
     * A row that does not exist yet is created, with the [CallRecord.date] taken from the [event].
     * A record that is not changed by the [event] is not written.
     * If the [event] closes the record, the voip call status message is written by the [voipStatusMessageWriter].
     * The processed [event], the resulting [CallRecordChange], and the state of the record are logged.
     * Any error is logged and reported, but never thrown to the caller.
     */
    suspend fun record(event: CallMessageEvent, origin: CallMessageOrigin) {
        appStartupMonitor.awaitAll()

        if (!contactModelRepository.existsByIdentity(event.peerIdentity)) {
            logger.warn("No contact with identity {}, not recording call event for call {}", event.peerIdentity, event.callId)
            return
        }
        mutex.withLock {
            try {
                val oldRecord = callRecordFactory.read(event.callId, event.peerIdentity)
                    ?.let(CallRecordDataFactory::toDataType)
                    ?: CallRecord(
                        callId = event.callId,
                        peerIdentity = event.peerIdentity,
                        date = event.date,
                        initiator = CallInitiator.UNKNOWN,
                        ringingAt = null,
                        answeredAt = null,
                        outcome = null,
                    )
                val newRecord = oldRecord.apply(event, origin)
                val change = CallRecordChange.classify(oldRecord, newRecord)
                if (change == CallRecordChange.UPDATED || change == CallRecordChange.CLOSED) {
                    callRecordFactory.createOrUpdate(CallRecordDataFactory.toDbType(newRecord))
                }
                if (change == CallRecordChange.CLOSED) {
                    voipStatusMessageWriter.write(newRecord, event.date)
                }

                logger.info("[cid={}]: {} from {}: {}, state {}", newRecord.callId, event, origin, change, newRecord.state)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.logAndReportError("Could not record call event of type {}", event::class.simpleName, e)
            }
        }
    }

    /**
     * Whether a call with the given [peerIdentity] is currently open, i.e. running or being initialized.
     *
     * A call is open as long as no outcome has been determined for it, i.e. until it is rejected, hung up, or expired.
     */
    fun hasOpenCallFor(peerIdentity: IdentityString): Boolean =
        callRecordFactory.readOpen().any { it.peerIdentity == peerIdentity }

    /**
     * Whether the call with the given [callId] and [peerIdentity] can still be answered (accepted or rejected), see [CallRecord.canBeAnswered].
     *
     * Returns false if no call with the [callId] and [peerIdentity] is recorded.
     */
    fun canBeAnswered(callId: Long, peerIdentity: IdentityString): Boolean {
        val record = callRecordFactory.read(callId, peerIdentity)?.let(CallRecordDataFactory::toDataType) ?: return false
        return record.canBeAnswered
    }

    /**
     * Closes all open calls that are expired at the current time and writes their voip call status message.
     *
     * This is the single place where calls are expired. It must only be called when the device is caught up, i.e. when no call messages are in
     * transit anymore; otherwise a call that was answered or ended on a linked device could be closed prematurely.
     * The status message of an expired call is dated at the call's [CallRecord.timeout], not at the current time.
     */
    suspend fun expireOverdueCalls() {
        mutex.withLock {
            try {
                callRecordFactory.readOpen()
                    .map(CallRecordDataFactory::toDataType)
                    .forEach { callRecord ->
                        expire(callRecord)
                    }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.logAndReportError("Could not expire overdue calls", e)
            }
        }
    }

    /**
     * Closes the given [record] if it is expired at the current time and writes its voip call status message.
     *
     * Any error is logged and reported, but never thrown to the caller, so one failing call does not prevent the expiry of the other calls.
     */
    private suspend fun expire(record: CallRecord) {
        try {
            val timeout = record.timeout ?: return
            val newRecord = record.expire(timeProvider.get())
            if (newRecord != record) {
                callRecordFactory.createOrUpdate(CallRecordDataFactory.toDbType(newRecord))
                voipStatusMessageWriter.write(newRecord, timeout)
                logger.info("[cid={}]: expired, timeout {}, state {}", newRecord.callId, timeout, newRecord.state)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logger.logAndReportError("Could not expire call {}", record.callId, e)
        }
    }

    /**
     * Deletes all calls that are older than [CallTimeouts.retention], regardless of their outcome.
     *
     * This is the single place where calls are pruned. It is called once per unlock. A call that is open and older than the retention is stale by
     * definition, as it should have been closed by [expireOverdueCalls] long before.
     */
    suspend fun pruneOldCalls() {
        mutex.withLock {
            try {
                val cutoff = timeProvider.get() - CallTimeouts.retention
                val deleted = callRecordFactory.deleteOlderThan(cutoff)
                if (deleted > 0) {
                    logger.info("Pruned {} call records older than {}", deleted, cutoff)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logger.logAndReportError("Could not prune old calls", e)
            }
        }
    }
}
