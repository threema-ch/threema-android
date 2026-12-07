package ch.threema.data.models

import ch.threema.base.utils.getThreemaLogger
import ch.threema.data.datatypes.CallInitiator
import ch.threema.data.datatypes.CallOutcome
import ch.threema.data.datatypes.CallRecord
import ch.threema.data.storage.DbCallRecord
import ch.threema.logging.logAndReportError

private val logger = getThreemaLogger("CallRecordDataFactory")

internal object CallRecordDataFactory :
    ModelDataFactory<CallRecord, DbCallRecord> {
    override fun toDbType(value: CallRecord): DbCallRecord = DbCallRecord(
        callId = value.callId,
        peerIdentity = value.peerIdentity,
        date = value.date,
        initiator = value.initiator.serializedValue,
        ringingAt = value.ringingAt,
        answeredAt = value.answeredAt,
        outcome = value.outcome?.serializedValue,
    )

    override fun toDataType(value: DbCallRecord): CallRecord = CallRecord(
        callId = value.callId,
        peerIdentity = value.peerIdentity,
        date = value.date,
        initiator = value.initiator.toCallInitiator(),
        ringingAt = value.ringingAt,
        answeredAt = value.answeredAt,
        outcome = value.outcome?.toCallOutcome(),
    )

    private fun Int.toCallInitiator(): CallInitiator =
        CallInitiator.deserialize(this) ?: run {
            logger.logAndReportError("Could not deserialize call initiator value {}", this)
            CallInitiator.UNKNOWN
        }

    private fun Int.toCallOutcome(): CallOutcome? =
        CallOutcome.deserialize(this) ?: run {
            logger.logAndReportError("Could not deserialize call outcome value {}", this)
            null
        }
}
