package io.github.stephenjoy98.heatmap.data

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/** Decides whether two consecutive fixes belong to the same route or start a new one. */
object TrackRules {
    private const val MIN_GAP_MS = 90_000L
    private const val MAX_GAP_MS = 15 * 60_000L
    // ~250 km/h: above it, a hop is a flight, a fast train or a glitch ([isBreakAt] tells them apart).
    private const val FAST_MPS = 70.0
    /** ~1,260 km/h over the ground: an airliner with a strong tailwind. Nothing people ride goes faster. */
    const val MAX_TRAVEL_MPS = 350.0
    // A real fast hop has another one next to it: planes and trains take a while to speed up and slow down.
    private const val FAST_NEIGHBOUR_MPS = 30.0
    // GPS jumps shorter than this don't break a route: road snapping (or the next fixes) put it right.
    private const val MIN_JUMP_BREAK_M = 1_000.0
    // Moving like a vehicle (3–100 m/s on average, fast trains included), a gap of up to this long is a tunnel or lost signal, not a
    // stop, so the route carries on and road snapping fills it in.
    private const val VEHICLE_GAP_MS = 10 * 60_000L
    // Without any fix for longer, covering this much ground this fast (~160 km/h on average) can only be a flight or a
    // fast train: phones often get no GPS in a plane, so the two ends are joined. Up to the longest flights.
    private const val FAST_GAP_MPS = 45.0
    private const val FAST_GAP_M = 50_000.0
    /** The longest a flight can go without a fix and still be joined up. */
    const val FAST_GAP_MS = 18 * 60 * 60_000L

    /**
     * Fixes are joined when the gap is at most three ticks (so one or two missed fixes don't break a
     * route), but never more than 15 minutes apart: hourly or daily samples are shown as dots,
     * because a straight line between them wouldn't follow any real road. At vehicle speed a gap of up to
     * 10 minutes (a tunnel) and GPS jumps under 1 km don't break a route either; road snapping straightens
     * them out. Nor does a long silence that covered ground only a plane or a fast train could ([isFastGap]).
     */
    fun isBreak(
        prevTime: Long, prevLat: Double, prevLon: Double,
        time: Long, lat: Double, lon: Double,
        intervalMs: Int,
    ): Boolean {
        val gap = time - prevTime
        if (gap <= 0) return true
        // Over the date line the flat map would draw the hop right across the world.
        if (abs(lon - prevLon) > 180) return true
        val meters = distanceMeters(prevLat, prevLon, lat, lon)
        val speed = meters / (gap / 1000.0)
        if (gap > maxGapMs(intervalMs)) {
            // Lost signal at speed (a tunnel, say): keep going if it still looks like the same drive.
            if (gap <= VEHICLE_GAP_MS && speed in 3.0..100.0) return false
            return !isFastGap(prevTime, prevLat, prevLon, time, lat, lon)
        }
        return speed > MAX_TRAVEL_MPS && meters > MIN_JUMP_BREAK_M
    }

    /** Whether the silence between two fixes was a flight (or a fast train): far, and faster than any drive. */
    fun isFastGap(prevTime: Long, prevLat: Double, prevLon: Double, time: Long, lat: Double, lon: Double): Boolean {
        val gap = time - prevTime
        if (gap !in 1..FAST_GAP_MS || abs(lon - prevLon) > 180) return false
        val meters = distanceMeters(prevLat, prevLon, lat, lon)
        return meters >= FAST_GAP_M && meters / (gap / 1000.0) in FAST_GAP_MPS..MAX_TRAVEL_MPS
    }

    /**
     * [isBreak] between fixes [i] - 1 and [i] of a list of [size], which can also look at the hops either side: a hop
     * faster than ~250 km/h with a slow one on both sides is a GPS glitch, not a plane, and does break the route.
     */
    inline fun isBreakAt(
        i: Int, size: Int, time: (Int) -> Long, lat: (Int) -> Double, lon: (Int) -> Double, intervalMs: (Int) -> Int,
    ): Boolean {
        if (isBreak(time(i - 1), lat(i - 1), lon(i - 1), time(i), lat(i), lon(i), intervalMs(i))) return true
        if (!isFastHop(time(i - 1), lat(i - 1), lon(i - 1), time(i), lat(i), lon(i), intervalMs(i))) return false
        // The newest hop: what comes next will tell.
        if (i == size - 1) return false
        if (i >= 2 && isQuick(time(i - 2), lat(i - 2), lon(i - 2), time(i - 1), lat(i - 1), lon(i - 1))) return false
        return !isQuick(time(i), lat(i), lon(i), time(i + 1), lat(i + 1), lon(i + 1))
    }

    /** A hop with no silence in it, over 1 km long and faster than ~250 km/h. */
    @PublishedApi
    internal fun isFastHop(prevTime: Long, prevLat: Double, prevLon: Double, time: Long, lat: Double, lon: Double, intervalMs: Int): Boolean {
        val gap = time - prevTime
        if (gap <= 0 || gap > maxGapMs(intervalMs)) return false
        val meters = distanceMeters(prevLat, prevLon, lat, lon)
        return meters > MIN_JUMP_BREAK_M && meters / (gap / 1000.0) > FAST_MPS
    }

    @PublishedApi
    internal fun isQuick(prevTime: Long, prevLat: Double, prevLon: Double, time: Long, lat: Double, lon: Double): Boolean {
        val gap = time - prevTime
        return gap > 0 && distanceMeters(prevLat, prevLon, lat, lon) / (gap / 1000.0) >= FAST_NEIGHBOUR_MPS
    }

    /**
     * Like [isBreak], but flights break too: for what you explored and the kilometres in each city, where flying over
     * a place doesn't count.
     */
    fun isBreakOnGround(
        prevTime: Long, prevLat: Double, prevLon: Double,
        time: Long, lat: Double, lon: Double,
        intervalMs: Int,
    ): Boolean = isBreak(prevTime, prevLat, prevLon, time, lat, lon, intervalMs) ||
        isFastHop(prevTime, prevLat, prevLon, time, lat, lon, intervalMs) ||
        (time - prevTime > maxGapMs(intervalMs) && isFastGap(prevTime, prevLat, prevLon, time, lat, lon))

    /**
     * Whether a leap at [speed] m/s since the last saved fix is real travel rather than a GPS jump: GPS measured a
     * matching speed itself ([gpsSpeed]), or it keeps up the [pace] (m/s) already going: from the fix skipped just before
     * to this one (after a glitch the next fixes stay put or come straight back), else that of the last saved hop.
     * Some fixes carry no speed, or a speed of 0, so the pace has to be enough by itself.
     */
    fun isRealSpeed(speed: Double, gpsSpeed: Double?, pace: Double?): Boolean =
        speed <= MAX_TRAVEL_MPS && (
            (gpsSpeed != null && gpsSpeed >= speed * 0.5) ||
                (pace != null && pace in speed * 0.5..speed * 2.0)
            )

    /** The longest gap between two fixes that still counts as one continuous route. */
    fun maxGapMs(intervalMs: Int): Long = (intervalMs * 3L).coerceAtLeast(MIN_GAP_MS).coerceAtMost(MAX_GAP_MS)

    /** Equirectangular approximation, plenty accurate over the short hops between fixes; great circle for long ones. */
    fun distanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val rad = PI / 180
        if (abs(lat2 - lat1) + abs(lon2 - lon1) > 1.0) {
            val a = sin((lat2 - lat1) * rad / 2).pow(2) + cos(lat1 * rad) * cos(lat2 * rad) * sin((lon2 - lon1) * rad / 2).pow(2)
            return 2 * asin(sqrt(a.coerceAtMost(1.0))) * 6_371_000.0
        }
        val x = (lon2 - lon1) * rad * cos((lat1 + lat2) / 2 * rad)
        val y = (lat2 - lat1) * rad
        return sqrt(x * x + y * y) * 6_371_000.0
    }
}
