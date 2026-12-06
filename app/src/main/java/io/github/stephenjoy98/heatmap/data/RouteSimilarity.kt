package io.github.stephenjoy98.heatmap.data

import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sqrt

/**
 * How closely one route follows another, for learning from answered questions: whether a new trip runs along
 * the same way as trips you've already labelled, and whether a doubtful stretch's candidate road is the one you
 * picked there before. Lines are interleaved lat, lon arrays.
 */
object RouteSimilarity {
    private const val METERS_PER_DEGREE = 111_320.0
    private const val MAX_SAMPLES = 200

    /**
     * The share (0..1) of [line], walked in even steps, that lies within [radiusM] of [reference]. 1 means the
     * whole line runs along the reference; it says nothing about parts of the reference the line doesn't cover.
     */
    fun nearShare(line: DoubleArray, reference: DoubleArray, radiusM: Double): Double {
        if (line.size < 2 || reference.size < 4) return 0.0
        val samples = sample(line)
        if (samples.isEmpty()) return 0.0
        val (minLat, maxLat, minLon, maxLon) = bounds(reference)
        val padLat = radiusM / METERS_PER_DEGREE
        var near = 0
        for (k in samples.indices step 2) {
            val lat = samples[k]
            val lon = samples[k + 1]
            val padLon = radiusM / (METERS_PER_DEGREE * cos(Math.toRadians(lat)).coerceAtLeast(0.01))
            if (lat < minLat - padLat || lat > maxLat + padLat || lon < minLon - padLon || lon > maxLon + padLon) continue
            if (distanceToLine(lat, lon, reference) <= radiusM) near++
        }
        return near / (samples.size / 2.0)
    }

    /**
     * Picks the candidate road you chose before for the same stretch: for each earlier answer (newest first), the
     * candidate lying almost wholly along the road you picked then ([NEAR_SHARE] of it within [ROAD_RADIUS_M]) wins,
     * as long as no other candidate comes close to it as well ([OTHER_MAX_SHARE]), so parallel roads stay a question.
     * Returns the candidate's index, or null to ask.
     */
    fun learnedRoad(candidates: List<DoubleArray>, earlierChoices: List<DoubleArray>): Int? {
        for (chosen in earlierChoices) {
            val scores = candidates.map { nearShare(it, chosen, ROAD_RADIUS_M) }
            val best = scores.indices.maxByOrNull { scores[it] } ?: continue
            if (scores[best] < NEAR_SHARE) continue
            if (scores.indices.any { it != best && scores[it] >= OTHER_MAX_SHARE }) continue
            return best
        }
        return null
    }

    /**
     * The mode for a new trip from earlier trips you labelled yourself, as (trip mode, its path) pairs: those whose
     * path the new trip follows for [TRIP_SHARE] of its length within [TRIP_RADIUS_M]. Learned only when at least
     * [MIN_AGREEING] of them agree and none of another mode follows the same way (a road you've both driven and
     * bussed stays a question). Returns the mode id, or null to ask.
     */
    fun learnedMode(trip: DoubleArray, earlier: List<Pair<Int, DoubleArray>>): Int? {
        val matching = earlier.filter { (_, path) -> nearShare(trip, path, TRIP_RADIUS_M) >= TRIP_SHARE }.map { it.first }
        val modes = matching.toSet()
        if (modes.size != 1) return null
        return modes.first().takeIf { matching.size >= MIN_AGREEING }
    }

    const val ROAD_RADIUS_M = 20.0
    const val NEAR_SHARE = 0.85
    const val OTHER_MAX_SHARE = 0.6
    const val TRIP_RADIUS_M = 50.0
    const val TRIP_SHARE = 0.9
    const val MIN_AGREEING = 2

    /** Points every ~20 m along the line (at most [MAX_SAMPLES]), interleaved lat, lon. */
    private fun sample(line: DoubleArray): DoubleArray {
        val n = line.size / 2
        if (n == 1) return doubleArrayOf(line[0], line[1])
        var length = 0.0
        for (i in 1 until n) length += TrackRules.distanceMeters(line[i * 2 - 2], line[i * 2 - 1], line[i * 2], line[i * 2 + 1])
        val count = (length / 20.0).toInt().coerceIn(2, MAX_SAMPLES)
        val step = length / (count - 1)
        val out = DoubleArray(count * 2)
        var seg = 1
        var segStart = 0.0
        var segLen = TrackRules.distanceMeters(line[0], line[1], line[2], line[3])
        for (k in 0 until count) {
            val at = k * step
            while (seg < n - 1 && at > segStart + segLen) {
                segStart += segLen
                seg++
                segLen = TrackRules.distanceMeters(line[seg * 2 - 2], line[seg * 2 - 1], line[seg * 2], line[seg * 2 + 1])
            }
            val t = if (segLen <= 0) 0.0 else ((at - segStart) / segLen).coerceIn(0.0, 1.0)
            out[k * 2] = line[seg * 2 - 2] + (line[seg * 2] - line[seg * 2 - 2]) * t
            out[k * 2 + 1] = line[seg * 2 - 1] + (line[seg * 2 + 1] - line[seg * 2 - 1]) * t
        }
        return out
    }

    private fun bounds(line: DoubleArray): DoubleArray {
        var minLat = 90.0; var maxLat = -90.0; var minLon = 180.0; var maxLon = -180.0
        for (i in line.indices step 2) {
            minLat = minOf(minLat, line[i]); maxLat = max(maxLat, line[i])
            minLon = minOf(minLon, line[i + 1]); maxLon = max(maxLon, line[i + 1])
        }
        return doubleArrayOf(minLat, maxLat, minLon, maxLon)
    }

    private operator fun DoubleArray.component4() = this[3]

    /** Metres from a point to the nearest part of [line]. */
    private fun distanceToLine(lat: Double, lon: Double, line: DoubleArray): Double {
        val mx = METERS_PER_DEGREE * cos(Math.toRadians(lat))
        var best = Double.MAX_VALUE
        for (i in 0 until line.size / 2 - 1) {
            val ax = (line[i * 2 + 1] - lon) * mx
            val ay = (line[i * 2] - lat) * METERS_PER_DEGREE
            val bx = (line[i * 2 + 3] - lon) * mx
            val by = (line[i * 2 + 2] - lat) * METERS_PER_DEGREE
            val dx = bx - ax
            val dy = by - ay
            val len2 = dx * dx + dy * dy
            val t = if (len2 == 0.0) 0.0 else (-(ax * dx + ay * dy) / len2).coerceIn(0.0, 1.0)
            val px = ax + t * dx
            val py = ay + t * dy
            val d = sqrt(px * px + py * py)
            if (d < best) best = d
        }
        return best
    }
}
