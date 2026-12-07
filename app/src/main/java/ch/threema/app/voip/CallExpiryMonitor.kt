package ch.threema.app.voip

import ch.threema.app.monitors.AppReadinessDependentMonitor
import ch.threema.app.startup.AppStartupMonitor
import ch.threema.common.whenever
import ch.threema.domain.taskmanager.QueueSendCompleteState
import ch.threema.domain.taskmanager.ReflectionQueueDryState
import ch.threema.domain.taskmanager.TaskManager
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.merge

/**
 * Expires calls that are never terminated by a message, every time the app is caught up, i.e. no call message is in transit anymore, and it is safe
 * to close calls based on the absence of a terminal message.
 *
 * The monitor waits until the app is ready and caught up. If that is the case, the [CallTracker] is asked to expire all overdue calls. This also
 * happens on the first caught-up moment after (re)connecting.
 */
class CallExpiryMonitor(
    private val callTracker: CallTracker,
    private val taskManager: TaskManager,
    appStartupMonitor: AppStartupMonitor,
) : AppReadinessDependentMonitor("CallExpiryMonitor", appStartupMonitor) {

    override suspend fun runWhenAppReady() {
        watchCaughtUp(
            queueSendComplete = taskManager.watchQueueSendComplete(),
            reflectionQueueDry = taskManager.watchReflectionQueueDry(),
        ).collect {
            callTracker.expireOverdueCalls()
        }
    }

    /**
     * Emits every time the app transitions to the caught-up state, i.e. no call message is in transit anymore.
     */
    private fun watchCaughtUp(
        queueSendComplete: StateFlow<QueueSendCompleteState>,
        reflectionQueueDry: StateFlow<ReflectionQueueDryState>,
    ): Flow<Unit> =
        merge(
            queueSendComplete.whenever(QueueSendCompleteState.DRY),
            reflectionQueueDry.whenever(ReflectionQueueDryState.DRY),
        )
}
