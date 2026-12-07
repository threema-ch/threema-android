package ch.threema.app.voip.receivers

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import ch.threema.android.buildBroadcastReceiverIntent
import ch.threema.app.voip.CallRejectWorker
import ch.threema.base.utils.getThreemaLogger
import ch.threema.domain.protocol.csp.messages.voip.VoipCallAnswerData
import ch.threema.domain.types.IdentityString
import org.koin.core.component.KoinComponent
import org.koin.core.component.inject

private val logger = getThreemaLogger("CallRejectReceiver")

class CallRejectReceiver : BroadcastReceiver(), KoinComponent {

    private val callRejectWorkerScheduler: CallRejectWorker.Scheduler by inject()

    override fun onReceive(context: Context?, intent: Intent) {
        logger.info("Received broadcast to reject call")
        callRejectWorkerScheduler.schedule(
            identity = intent.getStringExtra(EXTRA_CONTACT_IDENTITY)
                ?: return,
            callId = intent.getLongExtra(EXTRA_CALL_ID, 0L),
            rejectReason = intent.getByteExtra(EXTRA_REJECT_REASON, VoipCallAnswerData.RejectReason.UNKNOWN),
        )
    }

    companion object {
        private const val EXTRA_CONTACT_IDENTITY = "CONTACT_IDENTITY"
        private const val EXTRA_CALL_ID = "CALL_ID"
        private const val EXTRA_REJECT_REASON = "REJECT_REASON"

        @JvmStatic
        fun buildIntent(context: Context, identity: IdentityString, callId: Long, rejectReason: Byte) =
            buildBroadcastReceiverIntent<CallRejectReceiver>(context) {
                putExtra(EXTRA_CONTACT_IDENTITY, identity)
                putExtra(EXTRA_CALL_ID, callId)
                putExtra(EXTRA_REJECT_REASON, rejectReason)
            }
    }
}
