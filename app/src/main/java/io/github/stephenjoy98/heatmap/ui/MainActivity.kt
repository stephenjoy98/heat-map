package io.github.stephenjoy98.heatmap.ui

import androidx.lifecycle.lifecycleScope

import io.github.stephenjoy98.common.sharing.SharedSettings

import io.github.stephenjoy98.common.ui.WideAlertDialog

import io.github.stephenjoy98.common.changelog.WhatsNewSheet
import io.github.stephenjoy98.heatmap.R
import io.github.stephenjoy98.common.ui.AppDock
import io.github.stephenjoy98.common.ui.DockTab
import io.github.stephenjoy98.common.haptics.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import android.content.Intent
import android.content.Context
import android.app.PendingIntent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DateRange
import androidx.compose.material.icons.rounded.Place
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.stephenjoy98.heatmap.BuildConfig
import io.github.stephenjoy98.heatmap.cloud.Account
import io.github.stephenjoy98.heatmap.cloud.Friend
import io.github.stephenjoy98.heatmap.cloud.SyncWorker
import io.github.stephenjoy98.common.changelog.Changelog
import io.github.stephenjoy98.heatmap.data.PointStore
import io.github.stephenjoy98.heatmap.data.Prefs
import io.github.stephenjoy98.heatmap.roads.RoadSnapWorker
import io.github.stephenjoy98.heatmap.tracking.FastTrip
import io.github.stephenjoy98.heatmap.data.TravelMode
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarResult
import io.github.stephenjoy98.heatmap.tracking.TripDetector
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import androidx.compose.runtime.rememberCoroutineScope
import io.github.stephenjoy98.heatmap.update.UpdateWorker
import io.github.stephenjoy98.heatmap.update.Updater
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import io.github.stephenjoy98.common.ui.SwipeSnackbarHost

class MainActivity : ComponentActivity() {
    /** Friend code from an invite link, waiting to be confirmed. */
    private val invite = MutableStateFlow<String?>(null)
    private val requestedTab = MutableStateFlow<Int?>(null)
    private val openFriends = MutableStateFlow(false)
    /** A page a notification asked for ([PAGE_UPDATES], [PAGE_CHANGELOG]), waiting to be opened. */
    private val requestedPage = MutableStateFlow<String?>(null)
    private var stoppedAt = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Once, here: app-common's AppTheme gives the status icons the app's own theme (2.88.0). Calling it again from Compose, as
        // before, took the keyboard away from a page that had just asked for it.
        enableEdgeToEdge()
        handleIntent(intent)
        setContent {
            val dark = isDarkTheme()
            TickerTheme(dark) {
                val onboarded by Prefs.onboarded.collectAsStateWithLifecycle()
                androidx.compose.foundation.layout.Box {
                    if (onboarded) AppScaffold(invite, requestedTab, openFriends, requestedPage) else OnboardingScreen()
                    // Google's question for Drive right after signing in (the backup, 2.88.0).
                    AskDriveAtStart()
                    // The winter theme's snow falls in front of everything (app-common; off outside December to February).
                    io.github.stephenjoy98.common.winter.Snowfall()
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        Updater.inForeground = true
        // An update still "installing" when you come back means Android's confirmation was missed: offer it again.
        if (Updater.resumeMissedInstall()) UpdatePrompt.offeredThisSession = false
    }

    override fun onPause() {
        super.onPause()
        Updater.inForeground = false
    }

    override fun onStart() {
        super.onStart()
        // Back after a while away counts as opening the app again: a new version may be offered once more.
        if (stoppedAt > 0 && System.currentTimeMillis() - stoppedAt > NEW_SESSION_AFTER_MS) UpdatePrompt.offeredThisSession = false
        // What my other apps chose on their Localization page, when "Same in all my apps" is on. Here, not in the Application:
        // the other apps' providers are only worth asking when someone is looking.
        lifecycleScope.launch { runCatching { SharedSettings.pull(this@MainActivity) } }
    }

    override fun onStop() {
        super.onStop()
        stoppedAt = System.currentTimeMillis()
        // "What kind of trip is this?" still unanswered: ask in a notification instead.
        FastTrip.notify(this)
        // An update downloaded while you were using the app installs once you leave it.
        if (Prefs.autoUpdate.value) {
            val app = applicationContext
            CoroutineScope(Dispatchers.IO).launch { Updater.installIfWaiting(app) }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        intent ?: return
        intent.data?.takeIf { it.scheme == "locationticker" && it.host == "friend" }?.let { uri ->
            Account.parseCode(uri.toString())?.let {
                invite.value = it
                openFriends.value = true
            }
        }
        if (intent.hasExtra(EXTRA_TAB)) requestedTab.value = intent.getIntExtra(EXTRA_TAB, TAB_MAP)
        intent.getStringExtra(EXTRA_PAGE)?.let { requestedPage.value = it }
        // Handled once: coming back to the activity later shouldn't open it again.
        intent.removeExtra(EXTRA_PAGE)
    }

    companion object {
        const val EXTRA_TAB = "tab"
        const val EXTRA_PAGE = "page"
        private const val NEW_SESSION_AFTER_MS = 30 * 60_000L
        const val PAGE_UPDATES = "updates"
        const val PAGE_CHANGELOG = "changelog"
        const val PAGE_QUESTIONS = "questions"
        /** The map tab, uncovered (the widget's recording status). */
        const val PAGE_MAP = "map"
        /** The map with every travel mode to pick for the fast trip you're on ("Something else"). */
        const val PAGE_TRIP_TYPE = "trip-type"

        /**
         * What a notification opens: the app on [page] (or just the app). Each page gets its own request code
         * and action, so Android keeps their PendingIntents apart; otherwise one notification's page would
         * replace every other's, since extras don't make intents different.
         */
        fun openIntent(context: Context, page: String? = null): PendingIntent {
            val code = when (page) {
                PAGE_UPDATES -> 10
                PAGE_CHANGELOG -> 11
                PAGE_QUESTIONS -> 12
                PAGE_MAP -> 15
                PAGE_TRIP_TYPE -> 16
                else -> 13
            }
            val intent = Intent(context, MainActivity::class.java)
                .setAction("${context.packageName}.OPEN${page?.let { ".$it" } ?: ""}")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            if (page != null) intent.putExtra(EXTRA_PAGE, page)
            return PendingIntent.getActivity(context, code, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }
        const val TAB_MAP = 0
        const val TAB_TIMELINE = 1
        const val TAB_REVIEW = 2
        const val TAB_SETTINGS = 3
    }
}

/** Questions waiting on the Timeline, shown as a badge on the account button. */
val LocalReviewCount = compositionLocalOf { 0 }

@Composable
private fun AppScaffold(
    invite: MutableStateFlow<String?>,
    requestedTab: MutableStateFlow<Int?>,
    openFriends: MutableStateFlow<Boolean>,
    requestedPage: MutableStateFlow<String?>,
) {
    val context = LocalContext.current
    val store = remember { PointStore.get(context) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    var tab by rememberSaveable { mutableIntStateOf(MainActivity.TAB_MAP) }
    val stack = rememberPageStack()
    val tabState = rememberSaveableStateHolder()
    var comparing by remember { mutableStateOf<Friend?>(null) }
    var viewingFriend by remember { mutableStateOf<Friend?>(null) }
    var confirmExit by remember { mutableStateOf(false) }
    // After an update, the changes since the version the user last saw.
    var whatsNew by remember {
        mutableStateOf(Changelog.whatsNew(Changelog.load(context), Prefs.lastSeenVersion, BuildConfig.VERSION_NAME))
    }
    val friendsRequested by openFriends.collectAsStateWithLifecycle()
    var resumeTick by remember { mutableIntStateOf(0) }
    val pendingInvite by invite.collectAsStateWithLifecycle()
    val wantedTab by requestedTab.collectAsStateWithLifecycle()
    val wantedPage by requestedPage.collectAsStateWithLifecycle()
    val user by Account.user.collectAsStateWithLifecycle()
    val tracking by Prefs.tracking.collectAsStateWithLifecycle()
    val changes by store.changes.collectAsStateWithLifecycle()
    val questions by produceState(0, changes, resumeTick) {
        value = withContext(Dispatchers.IO) { store.tripsNeedingReview().size + store.openRoadQuestions().size + store.openLevelQuestions().size }
    }

    // Back, when no page is open: from another tab go to the map; on the map, ask before leaving.
    // Pages handle their own back (with the predictive animation) inside PageHost.
    BackHandler(enabled = stack.pages.isEmpty() && tab != MainActivity.TAB_MAP) { tab = MainActivity.TAB_MAP }
    BackHandler(enabled = stack.pages.isEmpty() && tab == MainActivity.TAB_MAP) { confirmExit = true }

    LaunchedEffect(friendsRequested) {
        if (friendsRequested) {
            stack.push(Page.FRIENDS)
            openFriends.value = false
        }
    }

    // From a notification: Settings › Updates for a new version, the changelog after an update.
    LaunchedEffect(wantedPage) {
        when (wantedPage) {
            MainActivity.PAGE_UPDATES -> {
                // Back from it goes to Settings, where it lives.
                tab = MainActivity.TAB_SETTINGS
                stack.clear()
                stack.push(Page.UPDATES)
            }
            MainActivity.PAGE_QUESTIONS -> {
                TimelineTabs.questions = true
                tab = MainActivity.TAB_TIMELINE
                // Questions live on a tab, so close any pages covering it.
                stack.clear()
            }
            MainActivity.PAGE_MAP, MainActivity.PAGE_TRIP_TYPE -> {
                if (wantedPage == MainActivity.PAGE_TRIP_TYPE) FastTrip.openAll()
                tab = MainActivity.TAB_MAP
                stack.clear()
            }
            MainActivity.PAGE_CHANGELOG -> {
                // The full changelog replaces the "What's new" popup.
                Prefs.setLastSeenVersion(BuildConfig.VERSION_NAME)
                whatsNew = emptyList()
                stack.push(Page.CHANGELOG)
            }
        }
        requestedPage.value = null
    }

    LaunchedEffect(wantedTab) {
        wantedTab?.let {
            if (it == MainActivity.TAB_REVIEW) stack.push(Page.REVIEW) else tab = it
            requestedTab.value = null
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) resumeTick++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // Catch up on trip detection, sync and back up whenever the app comes to the front.
    LaunchedEffect(resumeTick) {
        withContext(Dispatchers.IO) {
            TripDetector.process(context)
            // Keeps km explored current, so the profile opens without recalculating it.
            store.updateExplored()
        }
        RoadSnapWorker.runNow(context)
        UpdateWorker.runNow(context)
        if (user != null) SyncWorker.runNow(context, appOpen = true)
    }

    LaunchedEffect(Unit) {
        if (whatsNew.isEmpty()) Prefs.setLastSeenVersion(BuildConfig.VERSION_NAME)
    }
    // Sheets for "What's new" and a new version slide up only on the map screen, never over another page.
    val onHome = stack.pages.isEmpty() && tab == MainActivity.TAB_MAP
    if (whatsNew.isNotEmpty() && onHome) {
        // app-common's short What's new (2.77.0): each change in a few words, All the notes for the full text.
        WhatsNewSheet(whatsNew) {
            Prefs.setLastSeenVersion(BuildConfig.VERSION_NAME)
            Attention.changelogSeen()
            whatsNew = emptyList()
        }
    }

    // A newer version, offered with its changelog once per app session (not on top of "What's new").
    val fastTrip by FastTrip.question.collectAsStateWithLifecycle()
    if (whatsNew.isEmpty()) UpdateSheet(onHome && fastTrip == null)

    // On a flight or a fast train: what kind of trip is this?
    if (whatsNew.isEmpty()) {
        FastTripSheet(onHome) { mode ->
            scope.launch {
                val until = if (mode.kind == TravelMode.Kind.AIR) "until you land" else "until you stop"
                val result = snackbar.showSnackbar("Filed as ${mode.label} $until", "Undo", duration = SnackbarDuration.Long)
                if (result == SnackbarResult.ActionPerformed) FastTrip.undo(context.applicationContext)
            }
        }
    }

    if (confirmExit) {
        val activity = context.findActivity()
        WideAlertDialog(
            onDismiss = { confirmExit = false },
            title = "Exit Location Ticker?",
            confirm = {
                TextButton(onClick = tapped {
                    confirmExit = false
                    activity?.finish()
                }) { Text("Exit") }
            },
            dismiss = { TextButton(onClick = tapped { confirmExit = false }) { Text("Stay") } },
            text = {
                Text(if (tracking) "Recording keeps going in the background." else "Recording is paused.")
            },
        )
    }

    val openMenu = { stack.push(Page.ACCOUNT) }
    LaunchedEffect(tab) {
        if (tab == MainActivity.TAB_TIMELINE) Attention.seen(Attention.TIMELINE)
        if (tab != MainActivity.TAB_MAP) MapChrome.fullscreen = false
    }

    CompositionLocalProvider(LocalReviewCount provides questions) {
        PageHost(
            stack = stack,
            base = {
                Scaffold(
                    modifier = Modifier.fillMaxSize(),
                    contentWindowInsets = WindowInsets(0),
                    snackbarHost = { SwipeSnackbarHost(snackbar) },
                    bottomBar = {
                        // Slides away while the map is full screen, and back, on the controls' spring.
                        val barShown = !(tab == MainActivity.TAB_MAP && MapChrome.fullscreen)
                        AnimatedVisibility(
                            visible = barShown,
                            enter = slideInVertically(FULLSCREEN_SPRING_OFFSET) { it },
                            exit = slideOutVertically(FULLSCREEN_SPRING_OFFSET) { it },
                        ) {
                            // app-common's dock, the same in every app: Map on the left, Settings on the right,
                            // Timeline between (it was a Material bottom bar until 2.77.0).
                            AppDock(
                                home = DockTab("Map", R.drawable.ic_place),
                                middle = listOf(
                                    DockTab("Timeline", R.drawable.ic_date_range) {
                                        // Questions wait on the Timeline's Questions tab.
                                        // Otherwise "New" while it has changes you haven't opened it to see.
                                        if (questions > 0) Badge { Text(if (questions > 99) "99+" else questions.toString()) }
                                        else if (Attention.isNew(Attention.TIMELINE)) NewMarker()
                                    },
                                ),
                                settings = DockTab("Settings", R.drawable.ic_settings) {
                                    if (Attention.updateWaiting() || Attention.changelogUnread()) Badge()
                                    else if (Attention.anyNew(Attention.SETTINGS)) NewMarker()
                                },
                                selected = when (tab) { MainActivity.TAB_TIMELINE -> 1; MainActivity.TAB_SETTINGS -> 2; else -> 0 },
                                onSelect = { i ->
                                    when (i) {
                                        0 -> tab = MainActivity.TAB_MAP
                                        1 -> tab = MainActivity.TAB_TIMELINE
                                        else -> tab = MainActivity.TAB_SETTINGS
                                    }
                                },
                                // Start and stop recording from any tab, beside the pill (2.78.0).
                                actions = {
                                    RecordDockButton(onDenied = {
                                        scope.launch { snackbar.showSnackbar("Location permission is needed to record your position") }
                                    })
                                },
                            )
                        }
                    },
                ) { padding ->
                    // No crossfade: map views can't fade like the rest of the UI, so the tabs switch instantly.
                    // Each tab's map stays loaded (see AppMap's cacheKey), so coming back shows it straight away.
                    // Each tab keeps its place (map position, Timeline day) while you're on the other one.
                    tabState.SaveableStateProvider(tab) {
                        when (tab) {
                            MainActivity.TAB_TIMELINE -> TimelineScreen(padding, resumeTick, onProfile = openMenu)
                            MainActivity.TAB_SETTINGS -> SettingsScreen(padding, snackbar, stack::push)
                            else -> MapScreen(padding, snackbar, resumeTick, onOpenProfile = openMenu)
                        }
                    }
                }
            },
            page = { p ->
                val back = { stack.pop() }
                when (p) {
                    Page.ACCOUNT -> AccountScreen(
                        reviewCount = questions,
                        onBack = back,
                        onProfile = { stack.push(Page.PROFILE) },
                        onFriends = { stack.push(Page.FRIENDS) },
                        onBackup = { stack.push(Page.BACKUP) },
                        onReview = { stack.push(Page.REVIEW) },
                        onQuestions = {
                            TimelineTabs.questions = true
                            tab = MainActivity.TAB_TIMELINE
                            stack.pop()
                        },
                    )
                    Page.PROFILE -> ProfileScreen(
                        resumeTick = resumeTick,
                        onBack = back,
                        onExplore = { stack.push(Page.REVIEW) },
                    )
                    Page.FRIENDS -> Scaffold(snackbarHost = { SwipeSnackbarHost(snackbar) }, contentWindowInsets = WindowInsets(0)) { padding ->
                        FriendsScreen(
                            contentPadding = padding,
                            snackbar = snackbar,
                            pendingInvite = pendingInvite,
                            onInviteHandled = { invite.value = null },
                            onOpenFriend = {
                                viewingFriend = it
                                stack.push(Page.FRIEND)
                            },
                            onBack = back,
                        )
                    }
                    Page.BACKUP -> BackupScreen(back)
                    Page.LOOK -> LookScreen(back)
                    Page.LOCALIZATION -> LocalizationScreen(back)
                    Page.RECORDING -> RecordingScreen(stack::push, back)
                    Page.PLACES -> PlacesScreen(back)
                    Page.BATTERY -> BatteryScreen(back)
                    Page.MAP_SETTINGS -> MapSettingsScreen(store, stack::push, back)
                    Page.MODES -> ModesScreen(back)
                    Page.INSIGHT_SETTINGS -> InsightSettingsScreen(back)
                    Page.PERMISSIONS -> PermissionsScreen(store, resumeTick, back)
                    Page.UPDATES -> UpdatesScreen(resumeTick, onChangelog = { stack.push(Page.CHANGELOG) }, onBack = back)
                    Page.ABOUT -> AboutScreen(onBack = back, onChangelog = { stack.push(Page.CHANGELOG) }, onFeatures = { stack.push(Page.FEATURES) })
                    Page.FEATURES -> FeaturesScreen(onBack = back)
                    Page.CHANGELOG -> ChangelogScreen(onBack = back)
                    Page.REVIEW -> ReviewScreen(WindowInsets.navigationBars.asPaddingValues(), resumeTick, onBack = back)
                    Page.FRIEND -> {
                        val friend = viewingFriend
                        if (friend != null) {
                            FriendProfileScreen(
                                friend = friend,
                                onBack = back,
                                onCompare = {
                                    comparing = friend
                                    stack.push(Page.COMPARE)
                                },
                            )
                        } else {
                            LaunchedEffect(Unit) { stack.pop() }
                        }
                    }
                    Page.COMPARE -> {
                        val friend = comparing
                        if (friend != null) {
                            CompareScreen(friend, onBack = back)
                        } else {
                            // The friend isn't kept across process death; go back to the list.
                            LaunchedEffect(Unit) { stack.pop() }
                        }
                    }
                }
            },
        )
    }
}
