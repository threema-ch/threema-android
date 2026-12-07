package ch.threema.app.backuprestore.libthreema

import org.koin.dsl.module
import org.koin.plugin.module.dsl.factory
import org.koin.plugin.module.dsl.single

val backupFeatureModule = module {
    // Create backup
    single<BackupCreateManager>()
    single<BackupCreateStateManager>()
    factory<BackupCreateJob.Creator>()
    factory<BackupCreateService.Scheduler>()

    // Restore backup
    single<BackupRestoreManager>()
    single<BackupRestoreStateManager>()
    factory<BackupRestoreJob.Creator>()
    factory<BackupRestoreService.Scheduler>()
    factory<BackupRestoreFinalSteps>()
}
