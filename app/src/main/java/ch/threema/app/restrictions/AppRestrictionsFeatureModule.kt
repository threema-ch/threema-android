package ch.threema.app.restrictions

import org.koin.dsl.module
import org.koin.plugin.module.dsl.factory
import org.koin.plugin.module.dsl.single
import org.koin.plugin.module.dsl.worker

val appRestrictionsFeatureModule = module {
    worker<ApplyAppRestrictionsWorker>()
    factory<ApplyAppRestrictionsWorker.Scheduler>()
    single<AppRestrictions>()
}
