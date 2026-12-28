package io.github.stephenjoy98.heatmap.ui

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.stephenjoy98.common.haptics.Haptic
import io.github.stephenjoy98.common.haptics.tapped
import io.github.stephenjoy98.common.ui.DOCK_HEIGHT
import io.github.stephenjoy98.common.ui.dockColor
import io.github.stephenjoy98.common.winter.snowCap
import io.github.stephenjoy98.heatmap.data.Prefs
import io.github.stephenjoy98.heatmap.data.TravelMode
import io.github.stephenjoy98.heatmap.tracking.ActivityTracker
import io.github.stephenjoy98.heatmap.tracking.LocationTickerService

/**
 * The record button beside the dock's pill (2.78.0, the owner's mockup: "towards the right side of the dock, similar
 * to the search button on Waypoint"). Red with a stop square while recording, the theme's primary with a play arrow
 * when paused. Starting asks for whatever permissions are missing first; [onDenied] runs when location is refused.
 * It sits in [io.github.stephenjoy98.common.ui.AppDock]'s actions, so it's there on every tab.
 */
@Composable
fun RecordDockButton(onDenied: () -> Unit) {
    val context = LocalContext.current
    val tracking by Prefs.tracking.collectAsStateWithLifecycle()
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        if (LocationTickerService.hasLocationPermission(context)) LocationTickerService.start(context) else onDenied()
    }
    Tip(if (tracking) "Stop recording" else "Start recording your location") {
        Surface(
            onClick = tapped(if (tracking) Haptic.OFF else Haptic.ON) {
                if (tracking) LocationTickerService.stop(context)
                else {
                    val missing = missingStartPermissions(context)
                    if (missing.isEmpty()) LocationTickerService.start(context) else launcher.launch(missing)
                }
            },
            shape = CircleShape,
            color = if (tracking) RecordRed else MaterialTheme.colorScheme.primary,
            shadowElevation = 8.dp,
            modifier = Modifier.size(DOCK_HEIGHT).snowCap(DOCK_HEIGHT / 2)
                .semantics { contentDescription = if (tracking) "Stop recording" else "Start recording" },
        ) {
            Box(contentAlignment = Alignment.Center) {
                if (tracking) Box(Modifier.size(20.dp).background(Color.White, RoundedCornerShape(3.dp)))
                else Icon(Icons.Rounded.PlayArrow, null, Modifier.size(34.dp), tint = MaterialTheme.colorScheme.onPrimary)
            }
        }
    }
}

/**
 * The recording status over the map, centred just above the dock between the accuracy and layers buttons (it was a
 * full-width card with the record button until 2.78.0): "● Auto · every 20 s · Home ⌃". Tapping it opens the trip
 * type and interval sheet ([RecordingSheet]).
 */
@Composable
fun RecordChip(onOpen: () -> Unit, modifier: Modifier = Modifier) {
    val tracking by Prefs.tracking.collectAsStateWithLifecycle()
    val auto by Prefs.autoInterval.collectAsStateWithLifecycle()
    val live by Prefs.liveIntervalSec.collectAsStateWithLifecycle()
    val intervalSec by Prefs.intervalSec.collectAsStateWithLifecycle()
    val atPlace by Prefs.atPlace.collectAsStateWithLifecycle()
    val currentId by Prefs.currentMode.collectAsStateWithLifecycle()
    val current = currentId?.let { TravelMode.fromId(it) }
    // Picked in the fast trip pop-up: the trip itself comes first, with its icon.
    val fast = current?.takeIf { tracking && Prefs.currentModeUntilSlow }
    val main = when {
        fast != null -> "${fast.label} · every ${formatInterval(live)}"
        !tracking -> if (auto) "Paused · Auto" else "Paused · every ${formatInterval(intervalSec)}"
        auto -> "Auto · every ${formatInterval(live)}"
        else -> "Every ${formatInterval(live)}"
    }
    val extra = if (tracking && fast == null) current?.fullLabel ?: atPlace?.name else null
    Tip("Trip type and interval", modifier) {
        Surface(
            onClick = tapped(onClick = onOpen),
            shape = RoundedCornerShape(50),
            color = dockColor(),
            shadowElevation = 4.dp,
            modifier = Modifier.heightIn(min = 48.dp),
        ) {
            Row(Modifier.padding(start = 16.dp, end = 10.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).background(if (tracking) RecordRed else MaterialTheme.colorScheme.outline, CircleShape))
                Spacer(Modifier.width(10.dp))
                if (fast != null) {
                    MaterialIcon(modeIcon(fast), size = 18)
                    Spacer(Modifier.width(6.dp))
                }
                Text(main, style = MaterialTheme.typography.titleSmall, maxLines = 1)
                if (extra != null) {
                    if (current != null) {
                        Text(" · ", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        ModeDot(current, 8.dp)
                        Spacer(Modifier.width(4.dp))
                    } else {
                        Text(" · ", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text(
                        extra, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
                    )
                }
                Icon(Icons.Rounded.KeyboardArrowUp, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 4.dp))
            }
        }
    }
}

/** The permissions starting needs: location and (Android 13+) notifications; activity recognition helps modes. */
fun missingStartPermissions(context: Context): Array<String> {
    val needed = mutableListOf<String>()
    if (!LocationTickerService.hasLocationPermission(context)) {
        needed += Manifest.permission.ACCESS_FINE_LOCATION
        needed += Manifest.permission.ACCESS_COARSE_LOCATION
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
        context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
    ) {
        needed += Manifest.permission.POST_NOTIFICATIONS
    }
    // Optional but improves travel-mode detection a lot.
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !ActivityTracker.hasPermission(context)) {
        needed += Manifest.permission.ACTIVITY_RECOGNITION
    }
    return needed.toTypedArray()
}
