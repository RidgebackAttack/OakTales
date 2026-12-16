package io.github.ridgebackattack.oaktales

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

@Serializable
data class BookProgress(
    val track: Int = 0,
    val posMs: Long = 0,
    val updatedAt: Long = 0,
    val finished: Boolean = false,
)

@Serializable
data class Bookmark(
    val id: String = UUID.randomUUID().toString(),
    val bookId: String,
    val track: Int,
    val posMs: Long,
    val note: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val deleted: Boolean = false,
)

@Serializable
data class ProgressData(
    val format: Int = 1,
    val books: Map<String, BookProgress> = emptyMap(),
    val bookmarks: List<Bookmark> = emptyList(),
)

/**
 * Hörposition und Lesezeichen. Liegen lokal und als kleine Datei im Hörbuch-Ordner der Nextcloud
 * (.oaktales/progress-<Benutzer>.json), damit Handy und Tablet an derselben Stelle weitermachen.
 * Zusammenführen: je Buch bzw. Lesezeichen gewinnt der neueste Stand.
 */
object Progress {
    private lateinit var file: File
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private val mutex = Mutex()

    private val _data = MutableStateFlow(ProgressData())
    val data: StateFlow<ProgressData> = _data

    private val _syncError = MutableStateFlow<String?>(null)
    val syncError: StateFlow<String?> = _syncError

    @Volatile private var dirty = false

    fun init(ctx: Context) {
        file = File(ctx.filesDir, "progress.json")
        runCatching { _data.value = json.decodeFromString(ProgressData.serializer(), file.readText()) }
    }

    fun of(bookId: String): BookProgress? = _data.value.books[bookId]

    fun bookmarks(bookId: String? = null): List<Bookmark> =
        _data.value.bookmarks.filter { !it.deleted && (bookId == null || it.bookId == bookId) }
            .sortedWith(compareBy({ it.bookId }, { it.track }, { it.posMs }))

    @Synchronized
    private fun update(f: (ProgressData) -> ProgressData) {
        _data.value = f(_data.value)
        dirty = true
        saveLocal()
    }

    private fun saveLocal() {
        runCatching {
            val tmp = File(file.path + ".tmp")
            tmp.writeText(json.encodeToString(ProgressData.serializer(), _data.value))
            tmp.renameTo(file)
        }
    }

    fun setPosition(bookId: String, track: Int, posMs: Long, finished: Boolean = false) = update { d ->
        d.copy(books = d.books + (bookId to BookProgress(track, posMs.coerceAtLeast(0), System.currentTimeMillis(), finished)))
    }

    fun markFinished(bookId: String, finished: Boolean) = update { d ->
        val old = d.books[bookId] ?: BookProgress()
        val p = if (finished) old.copy(finished = true) else BookProgress(0, 0, 0, false)
        d.copy(books = d.books + (bookId to p.copy(updatedAt = System.currentTimeMillis())))
    }

    fun addBookmark(b: Bookmark) = update { d -> d.copy(bookmarks = d.bookmarks + b) }

    fun editBookmark(id: String, note: String) = update { d ->
        d.copy(bookmarks = d.bookmarks.map { if (it.id == id) it.copy(note = note, updatedAt = System.currentTimeMillis()) else it })
    }

    fun deleteBookmark(id: String) = update { d ->
        d.copy(bookmarks = d.bookmarks.map { if (it.id == id) it.copy(deleted = true, updatedAt = System.currentTimeMillis()) else it })
    }

    private fun remotePath(): String? {
        val acc = Settings.account ?: return null
        val safe = acc.user.replace(Regex("[^A-Za-z0-9._@-]"), "_")
        val base = Settings.folder
        return (if (base.isEmpty()) "" else "$base/") + ".oaktales/progress-$safe.json"
    }

    fun merge(a: ProgressData, b: ProgressData): ProgressData {
        val books = (a.books.keys + b.books.keys).associateWith { k ->
            val x = a.books[k]
            val y = b.books[k]
            when {
                x == null -> y!!
                y == null -> x
                y.updatedAt > x.updatedAt -> y
                else -> x
            }
        }
        val marks = (a.bookmarks + b.bookmarks).groupBy { it.id }.values.map { l -> l.maxBy { it.updatedAt } }
        return ProgressData(books = books, bookmarks = marks)
    }

    /** Mit der Nextcloud abgleichen. [force]: auch ohne lokale Änderung (z. B. beim App-Start). */
    /**
     * Wo ein Buch weitergeht: gespeicherte Stelle (je nach Pausenlänge etwas zurück), bei gehörten Büchern von vorn.
     * [track]/[posMs] erzwingen eine Stelle (Kapitel, Lesezeichen).
     */
    fun resumePoint(book: Book, track: Int? = null, posMs: Long? = null): Pair<Int, Long> {
        val saved = of(book.id)
        val t = (track ?: saved?.takeIf { !it.finished }?.track ?: 0).coerceIn(0, (book.tracks.size - 1).coerceAtLeast(0))
        val p = posMs ?: saved?.takeIf { !it.finished && it.track == t }?.let {
            (it.posMs - Settings.rewindFor(System.currentTimeMillis() - it.updatedAt)).coerceAtLeast(0)
        } ?: 0
        return t to p
    }

    /** Das zuletzt gehörte, noch nicht beendete Buch. */
    fun lastBook(): Book? = _data.value.books.entries.filter { !it.value.finished && it.value.updatedAt > 0 }
        .sortedByDescending { it.value.updatedAt }.firstNotNullOfOrNull { Library.book(it.key) }

    suspend fun sync(force: Boolean = false) = withContext(Dispatchers.IO) {
        val dav = Settings.webDav() ?: return@withContext
        val path = remotePath() ?: return@withContext
        if (!force && !dirty) return@withContext
        mutex.withLock {
            try {
                val remote = dav.get(path)?.let { json.decodeFromString(ProgressData.serializer(), it.decodeToString()) }
                val wasDirty = dirty
                dirty = false
                val merged = if (remote != null) merge(_data.value, remote) else _data.value
                synchronized(this@Progress) {
                    // Was während des Ladens lokal dazukam, bleibt erhalten
                    _data.value = merge(merged, _data.value)
                    saveLocal()
                }
                if (remote == null || wasDirty || merged != remote) {
                    dav.mkdir(path.substringBeforeLast('/'))
                    dav.put(path, json.encodeToString(ProgressData.serializer(), _data.value).toByteArray())
                }
                _syncError.value = null
            } catch (e: Exception) {
                dirty = true
                Log.w("OakTales", "Abgleich fehlgeschlagen", e)
                _syncError.value = e.message ?: e.javaClass.simpleName
            }
        }
    }

    fun clear() {
        _data.value = ProgressData()
        file.delete()
    }
}
