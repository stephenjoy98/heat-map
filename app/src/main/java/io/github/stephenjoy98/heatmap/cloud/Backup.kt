package io.github.stephenjoy98.heatmap.cloud

import android.content.Context
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Source
import io.github.stephenjoy98.common.drive.DriveBackup
import io.github.stephenjoy98.common.drive.DriveBackup.Place
import io.github.stephenjoy98.common.drive.DriveFiles
import io.github.stephenjoy98.common.drive.DriveFolder
import io.github.stephenjoy98.heatmap.data.HeightGrid
import io.github.stephenjoy98.heatmap.data.LevelBackup
import io.github.stephenjoy98.heatmap.data.LocationPoint
import io.github.stephenjoy98.heatmap.data.PointStore
import io.github.stephenjoy98.heatmap.data.Prefs
import io.github.stephenjoy98.heatmap.data.SatelliteUse
import io.github.stephenjoy98.heatmap.data.SavedPlace
import io.github.stephenjoy98.heatmap.data.TravelMode
import io.github.stephenjoy98.heatmap.data.TripBackup
import io.github.stephenjoy98.heatmap.tracking.TripDetector
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.ZoneId

/**
 * Backs up the full history (with timestamps) and restores it on a new phone. Where it goes is app-common's [DriveBackup]'s to say:
 * - [Place.OLD]: Firestore, users/{uid}/backup (only the signed-in user can read it), until the person moves it;
 * - [Place.DRIVE]: the person's own Google Drive, a gzipped file per month ([DriveHistory]);
 * - [Place.NOWHERE]: nothing yet, as somebody new hasn't allowed Drive.
 * Only the backup moves: friends, shared routes and the profile stay in Firestore, as other people read them.
 *
 * Both places hold the same documents ([BackupDoc]), so one preview and one restore read either:
 * - `yyyy-MM-dd` (and `_1`, `_2`… for busy days): the day's dots, as parallel lists.
 * - `trips_yyyy-MM-dd`: the trips that start that day, with their travel mode, whether they still need an
 *   answer, their road-snapped shape and "which road?" answers.
 * - `deleted_yyyy-MM-dd`: dots you deleted that day, so they stay deleted (and can still be restored).
 * - `sats_yyyy-MM-dd`: which satellites fixed that day's dots and how often (Insights › Satellites).
 * - `levels`: answers to "different heights here?".
 * - `modes`: the travel modes you added.
 * - `settings`: everything you've set up: recording, map, theme, units, places, travel mode names, colours
 *   and deletions, filters and backup choices.
 */
object Backup {
    // Firestore allows 40,000 index entries per document, one per list item: 8 lists of 4,000 dots stay well under.
    // (7,000 a document failed on busy days once heights were added as an eighth list.)
    private const val POINTS_PER_DOC = 4_000
    private const val MODES_DOC = "modes"
    private const val LEVELS_DOC = "levels"
    private const val TRIPS_PREFIX = "trips_"
    private const val DELETED_PREFIX = "deleted_"
    private const val SATS_PREFIX = "sats_"
    private const val SETTINGS_DOC = "settings"

    /** Held by every backup, restore and the move, so none of them runs in the middle of another. */
    private val mutex = Mutex()
    private lateinit var app: Context

    /** Where the backup is, and the move. One for the app; [Account] tells it who's signed in. */
    lateinit var drive: DriveBackup
        private set

    fun init(context: Context) {
        if (::drive.isInitialized) return
        app = context.applicationContext
        drive = DriveBackup(app, DriveFolder { refused -> DriveAccess.token(app, refused) }) { firestoreBytes() }
    }

    private fun uid(): String = FirebaseAuth.getInstance().currentUser?.uid ?: error("Sign in to back up")
    private fun backupRef(): CollectionReference =
        FirebaseFirestore.getInstance().collection("users").document(uid()).collection("backup")

    /**
     * About how many bytes the old backup takes in Firestore, 0 if it holds nothing. Only one document is read to tell whether there's
     * anything (there can be years of days, and Firestore's free reads are few); the size is [StorageUsage]'s estimate. Asks the server
     * itself: offline it throws, rather than an old backup looking empty from the cache.
     */
    private suspend fun firestoreBytes(): Long {
        val any = backupRef().limit(1).get(Source.SERVER).await()
        if (any.isEmpty) return 0
        return withContext(Dispatchers.IO) { runCatching { StorageUsage.cloud(app).backupBytes }.getOrDefault(1L) }.coerceAtLeast(1L)
    }

    /** What a backup did: days written, or [needsDrive] when nothing could be, as Google Drive has to be allowed first. */
    data class Summary(val days: Int, val needsDrive: Boolean = false)

    /** Backs up every day that changed since the last backup, wherever the backup is now. */
    suspend fun backUp(context: Context): Summary = mutex.withLock {
        withContext(Dispatchers.IO) {
            val store = PointStore.get(context)
            val started = System.currentTimeMillis()
            // Backups from before trips and deleted dots were included get every day uploaded once more.
            if (!Prefs.backupComplete) Prefs.addDirtyBackupDays(store.daysWithPointsAfter(0L) + store.daysWithDeleted())
            val days = when (drive.find()) {
                Place.OLD -> backUpToFirestore(store).also {
                    // Google lets the app into Drive without a question: move by itself (it waits for this backup's lock).
                    if (drive.mayMoveQuietly()) move(context)
                }
                Place.DRIVE -> drive.use(writing = true) { folder -> backUpToDrive(store, folder) }
                // Somebody new who hasn't allowed Drive yet: nothing to do until they do, and nothing wrong.
                Place.NOWHERE -> return@withContext Summary(0, needsDrive = true)
                // Somebody else signed in meanwhile.
                Place.UNKNOWN -> return@withContext Summary(0)
            }
            Prefs.setLastBackup(started)
            Prefs.setBackupComplete()
            Summary(days)
        }
    }

    /** The days that changed since the last backup, and the ones marked as changed since. */
    private fun changedDays(store: PointStore): List<String> =
        (store.daysWithPointsAfter(Prefs.lastBackup.value) + Prefs.dirtyBackupDays.value).distinct().sorted()

    private suspend fun backUpToFirestore(store: PointStore): Int {
        val col = backupRef()
        val days = changedDays(store)
        // Re-upload whole days so each document is always complete, including days edited since.
        for (day in days) {
            // Unmarked before it's read and marked again if it fails, so an edit made meanwhile goes next time.
            val marked = day in Prefs.dirtyBackupDays.value
            if (marked) Prefs.clearDirtyBackupDays(listOf(day))
            try {
            val docs = dayDocs(store, day)
            val batch = FirebaseFirestore.getInstance().batch()
            for (d in docs) batch.set(col.document(d.id), d.data)
            // Remove leftover parts from before an edit made the day smaller (or empty), and parts the day no longer has.
            val ids = docs.map { it.id }.toSet()
            val possible = (0 until 6 + docs.count { it.id.startsWith(day) }).map { if (it == 0) day else "${day}_$it" } +
                listOf(DELETED_PREFIX + day, TRIPS_PREFIX + day, SATS_PREFIX + day)
            for (id in possible) if (id !in ids) batch.delete(col.document(id))
            batch.commit().await()
            } catch (e: Throwable) {
                if (marked) Prefs.addDirtyBackupDays(listOf(day))
                throw e
            }
        }
        for (d in extraDocs(store)) col.document(d.id).set(d.data).await()
        return days.size
    }

    /** What [DriveHistory] needs from this phone: its changed days, edit marks and documents. */
    private fun source(store: PointStore) = object : BackupSource {
        override fun changedDays() = this@Backup.changedDays(store).toSet()
        override fun marked() = Prefs.dirtyBackupDays.value
        override fun unmark(days: Collection<String>) = Prefs.clearDirtyBackupDays(days)
        override fun mark(days: Collection<String>) = Prefs.addDirtyBackupDays(days)
        override fun dayDocs(day: String) = this@Backup.dayDocs(store, day)
        override fun unknownDots(docs: List<BackupDoc>) =
            store.countUnknownTimes(docs.filter { isDayDoc(it.id) }.flatMap { d -> nums(d.data, "t").map { it.toLong() } })
        override fun extraDocs() = this@Backup.extraDocs(store)
    }

    /**
     * Whether this phone's settings and travel modes may replace the backup's, decided at its first write for this account: yes if it
     * backed up before (it wrote them to Firestore then, so nothing changes) or the backup holds none.
     */
    private suspend fun ownsSettings(uid: String, folder: DriveFiles?, base: List<BackupDoc>?): Boolean {
        Prefs.driveSettingsOwned(uid)?.let { return it }
        val held = base ?: folder?.let { f -> DriveHistory(f).read(f.files().filter { DriveHistory.isExtra(it.name) }) }.orEmpty()
        return (Prefs.lastBackup.value > 0 || held.none { it.id == SETTINGS_DOC }).also { Prefs.setDriveSettingsOwned(uid, it) }
    }

    /**
     * Writes the days this phone changed to Drive, keeping every other day there as it is (another phone's included). A phone that
     * hasn't written here yet is careful: a day holding dots it never had keeps Drive's version. Returns the days written.
     */
    private suspend fun backUpToDrive(store: PointStore, folder: DriveFiles): Int {
        val uid = uid()
        val careful = !Prefs.driveMerged(uid)
        val days = changedDays(store).size
        DriveHistory(folder).write(source(store), careful = careful, ownsSettings = ownsSettings(uid, folder, null))
        if (careful) Prefs.setDriveMerged(uid, true)
        return days
    }

    /** A day's documents: its dots (in parts of [POINTS_PER_DOC]), deleted dots, trips and satellites, the ones it has. */
    private fun dayDocs(store: PointStore, day: String): List<BackupDoc> {
        val zone = ZoneId.systemDefault()
        val date = LocalDate.parse(day)
        val from = date.atStartOfDay(zone).toInstant().toEpochMilli()
        val to = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val docs = mutableListOf<BackupDoc>()
        store.pointsBetween(from, to).chunked(POINTS_PER_DOC).forEachIndexed { i, chunk ->
            docs += BackupDoc(if (i == 0) day else "${day}_$i", encode(chunk))
        }
        val deleted = store.deletedForBackup(from, to)
        if (deleted.isNotEmpty()) docs += BackupDoc(DELETED_PREFIX + day, encode(deleted.takeLast(POINTS_PER_DOC)))
        val trips = store.tripBackups(from, to)
        if (trips.isNotEmpty()) docs += BackupDoc(TRIPS_PREFIX + day, mapOf("trips" to trips.map(::encodeTrip)))
        val (sats, satFixes) = store.satelliteDay(date.toEpochDay())
        if (sats.isNotEmpty()) {
            docs += BackupDoc(
                SATS_PREFIX + day,
                mapOf("c" to sats.map { it.constellation }, "s" to sats.map { it.svid }, "n" to sats.map { it.fixes }, "f" to satFixes),
            )
        }
        return docs
    }

    /** The documents that aren't a day's: added travel modes, settings, and height answers (few and small, always the full set). */
    private fun extraDocs(store: PointStore): List<BackupDoc> = listOf(
        BackupDoc(MODES_DOC, mapOf("added" to TravelMode.encodeAdded(), "next" to TravelMode.nextId)),
        BackupDoc(SETTINGS_DOC, mapOf("json" to Prefs.exportSettings())),
        BackupDoc(LEVELS_DOC, mapOf("levels" to store.levelBackups().map { l ->
            mapOf("a" to l.area, "la" to l.lat, "lo" to l.lon, "l" to l.low, "h" to l.high, "d" to l.decision)
        })),
    )

    /** What a restore would bring back, worked out from the downloaded backup before anything is changed. */
    class Preview(
        internal val docs: List<BackupDoc>,
        val days: Int,
        val firstDay: String?,
        val lastDay: String?,
        val dots: Int,
        /** Dots this phone doesn't have yet. */
        val newDots: Int,
        val trips: Int,
        val roadAnswers: Int,
        val deletedDots: Int,
        val heightAnswers: Int,
        /** Days with satellite counts, and how many different satellites they name. */
        val satelliteDays: Int,
        val satellites: Int,
        val customModes: List<String>,
        val places: List<String>,
        val hasSettings: Boolean,
    ) {
        val isEmpty: Boolean get() = dots == 0 && trips == 0 && !hasSettings
    }

    /** Every document in Firestore's backup, from the server itself (offline it throws instead of answering from the cache). */
    private suspend fun firestoreDocs(): List<BackupDoc> =
        backupRef().get(Source.SERVER).await().documents.map { BackupDoc(it.id, it.data.orEmpty()) }

    /** The whole backup, from wherever it is now. */
    private suspend fun download(): List<BackupDoc> = when (drive.find()) {
        Place.OLD -> firestoreDocs()
        Place.DRIVE -> drive.use { DriveHistory(it).read() }
        Place.NOWHERE, Place.UNKNOWN -> emptyList()
    }

    private fun isDayDoc(id: String) = id.isNotEmpty() && id[0].isDigit()
    private fun nums(data: Map<String, Any?>, key: String): List<Number> = (data[key] as? List<*>)?.filterIsInstance<Number>().orEmpty()

    /** Downloads the backup and sums up what restoring it would do. */
    suspend fun preview(context: Context): Preview = withContext(Dispatchers.IO) { summarise(PointStore.get(context), download()) }

    private fun summarise(store: PointStore, docs: List<BackupDoc>): Preview {
        val dayDocs = docs.filter { isDayDoc(it.id) }
        val days = dayDocs.map { it.id.substringBefore('_') }.distinct().sorted()
        var dots = 0
        var newDots = 0
        for (d in dayDocs) {
            val times = nums(d.data, "t").map { it.toLong() }
            dots += times.size
            newDots += times.size - store.countExistingTimes(times)
        }
        var trips = 0
        var roadAnswers = 0
        for (d in docs.filter { it.id.startsWith(TRIPS_PREFIX) }) {
            val list = (d.data["trips"] as? List<*>).orEmpty().filterIsInstance<Map<*, *>>()
            trips += list.size
            for (t in list) {
                val q = t["q"] as? String ?: continue
                roadAnswers += runCatching {
                    val a = org.json.JSONArray(q)
                    (0 until a.length()).count { a.getJSONObject(it).optInt("chosen", -1) >= 0 }
                }.getOrDefault(0)
            }
        }
        val deletedDots = docs.filter { it.id.startsWith(DELETED_PREFIX) }.sumOf { (it.data["t"] as? List<*>)?.size ?: 0 }
        val heightAnswers = (docs.firstOrNull { it.id == LEVELS_DOC }?.data?.get("levels") as? List<*>).orEmpty()
            .filterIsInstance<Map<*, *>>().count { ((it["d"] as? Number)?.toInt() ?: HeightGrid.ASK) != HeightGrid.ASK }
        val satDocs = docs.filter { it.id.startsWith(SATS_PREFIX) }
        val satellites = satDocs.flatMap { d -> nums(d.data, "c").zip(nums(d.data, "s")) { a, b -> a.toInt() * 1000 + b.toInt() } }.toSet().size
        val customModes = (docs.firstOrNull { it.id == MODES_DOC }?.data?.get("added") as? String)?.let { json ->
            runCatching {
                val a = org.json.JSONArray(json)
                (0 until a.length()).map { a.getJSONObject(it).getString("label") }
            }.getOrNull()
        }.orEmpty()
        val settingsJson = docs.firstOrNull { it.id == SETTINGS_DOC }?.data?.get("json") as? String
        val places = settingsJson?.let { json ->
            runCatching { SavedPlace.decode(org.json.JSONObject(json).optJSONObject("saved_places")?.optString("s")).map { it.name } }.getOrNull()
        }.orEmpty()
        return Preview(
            docs = docs, days = days.size, firstDay = days.firstOrNull(), lastDay = days.lastOrNull(),
            dots = dots, newDots = newDots, trips = trips, roadAnswers = roadAnswers, deletedDots = deletedDots,
            heightAnswers = heightAnswers, satelliteDays = satDocs.size, satellites = satellites,
            customModes = customModes, places = places, hasSettings = settingsJson != null,
        )
    }

    /**
     * Merges the backup into this phone's history (using [preview]'s download if given, so it isn't fetched
     * twice). Returns the number of new points.
     */
    suspend fun restore(context: Context, preview: Preview? = null): Int = mutex.withLock {
        withContext(Dispatchers.IO) {
            restoreDocs(context, preview?.docs ?: download(), settings = true).also {
                // The backup's settings are this phone's now, so its later changes may go back; its days hold what Drive has.
                FirebaseAuth.getInstance().currentUser?.uid?.let { Prefs.setDriveSettingsOwned(it, true); Prefs.setDriveMerged(it, true) }
            }
        }
    }

    /**
     * The restore itself, the same from both places, in this order: [settings] (which include the travel modes you renamed, recoloured
     * or deleted), added modes, height answers, then deleted dots, dots and trips together, then satellites.
     */
    private fun restoreDocs(context: Context, docs: List<BackupDoc>, settings: Boolean): Int {
        val store = PointStore.get(context)
        var added = 0
        if (settings) (docs.firstOrNull { it.id == SETTINGS_DOC }?.data?.get("json") as? String)?.let { Prefs.importSettings(context, it) }
        // Modes next, so restored dots keep the modes they were travelled by.
        docs.firstOrNull { it.id == MODES_DOC }?.let { d ->
            Prefs.mergeModes(d.data["added"] as? String, (d.data["next"] as? Number)?.toInt() ?: 0)
        }
        docs.firstOrNull { it.id == LEVELS_DOC }?.let { d ->
            val list = (d.data["levels"] as? List<*>).orEmpty().filterIsInstance<Map<*, *>>()
            store.restoreLevels(list.mapNotNull { m ->
                LevelBackup(
                    area = (m["a"] as? Number)?.toLong() ?: return@mapNotNull null,
                    lat = (m["la"] as? Number)?.toDouble() ?: return@mapNotNull null,
                    lon = (m["lo"] as? Number)?.toDouble() ?: return@mapNotNull null,
                    low = (m["l"] as? Number)?.toDouble() ?: 0.0,
                    high = (m["h"] as? Number)?.toDouble() ?: 0.0,
                    decision = (m["d"] as? Number)?.toInt() ?: HeightGrid.ASK,
                )
            })
        }
        // Dots and trips go in together, before the trip detector can claim the dots.
        synchronized(TripDetector) {
            // Deleted dots first, so the dots restored next don't bring them back.
            for (doc in docs) if (doc.id.startsWith(DELETED_PREFIX)) store.restoreDeleted(decode(doc.data))
            for (doc in docs) if (isDayDoc(doc.id)) added += store.insertAll(decode(doc.data))
            for (doc in docs) {
                if (!doc.id.startsWith(TRIPS_PREFIX)) continue
                val list = (doc.data["trips"] as? List<*>).orEmpty().filterIsInstance<Map<*, *>>()
                store.restoreTrips(list.mapNotNull(::decodeTrip))
            }
        }
        for (doc in docs.filter { it.id.startsWith(SATS_PREFIX) }) {
            val day = runCatching { LocalDate.parse(doc.id.removePrefix(SATS_PREFIX)).toEpochDay() }.getOrNull() ?: continue
            val c = nums(doc.data, "c")
            val s = nums(doc.data, "s")
            val n = nums(doc.data, "n")
            val uses = c.indices.filter { it < s.size && it < n.size }.map { SatelliteUse(c[it].toInt(), s[it].toInt(), n[it].toLong()) }
            store.restoreSatelliteDay(day, uses, (doc.data["f"] as? Number)?.toLong() ?: 0L)
        }
        // A backup from before heights were moved to sea level brings back GPS heights: correct them now.
        runCatching { io.github.stephenjoy98.heatmap.data.Geoid.correctHistory(store) }
        // Dots without a backed-up trip (from older backups) are sorted into trips as usual.
        TripDetector.process(context)
        return added
    }

    /**
     * Moves the backup to Drive, once the person has allowed it: Firestore's documents (with what Drive already holds over them) go
     * straight into the month files with this phone's changed days on top, then every file is read back and compared. Neither the
     * phone's database nor Firestore is touched; only Restore… brings a backup onto the phone, after its preview. A phone that never
     * backed up keeps the backup's version of any day with dots it never had, and its settings never replace the backup's.
     * [DriveBackup.move] holds [mutex] all through, so copy and check mustn't take it.
     */
    fun move(context: Context) {
        val store = PointStore.get(context)
        var written: Map<String, Int> = emptyMap()
        drive.move(
            lock = mutex,
            copy = { progress ->
                withContext(Dispatchers.IO) {
                    val uid = uid()
                    val old = firestoreDocs()
                    progress(0.1f)
                    drive.use(writing = true) { folder ->
                        // What Drive already holds (a move cut off before) wins over Firestore, a day at a time.
                        val held = DriveHistory(folder).read()
                        val heldDays = held.map { DriveHistory.groupOf(it.id) }.toSet()
                        val base = old.filter { DriveHistory.groupOf(it.id) !in heldDays } + held
                        progress(0.2f)
                        // Nothing is unmarked: if the move fails, the next backup to Firestore still has every edit, and after it
                        // the first backup to Drive writes them once more. A phone that never backed up is careful, as in backUpToDrive.
                        val careful = !Prefs.driveMerged(uid) && Prefs.lastBackup.value == 0L
                        written = DriveHistory(folder).write(
                            source(store), base = base, careful = careful, ownsSettings = ownsSettings(uid, null, base), clear = false,
                        ) { progress(0.2f + 0.8f * it) }
                        // A phone that backed up before wrote its own days here: later backups replace what it changes. A new
                        // one stays careful until its first backup to Drive.
                        if (!careful) Prefs.setDriveMerged(uid, true)
                    }
                }
            },
            check = { withContext(Dispatchers.IO) { drive.use { DriveHistory(it).check(written) } } },
        )
    }

    /** Somebody allowed Drive for the first time: their first backup there merges what's in it (another phone's) first. */
    fun allowed() {
        runCatching { uid().let { Prefs.setDriveMerged(it, false); Prefs.setDriveSettingsOwned(it, null) } }
        drive.allowed()
    }

    /** Deletes the old backup in Firestore, users/{uid}/backup only (friends, shared routes and the profile stay), once it's moved. */
    suspend fun deleteOld() = withContext(Dispatchers.IO) {
        val col = backupRef()
        while (true) {
            val page = col.limit(400).get(Source.SERVER).await().documents
            if (page.isEmpty()) break
            val batch = FirebaseFirestore.getInstance().batch()
            page.forEach { batch.delete(it.reference) }
            batch.commit().await()
        }
    }

    private fun encodeTrip(t: TripBackup): Map<String, Any?> = mapOf(
        "s" to t.start,
        "e" to t.end,
        "m" to t.mode,
        "im" to t.inferredMode,
        "c" to t.confidence,
        "r" to t.needsReview,
        "ps" to t.pathStatus,
        "bp" to t.basePoly,
        "p" to t.poly,
        "q" to t.questions,
        "id" to t.remoteId,
    ).filterValues { it != null } // Leave out what a trip doesn't have.

    private fun decodeTrip(m: Map<*, *>): TripBackup? {
        val start = (m["s"] as? Number)?.toLong() ?: return null
        val end = (m["e"] as? Number)?.toLong() ?: return null
        return TripBackup(
            start = start,
            end = end,
            mode = (m["m"] as? Number)?.toInt() ?: 0,
            inferredMode = (m["im"] as? Number)?.toInt() ?: 0,
            confidence = (m["c"] as? Number)?.toDouble() ?: 1.0,
            needsReview = m["r"] as? Boolean ?: false,
            pathStatus = (m["ps"] as? Number)?.toInt(),
            basePoly = m["bp"] as? String,
            poly = m["p"] as? String,
            questions = m["q"] as? String,
            remoteId = m["id"] as? String,
        )
    }

    private fun encode(points: List<LocationPoint>): Map<String, Any?> = mapOf(
        "t" to points.map { it.time },
        "la" to points.map { it.lat },
        "lo" to points.map { it.lon },
        "ac" to points.map { it.accuracy.toDouble() },
        "iv" to points.map { it.intervalMs },
        "at" to points.map { it.activity },
        "md" to points.map { it.mode },
        // Firestore lists can't hold nulls, so a missing altitude is stored as NaN (and as null in Drive's JSON).
        "al" to points.map { it.altitude ?: Double.NaN },
    )

    private fun decode(data: Map<String, Any?>): List<LocationPoint> {
        // Kept in place: a null (a missing height in Drive's JSON) mustn't shift the values after it.
        fun list(key: String): List<Number?> = (data[key] as? List<*>)?.map { it as? Number } ?: emptyList()
        val t = list("t")
        val la = list("la")
        val lo = list("lo")
        val ac = list("ac")
        val iv = list("iv")
        val at = list("at")
        val md = list("md")
        val al = list("al")
        return t.indices.mapNotNull { i ->
            LocationPoint(
                time = t[i]?.toLong() ?: return@mapNotNull null,
                lat = la.getOrNull(i)?.toDouble() ?: return@mapNotNull null,
                lon = lo.getOrNull(i)?.toDouble() ?: return@mapNotNull null,
                accuracy = ac.getOrNull(i)?.toFloat() ?: 0f,
                intervalMs = iv.getOrNull(i)?.toInt() ?: 60_000,
                activity = at.getOrNull(i)?.toInt() ?: -1,
                mode = md.getOrNull(i)?.toInt() ?: 0,
                altitude = al.getOrNull(i)?.toDouble()?.takeUnless { it.isNaN() },
            )
        }
    }
}
