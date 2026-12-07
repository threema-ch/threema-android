package ch.threema.app.voicemessage

import org.koin.dsl.module
import org.koin.plugin.module.dsl.factory
import org.koin.plugin.module.dsl.viewModel

val voiceMessageFeatureModule = module {
    viewModel<VoiceRecorderViewModel>()
    factory<VoiceRecorderAudioManager>()
}
