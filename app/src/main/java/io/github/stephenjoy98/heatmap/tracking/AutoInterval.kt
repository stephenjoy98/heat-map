package io.github.stephenjoy98.heatmap.tracking

import com.google.android.gms.location.DetectedActivity
import io.github.stephenjoy98.heatmap.data.PowerProfile

/**
 * Picks a recording interval from what the phone is doing: every second while moving fast (so routes trace
 * every turn of the road), a little less often on a bike or on foot, and sparse when sitting still to save
 * battery. The seconds for each come from the battery profile ([PowerProfile]); the constants below are the
 * standard ones, used by the User profile.
 */
object AutoInterval {
    const val VEHICLE_SEC = 1
    /** Planes and fast trains, whichever battery profile is on: at 250 m/s even one dot a second is 250 m apart. */
    const val FAST_SEC = 1
    const val CYCLE_SEC = 2
    const val WALK_SEC = 3
    const val UNKNOWN_SEC = 5
    const val STILL_SEC = 15
    const val LONG_STILL_SEC = 60

    private const val FAST_MPS = 55f

    private const val STILL_AFTER_MS = 3 * 60_000L
    private const val LONG_STILL_AFTER_MS = 20 * 60_000L

    /**
     * [activity] is the latest activity-recognition result (-1 if unknown), [speedMps] the recent speed if
     * known, and [stillForMs] how long recent fixes have stayed within a small radius.
     */
    fun choose(activity: Int, speedMps: Float?, stillForMs: Long, profile: PowerProfile = PowerProfile.USER): Int {
        val speed = speedMps ?: -1f
        return when {
            speed > FAST_MPS -> FAST_SEC
            activity == DetectedActivity.IN_VEHICLE || speed > 8f -> profile.vehicleSec
            activity == DetectedActivity.ON_BICYCLE || speed > 3f -> profile.cycleSec
            activity == DetectedActivity.WALKING || activity == DetectedActivity.RUNNING ||
                activity == DetectedActivity.ON_FOOT || speed > 0.7f -> profile.walkSec
            stillForMs > LONG_STILL_AFTER_MS -> profile.longStillSec
            activity == DetectedActivity.STILL || stillForMs > STILL_AFTER_MS -> profile.stillSec
            else -> profile.unknownSec
        }
    }
}
