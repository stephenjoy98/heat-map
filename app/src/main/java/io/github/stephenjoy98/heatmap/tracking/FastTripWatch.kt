package io.github.stephenjoy98.heatmap.tracking

/**
 * Notices from the dots alone when you're on something faster than any drive, and when that trip is over. Kept free of
 * Android so it can be unit-tested; [FastTrip] acts on what it says.
 */
class FastTripWatch {
    enum class Event {
        NONE,
        /** Fast for [ASK_AFTER_M]: ask what kind of trip it is. */
        ASK,
        /** The trip has ended: what was picked for it no longer holds, and the next one is asked about again. */
        OVER,
    }

    /** When this trip first went fast (ms), 0 while it hasn't. */
    var fastSince = 0L
        private set

    private var asked = false
    private var fastMeters = 0.0
    private var slowSince = 0L

    /**
     * A dot at [time], [meters] and [seconds] after the one before. [picked]: a mode picked in the pop-up is in use.
     * [flying]: that mode (or the best guess while it's still asking) is a flight, which ends when the plane has landed;
     * trains slow down between stations, so any other trip only ends once you've stood still or walked for a while.
     */
    fun step(time: Long, meters: Double, seconds: Double, picked: Boolean, flying: Boolean): Event {
        if (seconds <= 0) return Event.NONE
        val speed = meters / seconds
        if (speed > FAST_MPS) {
            slowSince = 0L
            // A flight without GPS shows up as one long hop once it's over: that's for the Questions tab.
            if (seconds > MAX_HOP_SEC) return Event.NONE
            if (fastSince == 0L) fastSince = time - (seconds * 1000).toLong()
            fastMeters += meters
            if (!asked && !picked && fastMeters >= ASK_AFTER_M) {
                asked = true
                return Event.ASK
            }
            return Event.NONE
        }
        if (!asked && !picked) {
            // Not fast for long: a few GPS wobbles on a drive mustn't add up to a question.
            if (speed < LANDED_MPS) reset()
            return Event.NONE
        }
        if (speed >= if (flying) LANDED_MPS else STOPPED_MPS) {
            slowSince = 0L
            return Event.NONE
        }
        if (slowSince == 0L) slowSince = time
        if (time - slowSince < if (flying) LANDED_FOR_MS else STOPPED_FOR_MS) return Event.NONE
        reset()
        return Event.OVER
    }

    private fun reset() {
        fastSince = 0L
        fastMeters = 0.0
        slowSince = 0L
        asked = false
    }

    companion object {
        /** About 200 km/h. */
        const val FAST_MPS = 55.0
        /** About 360 km/h: above it a flight is likelier than a train. */
        const val FLIGHT_MPS = 100.0
        private const val ASK_AFTER_M = 5_000.0
        private const val MAX_HOP_SEC = 60.0
        // Planes touch down at 60 m/s or more, and no drive from the airport goes 40.
        private const val LANDED_MPS = 40.0
        private const val LANDED_FOR_MS = 3 * 60_000L
        // Slower than a jog, for longer than a train waits at a station.
        private const val STOPPED_MPS = 3.0
        private const val STOPPED_FOR_MS = 6 * 60_000L
    }
}
