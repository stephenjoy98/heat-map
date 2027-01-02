package io.github.stephenjoy98.heatmap.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.SubcomposeAsyncImage
import io.github.stephenjoy98.common.haptics.*
import io.github.stephenjoy98.common.settings.AccountPage
import io.github.stephenjoy98.common.settings.SettingRow
import io.github.stephenjoy98.common.settings.SignInRow
import io.github.stephenjoy98.common.settings.section
import io.github.stephenjoy98.heatmap.R
import io.github.stephenjoy98.heatmap.cloud.Account
import io.github.stephenjoy98.heatmap.cloud.Backup
import io.github.stephenjoy98.heatmap.cloud.FirebaseGate
import io.github.stephenjoy98.heatmap.cloud.SyncWorker
import io.github.stephenjoy98.heatmap.data.Prefs
import kotlinx.coroutines.launch

private val avatarColors = listOf(
    Color(0xFF1A73E8), Color(0xFFE8710A), Color(0xFF188038), Color(0xFFA142F4), Color(0xFFD93025), Color(0xFF12B5CB),
)

/**
 * A round avatar: the sign-in provider's profile picture, falling back to the account's initial in a
 * colour derived from its name, or a person icon when signed out.
 */
@Composable
fun Avatar(size: Int = 32) {
    val user by Account.user.collectAsStateWithLifecycle()
    val name = user?.displayName ?: user?.email
    val photo = user?.photoUrl?.toString()
    val fallback: @Composable () -> Unit = {
        if (name.isNullOrBlank()) {
            Box(
                Modifier.size(size.dp).background(MaterialTheme.colorScheme.secondaryContainer, CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    Icons.Rounded.Person,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.size((size * 0.62f).dp),
                )
            }
        } else {
            Box(
                Modifier.size(size.dp).background(avatarColors[Math.floorMod(name.hashCode(), avatarColors.size)], CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Text(name.take(1).uppercase(), color = Color.White, fontSize = (size * 0.45f).sp)
            }
        }
    }
    if (photo == null) {
        fallback()
    } else {
        SubcomposeAsyncImage(
            model = photo,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(size.dp).clip(CircleShape),
            loading = { fallback() },
            error = { fallback() },
        )
    }
}

/**
 * The account button for the top-right corner of every tab, like Google's apps. A badge shows how many
 * trips and roads are waiting for an answer on the Timeline.
 */
@Composable
fun ProfileButton(onClick: () -> Unit, modifier: Modifier = Modifier, background: Color? = null) {
    val pending = LocalReviewCount.current
    val waiting = Attention.accountWaiting()
    val tip = when {
        pending > 0 -> "Your account · $pending waiting for your answer on the Timeline"
        waiting -> "Your account · something new to look at"
        else -> "Your account: profile, friends, insights, backup and settings"
    }
    Tip(tip, modifier) {
        // The badge sits beside the button, not inside it, so neither the button's nor its background's round
        // clip can cut it off.
        Box {
            val button: @Composable () -> Unit = {
                IconButton(onClick = tapped(onClick = onClick), modifier = Modifier.size(48.dp).semantics { contentDescription = "Account" }) { Avatar(32) }
            }
            if (background != null) {
                Surface(shape = CircleShape, color = background, shadowElevation = 3.dp) { button() }
            } else {
                button()
            }
            if (pending > 0) {
                Badge(Modifier.align(Alignment.TopEnd)) {
                    Text(if (pending > 99) "99+" else pending.toString())
                }
            } else if (waiting) {
                AttentionDot(Modifier.align(Alignment.TopEnd).padding(top = 2.dp, end = 2.dp))
            }
        }
    }
}

/**
 * The account page, opened from the account button and from Settings: app-common's page, the same in every app, with any
 * questions waiting, Profile, Friends and Insights above Backup. It's also there signed out, as those work without an
 * account. It's a page like the others, so going back from one of them returns here.
 */
@Composable
fun AccountScreen(
    onBack: () -> Unit,
    onProfile: () -> Unit,
    onFriends: () -> Unit,
    onBackup: () -> Unit,
    onReview: () -> Unit,
    onQuestions: () -> Unit = {},
    reviewCount: Int = 0,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val snackbar = remember { SnackbarHostState() }
    val user by Account.user.collectAsStateWithLifecycle()
    val last by Prefs.lastBackup.collectAsStateWithLifecycle()
    val possible = remember { FirebaseGate.isConfigured(context) }

    SettingsFrame("", onBack, snackbar = snackbar) {
        AccountPage(
            user != null, user?.displayName, user?.email, user?.photoUrl?.toString(), last,
            onBackup = { Attention.seen(Attention.BACKUP); onBackup() },
            stays = "History stays on this phone", onSignOut = { scope.launch { Account.signOut(context) } },
            backupIsNew = Attention.anyNew(Attention.BACKUP),
            signIn = {
                SignInRow(possible, "To back up your history and add friends", snackbar, { Account.signIn(it) }) { SyncWorker.runNow(context) }
            },
            // Says on the account page when backups to Google Drive have stopped, and why.
            drive = if (possible) Backup.drive else null,
            own = {
            // What the badge on the account button is about, highlighted, and a tap away.
            if (reviewCount > 0) tile(highlight = true) {
                SettingRow(
                    R.drawable.ic_help_outline, if (reviewCount == 1) "1 question waiting" else "$reviewCount questions waiting",
                    "How you travelled, which road you took and heights", chevron = true, onClick = onQuestions,
                )
            }
            section(R.drawable.ic_account_circle, "Profile", "Your stats and the places you've explored", new = Attention.anyNew(Attention.PROFILE)) {
                Attention.seen(Attention.PROFILE)
                onProfile()
            }
            section(R.drawable.ic_group, "Friends", "Compare routes and explored areas", new = Attention.anyNew(Attention.FRIENDS)) {
                Attention.seen(Attention.FRIENDS)
                onFriends()
            }
            section(R.drawable.ic_insights, "Insights", "Steps and write-ups about your travels", new = Attention.anyNew(Attention.INSIGHTS)) {
                Attention.seen(Attention.INSIGHTS)
                onReview()
            }
            },
        )
    }
}
