package io.github.stephenjoy98.heatmap.cloud

import android.content.Context
import com.google.firebase.auth.FirebaseAuth
import io.github.stephenjoy98.common.settings.PhoneStorage
import io.github.stephenjoy98.common.settings.StoragePart
import io.github.stephenjoy98.heatmap.data.PointStore
import io.github.stephenjoy98.heatmap.data.Prefs
import kotlin.math.ceil

/**
 * How much space Location Ticker uses on the phone and in the cloud, and how much is left.
 *
 * On the phone the numbers are exact (file sizes and the storage's free space). For the cloud, Firebase doesn't
 * tell an app how much it stores, so it's worked out from what the app uploads, using Firestore's published
 * rules for document sizes: each number takes 8 bytes, each text its length plus one, plus the document's name
 * and a little overhead. The free Spark plan includes 1 GiB of Firestore storage for the whole Firebase project.
 */
object StorageUsage {
    class Cloud(val backupBytes: Long, val routeBytes: Long)

    // Must match Backup: dots per backup document, and the arrays each document holds per dot.
    private const val POINTS_PER_DOC = 4_000 // Same as Backup.
    private val BACKUP_FIELDS = listOf("t", "la", "lo", "ac", "iv", "at", "md", "al")
    private const val NUMBER_BYTES = 8
    private const val DOC_OVERHEAD = 32
    // An encoded polyline takes about 6 characters per point.
    private const val POLYLINE_CHARS_PER_POINT = 6

    /** The history and the caches are named; app-common measures the rest. Call off the main thread. */
    fun phone(context: Context): PhoneStorage {
        val database = listOf("points.db", "points.db-wal", "points.db-shm", "points.db-journal").sumOf { context.getDatabasePath(it).length() }
        return PhoneStorage.measure(context, listOf(StoragePart("Your history", database)), cache = "Map and picture cache")
    }

    /** An estimate of what the backup and shared routes take in Firestore. Call off the main thread. */
    fun cloud(context: Context): Cloud {
        val store = PointStore.get(context)
        val uid = FirebaseAuth.getInstance().currentUser?.uid ?: ""
        fun name(vararg segments: String) = segments.sumOf { it.length + 1 } + 16
        val fieldNames = BACKUP_FIELDS.sumOf { it.length + 1 }
        var backup = 0L
        for (n in store.pointsPerDay()) {
            val docs = ceil(n / POINTS_PER_DOC.toDouble()).toInt().coerceAtLeast(1)
            backup += docs * (name("users", uid, "backup", "2026-01-01_1") + fieldNames + DOC_OVERHEAD).toLong()
            backup += n.toLong() * BACKUP_FIELDS.size * NUMBER_BYTES
        }
        // The travel modes, height answers and profile documents are tiny; count a kilobyte for them.
        backup += 1024
        val routePoints = store.routePointCounts()
        // Trips in the backup: about a dozen small fields each, plus the road shape twice (matched and final).
        backup += routePoints.sumOf { points -> 160L + 2L * (points * POLYLINE_CHARS_PER_POINT + 1) }
        val routes = if (Prefs.shareRoutes.value) {
            routePoints.sumOf { points ->
                (name("users", uid, "routes", "a".repeat(20)) + 2 + NUMBER_BYTES + 2 + (minOf(points, 1500) * POLYLINE_CHARS_PER_POINT + 1) +
                    2 + NUMBER_BYTES + DOC_OVERHEAD).toLong()
            }
        } else {
            0L
        }
        return Cloud(backup, routes)
    }
}
