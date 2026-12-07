package ch.threema.app.spamreporting

import org.koin.dsl.module
import org.koin.plugin.module.dsl.factory

val spamReportingFeatureModule = module {
    factory<SpamReportingApiClient>()
}
