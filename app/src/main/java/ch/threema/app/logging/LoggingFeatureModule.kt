package ch.threema.app.logging

import ch.threema.app.BuildConfig
import ch.threema.logging.backend.DebugLogFileManager
import org.koin.dsl.module
import org.koin.plugin.module.dsl.factory
import org.koin.plugin.module.dsl.worker

val loggingFeatureModule = module {
    factory<AppVersionLogger>()
    factory<DebugLogHelper>()
    factory<ExitReasonLogger>()
    factory<DebugLogFileManager>()
    worker<DebugLogFileCleanupWorker>()

    factory {
        AppVersionHistoryManager(
            appContext = get(),
            timeProvider = get(),
            currentVersionName = BuildConfig.VERSION_NAME,
            currentVersionCode = BuildConfig.DEFAULT_VERSION_CODE,
        )
    }
}
