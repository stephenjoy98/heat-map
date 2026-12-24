package io.github.stephenjoy98.heatmap.data

/**
 * Every recorded dot held in memory (time order, primitive arrays, about 40 bytes a dot), so heat tiles are drawn
 * without going to SQLite.
 *
 * Why: each tile used to run its own queries for the dots in and around it. Zoomed out, one tile can cover most of
 * the history (hundreds of thousands of rows), and Android's cursor re-runs and re-sorts the query each time its
 * 2 MB window fills, so a single tile could take longer than the 15 s between heat refreshes while recording. Now
 * the history is read once, in time-keyed pages, and each tile is a quick scan of arrays.
 *
 * Staying current: new dots from the recorder ([PointStore.insert]) only bump [PointStore.changes], so they're read
 * by time after the last dot held. Anything else (edits, trips, deletes, restores) bumps [PointStore.edits] and
 * the next [snapshot] reloads everything. A dot count check catches anything else that slipped through.
 */
object PointIndex {
    private const val PAGE = 20_000

    /** A consistent view for one tile: readers keep the arrays they were given while newer dots are appended. */
    class Snapshot internal constructor(
        val size: Int,
        val time: LongArray,
        val lat: DoubleArray,
        val lon: DoubleArray,
        val intervalMs: IntArray,
        val tripId: LongArray,
        val mode: IntArray,
        /** Trips with a matched shape (see [PointStore.snappedTripIds]). */
        val snapped: Set<Long>,
    ) {
        private fun inside(i: Int, box: GeoBox, modes: Set<Int>?): Boolean {
            val la = lat[i]
            if (la < box.south || la > box.north) return false
            val lo = lon[i]
            if (lo < box.west || lo > box.east) return false
            return modes == null || mode[i] in modes
        }

        /** Dots in [box] (the same as `PointStore.countIn`). */
        fun count(box: GeoBox, modes: Set<Int>?): Int {
            var n = 0
            for (i in 0 until size) if (inside(i, box, modes)) n++
            return n
        }

        /** Dots in [box] in time order (as `PointStore.tracksIn`); [skipSnapped] leaves out trips with a matched shape. */
        fun tracks(box: GeoBox, modes: Set<Int>?, skipSnapped: Boolean): TrackData {
            val picked = IntArray(size)
            var n = 0
            for (i in 0 until size) {
                if (!inside(i, box, modes)) continue
                if (skipSnapped && tripId[i] in snapped) continue
                picked[n++] = i
            }
            return TrackData(
                n,
                LongArray(n) { time[picked[it]] },
                DoubleArray(n) { lat[picked[it]] },
                DoubleArray(n) { lon[picked[it]] },
                IntArray(n) { intervalMs[picked[it]] },
            )
        }

        /** Dots per cell, cell (0, 0) at the south-west corner of [box] (as `PointStore.gridIn`). */
        fun grid(box: GeoBox, cellLat: Double, cellLon: Double, modes: Set<Int>?): GridData {
            val counts = HashMap<Long, Int>()
            for (i in 0 until size) {
                if (!inside(i, box, modes)) continue
                val r = ((lat[i] - box.south) / cellLat).toInt()
                val c = ((lon[i] - box.west) / cellLon).toInt()
                val key = (r.toLong() shl 32) or (c.toLong() and 0xffffffffL)
                counts[key] = (counts[key] ?: 0) + 1
            }
            val n = counts.size
            val row = IntArray(n)
            val col = IntArray(n)
            val count = IntArray(n)
            var k = 0
            for ((key, v) in counts) {
                row[k] = (key shr 32).toInt()
                col[k] = key.toInt()
                count[k] = v
                k++
            }
            return GridData(n, row, col, count)
        }

        /** Dots off any trip, with the hours each stands for (as `PointStore.forEachStayDot`). */
        fun forEachStay(box: GeoBox, modes: Set<Int>?, block: (Double, Double, Double) -> Unit) {
            for (i in 0 until size) {
                if (tripId[i] > 0 || !inside(i, box, modes)) continue
                val hours = intervalMs[i].toLong().coerceIn(0L, 3_600_000L) / 3_600_000.0
                if (hours > 0) block(lat[i], lon[i], hours)
            }
        }
    }

    private val lock = Any()
    private var current: Snapshot? = null
    private var loadedEdits = -1L
    private var loadedChanges = -1L

    /** Mode ids to keep, or null for all (the map filter shows every mode). */
    fun modeIds(modes: Set<TravelMode>): Set<Int>? =
        if (modes.containsAll(TravelMode.entries)) null else modes.mapTo(HashSet()) { it.id }

    /** The dots as they are now: reads only what changed since the last call (the first call reads them all). */
    fun snapshot(store: PointStore): Snapshot = synchronized(lock) {
        // Read the counters before the data: a change made while loading shows up as stale next time.
        val edits = store.edits
        val changes = store.changes.value
        val old = current
        if (old != null && edits == loadedEdits && changes == loadedChanges) return old
        val fresh = if (old != null && edits == loadedEdits) append(store, old) else null
        val snap = fresh ?: load(store)
        current = snap
        loadedEdits = edits
        loadedChanges = changes
        snap
    }

    /** Frees the memory (e.g. when the app is trimmed); the next [snapshot] reads everything again. */
    fun clear() = synchronized(lock) {
        current = null
        loadedEdits = -1L
        loadedChanges = -1L
    }

    private fun load(store: PointStore): Snapshot {
        val b = Builder(maxOf(1024, store.pointCount().toInt() + 1024))
        b.readAfter(store, Long.MIN_VALUE)
        return b.build(store.snappedTripIds().toHashSet())
    }

    /** New dots after the last one held; null if the count doesn't add up (then everything is read again). */
    private fun append(store: PointStore, old: Snapshot): Snapshot? {
        val b = Builder(old)
        b.readAfter(store, if (old.size == 0) Long.MIN_VALUE else old.time[old.size - 1])
        if (b.size.toLong() != store.pointCount()) return null
        return b.build(store.snappedTripIds().toHashSet())
    }

    /** Grows arrays in place; a snapshot already handed out only reads up to its own size. */
    private class Builder {
        var size: Int
        var time: LongArray
        var lat: DoubleArray
        var lon: DoubleArray
        var interval: IntArray
        var trip: LongArray
        var mode: IntArray

        constructor(capacity: Int) {
            size = 0
            time = LongArray(capacity)
            lat = DoubleArray(capacity)
            lon = DoubleArray(capacity)
            interval = IntArray(capacity)
            trip = LongArray(capacity)
            mode = IntArray(capacity)
        }

        constructor(from: Snapshot) {
            size = from.size
            time = from.time
            lat = from.lat
            lon = from.lon
            interval = from.intervalMs
            trip = from.tripId
            mode = from.mode
        }

        fun readAfter(store: PointStore, start: Long) {
            var after = start
            while (true) {
                val read = store.readIndexPage(after, PAGE) { t, la, lo, iv, tr, md ->
                    if (size == time.size) grow()
                    time[size] = t
                    lat[size] = la
                    lon[size] = lo
                    interval[size] = iv
                    trip[size] = tr
                    mode[size] = md
                    size++
                }
                if (read < PAGE) break
                after = time[size - 1]
            }
        }

        private fun grow() {
            // A quarter more at a time: doubling a big history would hold twice the memory for weeks of new dots.
            val cap = time.size + maxOf(4096, time.size / 4)
            time = time.copyOf(cap)
            lat = lat.copyOf(cap)
            lon = lon.copyOf(cap)
            interval = interval.copyOf(cap)
            trip = trip.copyOf(cap)
            mode = mode.copyOf(cap)
        }

        fun build(snapped: Set<Long>) = Snapshot(size, time, lat, lon, interval, trip, mode, snapped)
    }
}
