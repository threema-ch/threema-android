package ch.threema.common

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class GetExponentialBackOffTimeTest {

    @Test
    fun `get exponential back-off times`() {
        assertEquals(
            30.seconds,
            exponentialBackOff(
                base = 30.seconds,
                factor = 2.0,
                exponent = 0,
            ),
        )
        assertEquals(
            1.minutes,
            exponentialBackOff(
                base = 30.seconds,
                factor = 2.0,
                exponent = 1,
            ),
        )
        assertEquals(
            2.minutes,
            exponentialBackOff(
                base = 30.seconds,
                factor = 2.0,
                exponent = 2,
            ),
        )
        assertEquals(
            4.minutes,
            exponentialBackOff(
                base = 30.seconds,
                factor = 2.0,
                exponent = 3,
            ),
        )
        assertEquals(
            32.minutes,
            exponentialBackOff(
                base = 30.seconds,
                factor = 2.0,
                exponent = 6,
            ),
        )
        assertEquals(
            1.minutes,
            exponentialBackOff(
                base = 1.minutes,
                factor = 1.5,
                exponent = 0,
            ),
        )
        assertEquals(
            1.5.minutes,
            exponentialBackOff(
                base = 1.minutes,
                factor = 1.5,
                exponent = 1,
            ),
        )
        assertEquals(
            2.25.minutes,
            exponentialBackOff(
                base = 1.minutes,
                factor = 1.5,
                exponent = 2,
            ),
        )
    }
}
