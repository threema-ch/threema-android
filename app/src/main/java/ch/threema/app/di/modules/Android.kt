package ch.threema.app.di.modules

import android.content.Context
import android.content.SharedPreferences
import android.media.AudioManager
import android.os.PowerManager
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.getSystemService
import androidx.preference.PreferenceManager
import androidx.work.WorkManager
import org.koin.dsl.module

/**
 * Provides components from the Android SDK or from Android libraries
 */
val androidModule = module {
    factory<SharedPreferences> { PreferenceManager.getDefaultSharedPreferences(get()) }
    factory<WorkManager> { WorkManager.getInstance(get()) }
    factory<PowerManager> { get<Context>().getSystemService<PowerManager>()!! }
    factory<AudioManager> { get<Context>().getSystemService<AudioManager>()!! }
    factory<NotificationManagerCompat> { NotificationManagerCompat.from(get<Context>()) }
}
