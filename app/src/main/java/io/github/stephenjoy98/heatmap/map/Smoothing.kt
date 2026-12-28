package io.github.stephenjoy98.heatmap.map

import kotlin.math.abs

/**
 * Turns the straight hops between GPS fixes into a smooth curve: a 3-point moving average removes jitter,
 * then two rounds of Chaikin corner cutting round off the corners. The ends stay where they were recorded, and so do
 * both ends of a very long hop (a flight without GPS): averaged with it, an airport would move a third of the way.
 */
object Smoothing {
    // About 5 km, in degrees of latitude or longitude.
    private const val LONG_HOP_DEG = 0.05

    fun smooth(lat: DoubleArray, lon: DoubleArray, from: Int, to: Int): Pair<DoubleArray, DoubleArray> {
        val cuts = (from + 1 until to).filter { abs(lat[it] - lat[it - 1]) > LONG_HOP_DEG || abs(lon[it] - lon[it - 1]) > LONG_HOP_DEG }
        if (cuts.isEmpty()) return smoothPiece(lat, lon, from, to)
        val pieces = (listOf(from) + cuts).zip(cuts + to) { a, b -> smoothPiece(lat, lon, a, b) }
        fun join(part: (Pair<DoubleArray, DoubleArray>) -> DoubleArray): DoubleArray {
            val out = DoubleArray(pieces.sumOf { part(it).size })
            var at = 0
            for (p in pieces) part(p).let { it.copyInto(out, at); at += it.size }
            return out
        }
        return join { it.first } to join { it.second }
    }

    private fun smoothPiece(lat: DoubleArray, lon: DoubleArray, from: Int, to: Int): Pair<DoubleArray, DoubleArray> {
        val n = to - from
        if (n < 3) return lat.copyOfRange(from, to) to lon.copyOfRange(from, to)

        var la = DoubleArray(n) { i ->
            val k = from + i
            if (i == 0 || i == n - 1) lat[k] else (lat[k - 1] + lat[k] + lat[k + 1]) / 3
        }
        var lo = DoubleArray(n) { i ->
            val k = from + i
            if (i == 0 || i == n - 1) lon[k] else (lon[k - 1] + lon[k] + lon[k + 1]) / 3
        }
        repeat(2) {
            val m = la.size
            val nla = DoubleArray((m - 1) * 2)
            val nlo = DoubleArray((m - 1) * 2)
            for (i in 0 until m - 1) {
                nla[2 * i] = 0.75 * la[i] + 0.25 * la[i + 1]
                nlo[2 * i] = 0.75 * lo[i] + 0.25 * lo[i + 1]
                nla[2 * i + 1] = 0.25 * la[i] + 0.75 * la[i + 1]
                nlo[2 * i + 1] = 0.25 * lo[i] + 0.75 * lo[i + 1]
            }
            // Keep the real start and end points.
            nla[0] = la[0]; nlo[0] = lo[0]
            nla[nla.size - 1] = la[m - 1]; nlo[nlo.size - 1] = lo[m - 1]
            la = nla
            lo = nlo
        }
        return la to lo
    }
}
