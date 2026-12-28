package io.github.stephenjoy98.heatmap.ui

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.stephenjoy98.common.haptics.Haptic
import io.github.stephenjoy98.common.haptics.tapped
import io.github.stephenjoy98.common.settings.tileShape
import io.github.stephenjoy98.common.theme.LocalExpressive
import io.github.stephenjoy98.heatmap.R
import io.github.stephenjoy98.heatmap.data.TravelMode
import io.github.stephenjoy98.heatmap.tracking.FastTrip

/** The icon for a kind of travel, where there's room for more than the mode's coloured dot. */
@DrawableRes
fun modeIcon(mode: TravelMode): Int = when (mode.kind) {
    TravelMode.Kind.AIR -> R.drawable.ic_flight
    TravelMode.Kind.TRACK -> if (mode.isBoat) R.drawable.ic_directions_boat else R.drawable.ic_train
    TravelMode.Kind.FOOT -> R.drawable.ic_directions_walk
    TravelMode.Kind.BIKE -> R.drawable.ic_directions_bike
    else -> R.drawable.ic_directions_car
}

/**
 * [FastTrip]'s question over the map ([onHome]). One tap on a mode files the trip ([onPicked] then offers Undo); "Not
 * now" and swiping it away leave it for the Questions tab.
 */
@Composable
fun FastTripSheet(onHome: Boolean, onPicked: (TravelMode) -> Unit) {
    val context = LocalContext.current
    val question by FastTrip.question.collectAsStateWithLifecycle()
    val showAll by FastTrip.showAll.collectAsStateWithLifecycle()
    // What the sheet shows, kept while it slides away after the question itself is gone.
    var shown by remember { mutableStateOf<FastTrip.Question?>(null) }
    var picked by remember { mutableStateOf<TravelMode?>(null) }
    var all by remember { mutableStateOf(false) }
    LaunchedEffect(question, onHome) {
        val q = question
        if (q != null && (onHome || shown != null)) {
            shown = q
            FastTrip.hideNotification(context)
        } else if (q == null && picked == null) {
            // The trip ended without an answer.
            shown = null
            all = false
        }
    }
    LaunchedEffect(showAll) { if (showAll) all = true }
    val q = shown ?: return

    SlideUpSheet(onClosed = {
        if (picked == null) FastTrip.close(context)
        shown = null
        picked = null
        all = false
    }) { close ->
        fun choose(mode: TravelMode) {
            if (picked != null) return
            picked = mode
            FastTrip.pick(context.applicationContext, mode)
            onPicked(mode)
            close()
        }
        Text("What kind of trip is this?", style = MaterialTheme.typography.titleLarge)
        Text(
            FastTrip.speedText(q.kmh),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(16.dp))
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            if (all) {
                ModeChips(selected = null, onPick = { choose(it) })
            } else {
                val modes = FastTrip.choices(q.kmh)
                val likely = FastTrip.guess(q.kmh)
                val outer = if (LocalExpressive.current) 24.dp else 16.dp
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    modes.forEachIndexed { i, mode ->
                        Choice(
                            modeIcon(mode), mode.label, if (mode == likely) "Most likely at this speed" else null, Color(mode.color),
                            tileShape(i, modes.size + 1, outer), highlight = mode == likely,
                            onClick = tapped(Haptic.CONFIRM) { choose(mode) },
                        )
                    }
                    Choice(
                        R.drawable.ic_more_horiz, "Something else", "All your travel modes", MaterialTheme.colorScheme.outline,
                        tileShape(modes.size, modes.size + 1, outer), highlight = false,
                        onClick = tapped { all = true },
                    )
                }
            }
        }
        TextButton(onClick = tapped { close() }, modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 8.dp)) { Text("Not now") }
    }
}

@Composable
private fun Choice(
    @DrawableRes icon: Int, title: String, subtitle: String?, color: Color, shape: Shape, highlight: Boolean, onClick: () -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    Surface(
        onClick = onClick,
        shape = shape,
        color = if (highlight) scheme.secondaryContainer else scheme.surfaceContainerHigh,
        contentColor = if (highlight) scheme.onSecondaryContainer else scheme.onSurface,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.heightIn(min = 64.dp).padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(40.dp).background(color, CircleShape), contentAlignment = Alignment.Center) {
                MaterialIcon(icon, size = 22, tint = Color.White)
            }
            Spacer(Modifier.width(14.dp))
            Column {
                Text(title, style = MaterialTheme.typography.titleMedium)
                if (subtitle != null) {
                    Text(
                        subtitle, style = MaterialTheme.typography.bodyMedium,
                        color = if (highlight) scheme.onSecondaryContainer.copy(alpha = 0.8f) else scheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
