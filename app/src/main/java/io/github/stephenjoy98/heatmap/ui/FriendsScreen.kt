package io.github.stephenjoy98.heatmap.ui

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
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBarDefaults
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
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import io.github.stephenjoy98.common.ui.AppTextField
import io.github.stephenjoy98.common.haptics.*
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
                    Haptics.play(Haptic.CONFIRM)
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
                    Haptics.play(Haptic.CONFIRM)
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
                AppTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = "Their ID, e.g. ABCD-2345",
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
