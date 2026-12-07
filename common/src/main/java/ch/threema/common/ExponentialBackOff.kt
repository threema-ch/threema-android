package ch.threema.common

import kotlin.math.pow
import kotlin.time.Duration

fun exponentialBackOff(base: Duration, factor: Double, exponent: Int): Duration =
    base * factor.pow(exponent)
