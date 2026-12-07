package ch.threema.app.voip

import ch.threema.app.monitors.AppReadinessDependentMonitor
import ch.threema.app.startup.AppStartupMonitor

/**
 * Prunes calls that are older than the retention period, once per unlock.
 *
 * The monitor runs every time the app becomes ready, and then asks the [CallTracker] to delete all call records that are older than the retention
 * period. It also runs on the first unlock after the app has been locked, so rows that outlived the retention while locked are deleted then.
 */
class CallRecordPruneMonitor(
    private val callTracker: CallTracker,
    appStartupMonitor: AppStartupMonitor,
) : AppReadinessDependentMonitor("CallRecordPruneMonitor", appStartupMonitor) {

    override suspend fun runWhenAppReady() {
        callTracker.pruneOldCalls()
    }
}
