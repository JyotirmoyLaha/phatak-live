package com.phataklive.data

import kotlin.math.abs

/**
 * The time gate countdowns run on. A phone whose clock is set wrong would show a closed gate as open, so when the
 * internet's time differs clearly from the phone's, the difference is applied.
 */
object Clock {
    /** smaller differences are normal network delay */
    private const val TRUST_PHONE_SEC = 60L
    @Volatile private var offsetSec = 0L

    fun now(): Long = System.currentTimeMillis() / 1000 + offsetSec

    /** [serverEpochSec]: the time a web server reported in an answer that just arrived. */
    fun sync(serverEpochSec: Long) {
        val diff = serverEpochSec - System.currentTimeMillis() / 1000
        offsetSec = if (abs(diff) > TRUST_PHONE_SEC) diff else 0
    }
}
