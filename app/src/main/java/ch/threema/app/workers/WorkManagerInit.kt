package ch.threema.app.workers

import android.content.Context
import androidx.work.Configuration
import androidx.work.DelegatingWorkerFactory
import androidx.work.WorkManager
import ch.threema.base.utils.getThreemaLogger
import ch.threema.logging.logAndReportError
import org.koin.androidx.workmanager.factory.KoinWorkerFactory

private val logger = getThreemaLogger("WorkManagerInit")

// WorkManager is initialized manually, so that a scheduling exception handler can be set. Without it, the app would crash when WorkManager fails to
// schedule a job (e.g. because the JobScheduler job limit has been reached due to orphaned jobs caused by a faulty OEM JobScheduler implementation).
fun initWorkManager(appContext: Context) {
    WorkManager.initialize(
        appContext,
        Configuration.Builder()
            .setWorkerFactory(
                DelegatingWorkerFactory().apply {
                    addFactory(KoinWorkerFactory())
                },
            )
            .setSchedulingExceptionHandler { e ->
                logger.logAndReportError("Failed to schedule WorkManager work", e)
            }
            .build(),
    )
}
