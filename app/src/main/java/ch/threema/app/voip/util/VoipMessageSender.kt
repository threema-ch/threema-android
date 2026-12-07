package ch.threema.app.voip.util

import androidx.annotation.WorkerThread
import ch.threema.app.startup.awaitAppReady
import ch.threema.app.tasks.OutgoingVoipCallAnswerMessageTask
import ch.threema.app.tasks.OutgoingVoipCallHangupMessageTask
import ch.threema.app.tasks.OutgoingVoipCallOfferMessageTask
import ch.threema.app.tasks.OutgoingVoipCallRingingMessageTask
import ch.threema.domain.protocol.csp.messages.voip.VoipCallAnswerData
import ch.threema.domain.protocol.csp.messages.voip.VoipCallHangupData
import ch.threema.domain.protocol.csp.messages.voip.VoipCallOfferData
import ch.threema.domain.protocol.csp.messages.voip.VoipCallRingingData
import ch.threema.domain.taskmanager.ActiveTask
import ch.threema.domain.taskmanager.TaskManager
import ch.threema.domain.types.IdentityString
import kotlinx.coroutines.runBlocking

class VoipMessageSender(
    private val taskManager: TaskManager,
) {
    @WorkerThread
    fun sendVoipOfferMessageBlocking(voipCallOfferData: VoipCallOfferData, toIdentity: IdentityString): Boolean = runBlocking {
        sendVoipOfferMessage(
            voipCallOfferData = voipCallOfferData,
            toIdentity = toIdentity,
        )
    }

    private suspend fun sendVoipOfferMessage(voipCallOfferData: VoipCallOfferData, toIdentity: IdentityString): Boolean {
        val task = OutgoingVoipCallOfferMessageTask(
            voipCallOfferData = voipCallOfferData,
            toIdentity = toIdentity,
        )

        return scheduleAndAwaitTask(task)
    }

    @WorkerThread
    fun sendVoipCallAnswerMessageBlocking(voipCallAnswerData: VoipCallAnswerData, toIdentity: IdentityString): Boolean = runBlocking {
        sendVoipCallAnswerMessage(
            voipCallAnswerData = voipCallAnswerData,
            toIdentity = toIdentity,
        )
    }

    private suspend fun sendVoipCallAnswerMessage(voipCallAnswerData: VoipCallAnswerData, toIdentity: IdentityString): Boolean {
        val task = OutgoingVoipCallAnswerMessageTask(
            voipCallAnswerData = voipCallAnswerData,
            toIdentity = toIdentity,
        )

        return scheduleAndAwaitTask(task)
    }

    fun scheduleVoipCallRingingMessage(voipCallRingingData: VoipCallRingingData, toIdentity: IdentityString) {
        val task = OutgoingVoipCallRingingMessageTask(
            voipCallRingingData = voipCallRingingData,
            toIdentity = toIdentity,
        )

        taskManager.schedule(task)
    }

    fun scheduleVoipCallHangupMessage(voipCallHangupData: VoipCallHangupData, toIdentity: IdentityString) {
        val task = OutgoingVoipCallHangupMessageTask(
            voipCallHangupData = voipCallHangupData,
            toIdentity = toIdentity,
        )

        taskManager.schedule(task)
    }

    private suspend fun <T> scheduleAndAwaitTask(task: ActiveTask<T>): T {
        awaitAppReady()

        return taskManager.schedule(task).await()
    }
}
