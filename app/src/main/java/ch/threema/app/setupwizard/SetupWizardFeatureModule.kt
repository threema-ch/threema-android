package ch.threema.app.setupwizard

import ch.threema.app.setupwizard.usecases.GetRestoreProgressUseCase
import org.koin.dsl.module
import org.koin.plugin.module.dsl.factory
import org.koin.plugin.module.dsl.viewModel

val setupWizardFeatureModule = module {
    viewModel<RestoreLocalDataBackupViewModel>()
    factory<GetRestoreProgressUseCase>()
}
