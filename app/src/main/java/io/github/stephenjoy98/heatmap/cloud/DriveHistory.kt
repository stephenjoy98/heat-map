package io.github.stephenjoy98.heatmap.cloud

import io.github.stephenjoy98.common.drive.DriveBackup
import io.github.stephenjoy98.common.drive.DriveFile
import io.github.stephenjoy98.common.drive.DriveFiles
import io.github.stephenjoy98.common.drive.DriveFolder
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/**
 * One backup document, the same whether it lives in Firestore (a document in users/{uid}/backup) or in Google Drive (an entry in a
 * month's file): [id] is the Firestore document's name (`2026-12-30`, `2026-12-30_1`, `trips_2026-12-30`, `modes`…) and [data] its
 * fields. [Backup] builds, restores and previews these without caring where they're kept.
 */
class BackupDoc(val id: String, val data: Map<String, Any?>)

/**
 * What the history in Drive needs from the phone. [Backup] reads it from the database and Prefs; tests give their own.
 */
interface BackupSource {
    /** Days this phone changed since its last backup: new dots, edits. */
    fun changedDays(): Set<String>

    /** Every day this phone has something for: what a phone that hasn't written to this account's Drive yet offers. */
    fun allDays(): Set<String>

    /** The days marked as edited, which stay marked until their month is written. */
    fun marked(): Set<String>
    fun unmark(days: Collection<String>)
    fun mark(days: Collection<String>)

    /** A day's documents as this phone has it; empty for a day it has nothing for. */
    fun dayDocs(day: String): List<BackupDoc>

    /** How many dots in a day's [docs] this phone has never had (neither as dots nor deleted). */
    fun unknownDots(docs: List<BackupDoc>): Int

    /** This phone's documents that aren't a day's: travel modes, settings, height answers. */
    fun extraDocs(): List<BackupDoc>
}

/**
 * The history in the person's own Google Drive (app-common's [DriveFolder], the app's hidden folder), as gzipped JSON files:
 * - `history-2026-12.json.gz` (and `history-2026-12.2.json.gz`, `.3`… when a month is too big for one request): every backup document
 *   of the days of that month, `{"v": 1, "docs": {"2026-12-30": {...}, "trips_2026-12-30": {...}}}`;
 * - `extra.json.gz`: the documents that aren't a day's (travel modes, settings, height answers).
 *
 * A month per file, because a request per day is slow over years of days, and one file for everything would be rewritten whole
 * after every trip. A month of a dot a second is a few MB of JSON and well under 1 MB gzipped; a part is cut at [PART_BYTES],
 * under [DriveFolder.MAX_BYTES]. A day's documents are never split between parts. Firestore's limits (4,000 dots a document) don't
 * apply here, but the documents are kept as they are so one restore reads both places. Drive's JSON can't hold NaN, so a missing
 * height is `null`.
 *
 * Several phones can back up to one account, so a month is never simply written over: [write] reads what's there and replaces only
 * the days this phone changed, like Firestore did with a document per day. New files are written before the old ones are deleted, and
 * reading goes by day: the newest file that has a day wins. A write that's cut off then leaves the old day or the new one, never
 * neither. [partBytes] is only ever smaller in tests. Files with names it doesn't know, [DriveBackup.MOVED] among them, are left alone.
 */
class DriveHistory(private val folder: DriveFiles, private val partBytes: Int = PART_BYTES) {
    /** Every backup document in [files] (all of the history's, if not given): for each day, the newest file that has it. */
    suspend fun read(files: List<DriveFile>? = null): List<BackupDoc> {
        val days = LinkedHashMap<String, List<BackupDoc>>()
        for (f in (files ?: folder.files()).filter { isOurs(it.name) }.sortedByDescending { it.modified }) {
            for ((day, docs) in decode(folder.read(f)).groupBy { groupOf(it.id) }) days.putIfAbsent(day, docs)
        }
        return days.values.flatten()
    }

    /**
     * Writes what this phone changed ([source]) into the history and returns what was written, document id → dots, for a move's check.
     * Each month with a changed day is read, its other days kept as they are, the changed ones replaced by the phone's (an empty one
     * leaves), and written. [base], for the move, is the whole backup from before (Firestore's, with Drive's days over it): it's
     * written with the changed days on top, the phone's database untouched. [careful], for a phone that hasn't written to this
     * account's Drive yet (new, signed in to another account, or after the backup there was deleted): it offers every day it has, not
     * only the recent ones, and a day holding dots it never had (another phone's, or from before it) keeps the backup's version. [ownsSettings]: whether
     * this phone's settings and travel modes replace the backup's (see [mergeExtra]). [clear]: unmark each written month's edited days;
     * they're unmarked before the month is read and marked again if it fails, so an edit made meanwhile is never lost.
     */
    suspend fun write(
        source: BackupSource, base: List<BackupDoc>? = null, careful: Boolean = false, ownsSettings: Boolean = true,
        clear: Boolean = true, progress: (Float) -> Unit = {},
    ): Map<String, Int> {
        val files = folder.files().filter { isOurs(it.name) }
        val changed = if (careful) source.allDays() + source.changedDays() else source.changedDays()
        val baseDays = base?.filter { dayOf(it.id) != null }?.groupBy { dayOf(it.id)!! }
        val months = (changed + baseDays?.keys.orEmpty()).map { it.take(7) }.toSortedSet()
        val written = HashMap<String, Int>()
        months.forEachIndexed { i, month ->
            // Only days in [changed], which are written now: one marked since the start waits for the next backup.
            val marks = if (clear) source.marked().filter { it.startsWith(month) && it in changed } else emptyList()
            source.unmark(marks)
            try {
                val old = baseDays?.filterKeys { it.startsWith(month) }
                    ?: read(files.filter { monthOf(it.name) == month }).groupBy { dayOf(it.id) ?: it.id }
                val days = (old.keys + changed.filter { it.startsWith(month) }).toSortedSet()
                val docs = days.asSequence().flatMap { day ->
                    val before = old[day].orEmpty()
                    val mine = day in changed && !(careful && before.isNotEmpty() && source.unknownDots(before) > 0)
                    if (mine) source.dayDocs(day).asSequence() else before.asSequence()
                }
                written += writeMonth(month, docs, files)
            } catch (e: Throwable) {
                source.mark(marks)
                throw e
            }
            progress((i + 1f) / (months.size + 1))
        }
        val oldExtra = base?.filter { dayOf(it.id) == null } ?: read(files.filter { isExtra(it.name) })
        written += writeExtra(mergeExtra(oldExtra, source.extraDocs(), ownsSettings), files)
        progress(1f)
        return written
    }

    /**
     * Writes [docs] as [month]'s files (`yyyy-MM`) as new files, then deletes that month's [files] from before. Each document is turned
     * into JSON as it comes, so a busy month is never held whole as maps. Returns what was written, document id → dots.
     */
    suspend fun writeMonth(month: String, docs: Sequence<BackupDoc>, files: List<DriveFile>): Map<String, Int> =
        writeAll(docs, files.filter { monthOf(it.name) == month }) { i -> if (i == 0) "history-$month.json.gz" else "history-$month.${i + 1}.json.gz" }

    /** Writes the documents that aren't a day's, in one file. */
    suspend fun writeExtra(docs: List<BackupDoc>, files: List<DriveFile>): Map<String, Int> =
        writeAll(docs.asSequence(), files.filter { isExtra(it.name) }) { i -> if (i == 0) EXTRA else "extra.${i + 1}.json.gz" }

    private suspend fun writeAll(docs: Sequence<BackupDoc>, old: List<DriveFile>, name: (Int) -> String): Map<String, Int> {
        val encoded = docs.map { encoded(it) }.toList()
        // All the new parts first, then the old files away: cut off in between, reading by day still finds every day.
        val kept = parts(encoded, partBytes).mapIndexed { i, bytes -> folder.write(name(i), bytes).id }.toSet()
        for (f in old) if (f.id !in kept) folder.delete(f)
        return encoded.associate { it.id to it.dots }
    }

    /**
     * Reads everything back and throws if a document in [expected] (id → how many dots it holds, 0 for one without dots) is missing or
     * holds a different number of them.
     */
    suspend fun check(expected: Map<String, Int>) {
        val held = read().associateBy { it.id }
        for ((id, dots) in expected) {
            val doc = held[id] ?: throw IOException("The copy in Google Drive is missing $id")
            if (dotsIn(doc) != dots) throw IOException("The copy in Google Drive has a different $id")
        }
    }

    companion object {
        /** A part's most, gzipped: under [DriveFolder.MAX_BYTES] with room for the request around it. */
        const val PART_BYTES = 4_500_000

        /** Raw JSON in one part at most, so a part read back is never too much for the phone to hold at once. */
        const val PART_RAW_BYTES = 24_000_000
        const val EXTRA = "extra.json.gz"
        const val SETTINGS = "settings"
        const val MODES = "modes"
        const val LEVELS = "levels"
        private val MONTH = Regex("""history-(\d{4}-\d{2})(\.\d+)?\.json\.gz""")
        private val EXTRA_PART = Regex("""extra\.\d+\.json\.gz""")
        private val PREFIXES = listOf("trips_", "deleted_", "sats_")

        /** Whether [name] is one of the history's files; anything else in the folder is somebody else's. */
        fun isOurs(name: String) = MONTH.matches(name) || isExtra(name)
        fun isExtra(name: String) = name == EXTRA || EXTRA_PART.matches(name)

        /** The month (`yyyy-MM`) of a file's name, null for the extra file and names it doesn't know. */
        fun monthOf(name: String): String? = MONTH.matchEntire(name)?.groupValues?.get(1)

        /** The day (`yyyy-MM-dd`) a document belongs to, null for the ones that aren't a day's. */
        fun dayOf(id: String): String? {
            val rest = PREFIXES.firstOrNull { id.startsWith(it) }?.let { id.removePrefix(it) } ?: id
            return rest.substringBefore('_').takeIf { it.length == 10 && it[0].isDigit() && it[4] == '-' }
        }

        /**
         * What a move writes from: the old backup ([firestore]) with what's in Drive only for the days and documents it doesn't have.
         * Drive without the "moved" marker is a move that was cut off or failed its check, and this phone went on backing up to Firestore
         * since, so Firestore is newer. (When another phone has really moved, there's no move.)
         */
        fun moveBase(firestore: List<BackupDoc>, drive: List<BackupDoc>): List<BackupDoc> {
            val old = firestore.map { groupOf(it.id) }.toSet()
            return firestore + drive.filter { groupOf(it.id) !in old }
        }

        /** What's read and written together: a day's documents, or one document that isn't a day's. */
        fun groupOf(id: String) = dayOf(id) ?: id

        /** How many dots a document holds (its list of times), 0 for one without any. */
        fun dotsIn(doc: BackupDoc): Int = (doc.data["t"] as? List<*>)?.size ?: 0

        /**
         * The documents that aren't a day's, from the backup ([old]) and this phone ([mine]). Height answers are put together, this
         * phone's winning where both have one. Settings and travel modes are this phone's only if it [owns] them or the backup has
         * none: a second phone's defaults must never replace what the person set up on the first.
         */
        fun mergeExtra(old: List<BackupDoc>, mine: List<BackupDoc>, owns: Boolean): List<BackupDoc> {
            val before = old.associateBy { it.id }
            val now = mine.associateBy { it.id }
            val out = LinkedHashMap<String, BackupDoc>()
            for ((id, doc) in before) out[id] = doc
            for ((id, doc) in now) {
                out[id] = when {
                    id == LEVELS -> levels(before[id], doc)
                    id == SETTINGS || id == MODES -> if (owns || before[id] == null) doc else before.getValue(id)
                    else -> doc
                }
            }
            return out.values.toList()
        }

        private fun levels(old: BackupDoc?, mine: BackupDoc): BackupDoc {
            fun list(d: BackupDoc?) = (d?.data?.get("levels") as? List<*>).orEmpty().filterIsInstance<Map<*, *>>()
            val byArea = LinkedHashMap<Long, Map<*, *>>()
            for (l in list(old) + list(mine)) (l["a"] as? Number)?.toLong()?.let { byArea[it] = l }
            return BackupDoc(LEVELS, mapOf("levels" to byArea.values.toList()))
        }

        /** One document turned into JSON (`"id":{...}`), with its size gzipped alone and how many dots it holds. */
        class Encoded(val id: String, val json: ByteArray, val gzipped: Int, val dots: Int)

        fun encoded(doc: BackupDoc): Encoded {
            val json = (JSONObject.quote(doc.id) + ":" + json(doc.data).toString()).toByteArray()
            return Encoded(doc.id, json, gzip(listOf(json)).size, dotsIn(doc))
        }

        /**
         * [docs] as gzipped files of at most [limit] bytes each, in the order given, a day's documents never split (reading takes a
         * day from one file).
         */
        fun parts(docs: List<Encoded>, limit: Int = PART_BYTES): List<ByteArray> {
            if (docs.isEmpty()) return listOf(gzip(emptyList()))
            val days = mutableListOf<MutableList<Encoded>>()
            for (d in docs) {
                if (days.isNotEmpty() && groupOf(days.last().last().id) == groupOf(d.id)) days.last() += d else days += mutableListOf(d)
            }
            val out = mutableListOf<ByteArray>()
            fun pack(group: List<List<Encoded>>) {
                val bytes = gzip(group.flatten().map { it.json })
                if (bytes.size <= limit || group.size == 1) {
                    if (bytes.size > DriveFolder.MAX_BYTES) throw IOException("${group.first().first().id} is too big for Google Drive")
                    out += bytes
                } else {
                    pack(group.subList(0, group.size / 2))
                    pack(group.subList(group.size / 2, group.size))
                }
            }
            // Grouped by each document's own size gzipped (gzip does a little better together) and by its raw size.
            var group = mutableListOf<List<Encoded>>()
            var size = 0L
            var raw = 0L
            for (day in days) {
                val gz = day.sumOf { it.gzipped.toLong() }
                val bytes = day.sumOf { it.json.size.toLong() }
                if (group.isNotEmpty() && (size + gz > limit || raw + bytes > PART_RAW_BYTES)) {
                    pack(group); group = mutableListOf(); size = 0; raw = 0
                }
                group += day
                size += gz
                raw += bytes
            }
            pack(group)
            return out
        }

        /** [docs] as the bytes of one file. */
        fun file(docs: List<BackupDoc>): ByteArray = gzip(docs.map { encoded(it).json })

        /** The documents in one file; a file it can't read throws, as a backup read in part would look smaller than it is. */
        fun decode(bytes: ByteArray): List<BackupDoc> {
            val text = GZIPInputStream(bytes.inputStream()).use { it.readBytes() }.decodeToString()
            val docs = JSONObject(text).getJSONObject("docs")
            return docs.keys().asSequence().map { id -> BackupDoc(id, map(docs.getJSONObject(id))) }.toList()
        }

        private fun json(value: Any?): Any = when (value) {
            null -> JSONObject.NULL
            is Double -> if (value.isNaN() || value.isInfinite()) JSONObject.NULL else value
            is Float -> if (value.isNaN() || value.isInfinite()) JSONObject.NULL else value.toDouble()
            is Map<*, *> -> JSONObject().apply { value.forEach { (k, v) -> put(k.toString(), json(v)) } }
            is Iterable<*> -> JSONArray().apply { value.forEach { put(json(it)) } }
            else -> value
        }

        private fun map(o: JSONObject): Map<String, Any?> = o.keys().asSequence().associateWith { plain(o.get(it)) }

        private fun plain(v: Any?): Any? = when (v) {
            JSONObject.NULL, null -> null
            is JSONObject -> map(v)
            is JSONArray -> (0 until v.length()).map { plain(v.get(it)) }
            else -> v
        }

        /** `{"v":1,"docs":{...}}` around [docs], gzipped as it's written. */
        private fun gzip(docs: List<ByteArray>): ByteArray {
            val out = ByteArrayOutputStream()
            GZIPOutputStream(out).use { z ->
                z.write("{\"v\":1,\"docs\":{".toByteArray())
                docs.forEachIndexed { i, d -> if (i > 0) z.write(','.code); z.write(d) }
                z.write("}}".toByteArray())
            }
            return out.toByteArray()
        }
    }
}
