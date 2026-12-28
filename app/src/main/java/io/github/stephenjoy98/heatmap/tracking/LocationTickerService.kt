package io.github.stephenjoy98.heatmap.tracking

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.os.BatteryManager
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.GnssStatus
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.google.android.gms.location.FusedLocationProviderClient
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import io.github.stephenjoy98.heatmap.R
import io.github.stephenjoy98.heatmap.data.LocationPoint
import io.github.stephenjoy98.heatmap.data.PointStore
import io.github.stephenjoy98.heatmap.data.Geoid
import io.github.stephenjoy98.heatmap.data.Prefs
import io.github.stephenjoy98.heatmap.data.Satellites
import com.google.android.gms.location.DetectedActivity
import io.github.stephenjoy98.heatmap.data.SavedPlace
import io.github.stephenjoy98.heatmap.data.PlaceZones
import io.github.stephenjoy98.heatmap.data.TrackRules
import io.github.stephenjoy98.heatmap.data.TravelMode
import io.github.stephenjoy98.heatmap.data.Units
import io.github.stephenjoy98.heatmap.ui.MainActivity
import io.github.stephenjoy98.heatmap.ui.formatInterval
import java.text.DateFormat
import java.util.Date

/**
 * Foreground service that asks for a location fix once per configured interval and stores each one.
 * Every start command (re)applies the current settings, so it is also how interval changes take effect.
 */
class LocationTickerService : Service() {

    private lateinit var fused: FusedLocationProviderClient
    private lateinit var store: PointStore
    private lateinit var worker: HandlerThread
    private lateinit var handler: Handler

    // Only touched on the worker thread.
    private var intervalMs = 60_000L
    private var maxAccuracyM = 100f
    private var lastSavedAt = 0L
    private var lastSavedLat = 0.0
    private var lastSavedLon = 0.0
    // Fixes skipped in a row as GPS jumps (see record).
    private var jumpsInRow = 0
    /** The fix skipped last as a GPS jump, until one is saved: the next one shows whether it was real travel. */
    private var lastSkipped: Location? = null
    /** Metres per second over the last saved hop, to tell whether the next leap is more of the same. */
    private var lastPace: Double? = null
    private var lastDetectedAt = 0L
    private var lastBatteryAt = 0L

    // Automatic interval: recent fixes, and since when they've stayed in one spot. Worker thread only.
    private val recent = ArrayDeque<Location>()
    private var stillSince = 0L

    // The satellites the GPS chip last said it used for a fix ([Satellites.key]s), and when. Worker thread only.
    private var usedSatellites: List<Int> = emptyList()
    private var usedSatellitesAt = 0L
    private var gnssRegistered = false
    private val gnssCallback = object : GnssStatus.Callback() {
        override fun onSatelliteStatusChanged(status: GnssStatus) {
            usedSatellites = (0 until status.satelliteCount)
                .filter { status.usedInFix(it) }
                .map { Satellites.key(status.getConstellationType(it), status.getSvid(it)) }
            usedSatellitesAt = System.currentTimeMillis()
        }
    }

    private val callback = object : LocationCallback() {
        override fun onLocationResult(result: LocationResult) {
            result.locations.forEach(::record)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        fused = LocationServices.getFusedLocationProviderClient(this)
        store = PointStore.get(this)
        worker = HandlerThread("location-ticker").apply { start() }
        handler = Handler(worker.looper)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP || !hasLocationPermission(this)) {
            Prefs.setTracking(false)
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        try {
            ServiceCompat.startForeground(
                this,
                NOTIFICATION_ID,
                buildNotification(null),
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0,
            )
        } catch (e: Exception) {
            // Typically: started from the background without "Allow all the time" location access.
            Prefs.setTracking(false)
            stopSelf()
            return START_NOT_STICKY
        }

        Prefs.setTracking(true)
        ActivityTracker.start(this)
        // Activity changes matter in a fixed interval too: setting off from a saved place speeds recording up.
        ActivityTracker.onChange = { activity -> handler.post { reconsider(activity, null) } }
        PlaceFences.onExit = { handler.post { leavePlace() } }
        PlaceFences.register(this, Prefs.savedPlaces.value)
        requestUpdates()
        watchSatellites()
        return START_STICKY
    }

    @SuppressLint("MissingPermission") // Checked in onStartCommand.
    private fun watchSatellites() {
        if (gnssRegistered) return
        // Only listens: the GPS chip reports while something (our location requests) has it running.
        gnssRegistered = runCatching {
            getSystemService(LocationManager::class.java)?.registerGnssStatusCallback(gnssCallback, handler) == true
        }.getOrDefault(false)
    }

    override fun onDestroy() {
        if (gnssRegistered) runCatching { getSystemService(LocationManager::class.java)?.unregisterGnssStatusCallback(gnssCallback) }
        fused.removeLocationUpdates(callback)
        ActivityTracker.stop(this)
        ActivityTracker.onChange = null
        PlaceFences.unregister(this)
        PlaceFences.onExit = null
        Prefs.setAtPlace(null)
        val app = applicationContext
        handler.post {
            FastTrip.reset(app)
            TripDetector.process(app)
        }
        worker.quitSafely()
        super.onDestroy()
    }

    @SuppressLint("MissingPermission") // Checked in onStartCommand.
    /** The interval to use now: the fixed setting, or in automatic mode the last choice (1 minute to start). */
    @Volatile
    private var autoSec = AutoInterval.UNKNOWN_SEC

    /** At a saved place: the interval to use there instead (slower when settled, quicker once moving). */
    @Volatile
    private var placeSec: Int? = null

    /** The saved place the latest fix was in. */
    private var currentPlace: SavedPlace? = null
    /** Whether the latest fix was outside every saved place. */
    private var fixOutsidePlaces = false
    /** A place just left (by a fix or Android's geofence) that a clearly-outside fix hasn't confirmed yet. */
    private var leaving: SavedPlace? = null
    /** Follow me was turned on by leaving a place, so being back at any saved place turns it off again. */
    private var followFromLeaving = false

    private fun requestUpdates() {
        // Follow me on the map: every second, with GPS, until it's turned off.
        val boost = Prefs.followBoost.value
        val seconds = if (boost) FOLLOW_SEC else placeSec ?: if (Prefs.autoInterval.value) autoSec else Prefs.intervalSec.value
        Prefs.setLiveIntervalSec(seconds)
        val interval = seconds * 1000L
        // Settled at a saved place, Wi-Fi and cell positioning are plenty and use much less battery.
        val settled = !boost && placeSec != null && placeSec!! >= PLACE_WATCH_SEC * 2
        val highAccuracy = boost || (Prefs.highAccuracy.value && !settled)
        handler.post {
            intervalMs = interval
            maxAccuracyM = accuracyLimitM(highAccuracy)
            if (lastSavedAt == 0L) {
                store.latest()?.let {
                    lastSavedAt = it.time
                    lastSavedLat = it.lat
                    lastSavedLon = it.lon
                }
            }
        }

        val priority = if (highAccuracy) Priority.PRIORITY_HIGH_ACCURACY else Priority.PRIORITY_BALANCED_POWER_ACCURACY
        val request = LocationRequest.Builder(priority, interval)
            .setMinUpdateIntervalMillis(interval)
            .setWaitForAccurateLocation(false)
            .build()
        fused.removeLocationUpdates(callback)
        fused.requestLocationUpdates(request, callback, worker.looper)
    }

    private fun sampleBattery(now: Long) {
        val status = registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return
        val level = status.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = status.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        if (level < 0 || scale <= 0) return
        val charging = status.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        val counter = getSystemService(BatteryManager::class.java)
            ?.getLongProperty(BatteryManager.BATTERY_PROPERTY_CHARGE_COUNTER)
            ?.takeIf { it > 0 && it != Long.MIN_VALUE } ?: 0L
        val screenOn = getSystemService(PowerManager::class.java)?.isInteractive ?: true
        store.logBattery(now, level * 100f / scale, counter, charging, screenOn, intervalMs)
    }

    private fun record(location: Location) {
        if (location.hasAccuracy() && location.accuracy > maxAccuracyM) return
        // The fused provider can deliver early (e.g. when another app asks for location); keep the set pace.
        if (location.time - lastSavedAt < intervalMs * 9 / 10) return
        // A fix that leaps further than anything could travel since the last one is a GPS jump (common at
        // speed, near tall buildings and under bridges): skip it, so routes don't break or sprout spikes. If
        // fixes keep landing far away, the phone really is somewhere else, so they're kept again. A plane or a fast
        // train is as quick as a small jump, but GPS measures its speed and the next fix goes on the same way.
        val dt = (location.time - lastSavedAt) / 1000.0
        if (lastSavedAt > 0 && dt in 0.0..JUMP_WINDOW_SEC && jumpsInRow < MAX_JUMPS_SKIPPED) {
            val meters = TrackRules.distanceMeters(lastSavedLat, lastSavedLon, location.latitude, location.longitude)
            val speed = meters / dt.coerceAtLeast(1.0)
            if (meters > JUMP_MIN_M && speed > JUMP_SPEED_MPS && !isRealTravel(location, speed)) {
                jumpsInRow++
                lastSkipped = location
                return
            }
        }
        jumpsInRow = 0
        lastSkipped = null

        val saved = store.insert(
            LocationPoint(
                time = location.time,
                lat = location.latitude,
                lon = location.longitude,
                accuracy = if (location.hasAccuracy()) location.accuracy else 0f,
                intervalMs = intervalMs.toInt(),
                activity = ActivityTracker.current,
                // The mode picked for the trip being taken right now, if any; the trip detector follows it.
                mode = Prefs.currentMode.value ?: TravelMode.UNKNOWN.id,
                // On the recording thread, so the geoid map can be read here if this area's offset isn't known yet.
                altitude = location.also { Geoid.offset(it.latitude, it.longitude) }.let { altitudeOf(it) },
            )
        )
        if (lastSavedAt > 0) {
            val meters = TrackRules.distanceMeters(lastSavedLat, lastSavedLon, location.latitude, location.longitude)
            FastTrip.onDot(this, location.time, meters, dt)
            lastPace = if (dt in 0.0..JUMP_WINDOW_SEC) meters / dt.coerceAtLeast(1.0) else null
        }
        lastSavedAt = location.time
        lastSavedLat = location.latitude
        lastSavedLon = location.longitude
        // The satellites behind this fix, if the GPS chip reported them just now (not for Wi-Fi or cell fixes).
        if (saved && System.currentTimeMillis() - usedSatellitesAt < SATELLITES_FRESH_MS) {
            runCatching { store.logSatellites(location.time, usedSatellites) }
        }
        // About once a minute, note the battery, so Settings can show what each interval uses.
        val now = System.currentTimeMillis()
        if (now - lastBatteryAt >= 60_000L) {
            lastBatteryAt = now
            runCatching { sampleBattery(now) }
        }

        val place = PlaceZones.find(Prefs.savedPlaces.value, location.latitude, location.longitude, currentPlace)
        if (place?.id != currentPlace?.id) {
            // Only a real arrival from outside, not the first fix after starting at home (follow me would end at once).
            // Follow me started by leaving counts too, whatever the last fix said.
            val arrived = place != null && currentPlace == null && (fixOutsidePlaces || followFromLeaving)
            currentPlace?.takeIf { place == null }?.let { leaving = it }
            currentPlace = place
            Prefs.setAtPlace(place)
            // Arriving at a saved place: follow me ends and recording goes automatic (it slows down while you stay).
            if (arrived && (Prefs.followBoost.value || !Prefs.autoInterval.value)) {
                followFromLeaving = false
                Prefs.setFollowBoost(false)
                FollowMode.autoRecording()
                requestUpdates()
            }
        }
        // Leaving only counts once a fix is clearly outside the place, not on one wobbly fix or a geofence alone.
        leaving?.let { left ->
            when {
                place != null -> leaving = null
                PlaceZones.clearlyOutside(left, location.latitude, location.longitude, location.accuracy) -> {
                    leaving = null
                    followOnLeaving(left)
                }
            }
        }
        fixOutsidePlaces = place == null
        reconsider(ActivityTracker.current, location)

        // Look for finished trips every couple of minutes rather than on every fix.
        if (location.time - lastDetectedAt > 2 * 60_000L) {
            lastDetectedAt = location.time
            TripDetector.process(this)
        }

        getSystemService(NotificationManager::class.java)
            .notify(NOTIFICATION_ID, buildNotification(location))
    }

    /** See [TrackRules.isRealSpeed]. */
    private fun isRealTravel(location: Location, speed: Double): Boolean {
        val sinceSkipped = lastSkipped?.let { s ->
            val seconds = (location.time - s.time) / 1000.0
            if (seconds <= 0) null
            else TrackRules.distanceMeters(s.latitude, s.longitude, location.latitude, location.longitude) / seconds.coerceAtLeast(1.0)
        }
        return TrackRules.isRealSpeed(speed, if (location.hasSpeed()) location.speed.toDouble() else null, sinceSkipped ?: lastPace)
    }

    /** Automatic mode: picks a new interval from activity, speed and stillness; re-requests if it changed. */
    private fun reconsider(activity: Int, fix: Location?) {
        if (fix != null) {
            recent.addLast(fix)
            // Judge stillness over about the last minute, however often fixes come (every second when
            // driving, every minute when long still), keeping at least three fixes.
            while (recent.size > 3 && fix.time - recent.first().time > STILL_WINDOW_MS) recent.removeFirst()
            while (recent.size > 120) recent.removeFirst()
            val anchor = recent.first()
            val allClose = recent.all { it.distanceTo(anchor) < 40f }
            stillSince = if (allClose && recent.size >= 3) (if (stillSince == 0L) anchor.time else stillSince) else 0L
        }
        val last = recent.lastOrNull()
        val prev = recent.getOrNull(recent.size - 2)
        val paceNow = lastPace?.toFloat()
        val speed = when {
            // Saved, so it was real travel (see record), even if the fix itself says 0.
            paceNow != null && paceNow > JUMP_SPEED_MPS -> paceNow
            last != null && last.hasSpeed() -> last.speed
            last != null && prev != null && last.time > prev.time -> last.distanceTo(prev) / ((last.time - prev.time) / 1000f)
            else -> null
        }
        val stillFor = if (stillSince > 0L && last != null) last.time - stillSince else 0L
        val auto = Prefs.autoInterval.value
        val chosen = if (auto) AutoInterval.choose(activity, speed, stillFor, Prefs.powerProfile.value) else autoSec
        // At a saved place: its slow interval while settled; once moving, often enough to notice leaving
        // (about every 20 s) without tracing every step around the house. Outside, the usual interval.
        val base = if (auto) chosen else Prefs.intervalSec.value
        val place = currentPlace
        val moving = activity in MOVING_ACTIVITIES || (speed ?: 0f) > 0.7f
        val atPlace = when {
            place == null -> null
            moving -> if (auto) maxOf(base, PLACE_WATCH_SEC) else null
            else -> maxOf(base, place.intervalSec)
        }
        if (chosen != autoSec || atPlace != placeSec) {
            autoSec = chosen
            placeSec = atPlace
            ContextCompat.getMainExecutor(this).execute { if (Prefs.tracking.value) requestUpdates() }
        }
    }

    /** Leaving a place set to "Follow me when I leave": follow me goes on (recording every second). */
    private fun followOnLeaving(place: SavedPlace) {
        val now = Prefs.savedPlaces.value.firstOrNull { it.id == place.id } ?: return
        if (now.followOnLeave && !Prefs.followBoost.value) {
            followFromLeaving = true
            FollowMode.set(this, true)
        }
    }

    /** Android says you've left a saved place: record at the usual pace straight away. */
    private fun leavePlace() {
        if (currentPlace == null && placeSec == null) return
        // Android's geofence can say "left" while you're still inside; the next fixes confirm it (see onFix).
        currentPlace?.let { leaving = it }
        currentPlace = null
        Prefs.setAtPlace(null)
        reconsider(ActivityTracker.current, null)
    }

    private fun buildNotification(last: Location?): Notification {
        // Just opens the app, as it was.
        val open = MainActivity.openIntent(this)
        val stop = PendingIntent.getService(
            this, 1,
            Intent(this, LocationTickerService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE,
        )
        val every = (if (Prefs.autoInterval.value) "Auto · every " else "Every ") + formatInterval(Prefs.liveIntervalSec.value)
        val text = if (last == null) {
            "$every · waiting for first fix"
        } else {
            val time = DateFormat.getTimeInstance(DateFormat.MEDIUM).format(Date(last.time))
            "$every · last fix $time (±${Units.length(last.accuracy.toDouble())})"
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_ticker)
            .setContentTitle("Recording location")
            .setContentText(text)
            .setContentIntent(open)
            .addAction(0, "Stop", stop)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
    }

    companion object {
        // How often to record at a saved place once you start moving, to catch leaving it.
        private const val PLACE_WATCH_SEC = 20
        private const val FOLLOW_SEC = 1
        private val MOVING_ACTIVITIES = setOf(
            DetectedActivity.IN_VEHICLE, DetectedActivity.ON_BICYCLE, DetectedActivity.WALKING,
            DetectedActivity.RUNNING, DetectedActivity.ON_FOOT,
        )

        private const val STILL_WINDOW_MS = 60_000L

        /**
         * Height above sea level: Android's own figure where the fix has one, else the GPS (ellipsoid) height moved to
         * sea level with Geoid (Android 14+; worked out in the background the first time in an area), or with the
         * offset set by matching the ground on older phones. Null with no height at all.
         */
        fun altitudeOf(location: Location): Double? = when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE && location.hasMslAltitude() -> location.mslAltitudeMeters
            location.hasAltitude() -> location.altitude + (
                if (Geoid.supported) Geoid.cachedOffset(location.latitude, location.longitude) ?: 0.0 else Geoid.manualOffset
            )
            else -> null
        }

        private const val SATELLITES_FRESH_MS = 15_000L
        // Jumps: faster than ~200 km/h with nothing to show it was real, at least 150 m, within a minute of the last fix;
        // at most 5 skipped in a row.
        private const val JUMP_SPEED_MPS = 55.0
        private const val JUMP_MIN_M = 150.0
        private const val JUMP_WINDOW_SEC = 60.0
        private const val MAX_JUMPS_SKIPPED = 5

        const val CHANNEL_ID = "recording"
        private const val NOTIFICATION_ID = 1
        private const val ACTION_STOP = "io.github.stephenjoy98.heatmap.STOP"

        /** Fixes less accurate than this (in metres) aren't recorded. */
        fun accuracyLimitM(highAccuracy: Boolean): Float = if (highAccuracy) 100f else 500f

        fun hasLocationPermission(context: Context): Boolean =
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) ==
                PackageManager.PERMISSION_GRANTED

        fun hasBackgroundPermission(context: Context): Boolean =
            Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION) ==
                PackageManager.PERMISSION_GRANTED

        /** Starts recording, or applies changed settings if it is already running. */
        fun start(context: Context) {
            Prefs.setTracking(true)
            ContextCompat.startForegroundService(context, Intent(context, LocationTickerService::class.java))
        }

        fun stop(context: Context) {
            Prefs.setTracking(false)
            // Stopping recording ends follow me too, so the next recording starts at the usual interval.
            Prefs.setFollowBoost(false)
            context.stopService(Intent(context, LocationTickerService::class.java))
        }
    }
}
