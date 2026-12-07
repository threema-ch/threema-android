package ch.threema.app.workers

import android.content.Context
import androidx.work.*
import ch.threema.android.buildOneTimeWorkRequest
import ch.threema.android.setInputData
import ch.threema.app.GlobalAppState
import ch.threema.app.preference.service.PreferenceService
import ch.threema.app.services.DeviceService
import ch.threema.app.services.LifetimeService
import ch.threema.app.services.withConnection
import ch.threema.app.startup.awaitAppReadyWithTimeout
import ch.threema.base.utils.getThreemaLogger
import ch.threema.domain.taskmanager.TaskManager
import kotlin.time.Duration.Companion.seconds

private val logger = getThreemaLogger("ConnectivityChangeWorker")

class ConnectivityChangeWorker(
    context: Context,
    workerParameters: WorkerParameters,
    private val preferenceService: PreferenceService,
    private val deviceService: DeviceService,
    private val taskManager: TaskManager,
    private val lifetimeService: LifetimeService,
    private val globalAppState: GlobalAppState,
) : CoroutineWorker(context, workerParameters) {

    override suspend fun doWork(): Result {
        if (globalAppState.specialMode != null) {
            return Result.retry()
        }
        awaitAppReadyWithTimeout(timeout = 20.seconds)
            ?: return Result.retry()

        val networkState = inputData.getString(EXTRA_NETWORK_STATE)

        val isOnline = deviceService.isOnline()
        val wasOnline = preferenceService.getLastOnlineStatus()
        preferenceService.setLastOnlineStatus(isOnline)

        logger.info("Network state = {}", networkState)
        if (isOnline == wasOnline) {
            return Result.success()
        }

        logger.info("Device is now {}", if (isOnline) "ONLINE" else "OFFLINE")

        // if there are pending messages in the queue, go online for a moment to send them
        try {
            if (isOnline && taskManager.hasPendingTasks()) {
                logger.info("Messages in queue; acquiring connection")
                lifetimeService.withConnection(SOURCE_TAG, linger = MESSAGE_SEND_TIME)
            }
        } catch (e: Exception) {
            logger.error("Failed to process pending tasks", e)
        }
        return Result.success()
    }

    companion object {
        private val MESSAGE_SEND_TIME = 30.seconds
        private const val EXTRA_NETWORK_STATE = "NETWORK_STATE"
        private const val SOURCE_TAG = "connectivityChange"

        fun buildWorkRequest(networkState: String): OneTimeWorkRequest =
            buildOneTimeWorkRequest<ConnectivityChangeWorker> {
                setInputData {
                    putString(EXTRA_NETWORK_STATE, networkState)
                }
            }
    }
}
