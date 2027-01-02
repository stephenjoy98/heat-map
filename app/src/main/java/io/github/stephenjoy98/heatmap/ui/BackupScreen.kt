package io.github.stephenjoy98.heatmap.ui

import io.github.stephenjoy98.common.localization.Dates

import io.github.stephenjoy98.common.ui.WideAlertDialog

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.stephenjoy98.common.haptics.*
import io.github.stephenjoy98.common.settings.BackupPage
import io.github.stephenjoy98.common.settings.DrivePart
import io.github.stephenjoy98.common.drive.AskDriveAfterSignIn
import io.github.stephenjoy98.heatmap.cloud.DriveAccess
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import io.github.stephenjoy98.common.settings.PhoneStorage
import io.github.stephenjoy98.common.settings.SignInRow
import io.github.stephenjoy98.common.settings.StoragePart
import io.github.stephenjoy98.common.settings.rememberBackupWork
import io.github.stephenjoy98.heatmap.R
import io.github.stephenjoy98.heatmap.cloud.Account
import io.github.stephenjoy98.heatmap.cloud.Backup
import io.github.stephenjoy98.heatmap.cloud.FirebaseGate
import io.github.stephenjoy98.heatmap.cloud.StorageUsage
import io.github.stephenjoy98.heatmap.cloud.SyncWorker
import io.github.stephenjoy98.heatmap.data.PointStore
import io.github.stephenjoy98.heatmap.data.Prefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Backup and restore of the full history to the signed-in account: app-common's page, the same in every app, with its Google Drive
 * cards (docs/design/google-drive-backup.png in app-common): the offer to move, the move, "Allow Google Drive" for somebody new, and
 * why backups stopped. Shared routes stay in Firestore and are shown apart, as friends read them.
 */
@Composable
fun BackupScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    val work = rememberBackupWork(snackbar)
    val possible = remember { FirebaseGate.isConfigured(context) }
    val user by Account.user.collectAsStateWithLifecycle()
    val last by Prefs.lastBackup.collectAsStateWithLifecycle()
    val auto by Prefs.autoBackup.collectAsStateWithLifecycle()
    val every by Prefs.backupEveryHours.collectAsStateWithLifecycle()
    var preview by remember { mutableStateOf<Backup.Preview?>(null) }

    val store = remember { PointStore.get(context) }
    val changes by store.changes.collectAsStateWithLifecycle()
    val phone by produceState<PhoneStorage?>(null, changes) {
        value = withContext(Dispatchers.IO) { runCatching { StorageUsage.phone(context) }.getOrNull() }
    }
    val signedIn = user != null
    val cloud by produceState<StorageUsage.Cloud?>(null, changes, signedIn) {
        value = if (!signedIn) null else withContext(Dispatchers.IO) { runCatching { StorageUsage.cloud(context) }.getOrNull() }
    }

    val scope = rememberCoroutineScope()
    val backUpNow: () -> Unit = {
        work.start("Backing up…", "Backup failed") {
            val did = Backup.backUp(context)
            when {
                did.needsDrive -> "Allow Google Drive first"
                did.days == 0 -> "Already up to date"
                did.days == 1 -> "Backed up 1 day"
                else -> "Backed up ${did.days} days"
            }
        }
    }
    val tell: (String) -> Unit = { message -> scope.launch { snackbar.showSnackbar(message) } }
    // Google's own question for the app's folder in their Drive; then the move, or the first backup.
    val askToMove = DriveAccess.rememberAsk(onAllowed = { Backup.move(context) }, onError = tell)
    val askToAllow = DriveAccess.rememberAsk(onAllowed = { Backup.allowed(); backUpNow() }, onError = tell)
    val drive = remember(possible, cloud?.routeBytes) {
        if (!possible) null else DrivePart(
            Backup.drive, "Your history is",
            onMove = askToMove, onAllow = askToAllow,
            onDeleteOld = { Backup.deleteOld() },
            // The next backup writes the whole history again, not only what changed.
            onDeleted = { Account.user.value?.uid?.let { Prefs.setDriveMerged(it, false); Prefs.setDriveSettingsOwned(it, null) } },
            // Friends read these, and the app's folder in Drive can't be shared: they stay in Firestore.
            shared = cloud?.takeIf { it.routeBytes > 0 }?.let { StoragePart("Your routes", it.routeBytes) },
            sharedWhy = "Kept online by Location Ticker, so your friends can see them.",
        )
    }

    SettingsFrame("Backup", onBack, snackbar = snackbar) {
        BackupPage(
            "Location Ticker", work, signedIn, user?.email,
            signIn = {
                SignInRow(possible, "To back up your history, so it's safe if you lose or change your phone", snackbar, { Account.signIn(it) }) { SyncWorker.runNow(context) }
            },
            last = last, held = null,
            onBackUp = backUpNow,
            // Download the backup and show what it holds before changing anything.
            onRestore = {
                work.start("Checking your backup…", "Couldn't read your backup") {
                    val held = withContext(Dispatchers.IO) { Backup.preview(context) }
                    if (held.isEmpty) "There's nothing in your backup yet" else { Haptics.play(Haptic.WARNING); preview = held; null }
                }
            },
            automatic = auto, onAutomatic = Prefs::setAutoBackup,
            everyHours = every, onEveryHours = { Prefs.setBackupEveryHours(it); SyncWorker.schedule(context) },
            phone = phone,
            cloud = cloud?.let { listOf(StoragePart("Backup", it.backupBytes), StoragePart("Routes shared with friends", it.routeBytes)) },
            drive = drive,
        )
    }

    preview?.let { p ->
        RestorePreviewDialog(p, onDismiss = { preview = null }) {
            preview = null
            work.start("Restoring…", "Restore failed") { "Restored ${formatCount(Backup.restore(context, p).toLong())} new points" }
        }
    }
}

/**
 * Google's question for the app's folder in Drive, right after signing in, at the activity's root (a page closed when sign-in ends
 * would lose the answer). On a yes, an old backup moves by itself and somebody new backs up to Drive from then on; the Backup page's
 * card stays for whoever said no.
 */
@Composable
fun AskDriveAtStart() {
    val context = LocalContext.current
    val possible = remember { FirebaseGate.isConfigured(context) }
    if (possible) {
        val scope = rememberCoroutineScope()
        val ask = DriveAccess.rememberAsk(
            onAllowed = { scope.launch { Backup.drive.afterAllowed { Backup.move(context) } } },
            onError = { android.widget.Toast.makeText(context, it, android.widget.Toast.LENGTH_LONG).show() },
        )
        AskDriveAfterSignIn(Backup.drive, ask)
    }
}

/** Everything a restore would bring back, line by line, before anything is changed. */
@Composable
private fun RestorePreviewDialog(preview: Backup.Preview, onDismiss: () -> Unit, onRestore: () -> Unit) {
    val p = preview
    fun day(s: String?) = s?.let { runCatching { Dates.show(java.time.LocalDate.parse(it)) }.getOrNull() } ?: "?"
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
    WideAlertDialog(
        onDismiss = onDismiss,
        title = "Restore from backup?",
        confirm = { TextButton(onClick = tapped(onClick = onRestore)) { Text("Restore") } },
        dismiss = { TextButton(onClick = tapped(onClick = onDismiss)) { Text("Cancel") } },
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
    )
}
