package io.github.stephenjoy98.heatmap.ui

import io.github.stephenjoy98.common.ui.AppSheet

import io.github.stephenjoy98.common.changelog.UpdateNotes
import io.github.stephenjoy98.common.haptics.DownloadHaptics
import io.github.stephenjoy98.common.haptics.*
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.stephenjoy98.heatmap.R
import io.github.stephenjoy98.heatmap.data.Prefs
import io.github.stephenjoy98.heatmap.update.Updater
import kotlinx.coroutines.launch

/** The update sheet is offered once per app session (see [MainActivity] for when a session starts again). */
internal object UpdatePrompt {
    var offeredThisSession = false
}

/**
 * A sheet that slides up from the bottom; [content] gets a `close` that slides it back down before calling
 * [onClosed]. Used for the update offer and "What's new".
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SlideUpSheet(onClosed: () -> Unit, content: @Composable ColumnScope.(close: () -> Unit) -> Unit) {
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val scope = rememberCoroutineScope()
    val close: () -> Unit = { scope.launch { state.hide() }.invokeOnCompletion { onClosed() } }
    AppSheet(
        onDismissRequest = onClosed,
        sheetState = state,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        Column(Modifier.padding(horizontal = 24.dp).navigationBarsPadding().padding(bottom = 16.dp)) { content(close) }
    }
}

/**
 * Offers a newer version (see [Updater]) with its changelog, in a sheet that slides up on the map screen
 * ([onHome]) once per app session. Nothing is downloaded until you tap "Download and install now", which
 * shows progress; Later slides it away until the app is next opened.
 */
@Composable
fun UpdateSheet(onHome: Boolean) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by Updater.state.collectAsStateWithLifecycle()
    val auto by Prefs.autoUpdate.collectAsStateWithLifecycle()
    var open by remember { mutableStateOf(false) }
    var updating by remember { mutableStateOf(false) }
    val offered = when (val s = state) {
        is Updater.State.Available -> s.release
        is Updater.State.Ready -> s.release
        else -> null
    }
    LaunchedEffect(offered, onHome) {
        if (offered != null && onHome && !UpdatePrompt.offeredThisSession) {
            UpdatePrompt.offeredThisSession = true
            open = true
        }
    }
    if (!open) return
    val release = when (val s = state) {
        is Updater.State.Available -> s.release
        is Updater.State.Ready -> s.release
        is Updater.State.Downloading -> s.release
        is Updater.State.Installing -> s.release
        is Updater.State.Failed -> s.release
        else -> null
    }
    if (release == null) {
        SideEffect { open = false }
        return
    }

    SlideUpSheet(onClosed = {
        open = false
        updating = false
    }) { close ->
        Row(verticalAlignment = Alignment.CenterVertically) {
            MaterialIcon(R.drawable.ic_system_update, size = 28, tint = MaterialTheme.colorScheme.primary)
            Spacer(Modifier.width(12.dp))
            Column {
                Text("A new version is available", style = MaterialTheme.typography.titleLarge)
                Text(
                    "Location Ticker ${release.label} · you have ${io.github.stephenjoy98.heatmap.BuildConfig.VERSION_NAME}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        // Felt all through the download, READY or REJECT at the end: outside the when, so it's there when the bar goes.
        DownloadHaptics(
            (state as? Updater.State.Downloading)?.fraction,
            done = state is Updater.State.Ready || state is Updater.State.Installing,
            failed = state is Updater.State.Failed,
        )
        when (val s = state) {
            is Updater.State.Downloading -> {
                Text("Downloading… ${(s.fraction * 100).toInt()}%", style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(8.dp))
                LinearProgressIndicator(progress = { s.fraction }, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(12.dp))
            }
            is Updater.State.Installing -> {
                Text("Installing… the app will close and open as the new version.", style = MaterialTheme.typography.bodyMedium)
                Spacer(Modifier.height(12.dp))
            }
            is Updater.State.Failed -> {
                Text(s.message, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.error)
                Spacer(Modifier.height(12.dp))
            }
            else -> Unit
        }
        Text("What's new", style = MaterialTheme.typography.titleSmall)
        UpdateNotes(release.notes, Modifier.padding(top = 8.dp), maxHeight = 320.dp)
        if (!updating) {
            Spacer(Modifier.height(12.dp))
            Text(
                if (auto) "Later installs it on its own once you've left the app (on Wi-Fi, if you chose that)."
                else "Nothing is downloaded until you choose to. Later asks again next time you open the app; you can " +
                    "also update from Settings › Updates.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Spacer(Modifier.height(16.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = tapped(onClick = close)) { Text(if (updating) "Hide" else "Later") }
            val busy = state is Updater.State.Downloading || state is Updater.State.Installing
            if (!busy) {
                Spacer(Modifier.width(8.dp))
                Button(onClick = tapped {
                    updating = true
                    scope.launch {
                        val ready = state as? Updater.State.Ready
                        if (ready != null) Updater.install(context, ready.release, ready.file)
                        else Updater.downloadAndInstall(context, release, whenAway = false)
                    }
                }) {
                    Text(
                        when (state) {
                            is Updater.State.Failed -> "Try again"
                            is Updater.State.Ready -> "Install now"
                            else -> "Download and install now"
                        }
                    )
                }
            }
        }
    }
}
