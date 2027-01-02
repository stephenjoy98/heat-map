package io.github.stephenjoy98.heatmap.debug

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.remember
import io.github.stephenjoy98.common.drive.DriveBackup
import io.github.stephenjoy98.common.drive.DriveSpace
import io.github.stephenjoy98.common.settings.BackupPage
import io.github.stephenjoy98.common.settings.DrivePart
import io.github.stephenjoy98.common.settings.PhoneStorage
import io.github.stephenjoy98.common.settings.StoragePart
import io.github.stephenjoy98.common.settings.rememberBackupWork
import io.github.stephenjoy98.heatmap.ui.SettingsFrame
import io.github.stephenjoy98.heatmap.ui.TickerTheme

/**
 * Debug builds only: the Backup page as a signed-in person with the backup in [EXTRA_STATE] (OLD, MOVING, NOWHERE, DRIVE, FULL,
 * NOT_ALLOWED) sees it, with made-up numbers, for the emulator's pictures: it has no Google account. app-common's
 * `DriveBackup.preview` sends nothing anywhere; the buttons do nothing.
 * `adb shell am start -n io.github.stephenjoy98.heatmap/.debug.DrivePreviewActivity --es state OLD`
 */
class DrivePreviewActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val state = intent.getStringExtra(EXTRA_STATE) ?: "OLD"
        val google = DriveSpace(used = 9_200_000_000, limit = 15_000_000_000)
        val history = 24_200_000L
        val shown = when (state) {
            "NOWHERE" -> DriveBackup.State(DriveBackup.Place.NOWHERE)
            "MOVING" -> DriveBackup.State(DriveBackup.Place.OLD, oldBytes = history, moving = 0.45f)
            "DRIVE" -> DriveBackup.State(DriveBackup.Place.DRIVE, oldBytes = history, held = history, space = google)
            "FULL" -> DriveBackup.State(DriveBackup.Place.DRIVE, problem = DriveBackup.Problem.FULL, held = history, space = DriveSpace(15_000_000_000, 15_000_000_000))
            "NOT_ALLOWED" -> DriveBackup.State(DriveBackup.Place.DRIVE, problem = DriveBackup.Problem.NOT_ALLOWED)
            else -> DriveBackup.State(DriveBackup.Place.OLD, oldBytes = history)
        }
        val backup = DriveBackup.preview(this, shown)
        setContent {
            TickerTheme {
                val snackbar = remember { SnackbarHostState() }
                val work = rememberBackupWork(snackbar)
                SettingsFrame("Backup", { finish() }, snackbar = snackbar) {
                    BackupPage(
                        "Location Ticker", work, true, "you@gmail.com", signIn = {},
                        last = System.currentTimeMillis() - 3_600_000, held = null, onBackUp = {}, onRestore = {},
                        automatic = true, onAutomatic = {}, everyHours = 24, onEveryHours = {},
                        phone = remember { PhoneStorage.measure(this@DrivePreviewActivity, listOf(StoragePart("Your history", 45_400_000))) },
                        cloud = listOf(StoragePart("Backup", history), StoragePart("Routes shared with friends", 708_000)),
                        drive = DrivePart(
                            backup, "Your history is", onMove = {}, onAllow = {}, onDeleteOld = {},
                            shared = StoragePart("Your routes", 708_000),
                            sharedWhy = "Kept online by Location Ticker, so your friends can see them.",
                        ),
                    )
                }
            }
        }
    }

    companion object {
        const val EXTRA_STATE = "state"
    }
}
