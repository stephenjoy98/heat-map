package io.github.stephenjoy98.heatmap.map

import android.animation.ValueAnimator
import android.os.SystemClock
import android.view.animation.LinearInterpolator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.view.View
import io.github.stephenjoy98.heatmap.data.Route3d
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.Point
import org.maplibre.geojson.Polygon
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.BackgroundLayer
import org.maplibre.android.style.layers.FillExtrusionLayer
import org.maplibre.android.style.layers.FillLayer
import org.maplibre.android.style.layers.HillshadeLayer
import org.maplibre.android.style.layers.Layer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.maps.Style
import org.maplibre.android.style.sources.RasterDemSource
import org.maplibre.android.style.sources.TileSet
import org.maplibre.android.style.sources.VectorSource
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.tan

/**
 * Keyless vector maps from OpenFreeMap (OpenStreetMap data), drawn by MapLibre at the screen's full
 * resolution. Light is OpenFreeMap's clean Positron style (close to an in-car navigation map); dark is
 * the same style recoloured to the near-black greys of Google's dark theme.
 */
object VectorMaps {
    const val STYLE_URL = "https://tiles.openfreemap.org/styles/positron"
    const val ATTRIBUTION = "OpenFreeMap © OpenMapTiles · © OpenStreetMap contributors"

    /** The colours a map style is painted in. */
    private class Palette(
        val background: Int,
        val landuse: Int,
        val park: Int,
        val water: Int,
        val building: Int,
        val minorRoad: Int,
        val majorRoad: Int,
        val casing: Int,
        val rail: Int,
        val border: Int,
        val label: Int,
        val halo: Int,
    ) {
        fun blend(to: Palette, t: Float) = Palette(
            mix(background, to.background, t), mix(landuse, to.landuse, t), mix(park, to.park, t), mix(water, to.water, t),
            mix(building, to.building, t), mix(minorRoad, to.minorRoad, t), mix(majorRoad, to.majorRoad, t),
            mix(casing, to.casing, t), mix(rail, to.rail, t), mix(border, to.border, t), mix(label, to.label, t),
            mix(halo, to.halo, t),
        )
    }

    private fun c(hex: String) = Color.parseColor(hex)

    private fun mix(a: Int, b: Int, t: Float): Int {
        fun ch(shift: Int) = ((a shr shift and 0xFF) + ((b shr shift and 0xFF) - (a shr shift and 0xFF)) * t).toInt().coerceIn(0, 255)
        return Color.rgb(ch(16), ch(8), ch(0))
    }

    // Google-style dark: near-black greys…
    private val darkMuted = Palette(
        c("#121212"), c("#161616"), c("#141A15"), c("#0A0E13"), c("#1C1C1C"), c("#1F1F1F"), c("#2B2B2B"),
        c("#121212"), c("#242424"), c("#3C3C3C"), c("#8E9196"), c("#121212"),
    )
    // …and the same with colour: blue water, green parks, lighter roads and buildings, brighter labels.
    private val darkVivid = Palette(
        c("#0F141A"), c("#171C22"), c("#123A22"), c("#0B3358"), c("#2C323A"), c("#30363E"), c("#5C6570"),
        c("#0A0D11"), c("#5A4A6E"), c("#7A68A0"), c("#D2D6DC"), c("#0F141A"),
    )
    // OpenFreeMap's Positron, near enough…
    private val lightMuted = Palette(
        c("#F2F3F0"), c("#EAEAE6"), c("#E2EADB"), c("#C6D6E0"), c("#E3E1DD"), c("#FFFFFF"), c("#FFFFFF"),
        c("#D9D9D9"), c("#D6D6D6"), c("#C4C4C4"), c("#6B6B6B"), c("#FFFFFF"),
    )
    // …and with colour, like Google Maps: blue water, green parks, yellow main roads, warm buildings.
    private val lightVivid = Palette(
        c("#F3F1EC"), c("#ECE6DA"), c("#BFE3AE"), c("#8EC5F2"), c("#DCCDBE"), c("#FFFFFF"), c("#FFD873"),
        c("#B3B3B3"), c("#B39DCB"), c("#A47CC9"), c("#2E2E2E"), c("#FFFFFF"),
    )

    /**
     * VC🌴: an original beach-city colour theme. By day pale grey-blue land, white streets with cream-yellow
     * highways, sea-blue water, mint parks and periwinkle buildings; by night navy land, deep indigo water with violet
     * shallows, periwinkle buildings, pale lavender-grey roads and teal-green parks.
     */
    fun applyCoast(style: Style, dark: Boolean, vivid: Float = 0f, roads: Boolean = true) {
        if (!style.isFullyLoaded) return
        // Map colours (muted to vivid): the user's reference colours at the muted end, richer and more saturated
        // towards vivid. Roads follow only with "Colour roads too".
        val base = if (dark) coastDark else coastLight
        val k = base.vivid(vivid, dark, roads)
        for (layer in style.layers) {
            val id = layer.id.lowercase()
            if (id.startsWith("route-3d") || id.startsWith("map-tint") || id.startsWith("preview") || id.startsWith("terrain") ||
                id.startsWith(COAST_GLOW)
            ) continue
            when (layer) {
                is FillExtrusionLayer -> if (id == BUILDINGS_LAYER) layer.setProperties(PropertyFactory.fillExtrusionColor(k.building))
                is BackgroundLayer -> layer.setProperties(PropertyFactory.backgroundColor(k.background))
                is FillLayer -> layer.setProperties(
                    PropertyFactory.fillColor(
                        when {
                            "water" in id -> k.water
                            "building" in id -> k.building
                            "sand" in id || "beach" in id -> k.beach
                            listOf("park", "wood", "grass", "forest", "landcover", "green").any { it in id } -> k.park
                            else -> k.landuse
                        }
                    ),
                    PropertyFactory.fillOutlineColor(k.background),
                )
                is LineLayer -> {
                    val colour = when {
                        "water" in id || "river" in id -> k.water
                        "casing" in id -> k.casing
                        "boundary" in id || "admin" in id -> k.border
                        "rail" in id -> k.rail
                        listOf("motorway", "trunk").any { it in id } -> k.highway
                        listOf("primary", "major").any { it in id } -> k.majorRoad
                        else -> k.minorRoad
                    }
                    layer.setProperties(PropertyFactory.lineColor(colour))
                }
                is SymbolLayer -> if ("shield" in id) {
                    layer.setProperties(PropertyFactory.textColor("#1F1F1F"), PropertyFactory.iconOpacity(if (dark) 0.85f else 1f))
                } else {
                    layer.setProperties(
                        PropertyFactory.textColor(if ("water" in id) k.waterLabel else k.label),
                        PropertyFactory.textHaloColor(k.halo),
                    )
                }
            }
        }
    }

    /** VC🌴's colours, by day or by night. */
    private class CoastPalette(
        val background: Int, val landuse: Int, val park: Int, val beach: Int, val water: Int, val building: Int,
        val minorRoad: Int, val majorRoad: Int, val highway: Int, val casing: Int, val rail: Int, val border: Int,
        val label: Int, val waterLabel: Int, val halo: Int,
    ) {
        /** The same colours [t] of the way (0–1) to vivid: more saturated, a touch brighter at night. */
        fun vivid(t: Float, dark: Boolean, roads: Boolean): CoastPalette {
            if (t <= 0f) return this
            fun v(color: Int) = boost(color, t, dark)
            fun r(color: Int) = if (roads) v(color) else color
            return CoastPalette(
                v(background), v(landuse), v(park), v(beach), v(water), v(building),
                r(minorRoad), r(majorRoad), r(highway), casing, v(rail), v(border), label, v(waterLabel), halo,
            )
        }
    }

    /**
     * [color] with its saturation raised by up to 35% at [t] = 1 (and brightness by up to 8% on the dark map). At 70%
     * the night navy turned a loud royal blue and lost the theme's look.
     */
    private fun boost(color: Int, t: Float, dark: Boolean): Int {
        val hsv = FloatArray(3)
        Color.colorToHSV(color, hsv)
        hsv[1] = (hsv[1] * (1f + 0.35f * t) + 0.04f * t).coerceIn(0f, 1f)
        if (dark) hsv[2] = (hsv[2] * (1f + 0.08f * t)).coerceIn(0f, 1f)
        return Color.HSVToColor(hsv)
    }

    // Day (2.78.0, the user's second set of reference screenshots, colours only): cool grey land, light grey streets
    // with cream highways, steel-teal water, sage-green parks, sand beaches and slate-blue buildings.
    private val coastLight = CoastPalette(
        background = c("#A0A7AF"), landuse = c("#A6ABB0"), park = c("#719788"), beach = c("#C8C3AF"), water = c("#4991A9"),
        building = c("#677F9C"), minorRoad = c("#CFD2D6"), majorRoad = c("#D5D5D2"), highway = c("#DFDAC6"),
        casing = c("#8A98AA"), rail = c("#8A98AA"), border = c("#7E8A9A"), label = c("#2E3A4E"), waterLabel = c("#1E4E60"),
        halo = c("#D5D5D2"),
    )
    // Night (2.78.0, same source): navy land, indigo water, slate-blue buildings, grey-blue streets, dark teal parks
    // and olive-brown beaches.
    private val coastDark = CoastPalette(
        background = c("#1E223B"), landuse = c("#202540"), park = c("#0E494B"), beach = c("#42403C"), water = c("#222455"),
        building = c("#3C547A"), minorRoad = c("#60677D"), majorRoad = c("#6C728A"), highway = c("#878D9C"),
        casing = c("#39435E"), rail = c("#7F8595"), border = c("#7B5F88"), label = c("#E6E4EE"), waterLabel = c("#B9B6D6"),
        halo = c("#1E223B"),
    )

    private const val COAST_GLOW = "coast-glow-"

    /** Recolours every layer of the light style for dark mode, matching on layer type and name. */
    fun applyDark(style: Style) = applyColours(style, dark = true, vivid = 0f)

    /**
     * Paints the map in its dark or light palette, [vivid] of the way (0–1) from the muted standard colours to
     * colourful ones with more contrast. Matches layers on their type and name.
     */
    fun applyColours(style: Style, dark: Boolean, vivid: Float, roads: Boolean = true) {
        if (!style.isFullyLoaded) return
        val p = if (dark) darkMuted.blend(darkVivid, vivid) else lightMuted.blend(lightVivid, vivid)
        // Roads keep the standard (muted) colours unless they're asked for too.
        val r = if (roads) p else if (dark) darkMuted else lightMuted
        for (layer in style.layers) {
            val id = layer.id.lowercase()
            if (id.startsWith("route-3d") || id.startsWith("map-tint") || id.startsWith("preview") || id.startsWith("terrain") ||
                id.startsWith(COAST_GLOW)
            ) continue
            when (layer) {
                is FillExtrusionLayer -> if (id == BUILDINGS_LAYER) {
                    layer.setProperties(PropertyFactory.fillExtrusionColor(mix(if (dark) building3dDark else building3dLight, p.building, vivid)))
                }
                is BackgroundLayer -> layer.setProperties(PropertyFactory.backgroundColor(p.background))
                is FillLayer -> layer.setProperties(
                    PropertyFactory.fillColor(
                        when {
                            "water" in id -> p.water
                            "building" in id -> p.building
                            listOf("park", "wood", "grass", "forest", "landcover", "green").any { it in id } -> p.park
                            else -> p.landuse
                        }
                    ),
                    PropertyFactory.fillOutlineColor(p.background),
                )
                is LineLayer -> layer.setProperties(
                    PropertyFactory.lineColor(
                        when {
                            "water" in id || "river" in id -> p.water
                            "casing" in id -> r.casing
                            "boundary" in id || "admin" in id -> p.border
                            "rail" in id -> p.rail
                            listOf("motorway", "trunk", "primary", "major").any { it in id } -> r.majorRoad
                            else -> r.minorRoad
                        }
                    )
                )
                // Highway shields keep dark numbers on their light badge; recoloured like other labels they
                // showed as blank grey boxes on the dark map.
                is SymbolLayer -> if ("shield" in id) {
                    layer.setProperties(PropertyFactory.textColor("#1F1F1F"), PropertyFactory.iconOpacity(if (dark) 0.85f else 1f))
                } else {
                    layer.setProperties(PropertyFactory.textColor(p.label), PropertyFactory.textHaloColor(p.halo))
                    if (dark) layer.setProperties(PropertyFactory.iconOpacity(0.6f + 0.3f * vivid))
                }
            }
        }
    }

    /**
     * Adds terrain shading from the keyless AWS Terrain Tiles (Terrarium-encoded elevation), drawn under
     * roads and labels so they stay readable.
     */
    fun addTerrain(style: Style, dark: Boolean) {
        if (style.getSource(TERRAIN_SOURCE) != null) return
        style.addSource(terrainSource())
        val hillshade = hillshadeLayer(dark)
        val below = firstLayerAbove(style) { id, layer ->
            layer is SymbolLayer || listOf("building", "tunnel", "highway", "road", "bridge", "transportation").any { it in id }
        }
        if (below != null) style.addLayerBelow(hillshade, below) else style.addLayer(hillshade)
    }

    /**
     * The elevation source behind terrain shading. A new one is needed for each style. The tiles are 256 px,
     * but declaring them as 128 makes MapLibre fetch tiles two zoom levels more detailed than it otherwise
     * would (up to the data's maximum, zoom 15), so hills stay sharp on high-density screens.
     */
    fun terrainSource(): RasterDemSource {
        val tiles = TileSet("2.2.0", "https://s3.amazonaws.com/elevation-tiles-prod/terrarium/{z}/{x}/{y}.png").apply {
            encoding = "terrarium"
            setMaxZoom(15f)
        }
        return RasterDemSource(TERRAIN_SOURCE, tiles, TERRAIN_TILE_SIZE)
    }

    /** Hill shading from [terrainSource], softer on the dark map. */
    fun hillshadeLayer(dark: Boolean): HillshadeLayer =
        HillshadeLayer("terrain-hillshade", TERRAIN_SOURCE).withProperties(
            PropertyFactory.hillshadeExaggeration(if (dark) 0.45f else 0.6f),
            PropertyFactory.hillshadeShadowColor(if (dark) "#000000" else "#5F6B5A"),
            PropertyFactory.hillshadeHighlightColor(if (dark) "#2A2A2A" else "#FFFFFF"),
            PropertyFactory.hillshadeAccentColor(if (dark) "#0A0A0A" else "#7D8A72"),
        )

    /** Extrudes OpenMapTiles building footprints by their height, Google Maps-style. Seen when the map is tilted. */
    fun addBuildings(style: Style, dark: Boolean) {
        if (style.getLayer(BUILDINGS_LAYER) != null) return
        val flat = style.layers.firstOrNull { it is FillLayer && "building" in it.id.lowercase() } as? FillLayer
        val sourceId = flat?.sourceId ?: style.sources.firstOrNull { it is VectorSource }?.id ?: return
        val extrusion = FillExtrusionLayer(BUILDINGS_LAYER, sourceId).withSourceLayer("building").withProperties(
            PropertyFactory.fillExtrusionColor(if (dark) building3dDark else building3dLight),
            PropertyFactory.fillExtrusionHeight(Expression.coalesce(Expression.get("render_height"), Expression.literal(6))),
            PropertyFactory.fillExtrusionBase(Expression.coalesce(Expression.get("render_min_height"), Expression.literal(0))),
            PropertyFactory.fillExtrusionOpacity(0.9f),
        )
        extrusion.minZoom = 13f
        val below = firstLayerAbove(style) { _, layer -> layer is SymbolLayer }
        if (below != null) style.addLayerBelow(extrusion, below) else style.addLayer(extrusion)
    }

    /**
     * Shows routes in 3D: a translucent curtain from the ground up to each hop's height, topped by a solid
     * ribbon, so the route visibly climbs and descends among the 3D buildings. Replaces any previous route.
     */
    fun showRoute3d(style: Style, segments: List<Route3d.Segment>) = showRoute3d(style, route3dFeatures(segments))

    /** The map shapes for [segments]: build them off the main thread (there can be thousands), then [showRoute3d]. */
    fun route3dFeatures(segments: List<Route3d.Segment>): FeatureCollection {
        val features = segments.map { seg ->
            val c = seg.corners
            val ring = listOf(
                Point.fromLngLat(c[1], c[0]), Point.fromLngLat(c[3], c[2]),
                Point.fromLngLat(c[5], c[4]), Point.fromLngLat(c[7], c[6]),
                Point.fromLngLat(c[1], c[0]),
            )
            Feature.fromGeometry(Polygon.fromLngLats(listOf(ring))).apply {
                addNumberProperty("h", seg.heightM)
                addNumberProperty("t", seg.heightM + RIBBON_M)
                // The curtain stops just under the ribbon: touching faces flicker as the map moves.
                addNumberProperty("c", (seg.heightM - CURTAIN_GAP_M).coerceAtLeast(0.0))
            }
        }
        return FeatureCollection.fromFeatures(features)
    }

    fun showRoute3d(style: Style, data: FeatureCollection) {
        if (!style.isFullyLoaded) return
        val source = style.getSourceAs<GeoJsonSource>(ROUTE_SOURCE)
        if (source != null) {
            source.setGeoJson(data)
            return
        }
        style.addSource(GeoJsonSource(ROUTE_SOURCE, data))
        val curtain = FillExtrusionLayer(ROUTE_CURTAIN, ROUTE_SOURCE).withProperties(
            PropertyFactory.fillExtrusionColor(routeColor),
            PropertyFactory.fillExtrusionBase(0f),
            PropertyFactory.fillExtrusionHeight(Expression.get("c")),
            PropertyFactory.fillExtrusionOpacity(0.2f),
        )
        val ribbon = FillExtrusionLayer(ROUTE_RIBBON, ROUTE_SOURCE).withProperties(
            PropertyFactory.fillExtrusionColor(routeColor),
            PropertyFactory.fillExtrusionBase(Expression.get("h")),
            PropertyFactory.fillExtrusionHeight(Expression.get("t")),
            PropertyFactory.fillExtrusionOpacity(0.95f),
        )
        // Labels stay on top.
        val below = firstLayerAbove(style) { _, layer -> layer is SymbolLayer }
        for (layer in listOf(curtain, ribbon)) {
            if (below != null) style.addLayerBelow(layer, below) else style.addLayer(layer)
        }
    }

    /**
     * Makes the base map lighter (positive [amount], up to 1) or darker (negative) by laying a sheet of white
     * or black over roads, land, water and buildings, under labels, routes and the heatmap (which is drawn
     * on top of the map separately). 0 removes it.
     */
    fun setTint(style: Style, amount: Float) {
        if (!style.isFullyLoaded) return
        val layer = style.getLayerAs<FillLayer>(TINT_LAYER)
        if (amount == 0f) {
            if (layer != null) style.removeLayer(TINT_LAYER)
            return
        }
        val color = if (amount > 0f) Color.WHITE else Color.BLACK
        val opacity = kotlin.math.abs(amount).coerceAtMost(1f)
        if (layer != null) {
            layer.setProperties(PropertyFactory.fillColor(color), PropertyFactory.fillOpacity(opacity))
            return
        }
        if (style.getSource(TINT_SOURCE) == null) {
            val world = Polygon.fromLngLats(
                listOf(
                    listOf(
                        Point.fromLngLat(-180.0, -85.0), Point.fromLngLat(180.0, -85.0), Point.fromLngLat(180.0, 85.0),
                        Point.fromLngLat(-180.0, 85.0), Point.fromLngLat(-180.0, -85.0),
                    ),
                ),
            )
            style.addSource(GeoJsonSource(TINT_SOURCE, Feature.fromGeometry(world)))
        }
        val tint = FillLayer(TINT_LAYER, TINT_SOURCE).withProperties(
            PropertyFactory.fillColor(color),
            PropertyFactory.fillOpacity(opacity),
            PropertyFactory.fillAntialias(false),
        )
        val below = firstLayerAbove(style) { id, l -> l is SymbolLayer || id.startsWith("route-3d") }
        if (below != null) style.addLayerBelow(tint, below) else style.addLayer(tint)
    }

    private const val TINT_SOURCE = "map-tint"
    private const val TINT_LAYER = "map-tint"

    fun clearRoute3d(style: Style) {
        if (!style.isFullyLoaded) return
        style.removeLayer(ROUTE_RIBBON)
        style.removeLayer(ROUTE_CURTAIN)
        style.removeSource(ROUTE_SOURCE)
    }

    private const val ROUTE_SOURCE = "route-3d"
    private const val ROUTE_CURTAIN = "route-3d-curtain"
    private const val ROUTE_RIBBON = "route-3d-ribbon"
    private const val RIBBON_M = 1.5
    private const val CURTAIN_GAP_M = 0.4
    private val routeColor = Color.parseColor("#FF7A1A")

    private fun firstLayerAbove(style: Style, match: (id: String, layer: Layer) -> Boolean): String? =
        style.layers.firstOrNull { match(it.id.lowercase(), it) }?.id

    private const val TERRAIN_SOURCE = "terrain-dem"
    private const val TERRAIN_TILE_SIZE = 128
    private const val BUILDINGS_LAYER = "buildings-3d"
    private val building3dLight = Color.parseColor("#DADCE0")
    private val building3dDark = Color.parseColor("#262626")
}

/**
 * Renders a [TileBitmapSource] for whatever map engine is on screen: tiles are rendered on background
 * threads and cached. After [refresh], existing tiles keep showing until replacements are ready, so new
 * points don't make the heatmap flicker.
 */
class TileLayerRenderer(source: TileBitmapSource, alpha: Float, private val onTileReady: () -> Unit) {
    private class Entry(val bitmap: Bitmap?, val generation: Int)

    var source: TileBitmapSource = source
        set(value) {
            field = value
            refresh()
        }

    private val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply { this.alpha = (alpha * 255).toInt() }
    private val fill = Paint()
    // Room for a few screens of tiles at every zoom you pass through (high-density tiles are ~3 MB each), so
    // zooming out and back in finds them still here.
    private val cache = object : LruCache<Long, Entry>(CACHE_BYTES) {
        override fun sizeOf(key: Long, value: Entry) = value.bitmap?.byteCount ?: 64
    }
    private val pending = HashSet<Long>()
    // Newest requests first, and tiles no longer on screen are skipped, so after a zoom the tiles you're looking
    // at don't wait behind ones for the zoom levels you passed through.
    private val executor: ExecutorService = java.util.concurrent.ThreadPoolExecutor(
        THREADS, THREADS, 30, java.util.concurrent.TimeUnit.SECONDS,
        object : java.util.concurrent.LinkedBlockingDeque<Runnable>() {
            override fun offer(e: Runnable): Boolean = offerFirst(e)
        },
    )
    @Volatile private var wanted: Set<Long> = emptySet()
    private val main = Handler(Looper.getMainLooper())
    private var generation = 0
    private val corners = FloatArray(8)
    private val src = FloatArray(8)
    private val matrix = Matrix()

    fun setAlpha(alpha: Float) {
        paint.alpha = (alpha.coerceIn(0f, 1f) * 255).toInt()
    }

    /**
     * Marks every tile out of date; each is drawn again and swapped in when ready. Tiles already being drawn are
     * left to finish (not asked for twice): their results still go in and are redrawn after. Throwing them away
     * meant a tile slower than the time between refreshes (zoomed out, while recording) never appeared at all.
     */
    fun refresh() {
        generation++
    }

    /**
     * Draws the tiles at [maxZoom] (or coarser, when that would take too many) covering the given bounds. [place] writes a tile's four corners in screen
     * pixels (top-left, top-right, bottom-right, bottom-left) so tiles follow a rotated map. A tile still being
     * drawn is stood in for by a bigger cached one scaled up (or its four smaller ones), so zooming never leaves holes.
     */
    fun draw(
        canvas: Canvas,
        maxZoom: Int,
        north: Double, south: Double, east: Double, west: Double,
        place: (north: Double, west: Double, south: Double, east: Double, out: FloatArray) -> Unit,
    ) {
        // A tilted map can show a lot of ground towards the horizon; use coarser tiles until it's manageable.
        var zoom = maxZoom
        var n: Int
        var x0: Int
        var x1: Int
        var y0: Int
        var y1: Int
        while (true) {
            n = 1 shl zoom
            x0 = tileX(west, n)
            x1 = tileX(east, n)
            y0 = tileY(north, n)
            y1 = tileY(south, n)
            if ((x1 - x0 + 1) * (y1 - y0 + 1) <= 64 || zoom == 0) break
            zoom--
        }

        val onScreen = HashSet<Long>()
        for (x in x0..x1) for (y in y0..y1) onScreen += key(zoom, x, y)
        wanted = onScreen
        val placeholder = source.placeholderColor
        for (x in x0..x1) for (y in y0..y1) {
            val key = key(zoom, x, y)
            val entry = cache.get(key)
            if ((entry == null || entry.generation != generation) && key !in pending) request(key, x, y, zoom)
            if (entry != null) {
                val bitmap = entry.bitmap ?: continue
                if (!bitmap.isRecycled) {
                    drawPart(canvas, bitmap, zoom, x, y, 0f, 0f, 1f, place)
                    continue
                }
            }
            if (drawStandIn(canvas, zoom, x, y, place)) continue
            if (placeholder != null) {
                val box = TileMath.box(x, y, zoom)
                place(box.north, box.west, box.south, box.east, corners)
                fill.color = placeholder
                fill.alpha = (android.graphics.Color.alpha(placeholder) * paint.alpha / 255)
                val path = android.graphics.Path().apply {
                    moveTo(corners[0], corners[1]); lineTo(corners[2], corners[3]); lineTo(corners[4], corners[5]); lineTo(corners[6], corners[7]); close()
                }
                canvas.drawPath(path, fill)
            }
        }
    }

    /** A cached tile from a coarser zoom covering (x, y), scaled up, or else its four finer tiles. */
    private fun drawStandIn(
        canvas: Canvas, zoom: Int, x: Int, y: Int,
        place: (Double, Double, Double, Double, FloatArray) -> Unit,
    ): Boolean {
        for (up in 1..MAX_STAND_IN_LEVELS) {
            if (zoom - up < 0) break
            val parent = cache.get(key(zoom - up, x shr up, y shr up))?.bitmap ?: continue
            if (parent.isRecycled) continue
            val part = 1f / (1 shl up)
            drawPart(canvas, parent, zoom, x, y, (x and ((1 shl up) - 1)) * part, (y and ((1 shl up) - 1)) * part, part, place)
            return true
        }
        var any = false
        for (dx in 0..1) for (dy in 0..1) {
            val child = cache.get(key(zoom + 1, x * 2 + dx, y * 2 + dy))?.bitmap ?: continue
            if (child.isRecycled) continue
            drawPart(canvas, child, zoom + 1, x * 2 + dx, y * 2 + dy, 0f, 0f, 1f, place)
            any = true
        }
        return any
    }

    /** Draws the part of [bitmap] starting at ([fx], [fy]) and [size] across (fractions of it) onto tile (x, y). */
    private fun drawPart(
        canvas: Canvas, bitmap: Bitmap, zoom: Int, x: Int, y: Int, fx: Float, fy: Float, size: Float,
        place: (Double, Double, Double, Double, FloatArray) -> Unit,
    ) {
        val box = TileMath.box(x, y, zoom)
        place(box.north, box.west, box.south, box.east, corners)
        val w = bitmap.width.toFloat()
        val h = bitmap.height.toFloat()
        val l = fx * w
        val t = fy * h
        val r = (fx + size) * w
        val b = (fy + size) * h
        src[0] = l; src[1] = t; src[2] = r; src[3] = t; src[4] = r; src[5] = b; src[6] = l; src[7] = b
        matrix.setPolyToPoly(src, 0, corners, 0, 4)
        canvas.save()
        if (size < 1f) {
            // Only the part that belongs to this tile.
            canvas.concat(matrix)
            canvas.clipRect(l, t, r, b)
            canvas.drawBitmap(bitmap, 0f, 0f, paint)
        } else {
            canvas.drawBitmap(bitmap, matrix, paint)
        }
        canvas.restore()
    }

    private fun key(zoom: Int, x: Int, y: Int) = (zoom.toLong() shl 48) or (x.toLong() shl 24) or y.toLong()

    private fun request(key: Long, x: Int, y: Int, zoom: Int) {
        pending += key
        val gen = generation
        val src = source
        executor.execute {
            // Scrolled or zoomed away before its turn: skip it (it's asked for again if it comes back).
            if (key !in wanted) {
                main.post { pending -= key }
                return@execute
            }
            val bitmap = runCatching { src.render(x, y, zoom) }.getOrNull()
            main.post {
                pending -= key
                // An out-of-date result still beats nothing (or an older one); draw() asks for a fresh one next.
                val have = cache.get(key)
                if (have == null || have.generation <= gen) cache.put(key, Entry(bitmap, gen))
                onTileReady()
            }
        }
    }

    fun release() {
        executor.shutdownNow()
        cache.evictAll()
    }

    private companion object {
        const val THREADS = 3
        const val MAX_STAND_IN_LEVELS = 4
        val CACHE_BYTES = (Runtime.getRuntime().maxMemory() / 5).coerceIn(48L shl 20, 192L shl 20).toInt()
    }

    private fun tileX(lon: Double, n: Int) = floor((lon + 180.0) / 360.0 * n).toInt().coerceIn(0, n - 1)

    private fun tileY(lat: Double, n: Int): Int {
        val r = lat.coerceIn(-85.05, 85.05) * PI / 180
        return floor((1 - ln(tan(r) + 1 / cos(r)) / PI) / 2 * n).toInt().coerceIn(0, n - 1)
    }
}

/**
 * A transparent view laid over a MapLibre map that draws heat (and other) tile layers plus a "latest
 * position" dot, following the camera, including rotation and tilt (tiles are drawn in perspective).
 */
@SuppressLint("ViewConstructor")
class TileOverlayView(context: Context) : View(context) {
    private var map: MapLibreMap? = null
    private val renderers = LinkedHashMap<String, Pair<Float, TileLayerRenderer>>() // id -> (zIndex, renderer)
    private val density = resources.displayMetrics.density
    // The location marker: a blue dot with a white ring and a soft halo, as in most map apps.
    private val halo = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(70, 66, 133, 244) }
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(66, 133, 244) }

    // Where the dot is drawn: it glides from where it was to each new position over about the time between
    // positions (linearly, so it keeps moving at a steady pace while you travel) instead of jumping.
    private var shown: LatLng? = null
    private var glideFrom: LatLng? = null
    private var glideTo: LatLng? = null
    private var lastMoveAt = 0L
    private val glide = ValueAnimator.ofFloat(0f, 1f).apply {
        interpolator = LinearInterpolator()
        addUpdateListener { a ->
            val from = glideFrom
            val to = glideTo
            if (from != null && to != null) {
                val f = a.animatedFraction.toDouble()
                shown = LatLng(from.latitude + (to.latitude - from.latitude) * f, from.longitude + (to.longitude - from.longitude) * f)
                invalidate()
            }
        }
    }

    /** Which way you're heading (degrees from north): a small arrow by the dot; null for none. */
    var heading: Float? = null
        set(value) {
            if (value == field) return
            field = value
            invalidate()
        }
    private val arrow = Path()

    /** Follow me: draw the location as Uber's navigation marker (white disc, black ring and arrow) lying on the map. */
    var navMarker: Boolean = false
        set(value) {
            if (value == field) return
            field = value
            invalidate()
        }

    /** Dark theme: kept for the marker's look on the dark map. */
    var navDark: Boolean = false
        set(value) {
            if (value == field) return
            field = value
            invalidate()
        }

    /** The colour the follow me marker's ring glows in: the colour of your routes. */
    var navGlow: Int = Color.rgb(128, 10, 44)
        set(value) {
            if (value == field) return
            field = value
            navRing.color = value
            invalidate()
        }
    private val navHalo = Paint(Paint.ANTI_ALIAS_FLAG)
    private var lastHeading = 0f
    private val navDisc = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(36, 33, 38) }
    private val navArrow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(200, 200, 205) }
    private val navSide = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(14, 13, 16) }
    private val navOval = android.graphics.RectF()

    /** Heading-up following: the map turns with you, so the arrow is drawn pointing straight up at once. */
    var navHeadingUp: Boolean = false
        set(value) {
            if (value == field) return
            field = value
            invalidate()
        }
    private val navRing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(128, 10, 44)
        style = Paint.Style.STROKE
    }

    /**
     * 3D location: your height above sea level, or null to draw the marker on the ground. On a tilted map the
     * marker is raised by your height above [altitudeBaseline] (×1.5, like 3D routes), on a thin line down to a
     * shadow where you are, with [altitudeLabel] beside it.
     */
    var altitude: Double? = null
        set(value) {
            if (value == field) return
            field = value
            invalidate()
        }
    var altitudeBaseline: Double = Double.NaN
    var altitudeLabel: String? = null
    private val stalk = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(220, 225, 225, 230) }
    private val shadow = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(110, 0, 0, 0) }
    private val labelBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(225, 40, 40, 44) }
    private val labelText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(236, 237, 240)
        textSize = 12 * resources.displayMetrics.scaledDensity
    }
    private val labelRect = android.graphics.RectF()

    // The pulse: a soft ring grows out of the blue dot and fades, over and over.
    private val pulsePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var pulseT = 0f
    private val pulse = ValueAnimator.ofFloat(0f, 1f).apply {
        duration = PULSE_MS
        repeatCount = ValueAnimator.INFINITE
        interpolator = android.view.animation.DecelerateInterpolator()
        addUpdateListener { a ->
            pulseT = a.animatedValue as Float
            // Only while the blue dot is showing (follow me's marker has its own glow instead).
            // Every frame, as in 2.60.0: throttling it to 30 frames a second (2.65.2) made it look slow.
            if (shown != null && !navMarker) postInvalidateOnAnimation()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (!pulse.isStarted) pulse.start()
    }

    override fun onDetachedFromWindow() {
        pulse.cancel()
        super.onDetachedFromWindow()
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (isVisible && isAttachedToWindow) {
            if (!pulse.isStarted) pulse.start()
        } else {
            pulse.cancel()
        }
    }

    var latest: LatLng? = null
        set(value) {
            if (value == field) return
            field = value
            val now = SystemClock.uptimeMillis()
            val start = shown
            glide.cancel()
            if (value == null || start == null || start.distanceTo(value) > MAX_GLIDE_M) {
                // First fix, or too far to glide (a new trip somewhere else): just put it there.
                shown = value
            } else {
                glideFrom = start
                glideTo = value
                glide.duration = (now - lastMoveAt).coerceIn(MIN_GLIDE_MS, MAX_GLIDE_MS)
                glide.start()
            }
            lastMoveAt = now
            invalidate()
        }

    init {
        // Touches go through to the map underneath.
        isClickable = false
        isFocusable = false
    }

    fun attach(map: MapLibreMap) {
        this.map = map
        map.addOnCameraMoveListener { invalidate() }
        map.addOnCameraIdleListener { invalidate() }
        invalidate()
    }

    /** Adds, updates and removes layers to match; each entry is (id, source, alpha, zIndex). */
    fun setLayers(layers: List<LayerSpec>) {
        val wanted = layers.associateBy { it.id }
        renderers.keys.filter { it !in wanted }.forEach { renderers.remove(it)?.second?.release() }
        for (l in layers) {
            val existing = renderers[l.id]?.second
            if (existing == null) {
                renderers[l.id] = l.zIndex to TileLayerRenderer(l.source, l.alpha) { invalidate() }
            } else {
                if (existing.source !== l.source) existing.source = l.source
                existing.setAlpha(l.alpha)
                renderers[l.id] = l.zIndex to existing
            }
        }
        invalidate()
    }

    fun refresh() {
        renderers.values.forEach { it.second.refresh() }
        invalidate()
    }

    fun release() {
        glide.cancel()
        renderers.values.forEach { it.second.release() }
        renderers.clear()
    }

    override fun onDraw(canvas: Canvas) {
        val map = map ?: return
        val projection = map.projection
        val bounds = projection.visibleRegion.latLngBounds
        // MapLibre zoom is in 512 px tiles; tile zoom z+1 puts one heat tile on ~256 dp of screen. Rounded, not floored
        // (2.87.1): floored, a tile was stretched up to twice its pixels just before the next level, which looked blurry.
        val zoom = floor(map.cameraPosition.zoom + 1.5).toInt().coerceIn(0, 21)
        val place = { north: Double, west: Double, south: Double, east: Double, out: FloatArray ->
            val tl = projection.toScreenLocation(LatLng(north, west))
            val tr = projection.toScreenLocation(LatLng(north, east))
            val br = projection.toScreenLocation(LatLng(south, east))
            val bl = projection.toScreenLocation(LatLng(south, west))
            out[0] = tl.x; out[1] = tl.y
            out[2] = tr.x; out[3] = tr.y
            out[4] = br.x; out[5] = br.y
            out[6] = bl.x; out[7] = bl.y
        }
        for ((_, renderer) in renderers.values.sortedBy { it.first }) {
            renderer.draw(canvas, zoom, bounds.latitudeNorth, bounds.latitudeSouth, bounds.longitudeEast, bounds.longitudeWest, place)
        }
        shown?.let {
            val p = projection.toScreenLocation(it)
            val tilt = map.cameraPosition.tilt.toFloat()
            // 3D location: lift the marker by your height, seen from the camera's tilt.
            val alt = altitude
            val raise = if (alt != null && !altitudeBaseline.isNaN() && tilt > 2f) {
                val metres = ((alt - altitudeBaseline) * HEIGHT_EXAGGERATION).coerceAtLeast(0.0)
                val mpp = projection.getMetersPerPixelAtLatitude(it.latitude).coerceAtLeast(1e-3)
                (metres / mpp * kotlin.math.sin(Math.toRadians(tilt.toDouble()))).toFloat().coerceAtMost(height * 0.4f)
            } else 0f
            if (alt != null && tilt > 2f) {
                val squash = cos(Math.toRadians(tilt.toDouble())).toFloat().coerceAtLeast(0.35f)
                navOval.set(p.x - 11 * density, p.y - 11 * density * squash, p.x + 11 * density, p.y + 11 * density * squash)
                canvas.drawOval(navOval, shadow)
                if (raise > 0f) {
                    stalk.strokeWidth = 2 * density
                    canvas.drawLine(p.x, p.y, p.x, p.y - raise, stalk)
                }
            }
            val y = p.y - raise
            if (navMarker) {
                drawNavMarker(canvas, p.x, y, map.cameraPosition.bearing.toFloat(), tilt)
                drawAltitudeLabel(canvas, p.x + 22 * density, y)
                return
            }
            heading?.let { h ->
                // A small triangle just outside the dot, pointing where you're going (allowing for map rotation).
                canvas.save()
                canvas.rotate(h - map.cameraPosition.bearing.toFloat(), p.x, p.y)
                arrow.reset()
                arrow.moveTo(p.x, y - 15 * density)
                arrow.lineTo(p.x + 6 * density, y - 8 * density)
                arrow.lineTo(p.x - 6 * density, y - 8 * density)
                arrow.close()
                canvas.drawPath(arrow, dot)
                canvas.restore()
            }
            // The pulse ring, growing from the dot to well past its halo and fading out.
            val pr = (7 + 26 * pulseT) * density
            pulsePaint.color = Color.rgb(66, 133, 244)
            pulsePaint.alpha = (110 * (1f - pulseT)).toInt()
            canvas.drawCircle(p.x, y, pr, pulsePaint)
            canvas.drawCircle(p.x, y, 14 * density, halo)
            canvas.drawCircle(p.x, y, 7 * density, ring)
            canvas.drawCircle(p.x, y, 5 * density, dot)
            if (raise > 0f) drawAltitudeLabel(canvas, p.x + 20 * density, y)
        }
    }

    /** Your height in a small dark pill to the right of the raised marker. */
    private fun drawAltitudeLabel(canvas: Canvas, x: Float, y: Float) {
        val text = altitudeLabel ?: return
        if (altitude == null) return
        val w = labelText.measureText(text)
        val padH = 8 * density
        val h = labelText.textSize + 8 * density
        labelRect.set(x, y - h / 2, x + w + padH * 2, y + h / 2)
        canvas.drawRoundRect(labelRect, h / 2, h / 2, labelBg)
        canvas.drawText(text, x + padH, y + labelText.textSize * 0.35f, labelText)
    }

    /**
     * The trace cursor: a dark disc with a white arrow pointing the way you're heading (the last known way while
     * you're still), ringed and glowing in the colour of your routes. On a tilted map it lies flat and becomes a
     * thin disc, its dark edge showing below the face.
     */
    private fun drawNavMarker(canvas: Canvas, x: Float, y: Float, bearing: Float, tilt: Float) {
        heading?.let { lastHeading = it }
        val r = 16 * density
        val t = Math.toRadians(tilt.toDouble())
        val squash = cos(t).toFloat().coerceAtLeast(0.35f)
        // How thick the disc looks: nothing from straight above, a few pixels when tilted.
        val lift = if (tilt > 2f) 3.5f * density * kotlin.math.sin(t).toFloat() else 0f
        // The glow: many faint circles of the route colour stacked, so it fades smoothly outwards (no gradient or
        // blur, which aren't reliable on every phone's hardware drawing).
        canvas.save()
        canvas.translate(x, y)
        canvas.scale(1f, squash)
        navHalo.color = navGlow
        navHalo.alpha = GLOW_ALPHA
        for (i in GLOW_STEPS downTo 1) canvas.drawCircle(0f, 0f, r + i * GLOW_STEP_DP * density, navHalo)
        canvas.restore()
        if (lift > 0f) {
            // The disc's edge: its outline stacked from the ground up to the face.
            val steps = (lift / (0.5f * density)).toInt().coerceAtLeast(1)
            for (i in 0 until steps) {
                val cy = y - lift * i / steps
                navOval.set(x - r, cy - r * squash, x + r, cy + r * squash)
                canvas.drawOval(navOval, navSide)
            }
        }
        canvas.save()
        canvas.translate(x, y - lift)
        canvas.scale(1f, squash)
        canvas.drawCircle(0f, 0f, r, navDisc)
        navRing.strokeWidth = 2.5f * density
        canvas.drawCircle(0f, 0f, r - 1.25f * density, navRing)
        if (!navHeadingUp) canvas.rotate(lastHeading - bearing)
        arrow.reset()
        arrow.moveTo(0f, -r * 0.5f)
        arrow.lineTo(r * 0.42f, r * 0.4f)
        arrow.lineTo(0f, r * 0.18f)
        arrow.lineTo(-r * 0.42f, r * 0.4f)
        arrow.close()
        canvas.drawPath(arrow, navArrow)
        canvas.restore()
    }

    class LayerSpec(val id: String, val source: TileBitmapSource, val alpha: Float, val zIndex: Float)

    private companion object {
        const val MIN_GLIDE_MS = 300L
        const val MAX_GLIDE_MS = 2_500L
        const val MAX_GLIDE_M = 2_000.0
        const val GLOW_STEPS = 16
        const val GLOW_STEP_DP = 0.8f
        const val GLOW_ALPHA = 16
        const val PULSE_MS = 2_000L
        // Same as 3D routes, so the raised marker sits at its route's height.
        const val HEIGHT_EXAGGERATION = 1.5
    }
}
