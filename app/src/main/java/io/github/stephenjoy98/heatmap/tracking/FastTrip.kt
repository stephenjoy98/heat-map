package io.github.stephenjoy98.heatmap.tracking

import android.Manifest
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import io.github.stephenjoy98.heatmap.R
import io.github.stephenjoy98.heatmap.data.PointStore
import io.github.stephenjoy98.heatmap.data.Prefs
import io.github.stephenjoy98.heatmap.data.TravelMode
import io.github.stephenjoy98.heatmap.data.Units
import io.github.stephenjoy98.heatmap.ui.MainActivity
import io.github.stephenjoy98.heatmap.update.Updater
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * "What kind of trip is this?", asked once per trip while you're going faster than any drive: a sheet over the map
 * with the app open (`ui/FastTripSheet`), else a notification with the same choices. The pick is the "right now" mode
 * ([Prefs.currentMode]) until the trip ends, and the fast dots already recorded get it too. Without an answer the trip
 * goes to the Questions tab like any other.
 */
object FastTrip {
    /** An open question: going about [kmh], fast since [since] (ms). */
    data class Question(val kmh: Double, val since: Long)

    private class Pick(val mode: TravelMode, val since: Long)

    const val CHANNEL_ID = "fast_trip"
    private const val NOTIFICATION_ID = 7

    private val _question = MutableStateFlow<Question?>(null)
    val question: StateFlow<Question?> = _question

    private val _showAll = MutableStateFlow(false)
    /** "Something else" was tapped on the notification: the sheet opens on every travel mode. */
    val showAll: StateFlow<Boolean> = _showAll

    private var watch = FastTripWatch()
    private var lastPick: Pick? = null
    // Tagging dots happens off the main thread; Undo straight after a pick must wait for it.
    private val scope = CoroutineScope(Dispatchers.IO)
    private val tagging = Mutex()

    /** What the trip most likely is at [kmh], or null if neither Flight nor Train is there any more. */
    fun guess(kmh: Double): TravelMode? =
        if (kmh / 3.6 > FastTripWatch.FLIGHT_MPS) TravelMode.flight ?: TravelMode.train else TravelMode.train ?: TravelMode.flight

    /** The modes offered straight away, likeliest first. */
    fun choices(kmh: Double): List<TravelMode> =
        listOfNotNull(guess(kmh), TravelMode.flight, TravelMode.train, TravelMode.DRIVE).distinct()

    /** Every recorded dot, from the recording thread: [meters] and [seconds] since the one before. */
    fun onDot(context: Context, time: Long, meters: Double, seconds: Double) {
        val open = _question.value
        val picked = Prefs.currentModeUntilSlow
        val mode = if (picked) Prefs.currentMode.value?.let { TravelMode.fromId(it) } else open?.let { guess(it.kmh) }
        val kmh = if (seconds > 0) meters / seconds * 3.6 else 0.0
        when (watch.step(time, meters, seconds, picked, mode?.kind == TravelMode.Kind.AIR)) {
            FastTripWatch.Event.ASK -> {
                // You already said what trip this is, in the recording sheet.
                if (Prefs.currentMode.value != null) return
                _question.value = Question(kmh, watch.fastSince)
                if (!Updater.inForeground) notify(context)
            }
            FastTripWatch.Event.OVER -> {
                close(context)
                if (picked) Prefs.setCurrentMode(null)
            }
            FastTripWatch.Event.NONE -> when {
                open == null -> Unit
                // Answered in the recording sheet instead.
                Prefs.currentMode.value != null -> close(context)
                // Ten at a time: the sheet shows the speed, and a new figure every second would be restless.
                seconds <= 60 && kmh / 3.6 > FastTripWatch.FAST_MPS && kotlin.math.abs(kmh - open.kmh) > 10 ->
                    _question.value = open.copy(kmh = kmh)
            }
        }
    }

    /** Files this trip under [mode] until it ends, the fast dots so far included. */
    fun pick(context: Context, mode: TravelMode) {
        val since = _question.value?.since ?: return
        lastPick = Pick(mode, since)
        Prefs.setCurrentMode(mode, untilSlow = true)
        close(context)
        val store = PointStore.get(context)
        scope.launch { tagging.withLock { store.retagPending(since, TravelMode.UNKNOWN, mode) } }
    }

    /** Takes the last pick back: the trip is asked about in the Questions tab once it's over. */
    fun undo(context: Context) {
        val p = lastPick ?: return
        lastPick = null
        if (Prefs.currentModeUntilSlow) Prefs.setCurrentMode(null)
        val store = PointStore.get(context)
        scope.launch { tagging.withLock { store.retagPending(p.since, p.mode, TravelMode.UNKNOWN) } }
    }

    /** "Not now", or the trip or recording ended: the question goes away. */
    fun close(context: Context) {
        _question.value = null
        _showAll.value = false
        hideNotification(context)
    }

    /** Recording stopped: the next trip starts afresh. */
    fun reset(context: Context) {
        close(context)
        watch = FastTripWatch()
    }

    fun openAll() {
        _showAll.value = _question.value != null
    }

    fun hideNotification(context: Context) = NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)

    /** "You're going about 870 km/h", to the nearest ten. */
    fun speedText(kmh: Double) = "You're going about ${Units.speedRounded(kmh)}"

    /** Asks in a notification; does nothing without an open question (or permission to notify). */
    fun notify(context: Context) {
        val q = _question.value ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_ticker)
            .setContentTitle("What kind of trip is this?")
            .setContentText(speedText(q.kmh))
            .setContentIntent(MainActivity.openIntent(context, MainActivity.PAGE_MAP))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
        // Android shows three buttons at most.
        choices(q.kmh).filter { it != TravelMode.DRIVE }.take(2).forEach { mode ->
            val intent = Intent(context, FastTripReceiver::class.java).putExtra(FastTripReceiver.EXTRA_MODE, mode.id)
            builder.addAction(
                0, mode.label,
                // Its own request code: extras alone don't keep two PendingIntents apart.
                PendingIntent.getBroadcast(context, 100 + mode.id, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT),
            )
        }
        builder.addAction(0, "Something else", MainActivity.openIntent(context, MainActivity.PAGE_TRIP_TYPE))
        runCatching { NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, builder.build()) }
    }
}

/** A travel mode tapped on the notification. */
class FastTripReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getIntExtra(EXTRA_MODE, -1)
        TravelMode.entries.firstOrNull { it.id == id }?.let { FastTrip.pick(context.applicationContext, it) }
        FastTrip.hideNotification(context)
    }

    companion object {
        const val EXTRA_MODE = "mode"
    }
}
