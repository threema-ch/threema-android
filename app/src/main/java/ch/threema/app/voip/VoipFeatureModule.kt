package ch.threema.app.voip

import ch.threema.app.voip.activities.CallActivityHelper
import ch.threema.app.voip.util.CallIdGenerator
import ch.threema.app.voip.util.VoipMessageSender
import ch.threema.app.voip.viewmodel.GroupCallViewModel
import org.koin.dsl.module
import org.koin.plugin.module.dsl.factory
import org.koin.plugin.module.dsl.single
import org.koin.plugin.module.dsl.viewModel
import org.koin.plugin.module.dsl.worker

val voipFeatureModule = module {
    factory<CallActivityHelper>()
    factory<CallIdGenerator>()
    factory<CallExpiryMonitor>()
    factory<CallRecordPruneMonitor>()
    viewModel<GroupCallViewModel>()

    single<CallTracker>()
    single<VoipMessageSender>()
    single<VoipStatusMessageWriter>()

    factory<CallRejectWorker.Scheduler>()
    worker<CallRejectWorker>()
}
