package ch.threema.app.files

import org.koin.dsl.module
import org.koin.plugin.module.dsl.factory
import org.koin.plugin.module.dsl.single
import org.koin.plugin.module.dsl.worker

val filesFeatureModule = module {
    single<AppDirectoryProvider>()
    factory<AppLogoFileHandleProvider>()
    factory<MessageFileHandleProvider>()
    factory<GroupProfilePictureFileHandleProvider>()
    factory<ProfilePictureFileHandleProvider>()
    factory<WallpaperFileHandleProvider>()

    worker<TempFilesCleanupWorker>()
    factory<TempFilesCleanupWorker.Scheduler>()
}
