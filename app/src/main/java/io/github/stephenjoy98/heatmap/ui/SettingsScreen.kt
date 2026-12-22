package io.github.stephenjoy98.heatmap.ui

import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.selection.toggleable
import io.github.stephenjoy98.common.winter.Snow
import androidx.compose.animation.core.spring
import androidx.compose.ui.unit.IntOffset
import io.github.stephenjoy98.common.theme.effectsSpring
import io.github.stephenjoy98.common.theme.LocalExpressive
import io.github.stephenjoy98.common.ui.ConnectedButtonGroup
import io.github.stephenjoy98.common.haptics.*
import androidx.compose.ui.window.DialogProperties
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.Crossfade
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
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
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.Surface
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.style.TextAlign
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
import io.github.stephenjoy98.heatmap.review.HealthSteps
import io.github.stephenjoy98.heatmap.tracking.ActivityTracker
import androidx.health.connect.client.PermissionController
import androidx.compose.runtime.produceState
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
import androidx.annotation.DrawableRes
import io.github.stephenjoy98.heatmap.R
import kotlin.math.roundToInt
import io.github.stephenjoy98.common.settings.*
import io.github.stephenjoy98.common.ui.SwipeSnackbarHost

/** Asks Settings to open a section when it next shows (set by MainActivity for notifications). */
internal object SettingsNav {
    var openUpdates by mutableStateOf(false)
}

/** The sections of Settings, each its own page when settings are shown as pages, listed under [group]. */
private enum class SettingsPage(val title: String, val summary: String, @DrawableRes val icon: Int, val group: String) {
    RECORDING("Recording", "Automatic or set interval, GPS accuracy", R.drawable.ic_my_location, "Recording"),
    PLACES("Places", "Home, work and other places where recording slows down", R.drawable.ic_home, "Recording"),
    BATTERY("Battery", "Profiles (Performance, Default, Battery saver) and battery used", R.drawable.ic_battery_charging_full, "Recording"),
    MAP("Map & routes", "Routes or points, smoothing and road snapping", R.drawable.ic_map, "Map and trips"),
    MODES("Travel modes", "Add, rename, recolour and delete modes and sub-modes", R.drawable.ic_directions_bike, "Map and trips"),
    GENERAL("General", "Units, and how Settings are laid out", R.drawable.ic_tune, "App"),
    APPEARANCE("Appearance", "Theme, wallpaper colours, Material expressive and vibration", R.drawable.ic_palette, "App"),
    INSIGHTS("Insights", "Who writes your insights", R.drawable.ic_auto_awesome, "App"),
    PERMISSIONS("Permissions", "Location, activity, notifications, battery and Health Connect", R.drawable.ic_lock, "System"),
    DATA("Data", "Export to GPX, or delete your history", R.drawable.ic_storage, "System"),
    UPDATES("Updates", "Check for new versions and install them automatically", R.drawable.ic_system_update, "System"),
}

private enum class IntervalUnit(val label: String, val seconds: Int) {
    SEC("sec", 1), MIN("min", 60), HOUR("h", 3600), DAY("day", 86_400)
}

/** Full-screen settings, grouped into sections the way Android's own Settings app is. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    store: PointStore,
    resumeTick: Int,
    onBack: () -> Unit,
    onChangelog: () -> Unit = {},
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val tracking by Prefs.tracking.collectAsStateWithLifecycle()
    val intervalSec by Prefs.intervalSec.collectAsStateWithLifecycle()
    val highAccuracy by Prefs.highAccuracy.collectAsStateWithLifecycle()
    val autoInterval by Prefs.autoInterval.collectAsStateWithLifecycle()
    val mode by Prefs.displayMode.collectAsStateWithLifecycle()
    val mapTheme by Prefs.mapTheme.collectAsStateWithLifecycle()
    val units by Prefs.units.collectAsStateWithLifecycle()
    val dynamicColor by Prefs.dynamicColor.collectAsStateWithLifecycle()
    val expressive by Prefs.expressive.collectAsStateWithLifecycle()
    val smoothRoutes by Prefs.smoothRoutes.collectAsStateWithLifecycle()
    val snapToRoads by Prefs.snapToRoads.collectAsStateWithLifecycle()
    val aiEngine by Prefs.aiEngine.collectAsStateWithLifecycle()
    var confirmClear by remember { mutableStateOf(false) }
    var showAiChoice by remember { mutableStateOf(false) }
    val asPages by Prefs.settingsAsPages.collectAsStateWithLifecycle()
    // The section open as its own page; null for the list of sections.
    var page by rememberSaveable { mutableStateOf<SettingsPage?>(null) }
    BackHandler(enabled = asPages && page != null && !LocalCovered.current) { page = null }
    // Opened from the "new version" notification: straight to Updates.
    LaunchedEffect(SettingsNav.openUpdates) {
        if (SettingsNav.openUpdates) {
            if (asPages) page = SettingsPage.UPDATES
            SettingsNav.openUpdates = false
        }
    }

    // Opening a section (or the whole list) clears its "New" marker, and Updates its new-version dot.
    val updateWaiting = Attention.updateWaiting()
    LaunchedEffect(asPages, page) {
        val open = page
        when {
            !asPages -> {
                Attention.seenAll(Attention.SETTINGS)
                Attention.updateSeen()
            }
            open != null -> {
                Attention.seen(Attention.settings(open.name))
                if (open == SettingsPage.UPDATES) Attention.updateSeen()
            }
        }
    }

    // A running recorder picks up new settings when it is (re)started.
    fun applyToService() {
        if (tracking) LocationTickerService.start(context)
    }

    fun setInterval(seconds: Int) {
        if (seconds == intervalSec) return
        Prefs.setIntervalSec(seconds)
        applyToService()
    }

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

    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    // Where the list of sections (and the one long list) were scrolled to, kept outside the page animation so
    // coming back from a section returns to the same place rather than the top.
    val sectionsScroll = rememberScrollState()
    val oneListScroll = rememberScrollState()
    Scaffold(
        modifier = Modifier.fillMaxSize().nestedScroll(scrollBehavior.nestedScrollConnection),
        topBar = {
            LargeTopAppBar(
                title = {
                    Crossfade(page?.takeIf { asPages }?.title ?: "Settings", animationSpec = effectsSpring(), label = "settings title") { Text(it) }
                },
                navigationIcon = {
                    BackButton { if (asPages && page != null) page = null else onBack() }
                },
                scrollBehavior = scrollBehavior,
            )
        },
        snackbarHost = { SwipeSnackbarHost(snackbar) },
    ) { inner ->
        // Opening a section slides it in from the side and the list out the other way (Material's shared axis
        // motion), and back reverses it, instead of the page swapping in a single frame.
        // Switching between a page per section and one list fades one layout into the other (Material's fade
        // through), instead of swapping the whole page in a single frame.
        val expressiveMotion = LocalExpressive.current
        AnimatedContent(
            targetState = asPages to page.takeIf { asPages },
            transitionSpec = {
                // Material 3 expressive motion: slides on the spatial spring, fades on the effects spring.
                if (initialState.first != targetState.first) {
                    fadeIn(effectsSpring()) togetherWith fadeOut(spring(stiffness = 3800f))
                } else {
                    val dir = if (targetState.second != null) 1 else -1
                    val slide = if (expressiveMotion) spring<IntOffset>(dampingRatio = 0.8f, stiffness = 380f) else spring(stiffness = 600f)
                    (slideInHorizontally(slide) { dir * it / 5 } + fadeIn(effectsSpring())) togetherWith
                        (slideOutHorizontally(slide) { -dir * it / 5 } + fadeOut(spring(stiffness = 3800f)))
                }
            },
            label = "settings page",
        ) { (pagesMode, shown) ->
        // This content's own layout, so the outgoing one keeps showing what it showed while it fades.
        fun shows(p: SettingsPage) = !pagesMode || shown == p
        Column(
            Modifier
                .fillMaxSize()
                .verticalScroll(
                    when {
                        !pagesMode -> oneListScroll
                        shown == null -> sectionsScroll
                        else -> rememberScrollState()
                    }
                )
                .padding(inner)
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
        ) {
            if (pagesMode && shown == null) {
                SettingsPage.entries.groupBy { it.group }.forEach { (group, pages) ->
                    Section(group) {
                        pages.forEachIndexed { i, p ->
                            if (i > 0) ItemDivider()
                            Row(
                                Modifier.fillMaxWidth().clickable(onClick = tapped { page = p }).padding(horizontal = 16.dp, vertical = 14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                MaterialIcon(p.icon, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                                Spacer(Modifier.width(16.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(p.title, style = MaterialTheme.typography.bodyLarge)
                                    Text(p.summary, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                if (Attention.isNew(Attention.settings(p.name))) {
                                    Spacer(Modifier.width(8.dp))
                                    NewMarker()
                                }
                                if (p == SettingsPage.UPDATES && updateWaiting) {
                                    Spacer(Modifier.width(8.dp))
                                    AttentionDot()
                                }
                                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
            if (shows(SettingsPage.RECORDING)) Section("Recording") {
                SettingRow(
                    title = "Automatic interval",
                    subtitle = "Chooses how often to record from your movement and activity",
                ) {
                    Switch(checked = autoInterval, onCheckedChange = switched {
                        Prefs.setAutoInterval(it)
                        applyToService()
                    })
                }
                ItemDivider()
                Column(Modifier.padding(16.dp)) {
                    if (autoInterval) {
                        Text("Automatic", style = MaterialTheme.typography.labelLarge)
                        Text(
                            "Every second in a vehicle, 2 s cycling and 3 s walking, so routes trace every turn; " +
                                "every 15 seconds when still, and every minute after staying put for a while. " +
                                "Fast recording uses more battery while you're on the move. " +
                                "It switches as soon as activity recognition notices you moving, so allow " +
                                "physical activity access below for the best results.",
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
                ItemDivider()
                SettingRow(
                    title = "High accuracy (GPS)",
                    subtitle = if (highAccuracy) "Precise points, more battery" else "Wi-Fi/cell positioning, less battery",
                ) {
                    Switch(checked = highAccuracy, onCheckedChange = switched {
                        Prefs.setHighAccuracy(it)
                        applyToService()
                    })
                }
            }

            if (shows(SettingsPage.PLACES)) PlacesSection()

            if (shows(SettingsPage.BATTERY)) {
                PowerProfilesSection()
                BatterySection()
            }

            if (shows(SettingsPage.MAP)) Section("Map & routes") {
                Column(Modifier.padding(16.dp)) {
                    Text("Show", style = MaterialTheme.typography.labelLarge)
                    Spacer(Modifier.height(8.dp))
                    SegmentedChoice(
                        options = listOf(DisplayMode.ROUTES to "Routes", DisplayMode.POINTS to "Points", DisplayMode.NONE to "None"),
                        selected = mode,
                        onSelect = Prefs::setDisplayMode,
                    )
                }
                ItemDivider()
                SettingRow(
                    title = "Smooth routes",
                    subtitle = "Draw curves instead of straight hops between recorded points",
                ) {
                    Switch(checked = smoothRoutes, onCheckedChange = switched(Prefs::setSmoothRoutes))
                }
                ItemDivider()
                SettingRow(
                    title = "Snap routes to roads",
                    subtitle = "Matches finished trips to OpenStreetMap roads and asks when unsure. " +
                        "Trip coordinates (never times) are sent to the free Valhalla service run by FOSSGIS.",
                ) {
                    Switch(checked = snapToRoads, onCheckedChange = switched {
                        Prefs.setSnapToRoads(it)
                        if (it) RoadSnapWorker.runNow(context)
                    })
                }
                ItemDivider()
                Recalculate3dRow(store, snapToRoads)
            }

            if (shows(SettingsPage.MODES)) TravelModesSection()

            if (shows(SettingsPage.GENERAL)) Section("General") {
                Column(Modifier.padding(16.dp)) {
                    Text("Units", style = MaterialTheme.typography.labelLarge)
                    Text(
                        "Used for every distance, height and speed in the app",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(8.dp))
                    SegmentedChoice(
                        options = listOf(UnitSystem.METRIC to "Metric (km, m)", UnitSystem.IMPERIAL to "Imperial (mi, ft)"),
                        selected = units,
                        onSelect = Prefs::setUnits,
                    )
                }
                ItemDivider()
                Column(Modifier.padding(16.dp)) {
                    Text("Show settings as", style = MaterialTheme.typography.labelLarge)
                    Spacer(Modifier.height(8.dp))
                    SegmentedChoice(
                        options = listOf(true to "A page per section", false to "One list"),
                        selected = asPages,
                        onSelect = {
                            Prefs.setSettingsAsPages(it)
                            page = null
                        },
                    )
                }
            }

            if (shows(SettingsPage.APPEARANCE)) Section("Appearance") {
                Column(Modifier.padding(16.dp)) {
                    Text("Theme", style = MaterialTheme.typography.labelLarge)
                    Spacer(Modifier.height(8.dp))
                    SegmentedChoice(
                        options = listOf(MapTheme.LIGHT to "Light", MapTheme.DARK to "Dark", MapTheme.SYSTEM to "System"),
                        selected = mapTheme,
                        onSelect = Prefs::setMapTheme,
                    )
                }
                ItemDivider()
                SettingRow(
                    title = "Colours from wallpaper",
                    subtitle = if (expressiveSupported) "Match your phone's colours" else "Needs Android 12 or later",
                ) {
                    Switch(
                        checked = dynamicColor && expressiveSupported,
                        enabled = expressiveSupported,
                        onCheckedChange = switched(Prefs::setDynamicColor),
                    )
                }
                ItemDivider()
                // The winter theme (app-common): on by itself from December to February.
                val snowContext = LocalContext.current
                Snow.init(snowContext)
                // The whole row flips the switch, not just the switch itself.
                SettingRow(
                    title = "Winter",
                    subtitle = "Snow falls and settles on the cards, Dec to Feb",
                    modifier = Modifier.toggleable(
                        value = Snow.on,
                        role = Role.Switch,
                        onValueChange = switched { Snow.set(snowContext, it) },
                    ),
                ) {
                    Switch(checked = Snow.on, onCheckedChange = null)
                }
                ItemDivider()
                SettingRow(title = "Material expressive", subtitle = "Rounder shapes and springier motion") {
                    Switch(checked = expressive, onCheckedChange = switched(Prefs::setExpressive))
                }
                ItemDivider()
                // app-common's haptics setting, in this page's own row style (the NEW badge goes once it's switched).
                Haptics.init(context)
                SettingRow(
                    title = "Vibration",
                    subtitle = "A different buzz for each kind of action: tap, switch, done, warning, failed",
                ) {
                    if (!Haptics.tried) NewBadge(Modifier.padding(end = 8.dp))
                    Switch(
                        checked = Haptics.enabled,
                        // switched buzzes first: the last buzz when turning off; turning on, buzz once it's on.
                        onCheckedChange = switched { Haptics.setEnabled(context, it); if (it) Haptics.play(Haptic.ON) },
                    )
                }
            }


            if (shows(SettingsPage.INSIGHTS)) Section("Insights") {
                SettingRow(title = "Who writes your insights", subtitle = engineLabel(aiEngine)) {
                    OutlinedButton(onClick = tapped { showAiChoice = true }) { Text("Change") }
                }
            }

            if (shows(SettingsPage.PERMISSIONS)) PermissionsSection(resumeTick) {
                scope.launch { snackbar.showSnackbar("Allow location first, then \"all the time\"") }
            }

            if (shows(SettingsPage.DATA)) Section("Data") {
                ActionRow(
                    title = "Export GPX",
                    subtitle = "Save your whole history as a GPX file",
                    onClick = tapped { exportLauncher.launch("location-ticker-${LocalDate.now()}.gpx") },
                )
                ItemDivider()
                ActionRow(
                    title = "Delete all points",
                    subtitle = "Remove your location history from this phone",
                    color = MaterialTheme.colorScheme.error,
                    onClick = tapped { confirmClear = true },
                )
            }

            if (shows(SettingsPage.UPDATES)) UpdatesSection(resumeTick, onChangelog)

            Text(
                "Location Ticker ${BuildConfig.VERSION_NAME}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth().padding(top = 24.dp),
                textAlign = TextAlign.Center,
            )
        }
        }
    }

    if (showAiChoice) {
        AiChoiceDialog(onDismiss = { showAiChoice = false })
    }

    if (confirmClear) {
        AlertDialog(
            properties = DialogProperties(usePlatformDefaultWidth = false),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            onDismissRequest = { confirmClear = false },
            title = { Text("Delete all points?") },
            text = { Text("Your whole location history will be removed. This can't be undone.") },
            confirmButton = {
                TextButton(onClick = tapped(Haptic.REJECT) {
                    confirmClear = false
                    scope.launch {
                        withContext(Dispatchers.IO) { store.deleteAll() }
                        snackbar.showSnackbar("All points deleted")
                    }
                }) { Text("Delete", color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton(onClick = tapped { confirmClear = false }) { Text("Cancel") } },
        )
    }
}

/**
 * A titled group of settings, Gmail-style (same look as Toolkit and Mycopi): a small grey title, then the rows on a
 * [TiledCard] where each [ItemDivider] is a 2 dp gap between tiles.
 */
@Composable
internal fun Section(title: String, content: @Composable () -> Unit) {
    Text(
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
        java.time.Instant.ofEpochMilli(it).atZone(java.time.ZoneId.systemDefault()).toLocalDate()
            .format(java.time.format.DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.MEDIUM))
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
private fun ActionRow(title: String, subtitle: String, onClick: () -> Unit, color: Color = MaterialTheme.colorScheme.onSurface) {
    Column(
        Modifier
            .fillMaxWidth()
            .clickable(onClick = tapped(onClick = onClick))
            .padding(horizontal = 16.dp, vertical = 14.dp),
    ) {
        Text(title, style = MaterialTheme.typography.bodyLarge, color = color)
        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun IntervalSlider(intervalSec: Int, onChange: (Int) -> Unit) {
    // Drag locally, apply once on release, so the recorder isn't restarted for every slider step.
    var position by remember(intervalSec) { mutableFloatStateOf(nearestPreset(intervalSec).toFloat()) }
    val preview = INTERVAL_PRESETS[position.roundToInt()]
    val shown = if (nearestPreset(intervalSec) == position.roundToInt()) intervalSec else preview

    Text(formatInterval(shown), style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.primary)
    Slider(
        value = position,
        onValueChange = { position = it },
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
        OutlinedTextField(
            value = text,
            onValueChange = { new -> text = new.filter { it.isDigit() }.take(6) },
            modifier = Modifier.width(96.dp),
            singleLine = true,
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

@Composable
private fun SettingRow(title: String, subtitle: String, modifier: Modifier = Modifier, action: @Composable () -> Unit) {
    Row(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(12.dp))
        action()
    }
}

private fun nearestPreset(seconds: Int): Int =
    INTERVAL_PRESETS.indices.minBy { abs(INTERVAL_PRESETS[it] - seconds) }
