package ch.threema.domain.helpers

import ch.threema.common.stateFlowOf
import ch.threema.domain.taskmanager.LeaderState
import ch.threema.domain.taskmanager.QueueSendCompleteState
import ch.threema.domain.taskmanager.ReflectionQueueDryState
import ch.threema.domain.taskmanager.Task
import ch.threema.domain.taskmanager.TaskCodec
import ch.threema.domain.taskmanager.TaskManager
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.runBlocking

class ControlledTaskManager(
    scheduledTaskAssertions: List<(Task<*, TaskCodec>) -> Unit> = emptyList(),
    private val handle: TaskCodec = TransactionAckTaskCodec(),
) : TaskManager {
    private val mutableTaskAssertions = scheduledTaskAssertions.toMutableList()
    val pendingTaskAssertions: List<(Task<*, TaskCodec>) -> Unit> = mutableTaskAssertions

    fun setScheduledTaskAssertions(scheduledTaskAssertions: List<(Task<*, TaskCodec>) -> Unit>) {
        mutableTaskAssertions.clear()
        mutableTaskAssertions.addAll(scheduledTaskAssertions)
    }

    override fun <R> schedule(task: Task<R, TaskCodec>): Deferred<R> {
        // Assert that the task is expected
        if (mutableTaskAssertions.isEmpty()) {
            throw AssertionError("Did not expect a task to be scheduled, but got ${task.type}")
        }
        mutableTaskAssertions.removeAt(0).invoke(task)

        // Run the task and complete the deferred
        val completableDeferred = CompletableDeferred<R>()
        runBlocking {
            completableDeferred.complete(task.invoke(handle))
        }
        return completableDeferred
    }

    override fun hasPendingTasks() = false

    override fun watchQueueSendComplete(): StateFlow<QueueSendCompleteState> = stateFlowOf(QueueSendCompleteState.PENDING)

    override fun watchReflectionQueueDry(): StateFlow<ReflectionQueueDryState> = stateFlowOf(ReflectionQueueDryState.PENDING)

    override fun watchLeaderState(): StateFlow<LeaderState> = stateFlowOf(LeaderState.NOT_LEADER)
}
