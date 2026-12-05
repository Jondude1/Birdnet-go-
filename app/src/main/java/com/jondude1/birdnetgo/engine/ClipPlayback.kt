package com.jondude1.birdnetgo.engine

import android.os.SystemClock

/**
 * While a saved clip plays on the phone's speaker the microphone hears it, so the engine skips analysis
 * during playback (and for a moment after) instead of detecting the same bird again.
 */
object ClipPlayback {
    @Volatile var active = false
    @Volatile private var lastStopMs = 0L

    fun stopped() {
        active = false
        lastStopMs = SystemClock.elapsedRealtime()
    }

    fun blocked(): Boolean = active || SystemClock.elapsedRealtime() - lastStopMs < 3_500
}
