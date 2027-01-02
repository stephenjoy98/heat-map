package io.github.stephenjoy98.heatmap.map

import io.github.stephenjoy98.heatmap.data.HeatPalette
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Shader
import io.github.stephenjoy98.heatmap.data.DisplayMode
import io.github.stephenjoy98.heatmap.data.GeoBox
import io.github.stephenjoy98.heatmap.data.GridData
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sinh
import kotlin.math.tan

/** Anything the heatmap can draw: continuous routes, optionally summarised as a density grid. */
interface TrackSource {
    /** Number of points in [box]; above [HeatRenderer.ROUTE_POINT_LIMIT] the grid is used instead. */
    fun count(box: GeoBox): Int

    /** Calls [block] once per continuous route overlapping [box], with points [from, to) of the arrays. */
    fun forEachTrack(box: GeoBox, block: (lat: DoubleArray, lon: DoubleArray, from: Int, to: Int) -> Unit)

    /** Points per cell, or null if this source can't aggregate. */
    fun grid(box: GeoBox, cellLat: Double, cellLon: Double): GridData?

    /** Calls [block] with both ends of each hop over about 1 km that passes over [box]; drawn on top of a [grid]. */
    fun forEachLongHop(box: GeoBox, block: (lat1: Double, lon1: Double, lat2: Double, lon2: Double) -> Unit) = Unit

    /** Time spent in [box] while not travelling: [block] once per dot with the hours it stands for. */
    fun forEachStay(box: GeoBox, block: (lat: Double, lon: Double, hours: Double) -> Unit) = Unit
}

/**
 * Renders routes as a Strava-style heatmap tile.
 *
 * Every route is stroked onto an offscreen buffer with a low, fixed alpha. Overlapping routes stack up
 * (1 - (1 - a)^n), so the buffer's alpha channel ends up as a "how often have I been here" density.
 * That density is then mapped through a colour ramp, from the colour of a road used once to the colour
 * of the routes travelled the most.
 */
object HeatRenderer {
    /**
     * Above this many points in a tile, draw a density grid instead of individual routes. It was 300k until 2.87.1: a
     * zoomed-out tile over a big history (the owner's 465k dots) then switched to the grid, which counts dots rather than
     * trips, so stretches recorded every second glowed bright and thick while the same roads one zoom in were dim thin
     * lines. Dots live in memory ([io.github.stephenjoy98.heatmap.data.PointIndex]) and routes are thinned to the tile's
     * pixels before drawing, so routes are drawn at every zoom now; the grid is left for Points mode and absurd sizes.
     */
    const val ROUTE_POINT_LIMIT = 20_000_000

    /**
     * Alpha a single pass adds; about 30 overlapping visits saturate the ramp, so roads used a few times, dozens
     * of times and every day all get colours of their own.
     */
    const val PASS_ALPHA = 0.085f

    /**
     * What one pass actually draws into the density buffer: much less than [PASS_ALPHA], so it takes about 140
     * passes (rather than 30) to fill up and busy roads keep stepping through the colours. [toRamp] maps the
     * buffer back so one pass still lands on [PASS_ALPHA] of the ramp, and the rest spreads out logarithmically.
     */
    private const val DRAW_PASS = 3f / 255f
    /** Where 8-bit blending stops adding up at [DRAW_PASS]; treated as "travelled the most". */
    private const val DRAW_FULL = 0.80f
    /** Hours at one spot that count as "the most": time at home or work glows up to white over weeks. */
    private const val FULL_HOURS = 400.0

    /** Density buffer value (0..1) to position on the colour ramp (0..1). */
    fun toRamp(t: Float): Float = when {
        t <= 0f -> 0f
        t <= DRAW_PASS -> t / DRAW_PASS * PASS_ALPHA
        else -> (PASS_ALPHA + (1f - PASS_ALPHA) * (ln(t / DRAW_PASS) / ln(DRAW_FULL / DRAW_PASS))).coerceAtMost(1f)
    }

    /** The other way: how much to draw for a position on the ramp. */
    fun fromRamp(r: Float): Float = when {
        r <= 0f -> 0f
        r <= PASS_ALPHA -> r / PASS_ALPHA * DRAW_PASS
        else -> (DRAW_PASS * exp((r.coerceAtMost(1f) - PASS_ALPHA) / (1f - PASS_ALPHA) * ln(DRAW_FULL / DRAW_PASS))).coerceAtMost(1f)
    }

    /**
     * Renders the [box] area into a [size]×[size] bitmap, or returns null if nothing is there.
     * [isCancelled] is polled so abandoned tiles stop early.
     */
    fun renderTile(
        source: TrackSource,
        box: GeoBox,
        size: Int,
        zoom: Double,
        ramp: IntArray,
        mode: DisplayMode,
        isCancelled: () -> Boolean = { false },
    ): Bitmap? {
        val px = Projector(box, size, size)
        // Tiles are 256 "dp" wide in map units.
        val pxPerDp = size / 256f
        val strokeDp = (0.8 + (zoom - 12) * 0.5).coerceIn(1.0, 4.0)
        val stroke = (strokeDp * pxPerDp).toFloat()

        // Include routes that pass through the tile even when their fixes are outside it.
        val latPad = max((box.north - box.south) * 0.5, 0.02)
        val lonPad = max((box.east - box.west) * 0.5, 0.02)
        val query = GeoBox(
            north = min(box.north + latPad, 90.0),
            south = max(box.south - latPad, -90.0),
            east = box.east + lonPad,
            west = box.west - lonPad,
        )

        val buffer = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(buffer)
        val count = source.count(query)
        val useGrid = mode == DisplayMode.POINTS || count > ROUTE_POINT_LIMIT
        val drew = if (useGrid) {
            val grid = source.grid(query, (box.north - box.south) / size * 1.5, (box.east - box.west) / size * 1.5)
            if (grid != null) {
                val dots = drawGrid(grid, query, (box.north - box.south) / size * 1.5, (box.east - box.west) / size * 1.5, px, canvas, stroke)
                val hops = mode != DisplayMode.POINTS && drawLongHops(source, query, px, canvas, stroke)
                dots || hops
            } else drawRoutes(source, query, px, canvas, stroke, isCancelled)
        } else {
            drawRoutes(source, query, px, canvas, stroke, isCancelled)
        }
        // Time spent somewhere glows by the hours, so a place you stay all day outshines the road to it.
        val stayed = mode != DisplayMode.POINTS && drawStays(source, query, px, canvas, stroke)
        if (!(drew || stayed) || isCancelled()) {
            buffer.recycle()
            return null
        }
        colorize(buffer, ramp)
        return buffer
    }

    private fun drawRoutes(
        source: TrackSource, query: GeoBox, px: Projector, canvas: Canvas, stroke: Float, isCancelled: () -> Boolean,
    ): Boolean {
        val alpha = (DRAW_PASS * 255).roundToInt()
        val glow = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
            strokeWidth = stroke * 3.5f
            color = Color.argb(maxOf(1, alpha / 4), 255, 255, 255)
        }
        val core = Paint(glow).apply {
            strokeWidth = stroke
            color = Color.argb(alpha, 255, 255, 255)
        }
        val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = core.color }

        // Each continuous route is one Path, so a route only counts once where it overlaps itself;
        // only separate trips add up.
        val path = Path()
        var drew = false
        var tracks = 0
        source.forEachTrack(query) { lat, lon, from, to ->
            if (to - from == 1) {
                // A lone fix (e.g. hourly sampling): show it as a dot.
                canvas.drawCircle(px.x(lon[from]), px.y(lat[from]), stroke * 1.2f, dot)
            } else {
                path.rewind()
                var lastX = px.x(lon[from])
                var lastY = px.y(lat[from])
                path.moveTo(lastX, lastY)
                for (j in from + 1 until to) {
                    val x = px.x(lon[j])
                    val y = px.y(lat[j])
                    // Skip sub-pixel steps; standing still for an hour shouldn't cost thousands of segments.
                    if (abs(x - lastX) + abs(y - lastY) < 0.75f) continue
                    path.lineTo(x, y)
                    lastX = x
                    lastY = y
                }
                canvas.drawPath(path, glow)
                canvas.drawPath(path, core)
            }
            drew = true
            if (++tracks % 256 == 0 && isCancelled()) return@forEachTrack
        }
        return drew
    }

    /** Flights and other long hops as lines, over a grid that only has their ends. */
    private fun drawLongHops(source: TrackSource, query: GeoBox, px: Projector, canvas: Canvas, stroke: Float): Boolean {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeWidth = stroke
            color = Color.argb((DRAW_PASS * 255).roundToInt(), 255, 255, 255)
        }
        var drew = false
        source.forEachLongHop(query) { lat1, lon1, lat2, lon2 ->
            canvas.drawLine(px.x(lon1), px.y(lat1), px.x(lon2), px.y(lat2), paint)
            drew = true
        }
        return drew
    }

    private fun drawGrid(
        grid: GridData, query: GeoBox, cellLat: Double, cellLon: Double, px: Projector, canvas: Canvas, stroke: Float,
    ): Boolean {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val radius = max(stroke * 1.2f, 1f)
        for (i in 0 until grid.size) {
            val lat = query.south + (grid.row[i] + 0.5) * cellLat
            val lon = query.west + (grid.col[i] + 0.5) * cellLon
            // Many points in one cell count for more, but logarithmically, like repeated visits.
            val weight = fromRamp(min(1f, PASS_ALPHA * (1f + ln(grid.count[i].toFloat()))))
            paint.color = Color.argb((weight * 255).roundToInt().coerceAtLeast(1), 255, 255, 255)
            canvas.drawCircle(px.x(lon), px.y(lat), radius, paint)
        }
        return grid.size > 0
    }

    /**
     * Pools the time spent at each spot into small squares and draws each as a soft round glow, stronger the
     * more hours were spent there.
     */
    private fun drawStays(source: TrackSource, query: GeoBox, px: Projector, canvas: Canvas, stroke: Float): Boolean {
        val cell = maxOf(stroke * 3f, 6f)
        val hours = HashMap<Long, DoubleArray>()
        source.forEachStay(query) { lat, lon, h ->
            val x = px.x(lon)
            val y = px.y(lat)
            val key = (floor(x / cell).toLong() shl 32) or (floor(y / cell).toLong() and 0xFFFFFFFFL)
            val acc = hours.getOrPut(key) { DoubleArray(3) }
            acc[0] += h
            acc[1] += x * h
            acc[2] += y * h
        }
        var drew = false
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val radius = cell * 1.3f
        for (acc in hours.values) {
            val h = acc[0]
            if (h < MIN_STAY_HOURS) continue
            val r = PASS_ALPHA + (1f - PASS_ALPHA) * (ln(1.0 + h) / ln(1.0 + FULL_HOURS)).toFloat()
            val a = (fromRamp(r) * 255).roundToInt().coerceIn(1, 255)
            val cx = (acc[1] / h).toFloat()
            val cy = (acc[2] / h).toFloat()
            paint.shader = RadialGradient(
                cx, cy, radius,
                intArrayOf(Color.argb(a, 255, 255, 255), Color.argb(a / 2, 255, 255, 255), Color.argb(0, 255, 255, 255)),
                floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP,
            )
            canvas.drawCircle(cx, cy, radius, paint)
            drew = true
        }
        return drew
    }

    private const val MIN_STAY_HOURS = 0.25

    /** Replaces the white density buffer with ramp colours, in place. */
    private fun colorize(bitmap: Bitmap, ramp: IntArray) {
        val w = bitmap.width
        val h = bitmap.height
        val row = IntArray(w)
        // The buffer is filled slowly (see DRAW_PASS); spread it back over the whole ramp.
        val lut = IntArray(256) { ramp[(toRamp(it / 255f) * 255).roundToInt().coerceIn(0, 255)] }
        for (y in 0 until h) {
            bitmap.getPixels(row, 0, w, 0, y, w, 1)
            for (x in 0 until w) row[x] = lut[row[x] ushr 24]
            bitmap.setPixels(row, 0, w, 0, y, w, 1)
        }
    }

    /** Maps lat/lon to bitmap pixels; linear in Web Mercator, matching the map tiles. */
    private class Projector(box: GeoBox, w: Int, h: Int) {
        private val west = box.west
        private val top = TileMath.mercY(box.north)
        private val sx = w / (box.east - box.west)
        private val sy = h / (top - TileMath.mercY(box.south))
        fun x(lon: Double) = ((lon - west) * sx).toFloat()
        fun y(lat: Double) = ((top - TileMath.mercY(lat)) * sy).toFloat()
    }
}

/** Colour ramps from "travelled once" to "travelled the most". */
object HeatRamps {
    /**
     * Fire, for the dark map: a cool dark red for a road used once, through red, orange and yellow, to white for
     * the places you've been most.
     */
    val darkHeat = build(
        floatArrayOf(0.00f, 70f, 0f, 30f),
        floatArrayOf(HeatRenderer.PASS_ALPHA, 120f, 8f, 45f),
        floatArrayOf(0.22f, 170f, 18f, 40f),
        floatArrayOf(0.36f, 220f, 40f, 25f),
        floatArrayOf(0.50f, 250f, 90f, 10f),
        floatArrayOf(0.64f, 255f, 145f, 0f),
        floatArrayOf(0.78f, 255f, 200f, 50f),
        floatArrayOf(0.90f, 255f, 240f, 160f),
        floatArrayOf(1.00f, 255f, 255f, 255f),
    )

    /** Ice, for the dark map: the darkest blue for a road used once, through blues and cyan, to white. */
    val darkIce = build(
        floatArrayOf(0.00f, 5f, 10f, 60f),
        floatArrayOf(HeatRenderer.PASS_ALPHA, 12f, 25f, 105f),
        floatArrayOf(0.22f, 18f, 50f, 160f),
        floatArrayOf(0.36f, 25f, 90f, 215f),
        floatArrayOf(0.50f, 40f, 135f, 250f),
        floatArrayOf(0.64f, 70f, 180f, 255f),
        floatArrayOf(0.78f, 130f, 215f, 255f),
        floatArrayOf(0.90f, 200f, 238f, 255f),
        floatArrayOf(1.00f, 255f, 255f, 255f),
    )

    /** Ice on the white map: light blue to the deepest navy (white wouldn't show there). */
    val lightIce = build(
        floatArrayOf(0.00f, 160f, 205f, 255f),
        floatArrayOf(HeatRenderer.PASS_ALPHA, 120f, 180f, 255f),
        floatArrayOf(0.36f, 50f, 120f, 240f),
        floatArrayOf(0.60f, 20f, 70f, 200f),
        floatArrayOf(0.82f, 10f, 35f, 150f),
        floatArrayOf(1.00f, 5f, 10f, 80f),
    )

    /** Your heatmap's colours for the chosen palette and map. */
    fun own(palette: HeatPalette, dark: Boolean): IntArray = when (palette) {
        HeatPalette.FIRE -> if (dark) darkHeat else lightHeat
        HeatPalette.ICE -> if (dark) darkIce else lightIce
        // Fog draws no lines (FogTiles); elsewhere (comparing with a friend) your routes show in Fire.
        HeatPalette.FOG -> if (dark) darkHeat else lightHeat
    }

    /**
     * Snow, plain routes without heat: every road you've used in white with a soft icy glow around it (dark grey
     * on the white map, where white wouldn't show).
     */
    val plainWhite = plain(Color.rgb(245, 248, 255), Color.rgb(170, 205, 255))
    val plainDark = plain(Color.rgb(45, 45, 50), Color.rgb(90, 90, 100))

    /**
     * One colour for the line however often it was travelled, and [glow] for the faint wide halo drawn around
     * every route (a single pass of it lands near t = 0.02), fading into the line at its anti-aliased edges.
     */
    private fun plain(line: Int, glow: Int): IntArray = IntArray(256) { a ->
        val t = a / 255f
        when {
            a == 0 -> Color.TRANSPARENT
            t <= GLOW_T -> Color.argb((t / GLOW_T * GLOW_OPACITY * 255).roundToInt(), Color.red(glow), Color.green(glow), Color.blue(glow))
            t >= HeatRenderer.PASS_ALPHA -> line
            else -> {
                val f = (t - GLOW_T) / (HeatRenderer.PASS_ALPHA - GLOW_T)
                fun ch(g: Int, l: Int) = (g + (l - g) * f).roundToInt()
                Color.argb(
                    ((GLOW_OPACITY + (1f - GLOW_OPACITY) * f) * 255).roundToInt(),
                    ch(Color.red(glow), Color.red(line)), ch(Color.green(glow), Color.green(line)), ch(Color.blue(glow), Color.blue(line)),
                )
            }
        }
    }
    private const val GLOW_T = 0.025f
    private const val GLOW_OPACITY = 0.5f

    /** A friend's heatmap: the other palette, so theirs and yours always look different. */
    fun friend(palette: HeatPalette, dark: Boolean): IntArray = when (palette) {
        HeatPalette.FIRE -> if (dark) darkFriend else lightFriend
        HeatPalette.ICE -> if (dark) darkHeat else lightHeat
        HeatPalette.FOG -> if (dark) darkFriend else lightFriend
    }

    /** Light orange to deep crimson, which reads well on the white map. */
    val lightHeat = build(
        floatArrayOf(0.00f, 255f, 180f, 120f),
        floatArrayOf(HeatRenderer.PASS_ALPHA, 255f, 140f, 60f),
        floatArrayOf(0.35f, 245f, 90f, 20f),
        floatArrayOf(0.60f, 215f, 40f, 30f),
        floatArrayOf(0.82f, 160f, 0f, 50f),
        floatArrayOf(1.00f, 90f, 0f, 70f),
    )

    /** Friends are drawn in blues so they stand apart from your own heat. */
    val darkFriend = build(
        floatArrayOf(0.00f, 20f, 40f, 110f),
        floatArrayOf(HeatRenderer.PASS_ALPHA, 30f, 80f, 200f),
        floatArrayOf(0.35f, 40f, 150f, 255f),
        floatArrayOf(0.60f, 90f, 210f, 255f),
        floatArrayOf(0.82f, 170f, 240f, 255f),
        floatArrayOf(1.00f, 240f, 255f, 255f),
    )

    val lightFriend = build(
        floatArrayOf(0.00f, 150f, 190f, 255f),
        floatArrayOf(HeatRenderer.PASS_ALPHA, 100f, 150f, 255f),
        floatArrayOf(0.35f, 40f, 100f, 240f),
        floatArrayOf(0.60f, 20f, 60f, 200f),
        floatArrayOf(0.82f, 10f, 30f, 150f),
        floatArrayOf(1.00f, 20f, 10f, 90f),
    )

    /** Each stop is (density, r, g, b). */
    private fun build(vararg stops: FloatArray): IntArray =
        IntArray(256) { a -> if (a == 0) Color.TRANSPARENT else color(a / 255f, stops) }

    private fun color(t: Float, stops: Array<out FloatArray>): Int {
        var k = 1
        while (k < stops.size - 1 && t > stops[k][0]) k++
        val lo = stops[k - 1]
        val hi = stops[k]
        val f = ((t - lo[0]) / (hi[0] - lo[0])).coerceIn(0f, 1f)
        // Fade in up to one full pass so antialiased edges stay smooth.
        val opacity = min(1f, t / HeatRenderer.PASS_ALPHA)
        return Color.argb(
            (opacity * 255).roundToInt(),
            (lo[1] + (hi[1] - lo[1]) * f).roundToInt(),
            (lo[2] + (hi[2] - lo[2]) * f).roundToInt(),
            (lo[3] + (hi[3] - lo[3]) * f).roundToInt(),
        )
    }
}

/** Web Mercator helpers for map tiles. */
object TileMath {
    fun box(x: Int, y: Int, zoom: Int): GeoBox {
        val n = (1 shl zoom).toDouble()
        return GeoBox(
            north = lat(y / n),
            south = lat((y + 1) / n),
            west = x / n * 360.0 - 180.0,
            east = (x + 1) / n * 360.0 - 180.0,
        )
    }

    private fun lat(fraction: Double): Double = atan(sinh(PI * (1 - 2 * fraction))) * 180 / PI

    fun mercY(lat: Double): Double {
        val clamped = lat.coerceIn(-85.05, 85.05)
        return ln(tan(PI / 4 + clamped * PI / 360)) * 180 / PI
    }
}
