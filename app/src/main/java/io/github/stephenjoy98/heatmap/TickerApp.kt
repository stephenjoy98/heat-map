package io.github.stephenjoy98.heatmap

import io.github.stephenjoy98.common.localization.Localization

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import io.github.stephenjoy98.heatmap.cloud.Account
import io.github.stephenjoy98.heatmap.cloud.FirebaseGate
import io.github.stephenjoy98.heatmap.cloud.SyncWorker
import io.github.stephenjoy98.heatmap.data.Prefs
import io.github.stephenjoy98.heatmap.data.Geoid
import io.github.stephenjoy98.heatmap.data.PointStore
import io.github.stephenjoy98.heatmap.tracking.LocationTickerService
import io.github.stephenjoy98.heatmap.tracking.FastTrip
import io.github.stephenjoy98.heatmap.tracking.TripDetector
import io.github.stephenjoy98.heatmap.update.UpdateWorker
import io.github.stephenjoy98.heatmap.update.Updater
import io.github.stephenjoy98.heatmap.widget.FollowWidget
import org.maplibre.android.MapLibre

class TickerApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Prefs.init(this)
        // Settings › Localization: the date format, and whether it's the same in my other apps (app-common).
        Localization.init(getSharedPreferences("ticker", MODE_PRIVATE))
        // GPS heights to sea level (Android 14+), and once, the heights recorded before that.
        Geoid.init(this)
        Thread({ runCatching { Geoid.correctHistory(PointStore.get(this)) } }, "geoid").start()

        MapLibre.getInstance(this)

        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(
                LocationTickerService.CHANNEL_ID,
                getString(R.string.channel_name),
                NotificationManager.IMPORTANCE_LOW,
            ).apply { description = getString(R.string.channel_description) }
        )
        nm.createNotificationChannel(
            NotificationChannel(
                TripDetector.QUESTIONS_CHANNEL_ID,
                getString(R.string.questions_channel_name),
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply { description = getString(R.string.questions_channel_description) }
        )

        nm.createNotificationChannel(
            NotificationChannel(FastTrip.CHANNEL_ID, "Fast trips", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Asks what kind of trip it is while you're on a flight or a fast train"
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(Updater.CHANNEL_ID, "Updates", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "New versions of Location Ticker, and when one is ready to install"
            }
        )
        UpdateWorker.schedule(this)

        // The follow me widget shows whether you're recording and how often: redraw it when that changes.
        FollowWidget.watchStatus(this)

        if (FirebaseGate.isConfigured(this)) {
            Account.init(this)
            SyncWorker.schedule(this)
        }
    }
}
