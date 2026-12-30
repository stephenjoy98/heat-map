package io.github.stephenjoy98.heatmap.ui

import io.github.stephenjoy98.common.localization.Dates

import io.github.stephenjoy98.common.localization.LocalizationTiles

import io.github.stephenjoy98.common.ui.WideAlertDialog

import io.github.stephenjoy98.common.ui.fieldColor
import io.github.stephenjoy98.common.winter.snowRoom
import io.github.stephenjoy98.common.haptics.ProgressHaptics
import io.github.stephenjoy98.common.ui.AppTextField
import io.github.stephenjoy98.common.ui.ConnectedButtonGroup
import io.github.stephenjoy98.common.haptics.*
import androidx.compose.ui.window.DialogProperties
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.Scaffold
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.stephenjoy98.heatmap.data.DisplayMode
import io.github.stephenjoy98.heatmap.data.MapTheme
import io.github.stephenjoy98.heatmap.roads.RoadSnapWorker
import io.github.stephenjoy98.heatmap.BuildConfig
import io.github.stephenjoy98.heatmap.data.GpxExporter
import io.github.stephenjoy98.heatmap.data.PointStore
import io.github.stephenjoy98.heatmap.data.Prefs
import io.github.stephenjoy98.heatmap.data.UnitSystem
import io.github.stephenjoy98.heatmap.tracking.LocationTickerService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.FilledTonalButton
import io.github.stephenjoy98.heatmap.map.Route3dStatus
import java.time.LocalDate
import kotlin.math.abs
import io.github.stephenjoy98.heatmap.R
import kotlin.math.roundToInt
import io.github.stephenjoy98.common.settings.*
import io.github.stephenjoy98.common.ui.SwipeSnackbarHost
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.ui.unit.Dp
import io.github.stephenjoy98.heatmap.cloud.Account
import io.github.stephenjoy98.heatmap.cloud.FirebaseGate
import io.github.stephenjoy98.heatmap.cloud.SyncWorker


/** The sections of Settings, each its own page when settings are shown as pages, listed under [group]. */
private enum class IntervalUnit(val label: String, val seconds: Int) {
    SEC("sec", 1), MIN("min", 60), HOUR("h", 3600), DAY("day", 86_400)
}

/**
 * Settings, the dock's last tab: a short list of sections, each with a page of its own. app-common's [SettingsTree]
 * decides their order, the same in every app (until 2.80.0 there were eleven sections in four groups, or one long list).
 * [contentPadding] is the room the dock takes.
 */
@Composable
fun SettingsScreen(contentPadding: PaddingValues, snackbar: SnackbarHostState, open: (Page) -> Unit) {
    val context = LocalContext.current
    val auto by Prefs.autoInterval.collectAsStateWithLifecycle()
    val interval by Prefs.intervalSec.collectAsStateWithLifecycle()
    val precise by Prefs.highAccuracy.collectAsStateWithLifecycle()
    val units by Prefs.units.collectAsStateWithLifecycle()
    val user by Account.user.collectAsStateWithLifecycle()
    val possible = remember { FirebaseGate.isConfigured(context) }
    SettingsFrame("Settings", null, contentPadding.calculateBottomPadding()) {
        SettingsTree(
            "Location Ticker", BuildConfig.VERSION_NAME, updateStatus(), Attention.updateWaiting(),
            onLook = { open(Page.LOOK) }, onUpdates = { open(Page.UPDATES) }, onAbout = { open(Page.ABOUT) },
            aboutWaiting = Attention.changelogUnread(),
            onLocalization = { open(Page.LOCALIZATION) },
            account = {
                val u = user
                if (u != null) SignedInRow(u.displayName, u.email, u.photoUrl?.toString(), "Profile, friends, insights, backup") { open(Page.ACCOUNT) }
                else SignInRow(possible, "To back up your history and add friends", snackbar, { Account.signIn(it) }) {
                    SyncWorker.runNow(context)
                    open(Page.ACCOUNT)
                }
            },
        ) {
            group {
                section(
                    R.drawable.ic_my_location, "Recording",
                    (if (auto) "Automatic" else "Every ${formatInterval(interval)}") + (if (precise) " · high accuracy" else " · less battery") + ", places, battery",
                    new = Attention.anyNew(Attention.settings("recording")),
                ) { open(Page.RECORDING) }
                section(
                    R.drawable.ic_map, "Map and trips", "Routes, travel modes, " + if (units == UnitSystem.METRIC) "kilometres" else "miles",
                    new = Attention.anyNew(Attention.settings("map")),
                ) { open(Page.MAP_SETTINGS) }
                section(R.drawable.ic_auto_awesome, "Insights", "Who writes them") { open(Page.INSIGHT_SETTINGS) }
            }
            group { section(R.drawable.ic_lock, "Permissions and data", "Location, export, delete") { open(Page.PERMISSIONS) } }
        }
    }
}

/** A page of settings: a large title, a back arrow unless [onBack] is null, and tiles that scroll. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsFrame(
    title: String, onBack: (() -> Unit)?, bottom: Dp = 0.dp, snackbar: SnackbarHostState? = null, content: @Composable ColumnScope.() -> Unit,
) {
    val scroll = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    Scaffold(
        modifier = Modifier.fillMaxSize().nestedScroll(scroll.nestedScrollConnection),
        topBar = {
            LargeTopAppBar(title = { Text(title) }, navigationIcon = { if (onBack != null) BackButton(onBack) }, scrollBehavior = scroll)
        },
        snackbarHost = { if (snackbar != null) SwipeSnackbarHost(snackbar) },
    ) { inner ->
        Column(Modifier.fillMaxSize().padding(inner).verticalScroll(rememberScrollState()).padding(bottom = bottom + 24.dp), content = content)
    }
}

/** For the parts of Settings made of a [Section], which has no margins of its own. */
@Composable
private fun Margins(content: @Composable ColumnScope.() -> Unit) = Column(Modifier.padding(horizontal = 16.dp), content = content)

/** Clears the "New" marker of the settings page [name] (see [Attention]) when it's opened. */
@Composable
private fun Seen(name: String) = LaunchedEffect(name) { Attention.seen(Attention.settings(name)) }

/** Settings › Look and feel: app-common's tiles, the same in every app. */
@Composable
fun LookScreen(onBack: () -> Unit) = SettingsFrame("Look and feel", onBack) {
    val theme by Prefs.mapTheme.collectAsStateWithLifecycle()
    val wallpaper by Prefs.dynamicColor.collectAsStateWithLifecycle()
    val expressive by Prefs.expressive.collectAsStateWithLifecycle()
    SettingsGroup(null) {
        lookTiles(
            ThemeOption.valueOf(theme.name), { Prefs.setMapTheme(MapTheme.valueOf(it.name)) },
            wallpaper, Prefs::setDynamicColor, expressive, Prefs::setExpressive,
        )
    }
}

/** Settings › Localization: how dates are written, and whether my other apps write them the same way (app-common). */
@Composable
fun LocalizationScreen(onBack: () -> Unit) = SettingsFrame("Localization", onBack) {
    LocalizationTiles("Location Ticker")
}

/** Settings › Recording: how often and how precisely, with Places and Battery on pages of their own. */
@Composable
fun RecordingScreen(open: (Page) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val tracking by Prefs.tracking.collectAsStateWithLifecycle()
    val intervalSec by Prefs.intervalSec.collectAsStateWithLifecycle()
    val highAccuracy by Prefs.highAccuracy.collectAsStateWithLifecycle()
    val autoInterval by Prefs.autoInterval.collectAsStateWithLifecycle()

    // A running recorder picks up new settings when it is (re)started.
    fun applyToService() {
        if (tracking) LocationTickerService.start(context)
    }

    fun setInterval(seconds: Int) {
        if (seconds == intervalSec) return
        Prefs.setIntervalSec(seconds)
        applyToService()
    }

    SettingsFrame("Recording", onBack) {
        SettingsGroup(null) {
            tile {
                SettingRow(
                    R.drawable.ic_my_location, "Automatic interval", "Chooses how often to record from your movement and activity",
                    checked = autoInterval, onChecked = { Prefs.setAutoInterval(it); applyToService() },
                )
            }
            tile {
                Column(Modifier.padding(16.dp)) {
                    if (autoInterval) {
                        Text(
                            "Every second in a vehicle, 2 s cycling and 3 s walking, so routes trace every turn; " +
                                "every 15 seconds when still, and every minute after staying put for a while. " +
                                "Fast recording uses more battery while you're on the move. " +
                                "It switches as soon as activity recognition notices you moving, so allow " +
                                "physical activity access under Permissions and data for the best results.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        Text("Record a point every", style = MaterialTheme.typography.labelLarge)
                        IntervalSlider(intervalSec, ::setInterval)
                        CustomInterval(intervalSec, ::setInterval)
                        Text(
                            "Points less than 15 minutes apart are joined into routes; slower ticks show as dots.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            tile {
                SettingRow(
                    R.drawable.ic_place, "High accuracy (GPS)",
                    if (highAccuracy) "Precise points, more battery" else "Wi-Fi/cell positioning, less battery",
                    checked = highAccuracy, onChecked = { Prefs.setHighAccuracy(it); applyToService() },
                )
            }
        }
        Spacer(Modifier.height(14.dp))
        SettingsGroup(null) {
            section(
                R.drawable.ic_home, "Places", "Home, work and others where recording slows down",
                new = Attention.isNew(Attention.settings("recording/places")),
            ) { open(Page.PLACES) }
            section(
                R.drawable.ic_battery_charging_full, "Battery", "Profiles, and how much was used",
                new = Attention.isNew(Attention.settings("recording/battery")),
            ) { open(Page.BATTERY) }
        }
    }
}

/** Settings › Recording › Places. */
@Composable
fun PlacesScreen(onBack: () -> Unit) {
    Seen("recording/places")
    SettingsFrame("Places", onBack) { Margins { PlacesSection() } }
}

/** Settings › Recording › Battery. */
@Composable
fun BatteryScreen(onBack: () -> Unit) {
    Seen("recording/battery")
    SettingsFrame("Battery", onBack) {
        Margins {
            PowerProfilesSection()
            BatterySection()
        }
    }
}

/** Settings › Map and trips: how routes are drawn, the units, and the travel modes on a page of their own. */
@Composable
fun MapSettingsScreen(store: PointStore, open: (Page) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val mode by Prefs.displayMode.collectAsStateWithLifecycle()
    val units by Prefs.units.collectAsStateWithLifecycle()
    val smoothRoutes by Prefs.smoothRoutes.collectAsStateWithLifecycle()
    val snapToRoads by Prefs.snapToRoads.collectAsStateWithLifecycle()
    var rematching by remember { mutableStateOf(false) }
    Seen("map/routes")
    SettingsFrame("Map and trips", onBack) {
        SettingsGroup(null) {
            section(
                R.drawable.ic_directions_bike, "Travel modes", "Add, rename, recolour and delete them",
                new = Attention.isNew(Attention.settings("map/modes")),
            ) { open(Page.MODES) }
            tile {
                Column(Modifier.padding(16.dp)) {
                    Text("Units", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(bottom = 12.dp))
                    SegmentedChoice(
                        options = listOf(UnitSystem.METRIC to "Metric (km, m)", UnitSystem.IMPERIAL to "Imperial (mi, ft)"),
                        selected = units,
                        onSelect = Prefs::setUnits,
                    )
                }
            }
        }
        SettingsGroup("Routes") {
            tile {
                Column(Modifier.padding(16.dp)) {
                    Text("Show", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(bottom = 12.dp))
                    SegmentedChoice(
                        options = listOf(DisplayMode.ROUTES to "Routes", DisplayMode.POINTS to "Points", DisplayMode.NONE to "None"),
                        selected = mode,
                        onSelect = Prefs::setDisplayMode,
                    )
                }
            }
            tile {
                SettingRow(
                    R.drawable.ic_gesture, "Smooth routes", "Draw curves instead of straight hops between recorded points",
                    checked = smoothRoutes, onChecked = Prefs::setSmoothRoutes,
                )
            }
            tile {
                Column {
                    SettingRow(
                        R.drawable.ic_add_road, "Snap routes to roads",
                        "Matches finished trips to OpenStreetMap roads and asks when unsure. " +
                            "Trip coordinates (never times) are sent to the free Valhalla service run by FOSSGIS.",
                        checked = snapToRoads, onChecked = { Prefs.setSnapToRoads(it); if (it) { RoadSnapWorker.runNow(context); rematching = true } },
                    )
                    RematchProgress(store, rematching) { rematching = false }
                }
            }
            tile { Recalculate3dRow(store, snapToRoads) }
        }
    }
}

/** Settings › Map and trips › Travel modes. */
@Composable
fun ModesScreen(onBack: () -> Unit) {
    Seen("map/modes")
    SettingsFrame("Travel modes", onBack) { Margins { TravelModesSection() } }
}

/** Settings › Insights: who writes them. */
@Composable
fun InsightSettingsScreen(onBack: () -> Unit) {
    val aiEngine by Prefs.aiEngine.collectAsStateWithLifecycle()
    var choosing by remember { mutableStateOf(false) }
    SettingsFrame("Insights", onBack) {
        SettingsGroup(null) {
            tile { SettingRow(R.drawable.ic_auto_awesome, "Who writes your insights", engineLabel(aiEngine), onClick = { choosing = true }) }
        }
    }
    if (choosing) AiChoiceDialog(onDismiss = { choosing = false })
}

/** Settings › Permissions and data: what the app may do, taking the history out, and deleting it. */
@Composable
fun PermissionsScreen(store: PointStore, resumeTick: Int, onBack: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    var confirmClear by remember { mutableStateOf(false) }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/gpx+xml")
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.use { GpxExporter.export(store, it) }
                }.isSuccess
            }
            Haptics.play(if (ok) Haptic.CONFIRM else Haptic.REJECT)
            snackbar.showSnackbar(if (ok) "Exported GPX" else "Export failed")
        }
    }

    SettingsFrame("Permissions and data", onBack, snackbar = snackbar) {
        PermissionsSection(resumeTick) {
            scope.launch { snackbar.showSnackbar("Allow location first, then \"all the time\"") }
        }
        SettingsGroup("Data") {
            tile {
                SettingRow(
                    R.drawable.ic_file_download, "Export GPX", "Save your whole history as a GPX file",
                    onClick = { exportLauncher.launch("location-ticker-${LocalDate.now()}.gpx") },
                )
            }
            tile {
                SettingRow(
                    R.drawable.ic_delete, "Delete all points", "Remove your location history from this phone",
                    feel = Haptic.WARNING,
                    onClick = { confirmClear = true },
                )
            }
        }
    }

    if (confirmClear) {
        WideAlertDialog(
            onDismiss = { confirmClear = false },
            title = "Delete all points?",
            confirm = {
                TextButton(onClick = tapped(Haptic.REJECT) {
                    confirmClear = false
                    scope.launch {
                        withContext(Dispatchers.IO) { store.deleteAll() }
                        snackbar.showSnackbar("All points deleted")
                    }
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismiss = { TextButton(onClick = tapped { confirmClear = false }) { Text("Cancel") } },
            text = { Text("Your whole location history will be removed. This can't be undone.") },
        )
    }
}

/** Settings › Updates. */
@Composable
fun UpdatesScreen(resumeTick: Int, onChangelog: () -> Unit, onBack: () -> Unit) {
    // Its new-version dot has done its work.
    LaunchedEffect(Unit) { Attention.updateSeen() }
    SettingsFrame("Updates", onBack) {
        // Room above the first card for its snow, which the scrolling page would otherwise cut off flat.
        Margins { Column(Modifier.snowRoom()) { UpdatesSection(resumeTick, onChangelog) } }
    }
}

/**
 * A titled group of settings, Gmail-style (same look as Toolkit and Mycopi): a small grey title (null on a page that says it already), then the rows on a
 * [TiledCard] where each [ItemDivider] is a 2 dp gap between tiles.
 */
@Composable
internal fun Section(title: String?, content: @Composable () -> Unit) {
    if (title != null) Text(
        title,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(start = 16.dp, top = 20.dp, bottom = 8.dp),
    )
    TiledCard { content() }
}

/**
 * Settings › Map › Recalculate 3D routes: matches every trip not matched to a road yet, then works the 3D routes out
 * again from all the dots recorded since the first one. Only matched trips are raised in 3D, so the progress shows
 * how many are matched.
 */
/**
 * Under "Snap routes to roads" once it's turned on: the trips being matched, with the update sheet's bar (owner, 2026-12-30),
 * followed every 2 s until none are left waiting (or ten minutes pass), then [onDone].
 */
@Composable
private fun RematchProgress(store: PointStore, running: Boolean, onDone: () -> Unit) {
    var counts by remember { mutableStateOf<Pair<Int, Int>?>(null) }
    LaunchedEffect(running) {
        if (!running) return@LaunchedEffect
        val started = System.currentTimeMillis()
        while (true) {
            val (total, waiting) = withContext(Dispatchers.IO) { store.matchCounts() }.let { it.first to it.second }
            counts = total to waiting
            if (waiting == 0 || System.currentTimeMillis() - started > 10 * 60_000L) break
            delay(2_000)
        }
        counts = null
        onDone()
    }
    val c = counts
    if (running && c != null && c.first > 0 && c.second > 0) {
        val share = (c.first - c.second).toFloat() / c.first
        Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
            Text("Matching trips to roads · ${c.first - c.second} of ${c.first}", style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(6.dp))
            LinearProgressIndicator(progress = { share }, modifier = Modifier.fillMaxWidth())
            ProgressHaptics(share)
        }
    }
}

@Composable
private fun Recalculate3dRow(store: PointStore, snapToRoads: Boolean) {
    val context = LocalContext.current
    var running by remember { mutableStateOf(false) }
    var counts by remember { mutableStateOf<Triple<Int, Int, Int>?>(null) }
    var since by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            since = store.firstPointTime()
            counts = store.matchCounts()
        }
    }
    // While it runs, follow the matching as it goes, until nothing is left waiting (or ten minutes pass).
    LaunchedEffect(running) {
        if (!running) return@LaunchedEffect
        val started = System.currentTimeMillis()
        while (true) {
            delay(2_000)
            val now = withContext(Dispatchers.IO) { store.matchCounts() }
            counts = now
            if (now.second == 0 || System.currentTimeMillis() - started > 10 * 60_000L) break
        }
        Route3dStatus.recalculate(store)
        running = false
        Haptics.play(Haptic.DONE)
    }
    val sinceText = since?.let {
        Dates.show(java.time.Instant.ofEpochMilli(it).atZone(java.time.ZoneId.systemDefault()).toLocalDate())
    }
    Column(Modifier.padding(16.dp)) {
        Text("Recalculate 3D routes", style = MaterialTheme.typography.bodyLarge)
        Text(
            "Works out every 3D route again from all the dots you've recorded" + (sinceText?.let { " since $it" } ?: "") +
                ": heights, lanes and road matches. Trips not matched to a road yet are matched first; only matched " +
                "trips are raised in 3D.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        counts?.let { (total, waiting, matched) ->
            Spacer(Modifier.height(8.dp))
            Text(
                if (running && waiting > 0) "Matching trips to roads · ${total - waiting} of $total"
                else "$matched of $total trips matched to a road" + (if (waiting > 0) " · $waiting waiting" else ""),
                style = MaterialTheme.typography.bodyMedium,
            )
            if (running && total > 0) {
                Spacer(Modifier.height(6.dp))
                LinearProgressIndicator(progress = { (total - waiting).toFloat() / total }, modifier = Modifier.fillMaxWidth())
                ProgressHaptics((total - waiting).toFloat() / total)
            }
        }
        if (!snapToRoads) {
            Spacer(Modifier.height(6.dp))
            Text(
                "Turn on Snap routes to roads above to match trips; without it only trips already matched are raised.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(10.dp))
        FilledTonalButton(
            onClick = tapped {
                running = true
                store.clearAltitudeBaseline()
                RoadSnapWorker.runNow(context)
            },
            enabled = !running,
        ) { Text(if (running) "Recalculating…" else "Recalculate everything") }
    }
}

@Composable
internal fun ItemDivider() = TileGap()

@Composable
internal fun IntervalSlider(intervalSec: Int, onChange: (Int) -> Unit) {
    // Drag locally, apply once on release, so the recorder isn't restarted for every slider step.
    var position by remember(intervalSec) { mutableFloatStateOf(nearestPreset(intervalSec).toFloat()) }
    val preview = INTERVAL_PRESETS[position.roundToInt()]
    val shown = if (nearestPreset(intervalSec) == position.roundToInt()) intervalSec else preview

    Text(formatInterval(shown), style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.primary)
    Slider(
        value = position,
        onValueChange = slid(position, 0f..(INTERVAL_PRESETS.size - 1).toFloat(), notches = INTERVAL_PRESETS.size - 1) { position = it },
        onValueChangeFinished = { onChange(INTERVAL_PRESETS[position.roundToInt()]) },
        valueRange = 0f..(INTERVAL_PRESETS.size - 1).toFloat(),
        steps = INTERVAL_PRESETS.size - 2,
    )
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text("15 s", style = MaterialTheme.typography.labelSmall)
        Text("1 day", style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun CustomInterval(intervalSec: Int, onChange: (Int) -> Unit) {
    var text by remember { mutableStateOf("") }
    var unitIndex by remember { mutableIntStateOf(IntervalUnit.MIN.ordinal) }
    val unit = IntervalUnit.entries[unitIndex]
    val seconds = text.toLongOrNull()?.times(unit.seconds)
    val valid = seconds != null && seconds in Prefs.MIN_INTERVAL_SEC.toLong()..Prefs.MAX_INTERVAL_SEC.toLong()

    Spacer(Modifier.height(12.dp))
    Text("Or set an exact interval", style = MaterialTheme.typography.labelLarge)
    Row(verticalAlignment = Alignment.CenterVertically) {
        AppTextField(
            value = text,
            onValueChange = { new -> text = new.filter { it.isDigit() }.take(6) },
            modifier = Modifier.width(96.dp), container = fieldColor(onCard = true),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            isError = text.isNotEmpty() && !valid,
        )
        Spacer(Modifier.width(8.dp))
        Row(
            Modifier.weight(1f).horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            IntervalUnit.entries.forEach { u ->
                FilterChip(
                    selected = u == unit,
                    onClick = tapped(Haptic.SELECT) { unitIndex = u.ordinal },
                    label = { Text(u.label) },
                )
            }
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            if (text.isNotEmpty() && !valid) "Must be between 15 s and 1 day" else "Current: every ${formatInterval(intervalSec)}",
            style = MaterialTheme.typography.bodySmall,
            color = if (text.isNotEmpty() && !valid) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f),
        )
        TextButton(enabled = valid, onClick = tapped {
            onChange(seconds!!.toInt())
            text = ""
        }) { Text("Set") }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun <T> SegmentedChoice(options: List<Pair<T, String>>, selected: T, onSelect: (T) -> Unit) {
    // Material 3 expressive's connected button group (it buzzes by itself).
    ConnectedButtonGroup(
        labels = options.map { it.second },
        selected = options.indexOfFirst { it.first == selected },
        onSelect = { onSelect(options[it].first) },
        modifier = Modifier.fillMaxWidth(),
        showCheck = options.size <= 3,
    )
}

private fun nearestPreset(seconds: Int): Int =
    INTERVAL_PRESETS.indices.minBy { abs(INTERVAL_PRESETS[it] - seconds) }
