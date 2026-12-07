package ch.threema.app.voip

import androidx.annotation.VisibleForTesting
import ch.threema.app.services.ContactService
import ch.threema.app.services.MessageService
import ch.threema.app.startup.AppStartupMonitor
import ch.threema.base.utils.getThreemaLogger
import ch.threema.common.minus
import ch.threema.data.IdentityProvider
import ch.threema.data.datatypes.CallInitiator
import ch.threema.data.datatypes.CallOutcome
import ch.threema.data.datatypes.CallRecord
import ch.threema.domain.protocol.csp.messages.voip.VoipCallAnswerData
import ch.threema.logging.logAndReportError
import ch.threema.storage.models.data.status.VoipStatusDataModel
import java.time.Instant
import kotlin.time.Duration

private val logger = getThreemaLogger("VoipStatusMessageWriter")

/**
 * The parameters of the voip call status message for a closed [CallRecord].
 *
 * @property status   The [VoipStatusDataModel] to be stored.
 * @property isOutbox Whether the message belongs to the outbox, i.e. the call was initiated by the user.
 * @property isRead   Whether the message is marked as read.
 */
internal data class VoipStatusMessageParameters(
    val status: VoipStatusDataModel,
    val isOutbox: Boolean,
    val isRead: Boolean,
)

/**
 * Derives the parameters of the voip call status message for this record, or returns `null` if the record is not closed.
 *
 * The outcome and the initiator determine the status, whether the message belongs to the outbox, and whether it is marked as read:
 * - [CallOutcome.ENDED] is a finished status with the duration between [CallRecord.answeredAt] and [closureDate], if the call was answered
 *   and the duration is positive, otherwise an aborted status. It is always read.
 * - [CallOutcome.MISSED] is a missed status, dated at [closureDate], and unread.
 * - [CallOutcome.REJECTED] is a rejected status, and read.
 * - [CallOutcome.REJECTED_TIMEOUT] is a rejected status for calls initiated by the user, and unread, otherwise a missed status.
 * - [CallOutcome.REJECTED_UNKNOWN] is a rejected status for calls initiated by the user, and read, otherwise a missed status.
 */
@VisibleForTesting
internal fun CallRecord.deriveVoipStatusMessageParameters(closureDate: Instant): VoipStatusMessageParameters? {
    val outcome = outcome ?: return null
    val isOutbox = initiator == CallInitiator.ME

    fun missed() = VoipStatusMessageParameters(
        status = VoipStatusDataModel.createMissed(callId, closureDate),
        isOutbox = false,
        isRead = false,
    )

    val duration = answeredAt
        ?.let { closureDate - it }
        ?.takeIf { it > Duration.ZERO }

    return when (outcome) {
        CallOutcome.ENDED ->
            if (duration != null) {
                VoipStatusMessageParameters(
                    status = VoipStatusDataModel.createFinished(callId, duration),
                    isOutbox = isOutbox,
                    isRead = true,
                )
            } else {
                VoipStatusMessageParameters(
                    status = VoipStatusDataModel.createAborted(callId),
                    isOutbox = isOutbox,
                    isRead = true,
                )
            }

        CallOutcome.MISSED -> missed()

        CallOutcome.REJECTED -> VoipStatusMessageParameters(
            status = VoipStatusDataModel.createRejected(callId, VoipCallAnswerData.RejectReason.REJECTED),
            isOutbox = isOutbox,
            isRead = true,
        )

        CallOutcome.REJECTED_TIMEOUT ->
            if (isOutbox) {
                VoipStatusMessageParameters(
                    status = VoipStatusDataModel.createRejected(callId, VoipCallAnswerData.RejectReason.TIMEOUT),
                    isOutbox = true,
                    isRead = false,
                )
            } else {
                missed()
            }

        CallOutcome.REJECTED_UNKNOWN ->
            if (isOutbox) {
                VoipStatusMessageParameters(
                    status = VoipStatusDataModel.createRejected(callId, VoipCallAnswerData.RejectReason.UNKNOWN),
                    isOutbox = true,
                    isRead = true,
                )
            } else {
                missed()
            }
    }
}

/**
 * Generates and stores the voip call status message for a closed call record.
 * This is the single place where voip call status messages are created.
 */
class VoipStatusMessageWriter(
    private val appStartupMonitor: AppStartupMonitor,
    private val contactService: ContactService,
    private val identityProvider: IdentityProvider,
    private val messageService: MessageService,
) {
    /**
     * Creates and stores the voip call status message for the given [record] that was closed at [closureDate].
     *
     * Suspends until the app is ready, see [AppStartupMonitor.awaitAll].
     * Nothing is done for a record that is not closed or if no contact with the [CallRecord.peerIdentity] exists.
     * Any error is logged and reported, but never thrown to the caller.
     */
    suspend fun write(record: CallRecord, closureDate: Instant) {
        appStartupMonitor.awaitAll()
        try {
            val parameters = record.deriveVoipStatusMessageParameters(closureDate) ?: return
            if (record.peerIdentity == identityProvider.getIdentityString()) {
                logger.error("Could not write call status message of call {} to ourselves", record.callId)
                return
            }
            val receiver = contactService.createReceiver(record.peerIdentity)
                ?: run {
                    logger.error("No contact with identity {}, not writing call status message of call {}", record.peerIdentity, record.callId)
                    return
                }
            messageService.createVoipStatus(parameters.status, receiver, parameters.isOutbox, parameters.isRead)
        } catch (exception: Exception) {
            logger.logAndReportError("Could not write call status message of call {}", record.callId, exception)
        }
    }
}
