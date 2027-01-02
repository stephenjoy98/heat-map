package io.github.stephenjoy98.heatmap.map

import kotlin.math.abs
import android.util.LruCache
import io.github.stephenjoy98.heatmap.data.GeoBox
import io.github.stephenjoy98.heatmap.data.GridData
import io.github.stephenjoy98.heatmap.data.PointIndex
import io.github.stephenjoy98.heatmap.data.Polyline
import io.github.stephenjoy98.heatmap.data.PointStore
import io.github.stephenjoy98.heatmap.data.Prefs
import io.github.stephenjoy98.heatmap.data.TrackData
import io.github.stephenjoy98.heatmap.data.TrackRules
import io.github.stephenjoy98.heatmap.data.TravelMode

/**
 * Your own recorded points, limited to the travel modes being shown. Dots come from the in-memory [PointIndex]
 * (one quick scan per tile) rather than SQLite queries per tile, which were too slow zoomed out.
 */
class OwnTracks(private val store: PointStore, private val modes: Set<TravelMode>) : TrackSource {
    private fun index() = PointIndex.snapshot(store)
    private fun ids() = PointIndex.modeIds(modes)

    override fun count(box: GeoBox) = index().count(box, ids())

    override fun forEachTrack(box: GeoBox, block: (DoubleArray, DoubleArray, Int, Int) -> Unit) {
        val smooth = Prefs.smoothRoutes.value
        val snapped = Prefs.snapToRoads.value
        // Trips matched to roads are drawn from their snapped shape; everything else from the recorded points.
        val t = index().tracks(box, ids(), skipSnapped = snapped)
        // Zoomed out only (the box then is the tile plus half a tile each way; closer in, the renderer's 0.02° padding makes it
        // much bigger and the renderer skips sub-pixel steps itself): about a third of a pixel of a tile up to 1024 px.
        val span = box.north - box.south
        val step = if (span > THIN_ABOVE_DEG) span / 2 / 1024 / 3 else 0.0
        var start = 0
        for (i in 1..t.size) {
            val ends = i == t.size ||
                TrackRules.isBreakAt(i, t.size, { t.time[it] }, { t.lat[it] }, { t.lon[it] }, { t.intervalMs[it] }) ||
                leftOut(t, i)
            if (ends) {
                val (la, lo) = thinned(t.lat, t.lon, start, i, step)
                if (smooth && la.size >= 3) {
                    val (sla, slo) = Smoothing.smooth(la, lo, 0, la.size)
                    block(sla, slo, 0, sla.size)
                } else {
                    block(la, lo, 0, la.size)
                }
                start = i
            }
        }
        if (!snapped) return
        for (poly in store.snappedPathsIn(box, modes)) {
            val decoded = snappedCache.get(poly) ?: decode(poly).also { snappedCache.put(poly, it) }
            if (decoded.first.size >= 2) block(decoded.first, decoded.second, 0, decoded.first.size)
        }
    }

    /**
     * The dots from [from] until [to], leaving out those closer than [step] degrees to the last one kept (the ends stay).
     * Zoomed out, thousands of dots share a pixel; thinning first keeps smoothing and drawing quick (2.87.1).
     */
    private fun thinned(lat: DoubleArray, lon: DoubleArray, from: Int, to: Int, step: Double): Pair<DoubleArray, DoubleArray> {
        val keep = IntArray(to - from)
        var n = 0
        var lastLat = Double.NaN
        var lastLon = Double.NaN
        for (j in from until to) {
            val far = step <= 0.0 || n == 0 || j == to - 1 || abs(lat[j] - lastLat) > step || abs(lon[j] - lastLon) > step
            if (!far) continue
            keep[n++] = j
            lastLat = lat[j]
            lastLon = lon[j]
        }
        return DoubleArray(n) { lat[keep[it]] } to DoubleArray(n) { lon[keep[it]] }
    }

    /** Whether dots outside the box (or of other modes) lie between dots [i] - 1 and [i], far enough apart to show. */
    private fun leftOut(t: TrackData, i: Int): Boolean {
        val index = t.index ?: return false
        return index[i] != index[i - 1] + 1 &&
            TrackRules.distanceMeters(t.lat[i - 1], t.lon[i - 1], t.lat[i], t.lon[i]) > LEFT_OUT_M
    }

    override fun forEachLongHop(box: GeoBox, block: (Double, Double, Double, Double) -> Unit) =
        index().forEachLongHop(box, ids(), block)

    private fun decode(poly: String): Pair<DoubleArray, DoubleArray> {
        val pts = Polyline.decode(poly)
        val n = pts.size / 2
        return DoubleArray(n) { pts[it * 2] } to DoubleArray(n) { pts[it * 2 + 1] }
    }

    companion object {
        private const val LEFT_OUT_M = 1_000.0
        private const val THIN_ABOVE_DEG = 0.1
        private val snappedCache = LruCache<String, Pair<DoubleArray, DoubleArray>>(2000)
    }

    override fun grid(box: GeoBox, cellLat: Double, cellLon: Double): GridData = index().grid(box, cellLat, cellLon, ids())

    override fun forEachStay(box: GeoBox, block: (Double, Double, Double) -> Unit) = index().forEachStay(box, ids(), block)
}

/** A friend's shared routes (no timestamps; each route is already continuous). */
class FriendTracks(
    private val store: PointStore,
    private val friendUid: String,
    private val modes: Set<TravelMode>,
) : TrackSource {
    override fun count(box: GeoBox) = 0

    override fun forEachTrack(box: GeoBox, block: (DoubleArray, DoubleArray, Int, Int) -> Unit) {
        for (route in store.friendRoutes(friendUid, box, modes)) {
            val key = "$friendUid/${route.docId}"
            val decoded = cache.get(key) ?: decode(route.poly).also { cache.put(key, it) }
            if (decoded.first.isNotEmpty()) block(decoded.first, decoded.second, 0, decoded.first.size)
        }
    }

    override fun grid(box: GeoBox, cellLat: Double, cellLon: Double): GridData? = null

    private fun decode(poly: String): Pair<DoubleArray, DoubleArray> {
        val pts = Polyline.decode(poly)
        val n = pts.size / 2
        return DoubleArray(n) { pts[it * 2] } to DoubleArray(n) { pts[it * 2 + 1] }
    }

    companion object {
        private val cache = LruCache<String, Pair<DoubleArray, DoubleArray>>(3000)
    }
}
