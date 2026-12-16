package io.github.ridgebackattack.oaktales

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.security.MessageDigest

@Serializable
data class Track(
    val path: String,          // relativ zum WebDAV-Stamm
    val size: Long,
    val title: String,
    val durationMs: Long = 0,
    val etag: String = "",
)

@Serializable
data class Chapter(
    val title: String,
    val track: Int,
    val startMs: Long,
)

@Serializable
data class Book(
    val id: String,            // Pfad der Datei bzw. des Ordners (relativ zum WebDAV-Stamm)
    val title: String,
    val author: String = "",
    val tracks: List<Track>,
    val chapters: List<Chapter> = emptyList(),
    val coverFile: String = "", // lokaler Dateiname im Cover-Zwischenspeicher
    val modified: Long = 0,
    /** Wann zuletzt online nach einem Cover gesucht wurde (0 = noch nie). */
    val coverTried: Long = 0,
    /** Kapiteldatei neben der Audiodatei („Buch.chapters.txt“ oder „Buch.cue“): Pfad|ETag */
    val chapterSrc: String = "",
    /** Mit welcher Version der Einlese-Logik das Buch gelesen wurde (höher = neu einlesen). */
    val scanVersion: Int = 0,
    /** Reihe (Ordnername) und Band-Nummer, z. B. aus „15 Titel.mp3“ oder der Tracknummer im Tag */
    val series: String = "",
    val seriesIndex: Int = 0,
    /** Wann das Buch zum ersten Mal gefunden wurde (0 = schon beim ersten Einlesen da). */
    val addedAt: Long = 0,
) {
    val durationMs: Long get() = tracks.sumOf { it.durationMs }
    val sizeBytes: Long get() = tracks.sumOf { it.size }

    /** Absolute Position im ganzen Buch. */
    fun absolute(track: Int, posMs: Long): Long = tracks.take(track).sumOf { it.durationMs } + posMs

    /** Kapitel, in dem eine Position liegt (Index in [chapters], -1 = keins). */
    fun chapterAt(track: Int, posMs: Long): Int =
        chapters.indexOfLast { it.track < track || (it.track == track && it.startMs <= posMs) }

    /** Ende eines Kapitels (Track, Position); bei Mehrteilern das Ende der Datei. */
    fun chapterEnd(index: Int): Pair<Int, Long> {
        val c = chapters[index]
        val next = chapters.getOrNull(index + 1)
        return if (next != null && next.track == c.track) c.track to next.startMs
        else c.track to tracks[c.track].durationMs
    }
}

@Serializable
private data class LibraryFile(val folder: String = "", val books: List<Book> = emptyList(), val scannedAt: Long = 0)

private val AUDIO = setOf("mp3", "m4a", "m4b", "aac", "ogg", "opus", "flac", "wav")
/** Dateitypen, aus denen Titel, Cover und Kapitel gelesen werden. */
private val TAGGED = setOf("mp3", "m4b", "m4a", "mp4")
private val IMAGES = setOf("jpg", "jpeg", "png", "webp")
private val json = Json { ignoreUnknownKeys = true; encodeDefaults = false }

fun String.ext() = substringAfterLast('.', "").lowercase()
fun sha1(s: String): String = MessageDigest.getInstance("SHA-1").digest(s.toByteArray())
    .joinToString("") { "%02x".format(it) }

/**
 * Natürliche Sortierung: „Teil 2“ vor „Teil 10“, ohne Groß-/Kleinschreibung. Läuft Zeichen für Zeichen
 * ohne Hilfsobjekte – sie wird beim Sortieren der Bibliothek sehr oft aufgerufen.
 */
val naturalOrder = Comparator<String> { a, b ->
    var i = 0
    var j = 0
    while (i < a.length && j < b.length) {
        val ca = a[i]
        val cb = b[j]
        if (ca.isDigit() && cb.isDigit()) {
            // Zahlenblöcke: führende Nullen überspringen, dann zuerst nach Länge, dann Ziffer für Ziffer
            var si = i; while (si < a.length && a[si] == '0') si++
            var sj = j; while (sj < b.length && b[sj] == '0') sj++
            var ei = si; while (ei < a.length && a[ei].isDigit()) ei++
            var ej = sj; while (ej < b.length && b[ej].isDigit()) ej++
            val len = (ei - si) - (ej - sj)
            if (len != 0) return@Comparator len
            for (k in 0 until ei - si) {
                val d = a[si + k] - b[sj + k]
                if (d != 0) return@Comparator d
            }
            i = ei
            j = ej
        } else {
            val d = ca.lowercaseChar() - cb.lowercaseChar()
            if (d != 0) return@Comparator d
            i++
            j++
        }
    }
    (a.length - i) - (b.length - j)
}

private val leadingNumber = Regex("^\\s*(\\d{1,3})\\s*(?:[-–._)]\\s*|\\s+)(.+)$")

/** Erhöhen, wenn sich das Einlesen so ändert, dass bekannte Bücher neu gelesen werden müssen. */
const val SCAN_VERSION = 7

/** So lange gilt ein neu gefundenes Buch als „neu“ (sofern nicht angefangen). */
private const val NEW_FOR_MS = 30L * 24 * 3600_000

object Library {
    private lateinit var file: File
    lateinit var coverDir: File
        private set

    private val _books = MutableStateFlow<List<Book>>(emptyList())
    val books: StateFlow<List<Book>> = _books

    /** Schneller Zugriff nach ID (Wiedergabe, Downloads, Player fragen oft nach einem Buch). */
    @Volatile private var index: Map<String, Book> = emptyMap()

    /** Fortschritt beim Einlesen: [done] von [total] Büchern, zuletzt gelesen [current]. */
    data class ScanProgress(val done: Int, val total: Int, val current: String)

    private val _progress = MutableStateFlow<ScanProgress?>(null)
    val progress: StateFlow<ScanProgress?> = _progress

    private fun publish(list: List<Book>) {
        index = list.associateBy { it.id }
        _books.value = list
    }

    private val _scanning = MutableStateFlow(false)
    val scanning: StateFlow<Boolean> = _scanning

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error

    var scannedAt = 0L
        private set

    fun init(ctx: Context) {
        file = File(ctx.filesDir, "library.json")
        coverDir = File(ctx.filesDir, "covers").apply { mkdirs() }
        runCatching {
            val lf = json.decodeFromString(LibraryFile.serializer(), file.readText())
            if (lf.folder == folderKey()) {
                publish(lf.books)
                scannedAt = lf.scannedAt
            }
        }
    }

    private fun folderKey() = Settings.folders.joinToString("\n")

    /** Neu: erst kürzlich aufgetaucht und noch nicht angefangen. */
    fun isNew(b: Book, p: BookProgress?): Boolean =
        b.addedAt > 0 && p == null && System.currentTimeMillis() - b.addedAt < NEW_FOR_MS

    /**
     * Nächster Band: gleicher Autor (und gleiche Reihe, falls bekannt), kleinste höhere Band-Nummer.
     */
    fun nextVolume(b: Book): Book? {
        if (b.seriesIndex <= 0) return null
        val key = authorKey(b)
        return _books.value.filter {
            it.seriesIndex > b.seriesIndex && authorKey(it) == key && it.series == b.series
        }.minByOrNull { it.seriesIndex }
    }

    /** Bücher, deren Titel oder Autor möglichst viele Wörter der Suche enthält (Sprachbefehle, Auto). */
    fun search(query: String): List<Book> {
        val words = query.lowercase().split(' ').filter { it.length > 1 }
        if (words.isEmpty()) return emptyList()
        return _books.value
            .map { b -> b to words.count { w -> b.title.lowercase().contains(w) || b.author.lowercase().contains(w) } }
            .filter { it.second > 0 }
            .sortedByDescending { it.second }
            .map { it.first }
    }

    /** Alle Bücher eines Autors (für die Reihen-Übersicht), nach Reihe und Band. */
    fun byAuthor(author: String): List<Book> {
        val key = Names.key(Names.parse(author), true)
        return _books.value.filter { authorKey(it) == key }.sortedWith(
            compareBy<Book, String>(naturalOrder) { it.series }.thenBy { it.seriesIndex }.thenBy(naturalOrder) { it.title }
        )
    }

    private fun authorKey(b: Book) = Names.key(Names.parse(b.author), true)

    /** Wurden Bücher mit einer älteren Einlese-Logik gelesen (z. B. nach einem Update)? */
    fun outdated(): Boolean = _books.value.any { it.scanVersion < SCAN_VERSION }

    fun book(id: String): Book? = index[id]

    fun clear() {
        publish(emptyList())
        scannedAt = 0
        file.delete()
        coverDir.listFiles()?.forEach { it.delete() }
    }

    @Synchronized
    private fun save() {
        runCatching {
            val tmp = File(file.path + ".tmp")
            tmp.writeText(json.encodeToString(LibraryFile.serializer(), LibraryFile(folderKey(), _books.value, scannedAt)))
            tmp.renameTo(file)
        }
    }

    /**
     * Durchsucht den Hörbuch-Ordner. Bekannte, unveränderte Bücher werden übernommen; nur neue oder
     * geänderte Dateien werden angefasst (ID3-Tag und erster Rahmen, wenige KB je Datei).
     */
    suspend fun scan(markNew: Boolean = true): List<Book> = withContext(Dispatchers.IO) {
        val dav = Settings.webDav() ?: return@withContext emptyList()
        if (!_scanning.compareAndSet(false, true)) return@withContext emptyList()
        _error.value = null
        try {
            val old = _books.value.associateBy { it.id }
            val found = mutableListOf<Book>()
            for (f in Settings.folders) collect(dav, f, 0, "", found)
            val now = System.currentTimeMillis()
            // Beim allerersten Einlesen (oder ohne Markierung, z. B. nach „Ordner hinzufügen“) ist nichts „neu“
            val stamp = if (markNew && old.isNotEmpty()) now else 0L
            val gate = Semaphore(4)
            fun known(draft: Book): Boolean {
                val prev = old[draft.id] ?: return false
                return prev.scanVersion == SCAN_VERSION && sameFiles(prev, draft) && prev.chapterSrc == draft.chapterSrc &&
                    !(prev.coverFile.isEmpty() && draft.coverFile.startsWith("remote:"))
            }
            // Fortschritt nur über die Bücher, die wirklich gelesen werden müssen
            val toRead = found.count { !known(it) }
            val done = java.util.concurrent.atomic.AtomicInteger()
            if (toRead > 0) _progress.value = ScanProgress(0, toRead, "")
            val result = coroutineScope {
                found.map { draft ->
                    async {
                        gate.withPermit {
                            val prev = old[draft.id]
                            val b = if (known(draft)) prev!!
                            else runCatching { enrich(dav, draft) }.getOrElse {
                                Log.w("OakTales", "Konnte ${draft.id} nicht lesen", it)
                                draft
                            }.copy(addedAt = prev?.addedAt ?: stamp, coverTried = prev?.coverTried ?: 0).also {
                                _progress.value = ScanProgress(done.incrementAndGet(), toRead, listOf(it.author, it.title).filter { s -> s.isNotEmpty() }.joinToString(" – "))
                            }
                            onlineCover(dav, b)
                        }
                    }
                }.awaitAll()
            }.distinctBy { it.id }
            publish(result.sortedWith(compareBy<Book, String>(naturalOrder) { it.title }))
            scannedAt = System.currentTimeMillis()
            save()
            // Nicht mehr gebrauchte Cover aufräumen
            val used = result.map { it.coverFile }.toSet()
            coverDir.listFiles()?.filter { it.name !in used }?.forEach { it.delete() }
            // Zurückgeben, was bei diesem Durchlauf neu dazukam (für die Benachrichtigung)
            result.filter { stamp > 0 && it.id !in old }
        } catch (e: Exception) {
            Log.w("OakTales", "Scan fehlgeschlagen", e)
            _error.value = e.message ?: e.javaClass.simpleName
            emptyList()
        } finally {
            _progress.value = null
            _scanning.value = false
        }
    }

    private fun sameFiles(a: Book, b: Book): Boolean =
        a.tracks.size == b.tracks.size && a.tracks.zip(b.tracks).all { (x, y) ->
            x.path == y.path && x.size == y.size && (x.etag.isEmpty() || y.etag.isEmpty() || x.etag == y.etag)
        }

    /**
     * Ordnerregeln:
     * - eine Audiodatei direkt in einem Sammelordner = ein Buch
     * - ein Ordner mit Audiodateien = ein Buch (Unterordner wie „CD 1“, „CD 2“ gehören dazu)
     * - ein Ordner ohne Audiodateien ist ein Sammelordner (z. B. pro Autor) und wird weiter durchsucht
     */
    private fun collect(dav: WebDav, path: String, depth: Int, parentName: String, out: MutableList<Book>) {
        val entries = dav.list(path)
        val audio = entries.filter { !it.isDir && it.name.ext() in AUDIO }
        val dirs = entries.filter { it.isDir }
        val isRoot = depth == 0
        // Mehrere große Dateien in einem Ordner sind eigene Bücher (z. B. „Jörg Maurer/01 Föhnlage.mp3“,
        // „Jörg Maurer/02 Hochsaison.mp3“ – je ein ganzer Roman). Kleine Dateien (CD-Tracks) sind Teile eines Buchs.
        val separate = audio.size >= 2 && audio.all { it.size >= 40L * 1024 * 1024 }
        if (!isRoot && audio.isNotEmpty() && !separate) {
            out += folderBook(dav, path, entries, dirs, parentName)
            return
        }
        val authorHere = if (isRoot) "" else path.substringAfterLast('/')
        for (a in audio) {
            val base = a.name.substringBeforeLast('.')
            val (num, rest) = splitNumber(base)
            val (author, title) = splitName(rest, authorHere)
            // Bild gleichen Namens neben der Datei („Buch.mp3“ + „Buch.jpg“)
            val side = entries.firstOrNull { !it.isDir && it.name.ext() in IMAGES && it.name.substringBeforeLast('.') == base }
            val chap = entries.firstOrNull { !it.isDir && (it.name == "$base.chapters.txt" || it.name == "$base.cue") }
            out += Book(
                id = a.path, title = title, author = author,
                tracks = listOf(Track(a.path, a.size, title, etag = a.etag)),
                coverFile = side?.let { "remote:" + it.path } ?: "",
                chapterSrc = chap?.let { it.path + "|" + it.etag } ?: "",
                series = authorHere, seriesIndex = num,
                modified = a.modified,
            )
        }
        if (depth < 4) for (d in dirs) collect(dav, d.path, depth + 1, d.name, out)
    }

    private fun folderBook(dav: WebDav, path: String, entries: List<DavEntry>, dirs: List<DavEntry>, parentName: String): Book {
        val files = entries.filter { !it.isDir }.toMutableList()
        // Unterordner (CD 1, CD 2 …) einsammeln
        for (d in dirs.sortedWith(compareBy<DavEntry, String>(naturalOrder) { it.name })) {
            runCatching { dav.list(d.path) }.getOrNull()?.filter { !it.isDir }?.let { files += it }
        }
        val audio = files.filter { it.name.ext() in AUDIO }
            .sortedWith(compareBy<DavEntry, String>(naturalOrder) { it.path.substringBeforeLast('/') }
                .thenBy(naturalOrder) { it.name })
        val (num, name) = splitNumber(path.substringAfterLast('/'))
        val (author, title) = splitName(name, parentName)
        val image = files.filter { it.name.ext() in IMAGES }.minByOrNull {
            val n = it.name.lowercase()
            when {
                n.startsWith("cover") -> 0
                n.startsWith("folder") -> 1
                n.startsWith("front") -> 2
                else -> 3
            }
        }
        return Book(
            id = path, title = title, author = author,
            tracks = audio.map { Track(it.path, it.size, it.name.substringBeforeLast('.'), etag = it.etag) },
            coverFile = image?.let { "remote:" + it.path } ?: "",
            modified = audio.maxOfOrNull { it.modified } ?: 0,
            series = parentName, seriesIndex = num,
        )
    }

    /** „15 Titel“, „15 - Titel“, „015. Titel“ → (15, „Titel“); ohne Nummer (0, Name). */
    fun splitNumber(name: String): Pair<Int, String> {
        val m = leadingNumber.find(name) ?: return 0 to name
        return (m.groupValues[1].toIntOrNull() ?: 0) to m.groupValues[2].trim()
    }

    /** „Autor - Titel“ aufteilen; sonst Autor aus dem übergeordneten Ordner. */
    private fun splitName(name: String, parentAuthor: String): Pair<String, String> {
        val parts = name.split(" - ", " – ", limit = 2)
        return if (parts.size == 2 && parentAuthor.isEmpty()) parts[0].trim() to parts[1].trim()
        else parentAuthor to name.trim()
    }

    /** Dauer, ID3-Angaben, Kapitel und Cover ergänzen. */
    private fun enrich(dav: WebDav, b: Book): Book {
        var book = b
        val coverKey = sha1(b.id)
        val mp3s = b.tracks.withIndex().filter { it.value.path.ext() in TAGGED }
        var tracks = b.tracks
        var firstInfo: Mp3Info? = null
        val order = HashMap<Int, Pair<Int, Int>>() // Index -> (CD, Track) aus dem Tag
        for ((i, t) in mp3s) {
            val info = runCatching {
                if (t.path.ext() == "mp3") Id3.read(dav, t.path, t.size) else Mp4.read(dav, t.path, t.size)
            }.getOrNull() ?: continue
            if (firstInfo == null) firstInfo = info
            if (info.track > 0) order[i] = info.disc to info.track
            tracks = tracks.toMutableList().also { list ->
                list[i] = t.copy(
                    durationMs = info.durationMs,
                    title = if (b.tracks.size > 1) info.title ?: t.title else t.title,
                )
            }
            if (b.tracks.size == 1 && info.chapters.isNotEmpty()) {
                book = book.copy(chapters = info.chapters.map { (ms, title) -> Chapter(title, 0, ms) })
            }
        }
        // Tracknummern aus den Tags haben Vorrang vor dem Dateinamen – aber nur, wenn alle Teile eine haben
        // und keine doppelt vorkommt (sonst bleibt die Reihenfolge nach Ordner und Dateiname)
        if (tracks.size > 1 && order.size == tracks.size && order.values.toSet().size == tracks.size) {
            tracks = tracks.indices.sortedWith(compareBy({ order[it]!!.first }, { order[it]!!.second })).map { tracks[it] }
        }
        book = book.copy(tracks = tracks, scanVersion = SCAN_VERSION)
        // Eigene Kapiteldatei hat Vorrang vor den Kapiteln im ID3-Tag
        if (book.chapterSrc.isNotEmpty() && book.tracks.size == 1) {
            val text = runCatching { dav.get(book.chapterSrc.substringBefore('|'))?.decodeToString() }.getOrNull()
            val list = text?.let { if (book.chapterSrc.substringBefore('|').ext() == "cue") Chapters.parseCue(it) else Chapters.parseTxt(it) }
            if (!list.isNullOrEmpty()) book = book.copy(chapters = list.map { (ms, t) -> Chapter(t, 0, ms) })
        }
        firstInfo?.let { info ->
            if (b.tracks.size == 1) {
                // Einzeldatei: Titel aus dem Tag (ohne vorangestellte Band-Nummer); das Album ist bei Reihen
                // oft der Reihenname und taugt dann nicht als Titel
                val t = (info.title ?: info.album)?.let { splitNumber(it).second }
                if (!t.isNullOrBlank()) book = book.copy(title = t)
                // Ordner war die Reihe, nicht der Autor: Autor aus dem Tag nehmen
                if (!info.artist.isNullOrBlank() && book.series.isNotEmpty() && book.author == book.series &&
                    !info.artist.equals(book.series, ignoreCase = true)
                ) book = book.copy(author = info.artist)
            }
            if (book.author.isEmpty() && !info.artist.isNullOrBlank()) book = book.copy(author = info.artist)
        }
        // Band-Nummer eines Buchs aus einer Datei: Nummer im Dateinamen („01 Föhnlage.mp3“), sonst Tracknummer
        // im Tag – egal ob die Datei lose oder in einem eigenen Ordner liegt
        if (book.seriesIndex == 0 && book.tracks.size == 1) {
            val fromName = splitNumber(book.tracks[0].path.substringAfterLast('/').substringBeforeLast('.')).first
            val n = if (fromName > 0) fromName else firstInfo?.track ?: 0
            if (n > 0) book = book.copy(seriesIndex = n)
        }
        // Reihe heißt wie der Autor: dann ist es nur der Autorenordner
        if (book.series.equals(book.author, ignoreCase = true)) book = book.copy(series = "")
        // Mehrteiler ohne eigene Kapitel: jede Datei ist ein Kapitel
        if (book.chapters.isEmpty() && book.tracks.size > 1) {
            book = book.copy(chapters = book.tracks.mapIndexed { i, t -> Chapter(t.title, i, 0) })
        }
        // Cover: Bilddatei im Ordner, sonst eingebettetes Bild
        val target = File(coverDir, "$coverKey.img")
        val coverBytes: ByteArray? = if (book.coverFile.startsWith("remote:")) {
            runCatching { dav.get(book.coverFile.removePrefix("remote:")) }.getOrNull()
        } else null
        val bytes = coverBytes ?: firstInfo?.cover
        book = if (bytes != null && bytes.isNotEmpty()) {
            target.writeBytes(bytes)
            book.copy(coverFile = target.name)
        } else book.copy(coverFile = "")
        return book
    }

    /**
     * Bücher ohne Bild: online nach einem Cover suchen (höchstens alle 14 Tage je Buch) und es, wenn
     * gewünscht, neben das Hörbuch in die Nextcloud legen – dann haben es alle Geräte und andere Apps.
     */
    private fun onlineCover(dav: WebDav, b: Book): Book {
        if (b.coverFile.isNotEmpty() || !Settings.onlineCovers) return b
        if (System.currentTimeMillis() - b.coverTried < 14L * 24 * 3600_000) return b
        val tried = b.copy(coverTried = System.currentTimeMillis())
        val bytes = CoverSearch.find(b.title, b.author) ?: return tried
        val target = File(coverDir, sha1(b.id) + ".img")
        target.writeBytes(bytes)
        if (Settings.saveCoversToCloud) runCatching {
            val remote = if (b.tracks.size == 1 && b.id == b.tracks[0].path) b.id.substringBeforeLast('.') + ".jpg"
            else b.id.trimEnd('/') + "/cover.jpg"
            dav.put(remote, bytes, "image/jpeg")
        }.onFailure { Log.w("OakTales", "Cover nicht gespeichert", it) }
        return tried.copy(coverFile = target.name)
    }

    fun coverOf(b: Book): File? = b.coverFile.takeIf { it.isNotEmpty() && !it.startsWith("remote:") }
        ?.let { File(coverDir, it) }?.takeIf { it.exists() }

    /** Dauer einer Datei nachtragen, wenn der Player sie genauer kennt. */
    fun updateDuration(bookId: String, track: Int, durationMs: Long) {
        val list = _books.value
        val i = list.indexOfFirst { it.id == bookId }
        if (i < 0 || durationMs <= 0) return
        val b = list[i]
        val t = b.tracks.getOrNull(track) ?: return
        if (kotlin.math.abs(t.durationMs - durationMs) < 2000) return
        val nb = b.copy(tracks = b.tracks.toMutableList().also { it[track] = t.copy(durationMs = durationMs) })
        publish(list.toMutableList().also { it[i] = nb })
        // Wird vom Player (Hauptthread) aufgerufen: Schreiben im Hintergrund
        App.scope.launch(Dispatchers.IO) { save() }
    }
}
