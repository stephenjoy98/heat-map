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
 * The history in the person's own Google Drive (app-common's [DriveFolder], the app's hidden folder), as gzipped JSON files:
 * - `history-2026-12.json.gz` (and `history-2026-12.2.json.gz`, `.3`… when a month is too big for one request): every backup document
 *   of the days of that month, `{"v": 1, "docs": {"2026-12-30": {...}, "trips_2026-12-30": {...}}}`;
 * - `extra.json.gz`: the documents that aren't a day's (travel modes, settings, height answers).
 *
 * A month per file, because a request per day is slow over years of days, and one file for everything would be rewritten whole
 * after every trip. A month of a dot a second is a few MB of JSON and well under 1 MB gzipped; a part is cut at [PART_BYTES],
 * under [DriveFolder.MAX_BYTES]. Firestore's limits (4,000 dots a document) don't apply here, but the documents are kept as they are
 * so one restore reads both places. Drive's JSON can't hold NaN, so a missing height is `null`.
 *
 * Drive can hold two files of one name: the newest wins, and a document in two files is read from the newer one (a month that was
 * cut off half-written). Files with names it doesn't know, [DriveBackup.MOVED] among them, are left alone.
 */
class DriveHistory(private val folder: DriveFiles) {
    /** Every backup document in Drive; [files] from one [DriveFiles.files] call, newest first, if there's one already. */
    suspend fun read(files: List<DriveFile>? = null): List<BackupDoc> {
        val seen = HashSet<String>()
        val docs = LinkedHashMap<String, BackupDoc>()
        for (f in (files ?: folder.files()).sortedByDescending { it.modified }) {
            if (!isOurs(f.name) || !seen.add(f.name)) continue
            for (doc in decode(folder.read(f))) docs.putIfAbsent(doc.id, doc)
        }
        return docs.values.toList()
    }

    /**
     * Writes [docs] as [month]'s files (`yyyy-MM`), over the ones there, then deletes what's left of that month from before: parts it
     * no longer needs and older files of the same name. Each document is turned into JSON as it comes, so a busy month is never held
     * whole as maps. Returns what was written, document id → dots, for the check after a move.
     */
    suspend fun writeMonth(month: String, docs: Sequence<BackupDoc>, files: List<DriveFile>): Map<String, Int> =
        writeAll(docs, files, { i -> if (i == 0) "history-$month.json.gz" else "history-$month.${i + 1}.json.gz" }) { monthOf(it) == month }

    /** Writes the documents that aren't a day's, in one file. */
    suspend fun writeExtra(docs: List<BackupDoc>, files: List<DriveFile>): Map<String, Int> =
        writeAll(docs.asSequence(), files, { i -> if (i == 0) EXTRA else "extra.${i + 1}.json.gz" }) { it == EXTRA || EXTRA_PART.matches(it) }

    private suspend fun writeAll(docs: Sequence<BackupDoc>, files: List<DriveFile>, name: (Int) -> String, mine: (String) -> Boolean): Map<String, Int> {
        val encoded = docs.map { encoded(it) }.toList()
        val newest = files.sortedByDescending { it.modified }
        val kept = HashSet<String>()
        parts(encoded).forEachIndexed { i, bytes ->
            val n = name(i)
            kept += folder.write(n, bytes, newest.firstOrNull { it.name == n && it.id !in kept }).id
        }
        for (f in files) if (mine(f.name) && f.id !in kept) folder.delete(f)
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
        const val EXTRA = "extra.json.gz"
        private val MONTH = Regex("""history-(\d{4}-\d{2})(\.\d+)?\.json\.gz""")
        private val EXTRA_PART = Regex("""extra\.\d+\.json\.gz""")
        private val PREFIXES = listOf("trips_", "deleted_", "sats_")

        /** Whether [name] is one of the history's files; anything else in the folder is somebody else's. */
        fun isOurs(name: String) = MONTH.matches(name) || name == EXTRA || EXTRA_PART.matches(name)

        /** The month (`yyyy-MM`) of a file's name, null for the extra file and names it doesn't know. */
        fun monthOf(name: String): String? = MONTH.matchEntire(name)?.groupValues?.get(1)

        /** The day (`yyyy-MM-dd`) a document belongs to, null for the ones that aren't a day's. */
        fun dayOf(id: String): String? {
            val rest = PREFIXES.firstOrNull { id.startsWith(it) }?.let { id.removePrefix(it) } ?: id
            return rest.substringBefore('_').takeIf { it.length == 10 && it[0].isDigit() && it[4] == '-' }
        }

        /** How many dots a document holds (its list of times), 0 for one without any. */
        fun dotsIn(doc: BackupDoc): Int = (doc.data["t"] as? List<*>)?.size ?: 0

        /** Raw JSON in one part at most, so a part read back is never too much for the phone to hold at once. */
        const val PART_RAW_BYTES = 24_000_000

        /** One document turned into JSON (`"id":{...}`), with its size gzipped alone and how many dots it holds. */
        class Encoded(val id: String, val json: ByteArray, val gzipped: Int, val dots: Int)

        fun encoded(doc: BackupDoc): Encoded {
            val json = (JSONObject.quote(doc.id) + ":" + json(doc.data).toString()).toByteArray()
            return Encoded(doc.id, json, gzip(listOf(json)).size, dotsIn(doc))
        }

        /** [docs] as gzipped files of at most [limit] bytes each, in the order given, documents never split. */
        fun parts(docs: List<Encoded>, limit: Int = PART_BYTES): List<ByteArray> {
            if (docs.isEmpty()) return listOf(gzip(emptyList()))
            val out = mutableListOf<ByteArray>()
            fun pack(group: List<Encoded>) {
                val bytes = gzip(group.map { it.json })
                if (bytes.size <= limit || group.size == 1) {
                    if (bytes.size > DriveFolder.MAX_BYTES) throw IOException("${group.first().id} is too big for Google Drive")
                    out += bytes
                } else {
                    pack(group.subList(0, group.size / 2))
                    pack(group.subList(group.size / 2, group.size))
                }
            }
            // Grouped by each document's own size gzipped (gzip does a little better together) and by its raw size.
            var group = mutableListOf<Encoded>()
            var size = 0L
            var raw = 0L
            for (d in docs) {
                if (group.isNotEmpty() && (size + d.gzipped > limit || raw + d.json.size > PART_RAW_BYTES)) {
                    pack(group); group = mutableListOf(); size = 0; raw = 0
                }
                group += d
                size += d.gzipped
                raw += d.json.size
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
