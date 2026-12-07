package ch.threema.app.startup

import android.app.Activity
import ch.threema.base.utils.getThreemaLogger
import kotlin.time.Duration
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.android.ext.android.get
import org.koin.mp.KoinPlatformTools

private val logger = getThreemaLogger("AppStartupUtil")

/**
 * Checks whether the app is fully ready for normal operation, which includes that all pending database updates, system updates etc. have completed
 * successfully.
 *
 * This is meant as a convenience function to use in places where the app's readiness needs to be checked once. If you need to check for readiness
 * repeatedly inside a component, it is better to declare [AppStartupMonitor] as a dependency and call [AppStartupMonitor.isReady] on it directly
 * to avoid the repeated overhead of requesting an instance from Koin.
 */
fun isAppReady(): Boolean =
    KoinPlatformTools.defaultContext().get().get<AppStartupMonitor>().isReady()

/**
 * Waits until the app is fully ready for normal operation
 *
 * @see isAppReady
 */
suspend fun awaitAppReady() {
    KoinPlatformTools.defaultContext().get().get<AppStartupMonitor>().awaitAll()
}

/**
 * See [awaitAppReady] for details.
 *
 * Waits at most [timeout]. Returns null if the timeout is exceeded for convenient early returns using the ?: operator.
 */
suspend inline fun awaitAppReadyWithTimeout(timeout: Duration): Unit? =
    withTimeoutOrNull(timeout) {
        awaitAppReady()
    }

/**
 * Checks whether the app still needs to get ready (e.g. by wrapping up database migrations) before the
 * calling activity can be displayed.
 *
 * Must be called from an activity's onCreate method, as early as possibly but after the super class's onCreate was called.
 * If true is returned, the calling activity must immediately stop its own initialization and must not access any services.
 * In this case the current activity will be finished and instead the [AppStartupActivity] will be shown.
 * Once the app is ready, the calling activity will be recreated.
 *
 * This should be used sparingly, as it can be disruptive to the user flow, leading to bad UX and potentially even lost UI state.
 *
 * Activities that make use of a [ch.threema.app.framework.BaseViewModel] should not
 * need this, as the VM handles the waiting for the app to be ready already. Activities that implement
 * [ch.threema.app.activities.ThreemaLegacyActivity] should also not need this, as the activity already performs a readiness check.
 */
fun Activity.finishAndRestartLaterIfNotReady(): Boolean {
    if (isFinishing) {
        // If the activity is already finishing, there's no point in waiting or recreating the activity later
        return true
    }
    if (get<AppStartupMonitor>().isReady()) {
        return false
    }

    startActivity(AppStartupActivity.createIntent(this, intent))
    finish()
    return true
}
