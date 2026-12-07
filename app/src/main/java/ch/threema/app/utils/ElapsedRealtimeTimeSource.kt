package ch.threema.app.utils

import android.os.SystemClock
import kotlin.time.AbstractLongTimeSource
import kotlin.time.DurationUnit

/**
 * A monotonic [kotlin.time.TimeSource] that, unlike [kotlin.time.TimeSource.Monotonic],
 * keeps counting while the device is in deep sleep.
 *
 * Use this whenever a duration must match real elapsed time, e.g. for server-issued
 * tokens with a limited lifetime.
 */
object ElapsedRealtimeTimeSource : AbstractLongTimeSource(DurationUnit.NANOSECONDS) {
    override fun read(): Long = SystemClock.elapsedRealtimeNanos()
}
