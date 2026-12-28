package io.github.stephenjoy98.heatmap.ui

import io.github.stephenjoy98.common.ui.ConnectedButtonGroup
import io.github.stephenjoy98.common.haptics.*
import androidx.compose.ui.window.DialogProperties
import io.github.stephenjoy98.heatmap.data.Units
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Switch
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import android.content.Context
import io.github.stephenjoy98.heatmap.data.DeleteResult
import io.github.stephenjoy98.heatmap.data.EditablePoint
import io.github.stephenjoy98.heatmap.data.Prefs
import io.github.stephenjoy98.heatmap.R
import io.github.stephenjoy98.heatmap.roads.RoadSnapWorker
import io.github.stephenjoy98.heatmap.tracking.TripDetector
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import io.github.stephenjoy98.heatmap.data.GeoBox
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlin.math.roundToInt

/**
 * What's being edited on the map: one day's dots (or its deleted dots, when [showingDeleted]), the start–end
 * range picked, and a single tapped dot.
 */
class DotEditState(day: LocalDate) {
    var day by mutableStateOf(day)
    var showingDeleted by mutableStateOf(false)
    var deletedCount by mutableIntStateOf(0)
    var points by mutableStateOf<List<EditablePoint>>(emptyList())
    var range by mutableStateOf(0..0)
    var selected by mutableStateOf<Int?>(null)
    /** Waiting for a tap on the map to move the picked dot there, or to add dots after it. */
    var placing by mutableStateOf<DotPlacing?>(null)
    /** A dot to pick again once the dots are reloaded (the one just moved or added). */
    var reselect: Long? = null
    /** A move or add is being saved; taps wait for the dots to reload so they act on the right dot. */
    var busy = false

    /** Moving the range: dragged by [moveLat]/[moveLon], or put on a road by [snapped] (one position per range dot). */
    var moving by mutableStateOf(false)
    var moveLat by mutableDoubleStateOf(0.0)
    var moveLon by mutableDoubleStateOf(0.0)
    /** Pull the few dots either side of the range along, fading out, so the route stays joined at its ends. */
    var attachEnds by mutableStateOf(false)
    var snapped by mutableStateOf<List<Pair<Double, Double>>?>(null)
    var snapping by mutableStateOf(false)
    var snapError by mutableStateOf<String?>(null)

    fun startMove() {
        selected = null
        placing = null
        moveLat = 0.0
        moveLon = 0.0
        snapped = null
        snapError = null
        moving = true
    }

    fun stopMove() {
        moving = false
        snapped = null
        snapping = false
        snapError = null
    }

    /** Where dot [i] sits with the move as it stands. */
    fun movedPosition(i: Int): Pair<Double, Double> {
        val p = points[i]
        if (!moving || points.isEmpty()) return p.lat to p.lon
        if (i in range) return snapped?.getOrNull(i - range.first) ?: (p.lat + moveLat to p.lon + moveLon)
        if (!attachEnds) return p.lat to p.lon
        val end = if (i < range.first) range.first else range.last
        val away = kotlin.math.abs(i - end)
        if (away > ATTACHED_DOTS) return p.lat to p.lon
        val e = points[end]
        val (lat, lon) = movedPosition(end)
        val w = (ATTACHED_DOTS + 1 - away).toDouble() / (ATTACHED_DOTS + 1)
        return p.lat + (lat - e.lat) * w to p.lon + (lon - e.lon) * w
    }

    /** The dots a move changes: the range, plus the ones pulled along at its ends. */
    fun movedIndices(): IntRange {
        if (points.isEmpty()) return IntRange.EMPTY
        val pad = if (attachEnds) ATTACHED_DOTS else 0
        return (range.first - pad).coerceAtLeast(0)..(range.last + pad).coerceAtMost(points.lastIndex)
    }

    /** The dots a delete (or restore) would act on: the tapped dot if there is one, otherwise the range. */
    val target: List<EditablePoint>
        get() = selected?.let { listOfNotNull(points.getOrNull(it)) }
            ?: if (points.isEmpty()) emptyList() else points.subList(range.first, range.last + 1)

    fun load(newPoints: List<EditablePoint>) {
        points = newPoints
        range = 0..(newPoints.size - 1).coerceAtLeast(0)
        selected = reselect?.let { id -> newPoints.indexOfFirst { it.id == id }.takeIf { it >= 0 } }
        reselect = null
        busy = false
        if (selected == null) placing = null
        stopMove()
    }

    companion object {
        const val ATTACHED_DOTS = 3
    }
}

/** What a tap on the map does to the picked dot: moves it there, or adds a dot after it there. */
enum class DotPlacing { MOVE, ADD }

/**
 * Draws the day's dots over the map: dots inside the range are highlighted and joined in time order, the
 * tapped dot is ringed. It takes no touches, so the map underneath still pans and zooms.
 */
@Composable
fun DotsOverlay(camera: MapCamera, state: DotEditState, modifier: Modifier = Modifier) {
    val inRange = if (state.showingDeleted) MaterialTheme.colorScheme.error else MapAccent
    val outside = MaterialTheme.colorScheme.outline
    val ring = MaterialTheme.colorScheme.surface
    val pick = Color(0xFFE53935)
    Canvas(modifier) {
        camera.cameraTick // Redraw whenever the camera moves.
        val pts = state.points
        if (pts.isEmpty()) return@Canvas
        val r = 4.dp.toPx()
        val path = Path()
        var started = false
        if (state.moving) {
            // Where the moved dots were, as grey rings.
            for (i in state.movedIndices()) {
                val p = pts[i]
                val o = camera.toScreen(p.lat, p.lon) ?: return@Canvas
                drawCircle(outside, radius = r * 1.2f, center = o, style = Stroke(width = 1.5.dp.toPx()))
            }
        }
        pts.forEachIndexed { i, _ ->
            val (lat, lon) = state.movedPosition(i)
            val o = camera.toScreen(lat, lon) ?: return@Canvas
            val active = i in state.range
            if (active) {
                if (started) path.lineTo(o.x, o.y) else path.moveTo(o.x, o.y)
                started = true
            }
            drawCircle(if (active) inRange else outside.copy(alpha = 0.6f), radius = if (active) r else r * 0.75f, center = o)
        }
        drawPath(path, inRange.copy(alpha = 0.5f), style = Stroke(width = 2.dp.toPx()))
        state.selected?.let { pts.getOrNull(it) }?.let { p ->
            val o = camera.toScreen(p.lat, p.lon) ?: return@let
            drawCircle(ring, radius = r * 3f, center = o)
            drawCircle(pick, radius = r * 2.2f, center = o)
        }
    }
}

/**
 * The round handle in the middle of the range while moving it: drag it and the whole stretch follows. Only the
 * handle takes the drag, so the map around it still pans and zooms.
 */
@Composable
fun MoveHandle(camera: MapCamera, state: DotEditState, modifier: Modifier = Modifier) {
    if (!state.moving || state.points.isEmpty()) return
    camera.cameraTick // Follow the map as it moves.
    val r = state.range
    var lat = 0.0
    var lon = 0.0
    for (i in r) {
        val (a, b) = state.movedPosition(i)
        lat += a
        lon += b
    }
    val n = (r.last - r.first + 1).coerceAtLeast(1)
    val centre = camera.toScreen(lat / n, lon / n) ?: return
    val haptic = rememberHaptic()
    val sizePx = with(androidx.compose.ui.platform.LocalDensity.current) { 52.dp.toPx() }
    Box(
        modifier
            .offset { IntOffset((centre.x - sizePx / 2).roundToInt(), (centre.y - sizePx / 2).roundToInt()) }
            .size(52.dp)
            .semantics { contentDescription = "Drag to move these dots" }
            .pointerInput(state) {
                detectDragGestures(
                    onDragStart = { haptic(Haptic.GRAB) },
                    onDragEnd = { haptic(Haptic.DROP) },
                    onDragCancel = { haptic(Haptic.DROP) },
                ) { change, drag ->
                    change.consume()
                    val here = camera.toScreen(state.points[state.range.first].lat + state.moveLat, state.points[state.range.first].lon + state.moveLon)
                        ?: return@detectDragGestures
                    val from = camera.toLatLng(here) ?: return@detectDragGestures
                    val to = camera.toLatLng(Offset(here.x + drag.x, here.y + drag.y)) ?: return@detectDragGestures
                    // Dragging again starts from where the dots were dragged to, not from the road.
                    state.snapped = null
                    state.snapError = null
                    state.moveLat += to.first - from.first
                    state.moveLon += to.second - from.second
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Surface(shape = CircleShape, color = Color(0xFFF0F0F5), shadowElevation = 6.dp, modifier = Modifier.size(52.dp)) {
            Box(contentAlignment = Alignment.Center) {
                MaterialIcon(R.drawable.ic_open_with, size = 26, tint = Color(0xFF141418))
            }
        }
    }
}

/** The dot nearest to a tap, if one is within [maxDistancePx] of it on screen. */
fun nearestDot(camera: MapCamera, state: DotEditState, lat: Double, lon: Double, maxDistancePx: Float): Int? {
    val tap = camera.toScreen(lat, lon) ?: return null
    var best: Int? = null
    var bestDist = maxDistancePx * maxDistancePx
    state.points.forEachIndexed { i, p ->
        val o = camera.toScreen(p.lat, p.lon) ?: return null
        val d = (o - tap).getDistanceSquared()
        if (d <= bestDist) {
            bestDist = d
            best = i
        }
    }
    return best
}

/** Frames the camera on [points]. */
fun frameDots(camera: MapCamera, points: List<EditablePoint>) {
    if (points.isEmpty()) return
    frame(camera, GeoBox(points.maxOf { it.lat }, points.minOf { it.lat }, points.maxOf { it.lon }, points.minOf { it.lon }))
}

private val timeFormat = DateTimeFormatter.ofPattern("HH:mm:ss")
private val dayFormat = DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM)

private fun time(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(timeFormat)

/** Replaces the recording panel while editing: pick a day, narrow the dots with a start–end slider, delete. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditPanel(
    state: DotEditState,
    loading: Boolean,
    onDay: (LocalDate) -> Unit,
    onFocus: (EditablePoint) -> Unit,
    onShow: (List<EditablePoint>) -> Unit,
    onDelete: (List<EditablePoint>) -> Unit,
    onRestore: (List<EditablePoint>) -> Unit,
    onSnapMove: () -> Unit,
    onSaveMove: () -> Unit,
    onClose: () -> Unit,
) {
    var picking by remember { mutableStateOf(false) }
    var confirming by remember { mutableStateOf<List<EditablePoint>?>(null) }
    val pts = state.points

    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainer.copy(alpha = 0.97f),
        tonalElevation = 3.dp,
        shadowElevation = 4.dp,
    ) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp).verticalScroll(rememberScrollState())) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Tip("Stop editing") { IconButton(onClick = tapped(onClick = onClose)) { Icon(Icons.Rounded.Close, contentDescription = "Stop editing") } }
                Text("Edit dots", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                Tip("Previous day") {
                    IconButton(onClick = tapped { onDay(state.day.minusDays(1)) }) {
                        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, contentDescription = "Previous day")
                    }
                }
                TextButton(onClick = tapped { picking = true }) { Text(state.day.format(dayFormat)) }
                Tip("Next day") {
                    IconButton(onClick = tapped { onDay(state.day.plusDays(1)) }, enabled = state.day < LocalDate.now()) {
                        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = "Next day")
                    }
                }
            }

            ConnectedButtonGroup(
                labels = listOf("On map", if (state.deletedCount > 0) "Deleted (${state.deletedCount})" else "Deleted"),
                selected = if (state.showingDeleted) 1 else 0,
                onSelect = { state.showingDeleted = it == 1 },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
            )

            when {
                loading -> Hint("Loading dots…")
                pts.isEmpty() -> Hint(if (state.showingDeleted) "No deleted dots on this day." else "No dots on this day.")
                else -> {
                    val sel = state.selected?.let { pts.getOrNull(it) }
                    if (sel != null) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(start = 12.dp)) {
                            Column(Modifier.weight(1f)) {
                                Text("Dot ${state.selected!! + 1} of ${pts.size}", style = MaterialTheme.typography.titleSmall)
                                Text(
                                    "${time(sel.time)} · ±${Units.length(sel.accuracy.toDouble())}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Tip("Previous dot") {
                                IconButton(
                                    onClick = tapped { state.selected = (state.selected!! - 1).also { onFocus(pts[it]) } },
                                    enabled = state.selected!! > 0,
                                ) { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, contentDescription = "Previous dot") }
                            }
                            Tip("Next dot") {
                                IconButton(
                                    onClick = tapped { state.selected = (state.selected!! + 1).also { onFocus(pts[it]) } },
                                    enabled = state.selected!! < pts.size - 1,
                                ) { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = "Next dot") }
                            }
                        }
                        val placing = state.placing
                        if (placing != null) {
                            Hint(
                                if (placing == DotPlacing.MOVE) "Tap the map where this dot should be."
                                else "Tap along the way it went to add dots after this one, one per tap: handy for a ferry crossing."
                            )
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                Button(onClick = tapped { state.placing = null }) { Text(if (placing == DotPlacing.MOVE) "Cancel" else "Done") }
                            }
                        } else if (!state.showingDeleted) {
                            Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilledTonalButton(onClick = tapped { state.placing = DotPlacing.MOVE }, modifier = Modifier.weight(1f)) {
                                    MaterialIcon(R.drawable.ic_open_with, size = 18)
                                    Spacer(Modifier.width(6.dp))
                                    Text("Move")
                                }
                                FilledTonalButton(
                                    onClick = tapped { state.placing = DotPlacing.ADD },
                                    enabled = state.selected!! < pts.size - 1,
                                    modifier = Modifier.weight(1f),
                                ) {
                                    MaterialIcon(R.drawable.ic_add_location_alt, size = 18)
                                    Spacer(Modifier.width(6.dp))
                                    Text("Add dots")
                                }
                            }
                        }
                        if (placing == null) {
                            // Set either end of the range to this dot, then go back to the range to act on it.
                            val at = state.selected!!
                            Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilledTonalButton(
                                    onClick = tapped {
                                        state.range = at..maxOf(at, state.range.last)
                                        state.selected = null
                                    },
                                    modifier = Modifier.weight(1f),
                                ) { Text("Start here") }
                                FilledTonalButton(
                                    onClick = tapped {
                                        state.range = minOf(state.range.first, at)..at
                                        state.selected = null
                                    },
                                    modifier = Modifier.weight(1f),
                                ) { Text("End here") }
                            }
                        }
                        if (placing == null) Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.End) {
                            TextButton(onClick = tapped { state.selected = null }) { Text("Back to range") }
                            Spacer(Modifier.width(8.dp))
                            if (state.showingDeleted) {
                                RestoreButton("Restore dot") { onRestore(listOf(sel)) }
                            } else {
                                DeleteButton("Delete dot") { confirming = listOf(sel) }
                            }
                        }
                    } else if (state.moving) {
                        val count = state.range.last - state.range.first + 1
                        Text(
                            if (state.snapped != null) "Moving $count dots · on the road" else "Moving $count dots",
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.padding(horizontal = 12.dp),
                        )
                        Hint(
                            when {
                                state.snapError != null -> state.snapError!!
                                state.snapped != null -> "The dots sit on the nearest road for their trip's travel mode, and the trip is " +
                                    "matched to it again after saving. Grey rings show where they were."
                                else -> "Drag the round handle to move them together. Pan and zoom the map as usual."
                            }
                        )
                        Row(
                            Modifier.fillMaxWidth().padding(start = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text("Keep the ends attached", style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    "The ${DotEditState.ATTACHED_DOTS} dots either side are pulled along",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Switch(checked = state.attachEnds, onCheckedChange = switched { state.attachEnds = it })
                        }
                        FilledTonalButton(
                            onClick = tapped { if (state.snapped != null) state.snapped = null else onSnapMove() },
                            enabled = !state.snapping,
                            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                        ) {
                            if (state.snapping) {
                                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                                IndeterminateHaptics()
                                Spacer(Modifier.width(8.dp))
                                Text("Finding the road…")
                            } else {
                                MaterialIcon(R.drawable.ic_route, size = 18)
                                Spacer(Modifier.width(6.dp))
                                Text(if (state.snapped != null) "Undo snap" else "Snap to a road")
                            }
                        }
                        Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.End) {
                            TextButton(onClick = tapped { state.stopMove() }) { Text("Cancel") }
                            Spacer(Modifier.width(8.dp))
                            Button(
                                onClick = tapped(onClick = onSaveMove),
                                enabled = !state.snapping && (state.snapped != null || state.moveLat != 0.0 || state.moveLon != 0.0),
                            ) { Text("Save") }
                        }
                    } else {
                        val first = pts[state.range.first]
                        val last = pts[state.range.last]
                        val count = state.range.last - state.range.first + 1
                        Text(
                            "$count of ${pts.size} dots · ${time(first.time)} – ${time(last.time)}",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(horizontal = 12.dp),
                        )
                        if (pts.size > 1) {
                            RangeSlider(
                                value = state.range.first.toFloat()..state.range.last.toFloat(),
                                onValueChange = slidRange(
                                    state.range.first.toFloat()..state.range.last.toFloat(), 0f..(pts.size - 1).toFloat(), notches = (pts.size - 1).coerceAtMost(20),
                                ) { v -> state.range = v.start.roundToInt()..v.endInclusive.roundToInt() },
                                valueRange = 0f..(pts.size - 1).toFloat(),
                                modifier = Modifier.padding(horizontal = 8.dp),
                            )
                            RangeSteppers(state, Modifier.padding(horizontal = 4.dp))
                        }
                        Text(
                            "Tap a dot to pick it",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(start = 12.dp),
                        )
                        Row(
                            Modifier.fillMaxWidth().padding(start = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (!state.showingDeleted) {
                                FilledTonalButton(onClick = tapped { state.startMove() }) {
                                    MaterialIcon(R.drawable.ic_open_with, size = 18)
                                    Spacer(Modifier.width(6.dp))
                                    Text(if (count == 1) "Move" else "Move $count")
                                }
                            }
                            Spacer(Modifier.weight(1f))
                            TextButton(onClick = tapped { onShow(state.target) }) { Text("Show") }
                            if (state.showingDeleted) {
                                RestoreButton(if (count == 1) "Restore dot" else "Restore $count") { onRestore(state.target) }
                            } else {
                                DeleteButton(if (count == 1) "Delete dot" else "Delete $count") { confirming = state.target }
                            }
                        }
                    }
                }
            }
        }
    }

    confirming?.let { doomed ->
        AlertDialog(
            properties = DialogProperties(usePlatformDefaultWidth = false),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            onDismissRequest = { confirming = null },
            icon = { Icon(Icons.Rounded.Delete, contentDescription = null) },
            title = { Text(if (doomed.size == 1) "Delete this dot?" else "Delete ${doomed.size} dots?") },
            text = {
                Text(
                    "Recorded ${time(doomed.first().time)}" +
                        (if (doomed.size > 1) " – ${time(doomed.last().time)}" else "") +
                        " on ${state.day.format(dayFormat)}. Trips on this stretch are rebuilt from the dots that are left. " +
                        "You can bring them back later from Deleted."
                )
            },
            confirmButton = {
                TextButton(onClick = tapped(Haptic.REJECT) {
                    confirming = null
                    onDelete(doomed)
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = tapped { confirming = null }) { Text("Cancel") } },
        )
    }

    if (picking) {
        val picker = rememberDatePickerState(
            initialSelectedDateMillis = state.day.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
        )
        DatePickerDialog(
            onDismissRequest = { picking = false },
            confirmButton = {
                TextButton(onClick = tapped {
                    picker.selectedDateMillis?.let { onDay(Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate()) }
                    picking = false
                }) { Text("Go") }
            },
            dismissButton = { TextButton(onClick = tapped { picking = false }) { Text("Cancel") } },
        ) { DatePicker(state = picker) }
    }
}

@Composable
private fun Hint(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 12.dp, top = 4.dp, bottom = 12.dp),
    )
}

@Composable
private fun RestoreButton(label: String, onClick: () -> Unit) {
    Button(onClick = tapped(onClick = onClick)) {
        Icon(Icons.Rounded.Refresh, contentDescription = null)
        Spacer(Modifier.width(6.dp))
        Text(label)
    }
}

@Composable
private fun DeleteButton(label: String, onClick: () -> Unit) {
    Button(
        onClick = tapped(onClick = onClick),
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer,
        ),
    ) {
        Icon(Icons.Rounded.Delete, contentDescription = null)
        Spacer(Modifier.width(6.dp))
        Text(label)
    }
}

/** After deleting or restoring dots: rebuild trips, and make sure backups and shared routes catch up. */
suspend fun afterDotEdit(context: Context, result: DeleteResult) {
    Prefs.addDirtyBackupDays(result.days)
    if (result.removedRemoteIds.isNotEmpty()) {
        Prefs.setPendingRouteDeletes(Prefs.pendingRouteDeletes + result.removedRemoteIds)
    }
    withContext(Dispatchers.IO) { TripDetector.process(context) }
    RoadSnapWorker.runNow(context)
}
