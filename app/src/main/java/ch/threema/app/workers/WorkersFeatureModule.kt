package ch.threema.app.workers

import org.koin.dsl.module
import org.koin.plugin.module.dsl.factory
import org.koin.plugin.module.dsl.worker

val workersFeatureModule = module {
    factory<WorkerStartupScheduler>()
    worker<AutoDeleteWorker>()
    factory<AutoDeleteWorker.Scheduler>()
    worker<ContactUpdateWorker>()
    factory<ContactUpdateWorker.Scheduler>()
    worker<GatewayProfilePicturesWorker>()
    factory<GatewayProfilePicturesWorker.Scheduler>()
    worker<ShareTargetUpdateWorker>()
    factory<ShareTargetUpdateWorker.Scheduler>()
    worker<WorkSyncWorker>()
    factory<WorkSyncWorker.Scheduler>()
    factory<AppRestartWorker.Scheduler>()
    worker<AutostartWorker>()
    worker<ConnectivityChangeWorker>()
    worker<ThreemaSafeUploadWorker>()
}
