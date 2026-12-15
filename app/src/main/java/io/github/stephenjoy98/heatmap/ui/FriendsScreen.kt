package io.github.stephenjoy98.heatmap.ui

import io.github.stephenjoy98.common.haptics.*
import io.github.stephenjoy98.heatmap.R

import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import io.github.stephenjoy98.heatmap.cloud.StorageUsage
import io.github.stephenjoy98.heatmap.data.PointStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.Scaffold
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import io.github.stephenjoy98.heatmap.cloud.Account
import io.github.stephenjoy98.heatmap.cloud.Backup
import io.github.stephenjoy98.heatmap.cloud.FirebaseGate
import io.github.stephenjoy98.heatmap.cloud.Friend
import io.github.stephenjoy98.heatmap.cloud.Friends
import io.github.stephenjoy98.heatmap.cloud.SyncWorker
import io.github.stephenjoy98.heatmap.data.Prefs
import io.github.stephenjoy98.heatmap.review.Insights
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FriendsScreen(
    contentPadding: PaddingValues,
    snackbar: SnackbarHostState,
    pendingInvite: String?,
    onInviteHandled: () -> Unit,
    onOpenFriend: (Friend) -> Unit,
    onBack: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val configured = remember { FirebaseGate.isConfigured(context) }
    val user by Account.user.collectAsStateWithLifecycle()

    AccountPage("Friends", contentPadding, onBack) {
        when {
            !configured -> item { SetupCard() }
            user == null -> item { SignInCard(snackbar, "Sign in to add friends and compare routes, distances and the areas you've each explored.") }
            else -> {
                item { ProfileCard(snackbar) }
                item { SharingCard() }
                item { FriendsList(snackbar, onOpenFriend) }
            }
        }
    }

    if (pendingInvite != null) {
        InviteDialog(pendingInvite, signedIn = user != null, snackbar = snackbar, onDone = onInviteHandled)
    }
}

/** Backup and restore of the full history to the signed-in account. */
@Composable
fun BackupScreen(contentPadding: PaddingValues, snackbar: SnackbarHostState, onBack: () -> Unit) {
    val context = LocalContext.current
    val configured = remember { FirebaseGate.isConfigured(context) }
    val user by Account.user.collectAsStateWithLifecycle()
    AccountPage("Backup", contentPadding, onBack) {
        when {
            !configured -> {
                item { SetupCard() }
                item { StorageCard(signedIn = false) }
            }
            user == null -> {
                item { SignInCard(snackbar, "Sign in to back up your history, so it's safe if you lose or change your phone.") }
                item { StorageCard(signedIn = false) }
            }
            else -> {
                item {
                    Text(
                        "Backing up to ${user?.email ?: "your Google account"}. Only you can see your backup.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 4.dp),
                    )
                }
                item { BackupCard(snackbar) }
                item { StorageCard(signedIn = true) }
            }
        }
    }
}

/** Everything a restore would bring back, line by line, before anything is changed. */
@Composable
private fun RestorePreviewDialog(preview: Backup.Preview, onDismiss: () -> Unit, onRestore: () -> Unit) {
    val p = preview
    val dayFormat = java.time.format.DateTimeFormatter.ofLocalizedDate(java.time.format.FormatStyle.MEDIUM)
    fun day(s: String?) = s?.let { runCatching { java.time.LocalDate.parse(it).format(dayFormat) }.getOrNull() } ?: "?"
    val rows = buildList {
        if (p.dots > 0) {
            add(
                R.drawable.ic_place to "${formatCount(p.dots.toLong())} dots over ${p.days} ${if (p.days == 1) "day" else "days"}, ${day(p.firstDay)} to ${day(p.lastDay)}. " +
                    if (p.newDots == 0) "This phone has them all already." else "${formatCount(p.newDots.toLong())} aren't on this phone yet."
            )
        }
        if (p.trips > 0) add(R.drawable.ic_directions_bike to "${formatCount(p.trips.toLong())} trips with their travel modes, times and road shapes")
        if (p.roadAnswers > 0) add(R.drawable.ic_add_road to "${p.roadAnswers} \"which road?\" ${if (p.roadAnswers == 1) "answer" else "answers"}")
        if (p.heightAnswers > 0) add(R.drawable.ic_terrain to "${p.heightAnswers} \"different heights\" ${if (p.heightAnswers == 1) "answer" else "answers"}")
        if (p.satellites > 0) {
            add(R.drawable.ic_explore to "Satellite counts for ${p.satelliteDays} ${if (p.satelliteDays == 1) "day" else "days"}, ${p.satellites} different satellites")
        }
        if (p.deletedDots > 0) add(R.drawable.ic_delete to "${formatCount(p.deletedDots.toLong())} deleted dots, kept deleted (and still restorable)")
        if (p.customModes.isNotEmpty()) add(R.drawable.ic_label to "Travel modes you added: ${p.customModes.joinToString()}")
        if (p.places.isNotEmpty()) add(R.drawable.ic_home to "Saved places: ${p.places.joinToString()}")
        if (p.hasSettings) add(R.drawable.ic_settings to "Your settings: recording, map, theme, units, travel mode names and colours, filters and backup choices")
    }
    AlertDialog(
        // As wide as the other full-width cards, rather than the platform's narrow dialog width.
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        onDismissRequest = onDismiss,
        title = { Text("Restore from backup?") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Your backup holds:", style = MaterialTheme.typography.bodyMedium)
                rows.forEach { (icon, text) ->
                    Row(verticalAlignment = Alignment.Top) {
                        MaterialIcon(icon, size = 20, tint = MaterialTheme.colorScheme.primary)
                        Spacer(Modifier.width(10.dp))
                        Text(text, style = MaterialTheme.typography.bodyMedium)
                    }
                }
                Text(
                    "It's merged into this phone: nothing here is deleted, and trips or answers you already have here are kept. " +
                        "Your settings are replaced by the ones in the backup.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = { TextButton(onClick = tapped(onClick = onRestore)) { Text("Restore") } },
        dismissButton = { TextButton(onClick = tapped(onClick = onDismiss)) { Text("Cancel") } },
    )
}

/**
 * Storage: what Location Ticker takes on this phone and in the cloud, and what's left. Phone figures are exact;
 * cloud figures are worked out from what's uploaded, since Firebase doesn't report them to the app.
 */
@Composable
private fun StorageCard(signedIn: Boolean) {
    val context = LocalContext.current
    val store = remember { PointStore.get(context) }
    val changes by store.changes.collectAsStateWithLifecycle()
    val phone by produceState<StorageUsage.Phone?>(null, changes) {
        value = withContext(Dispatchers.IO) { runCatching { StorageUsage.phone(context) }.getOrNull() }
    }
    val cloud by produceState<StorageUsage.Cloud?>(null, changes, signedIn) {
        value = if (!signedIn) null else withContext(Dispatchers.IO) { runCatching { StorageUsage.cloud(context) }.getOrNull() }
    }
    val f = StorageUsage::format
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Storage", style = MaterialTheme.typography.titleMedium)

            Text("On this phone", style = MaterialTheme.typography.labelLarge)
            val p = phone
            if (p == null) {
                Text("Working it out…", style = MaterialTheme.typography.bodySmall)
            } else {
                val otherApps = (p.totalBytes - p.freeBytes - p.appBytes).coerceAtLeast(0)
                UsageBar(
                    parts = listOf(
                        p.databaseBytes to ChartColors.Blue,
                        p.cacheBytes to ChartColors.Amber,
                        p.otherBytes to ChartColors.Magenta,
                        otherApps to ChartColors.Grey,
                    ),
                    total = p.totalBytes,
                )
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    UsageKey(ChartColors.Blue, "Your history", f(p.databaseBytes))
                    UsageKey(ChartColors.Amber, "Map and picture cache", f(p.cacheBytes))
                    UsageKey(ChartColors.Magenta, "Other app files", f(p.otherBytes))
                    UsageKey(ChartColors.Grey, "Other apps and system", f(otherApps))
                }
                Text(
                    "Location Ticker uses ${f(p.appBytes)} in all.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                Text(
                    "${f(p.freeBytes)} free of ${f(p.totalBytes)} on the phone.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            if (signedIn) {
                Text("In the cloud", style = MaterialTheme.typography.labelLarge)
                val c = cloud
                if (c == null) {
                    Text("Working it out…", style = MaterialTheme.typography.bodySmall)
                } else {
                    UsageBar(
                        parts = listOf(c.backupBytes to ChartColors.Green, c.routeBytes to ChartColors.Blue),
                        total = StorageUsage.FREE_CLOUD_BYTES,
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        UsageKey(ChartColors.Green, "Backup", f(c.backupBytes))
                        UsageKey(ChartColors.Blue, "Routes shared with friends", f(c.routeBytes))
                    }
                    Text("About ${f(c.totalBytes)} in all.", style = MaterialTheme.typography.bodyMedium)
                    Text(
                        "About ${f(c.leftBytes)} left of the ${f(StorageUsage.FREE_CLOUD_BYTES)} of database storage in Firebase's free plan. " +
                            "That allowance is for the whole Firebase project, and Firebase doesn't tell the app its exact usage, " +
                            "so this is worked out from what the app uploads.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

/** A bar split into coloured [parts] (bytes and colour) out of [total]; what's left over is free space. */
@Composable
private fun UsageBar(parts: List<Pair<Long, Color>>, total: Long) {
    if (total <= 0) return
    Row(
        Modifier
            .fillMaxWidth()
            .height(12.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant),
    ) {
        var used = 0f
        parts.forEach { (bytes, color) ->
            if (bytes <= 0) return@forEach
            // Tiny parts still show as a sliver.
            val share = (bytes.toDouble() / total).toFloat().coerceIn(0.01f, 1f - used)
            if (share <= 0f) return@forEach
            used += share
            Box(Modifier.fillMaxHeight().weight(share).background(color))
        }
        if (used < 1f) Spacer(Modifier.weight(1f - used))
    }
}

/** A key for [UsageBar]: a coloured dot, what it is and how much. */
@Composable
private fun UsageKey(color: Color, label: String, value: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).background(color, CircleShape))
        Spacer(Modifier.width(10.dp))
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

/** A full-screen page with a large collapsing title, a back arrow and a list of cards. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AccountPage(
    title: String,
    contentPadding: PaddingValues,
    onBack: (() -> Unit)?,
    content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit,
) {
    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()
    Scaffold(
        modifier = Modifier.fillMaxSize().nestedScroll(scrollBehavior.nestedScrollConnection),
        contentWindowInsets = WindowInsets(0),
        topBar = {
            LargeTopAppBar(
                title = { Text(title) },
                navigationIcon = {
                    onBack?.let {
                        BackButton(it)
                    }
                },
                scrollBehavior = scrollBehavior,
            )
        },
    ) { inner ->
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = inner.calculateTopPadding() + 4.dp,
                bottom = contentPadding.calculateBottomPadding() + 16.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = content,
        )
    }
}

@Composable
private fun SharingCard() {
    val context = LocalContext.current
    val share by Prefs.shareRoutes.collectAsStateWithLifecycle()
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            ToggleRow(
                "Share my routes with friends",
                "Friends see your routes and travel modes, never dates or times",
                share,
            ) {
                Prefs.setShareRoutes(it)
                SyncWorker.runNow(context)
            }
        }
    }
}

@Composable
private fun SetupCard() {
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text("Sign-in isn't set up in this build", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(6.dp))
            Text(
                "Backup, friends and cloud AI use Firebase. Add your project's google-services.json (see the README) " +
                    "and rebuild to turn them on. Everything else works without it.",
                style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
private fun SignInCard(snackbar: SnackbarHostState, message: String) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text("Sign in with Google", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(6.dp))
            Text(message, style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(12.dp))
            Button(enabled = !busy, onClick = tapped {
                val activity = context.findActivity() ?: return@tapped
                busy = true
                scope.launch {
                    runCatching { Account.signIn(activity) }
                        .onSuccess { Haptics.play(Haptic.CONFIRM); SyncWorker.runNow(context) }
                        .onFailure { Haptics.play(Haptic.REJECT); snackbar.showSnackbar("Sign-in failed: ${it.message}") }
                    busy = false
                }
            }) { Text(if (busy) "Signing in…" else "Sign in with Google") }
        }
    }
}

@Composable
private fun ProfileCard(snackbar: SnackbarHostState) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val user by Account.user.collectAsStateWithLifecycle()
    val code by Account.friendCode.collectAsStateWithLifecycle()
    var showQr by remember { mutableStateOf(false) }

    LaunchedEffect(user?.uid) {
        if (user != null && code == null) {
            runCatching { Account.ensureProfile() }.onFailure { Haptics.play(Haptic.REJECT); snackbar.showSnackbar("Couldn't load your ID: ${it.message}") }
        }
    }

    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text(user?.displayName ?: "Signed in", style = MaterialTheme.typography.titleMedium)
            user?.email?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            Spacer(Modifier.height(12.dp))
            Text("Your ID", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                code?.let { Account.formatCode(it) } ?: "…",
                style = MaterialTheme.typography.headlineSmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(
                "Anyone with this ID can add you as a friend and see your shared routes.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(enabled = code != null, onClick = tapped { showQr = true }) { Text("QR code") }
                OutlinedButton(enabled = code != null, onClick = tapped { code?.let { shareInvite(context, it) } }) { Text("Share") }
                TextButton(enabled = code != null, onClick = tapped {
                    val clipboard = context.getSystemService(ClipboardManager::class.java)
                    clipboard.setPrimaryClip(ClipData.newPlainText("Location Ticker ID", code))
                    scope.launch { snackbar.showSnackbar("ID copied") }
                }) { Text("Copy") }
            }
            Spacer(Modifier.height(4.dp))
            TextButton(onClick = tapped(Haptic.OFF) { scope.launch { Account.signOut(context) } }) { Text("Sign out") }
        }
    }

    if (showQr && code != null) {
        val bitmap = remember(code) { QrCode.bitmap(QrCode.inviteLink(code!!)).asImageBitmap() }
        AlertDialog(
            properties = DialogProperties(usePlatformDefaultWidth = false),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            onDismissRequest = { showQr = false },
            title = { Text("Scan to add me") },
            text = {
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.fillMaxWidth()) {
                    Box(Modifier.background(androidx.compose.ui.graphics.Color.White).padding(8.dp)) {
                        Image(bitmap, contentDescription = "Friend QR code", modifier = Modifier.size(240.dp))
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(Account.formatCode(code!!), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.titleLarge)
                }
            },
            confirmButton = { TextButton(onClick = tapped { showQr = false }) { Text("Done") } },
        )
    }
}

/** Automatic backup choices: hours between backups, and their labels. */
private val BACKUP_FREQUENCIES = listOf(6 to "6 hours", 12 to "12 hours", 24 to "Daily", 168 to "Weekly")

private fun backupFrequencyText(hours: Int) = when (hours) {
    6 -> "Every 6 hours"
    12 -> "Every 12 hours"
    168 -> "Once a week"
    else -> "Once a day"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BackupCard(snackbar: SnackbarHostState) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val last by Prefs.lastBackup.collectAsStateWithLifecycle()
    val auto by Prefs.autoBackup.collectAsStateWithLifecycle()
    val every by Prefs.backupEveryHours.collectAsStateWithLifecycle()
    var busy by remember { mutableStateOf<String?>(null) }
    var preview by remember { mutableStateOf<Backup.Preview?>(null) }

    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text("Backup", style = MaterialTheme.typography.titleMedium)
            Text(
                if (last == 0L) "Not backed up yet" else "Last backup: ${DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(last))}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(enabled = busy == null, onClick = tapped {
                    busy = "Backing up…"
                    scope.launch {
                        runCatching { Backup.backUp(context) }
                            .onSuccess { Haptics.play(Haptic.CONFIRM); snackbar.showSnackbar(if (it == 0) "Already up to date" else "Backed up $it day(s)") }
                            .onFailure { Haptics.play(Haptic.REJECT); snackbar.showSnackbar("Backup failed: ${it.message}") }
                        busy = null
                    }
                }) { Text("Back up now") }
                OutlinedButton(enabled = busy == null, onClick = tapped {
                    // Download the backup and show what it holds before changing anything.
                    busy = "Checking your backup…"
                    scope.launch {
                        runCatching { withContext(Dispatchers.IO) { Backup.preview(context) } }
                            .onSuccess { Haptics.play(Haptic.CONFIRM); if (it.isEmpty) snackbar.showSnackbar("There's nothing in your backup yet") else preview = it }
                            .onFailure { Haptics.play(Haptic.REJECT); snackbar.showSnackbar("Couldn't read your backup: ${it.message}") }
                        busy = null
                    }
                }) { Text("Restore…") }
            }
            busy?.let {
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(it, style = MaterialTheme.typography.bodySmall)
                }
            }
            HorizontalDivider(Modifier.padding(vertical = 12.dp))
            ToggleRow("Back up automatically", "${backupFrequencyText(every)} when online", auto) { Prefs.setAutoBackup(it) }
            if (auto) {
                Spacer(Modifier.height(8.dp))
                Text("Frequency", style = MaterialTheme.typography.labelLarge)
                Spacer(Modifier.height(6.dp))
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    BACKUP_FREQUENCIES.forEachIndexed { i, (hours, label) ->
                        SegmentedButton(
                            selected = every == hours,
                            onClick = tapped(Haptic.SELECT) {
                                Prefs.setBackupEveryHours(hours)
                                SyncWorker.schedule(context)
                            },
                            shape = SegmentedButtonDefaults.itemShape(i, BACKUP_FREQUENCIES.size),
                        ) { Text(label, maxLines = 1) }
                    }
                }
            }
        }
    }

    preview?.let { p ->
        RestorePreviewDialog(
            preview = p,
            onDismiss = { preview = null },
            onRestore = {
                preview = null
                busy = "Restoring…"
                scope.launch {
                    runCatching { Backup.restore(context, p) }
                        .onSuccess { Haptics.play(Haptic.CONFIRM); snackbar.showSnackbar("Restored ${formatCount(it.toLong())} new points") }
                        .onFailure { Haptics.play(Haptic.REJECT); snackbar.showSnackbar("Restore failed: ${it.message}") }
                    busy = null
                }
            },
        )
    }
}

@Composable
private fun ToggleRow(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = switched(onChange))
    }
}

@Composable
private fun FriendsList(snackbar: SnackbarHostState, onOpenFriend: (Friend) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var reload by remember { mutableIntStateOf(0) }
    var showEnter by remember { mutableStateOf(false) }
    var removing by remember { mutableStateOf<Friend?>(null) }
    // The list saved last time shows straight away (and offline); then it's refreshed.
    val saved = remember { Friends.saved() }
    val friends by produceState<List<Friend>?>(saved.takeIf { it.isNotEmpty() }, reload) {
        value = runCatching { Friends.list() }.getOrElse {
            snackbar.showSnackbar(if (saved.isNotEmpty()) "Offline: showing your saved friends" else "Couldn't load friends: ${it.message}")
            value ?: emptyList()
        }
    }

    fun add(code: String) {
        scope.launch {
            runCatching { Friends.addByCode(code) }
                .onSuccess {
                    snackbar.showSnackbar("Added $it")
                    reload++
                }
                .onFailure { Haptics.play(Haptic.REJECT); snackbar.showSnackbar(it.message ?: "Couldn't add friend") }
        }
    }

    ElevatedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text("Your friends", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = tapped {
                    scope.launch {
                        runCatching {
                            val options = GmsBarcodeScannerOptions.Builder().setBarcodeFormats(Barcode.FORMAT_QR_CODE).build()
                            GmsBarcodeScanning.getClient(context, options).startScan().await()
                        }.onSuccess { barcode ->
                            val code = barcode.rawValue?.let(Account::parseCode)
                            if (code == null) snackbar.showSnackbar("That QR code isn't a Location Ticker ID") else add(code)
                        }.onFailure { Haptics.play(Haptic.REJECT); snackbar.showSnackbar("Scan cancelled") }
                    }
                }) { Text("Scan QR") }
                OutlinedButton(onClick = tapped { showEnter = true }) { Text("Enter ID") }
            }
            Spacer(Modifier.height(8.dp))
            when (val list = friends) {
                null -> CircularProgressIndicator(Modifier.size(24.dp))
                else -> if (list.isEmpty()) {
                    Text(
                        "No friends yet. Share your ID or QR code, or scan theirs.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    list.forEach { f ->
                        Row(
                            Modifier.fillMaxWidth().clickable(onClick = tapped { onOpenFriend(f) }).padding(vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(Modifier.size(36.dp).background(FriendBlue, CircleShape), contentAlignment = Alignment.Center) {
                                Text(f.name.take(1).uppercase(), color = androidx.compose.ui.graphics.Color.White)
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(f.name, style = MaterialTheme.typography.bodyLarge)
                                Text(
                                    "${Insights.km(f.totalKm)} · ${formatCount(f.cells)} areas · ${f.cities.size} cities",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            TextButton(onClick = tapped(Haptic.WARNING) { removing = f }) { Text("Remove") }
                        }
                    }
                }
            }
        }
    }

    if (showEnter) {
        var text by remember { mutableStateOf("") }
        val parsed = Account.parseCode(text)
        AlertDialog(
            properties = DialogProperties(usePlatformDefaultWidth = false),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            onDismissRequest = { showEnter = false },
            title = { Text("Add a friend") },
            text = {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text("Their ID, e.g. ABCD-2345") },
                    singleLine = true,
                )
            },
            confirmButton = {
                TextButton(enabled = parsed != null, onClick = tapped {
                    showEnter = false
                    parsed?.let(::add)
                }) { Text("Add") }
            },
            dismissButton = { TextButton(onClick = tapped { showEnter = false }) { Text("Cancel") } },
        )
    }

    removing?.let { f ->
        AlertDialog(
            properties = DialogProperties(usePlatformDefaultWidth = false),
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
            onDismissRequest = { removing = null },
            title = { Text("Remove ${f.name}?") },
            text = { Text("You'll stop seeing each other's routes.") },
            confirmButton = {
                TextButton(onClick = tapped(Haptic.REJECT) {
                    removing = null
                    scope.launch {
                        runCatching { Friends.remove(context, f.uid) }
                            .onFailure { Haptics.play(Haptic.REJECT); snackbar.showSnackbar("Couldn't remove: ${it.message}") }
                        reload++
                    }
                }) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = tapped { removing = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun InviteDialog(code: String, signedIn: Boolean, snackbar: SnackbarHostState, onDone: () -> Unit) {
    val scope = rememberCoroutineScope()
    AlertDialog(
        properties = DialogProperties(usePlatformDefaultWidth = false),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp),
        onDismissRequest = onDone,
        title = { Text("Add friend?") },
        text = {
            Text(
                if (signedIn) "Add the person with ID ${Account.formatCode(code)} as a friend? You'll be able to see each other's shared routes."
                else "Sign in on the Friends tab first, then open the invite again.",
            )
        },
        confirmButton = {
            TextButton(onClick = tapped {
                if (signedIn) {
                    scope.launch {
                        runCatching { Friends.addByCode(code) }
                            .onSuccess { Haptics.play(Haptic.CONFIRM); snackbar.showSnackbar("Added $it") }
                            .onFailure { Haptics.play(Haptic.REJECT); snackbar.showSnackbar(it.message ?: "Couldn't add friend") }
                    }
                }
                onDone()
            }) { Text(if (signedIn) "Add" else "OK") }
        },
        dismissButton = {
            if (signedIn) TextButton(onClick = tapped(onClick = onDone)) { Text("Cancel") }
        },
    )
}

private fun shareInvite(context: Context, code: String) {
    val text = "Add me on Location Ticker so we can compare routes! My ID is ${Account.formatCode(code)}\n${QrCode.inviteLink(code)}"
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    context.startActivity(Intent.createChooser(send, "Share your ID"))
}

fun Context.findActivity(): Activity? {
    var c: Context? = this
    while (c is ContextWrapper) {
        if (c is Activity) return c
        c = c.baseContext
    }
    return null
}
