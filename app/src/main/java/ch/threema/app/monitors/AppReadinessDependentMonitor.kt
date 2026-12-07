package ch.threema.app.monitors

import ch.threema.app.startup.AppStartupMonitor

/**
 * A variation of [Monitor] which should only run while the app is in a 'ready' state, i.e., the master key is unlocked and all components
 * that depend (e.g. the database) on it are available.
 */
abstract class AppReadinessDependentMonitor(
    name: String,
    private val appStartupMonitor: AppStartupMonitor,
) : Monitor(name) {
    final override suspend fun run() {
        appStartupMonitor.repeatWhenReady {
            runWhenAppReady()
        }
    }

    /**
     * Runs every time the app becomes ready, and is canceled whenever the app is no longer ready
     */
    abstract suspend fun runWhenAppReady()
}
