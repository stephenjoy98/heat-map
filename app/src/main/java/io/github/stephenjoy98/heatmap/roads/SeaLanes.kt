package io.github.stephenjoy98.heatmap.roads

import io.github.stephenjoy98.heatmap.data.TrackRules
import java.io.DataInputStream
import java.io.InputStream
import java.util.PriorityQueue
import kotlin.math.abs

/**
 * The world's shipping lanes (Eurostat's searoute network, bundled as `assets/sea_lanes.bin`, see
 * `tools/make_sea_lanes.js`), to draw a voyage where the phone had no signal: inside a ship there's often no GPS for
 * hours. The lanes are about 20 km apart, so a route is the usual way ships go, not the exact one; recorded dots are
 * always kept. Pure Kotlin, and nothing is asked of the network.
 */
class SeaLanes(input: InputStream) {
    private val lat: DoubleArray
    private val lon: DoubleArray
    // Neighbours of node n: to[first[n] until first[n + 1]].
    private val first: IntArray
    private val to: IntArray

    init {
        DataInputStream(input.buffered()).use { d ->
            val n = d.readInt()
            val m = d.readInt()
            lat = DoubleArray(n)
            lon = DoubleArray(n)
            for (i in 0 until n) {
                lat[i] = d.readInt() / 10_000.0
                lon[i] = d.readInt() / 10_000.0
            }
            val a = IntArray(m)
            val b = IntArray(m)
            first = IntArray(n + 1)
            for (i in 0 until m) {
                a[i] = d.readInt()
                b[i] = d.readInt()
                first[a[i] + 1]++
                first[b[i] + 1]++
            }
            for (i in 0 until n) first[i + 1] += first[i]
            to = IntArray(m * 2)
            val next = first.copyOf()
            for (i in 0 until m) {
                to[next[a[i]]++] = b[i]
                to[next[b[i]]++] = a[i]
            }
        }
    }

    /**
     * The recorded line ([lat], [lon]) with every long silence in it drawn along the lanes: interleaved [lat, lon, ...],
     * or null if no silence could be.
     */
    fun fill(lat: DoubleArray, lon: DoubleArray): DoubleArray? {
        val out = ArrayList<Double>()
        var filled = false
        for (i in lat.indices) {
            if (i > 0 && TrackRules.distanceMeters(lat[i - 1], lon[i - 1], lat[i], lon[i]) >= MIN_HOP_M) {
                between(lat[i - 1], lon[i - 1], lat[i], lon[i])?.let {
                    out += it
                    filled = true
                }
            }
            out += lat[i]
            out += lon[i]
        }
        return if (filled) out.toDoubleArray() else null
    }

    /** The lane points between two spots (both left out), or null if the lanes don't reach them or go a long way round. */
    private fun between(aLat: Double, aLon: Double, bLat: Double, bLon: Double): List<Double>? {
        val direct = TrackRules.distanceMeters(aLat, aLon, bLat, bLon)
        // Getting on and off the lanes costs extra, so the route joins them early, and stays short of half the way.
        val reach = minOf(MAX_REACH_M, direct / 2)
        val best = DoubleArray(lat.size) { Double.MAX_VALUE }
        val back = IntArray(lat.size) { -1 }
        val queue = PriorityQueue<Pair<Double, Int>>(compareBy { it.first })
        forNear(aLat, aLon, reach) { n, d ->
            best[n] = d * OFF_LANE_COST
            queue += best[n] to n
        }
        val exits = HashMap<Int, Double>()
        forNear(bLat, bLon, reach) { n, d -> exits[n] = d * OFF_LANE_COST }
        if (queue.isEmpty() || exits.isEmpty()) return null
        var end = -1
        var total = direct * MAX_DETOUR
        while (queue.isNotEmpty()) {
            val (d, n) = queue.poll()!!
            if (d >= total) break
            if (d > best[n]) continue
            exits[n]?.let { if (d + it < total) { total = d + it; end = n } }
            for (k in first[n] until first[n + 1]) {
                val t = to[k]
                val nd = d + TrackRules.distanceMeters(lat[n], lon[n], lat[t], lon[t])
                if (nd < best[t]) {
                    best[t] = nd
                    back[t] = n
                    queue += nd to t
                }
            }
        }
        if (end < 0) return null
        val path = generateSequence(end) { back[it].takeIf { p -> p >= 0 } }.toList().asReversed()
        // Over the date line the flat map would draw it right across the world.
        val lons = listOf(aLon) + path.map { lon[it] } + bLon
        if (lons.zipWithNext().any { (p, q) -> abs(p - q) > 180 }) return null
        return path.flatMap { listOf(lat[it], lon[it]) }
    }

    private inline fun forNear(la: Double, lo: Double, radius: Double, block: (Int, Double) -> Unit) {
        val span = radius / 111_000 + 0.01
        for (n in lat.indices) {
            if (abs(lat[n] - la) > span) continue
            val d = TrackRules.distanceMeters(la, lo, lat[n], lon[n])
            if (d <= radius) block(n, d)
        }
    }

    private companion object {
        /** Shorter silences keep their straight line: the lanes are too coarse to do better. */
        const val MIN_HOP_M = 20_000.0
        const val MAX_REACH_M = 60_000.0
        const val OFF_LANE_COST = 1.5
        const val MAX_DETOUR = 2.5
    }
}
