package io.github.ridgebackattack.oaktales

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

enum class SortBy { TITLE, AUTHOR, RECENT, ADDED, LENGTH }

data class SortOptions(
    val by: SortBy = SortBy.AUTHOR,
    val descending: Boolean = false,
    val groupByAuthor: Boolean = true,
    /** true: „Nachname, Vorname“ (Fontane, Theodor) – false: „Vorname Nachname“ (Theodor Fontane) */
    val lastNameFirst: Boolean = true,
    /** Regal-Ansicht (Buchrücken) statt Kacheln. */
    val shelf: Boolean = false,
)

object Sorting {
    private val _opts = MutableStateFlow(SortOptions())
    val options: StateFlow<SortOptions> = _opts

    fun init(ctx: Context) {
        val sp = ctx.getSharedPreferences("oaktales", Context.MODE_PRIVATE)
        _opts.value = SortOptions(
            by = runCatching { SortBy.valueOf(sp.getString("sortBy", "AUTHOR")!!) }.getOrDefault(SortBy.AUTHOR),
            descending = sp.getBoolean("sortDesc", false),
            groupByAuthor = sp.getBoolean("sortGroup2", true),
            lastNameFirst = sp.getBoolean("sortLastFirst", true),
            shelf = sp.getBoolean("viewShelf", false),
        )
    }

    fun set(ctx: Context, o: SortOptions) {
        _opts.value = o
        ctx.getSharedPreferences("oaktales", Context.MODE_PRIVATE).edit {
            putString("sortBy", o.by.name)
            putBoolean("sortDesc", o.descending)
            putBoolean("sortGroup2", o.groupByAuthor)
            putBoolean("sortLastFirst", o.lastNameFirst)
            putBoolean("viewShelf", o.shelf)
        }
    }
}

/** Name eines Autors in Vor- und Nachname zerlegt. */
data class Person(val first: String, val last: String) {
    fun display(lastFirst: Boolean) = when {
        first.isEmpty() -> last
        lastFirst -> "$last, $first"
        else -> "$first $last"
    }
}

private val coAuthors = Regex("""\s*(?:&|;|/|\bund\b|\band\b|\bog\b)\s*""")
private val spaces = Regex("\\s+")

object Names {
    /** Namenszusätze, die zum Vornamen gehören („Johann Wolfgang von Goethe“ → Goethe, Johann Wolfgang von). */
    private val particles = setOf("von", "van", "de", "der", "den", "du", "da", "di", "zu", "vom", "zum", "le", "la", "del")

    /** Bei mehreren Autoren („A & B“, „A und B“, „A; B“) zählt der erste. */
    fun parse(raw: String): Person {
        val a = raw.split(coAuthors).first().trim()
        if (a.isEmpty()) return Person("", "")
        if (',' in a) {
            val (l, f) = a.split(',', limit = 2)
            return Person(f.trim(), l.trim())
        }
        val parts = a.split(spaces)
        if (parts.size == 1) return Person("", parts[0])
        return Person(parts.dropLast(1).joinToString(" "), parts.last())
    }

    /** Sortierschlüssel: Partikel am Anfang des Vornamens nicht mitzählen. */
    fun key(p: Person, lastFirst: Boolean): String {
        val first = p.first.split(' ').filter { it.lowercase() !in particles }.joinToString(" ")
        return (if (lastFirst) "${p.last} $first" else "$first ${p.last}").trim().lowercase()
    }
}

/** Eine Zeile in der Bibliothek: Überschrift (Autor) oder Buch. */
sealed class LibItem {
    /** [author]: Name wie im Buch, [count]: Bücher in der Gruppe. */
    data class Header(val title: String, val author: String = "", val count: Int = 0) : LibItem()
    data class Item(val book: Book) : LibItem()
}

fun arrange(books: List<Book>, o: SortOptions, progress: Map<String, BookProgress>): List<LibItem> {
    val noAuthorLast = Comparator<Book> { a, b -> (a.author.isBlank()).compareTo(b.author.isBlank()) }
    val byTitle = compareBy<Book, String>(naturalOrder) { it.title }
    // Schlüssel einmal je Buch berechnen statt bei jedem Vergleich (Namen zerlegen ist teuer)
    val authorKeys = books.associate { it.id to Names.key(Names.parse(it.author), o.lastNameFirst) }
    val authorKey = { b: Book -> authorKeys.getValue(b.id) }
    var cmp: Comparator<Book> = when (o.by) {
        SortBy.TITLE -> byTitle
        SortBy.AUTHOR -> noAuthorLast.then(compareBy(naturalOrder, authorKey))
            .then(compareBy<Book, String>(naturalOrder) { it.series }).then(compareBy<Book> { it.seriesIndex }).then(byTitle)
        SortBy.RECENT -> compareByDescending<Book> { progress[it.id]?.updatedAt ?: 0L }.then(byTitle)
        SortBy.ADDED -> compareByDescending<Book> { it.modified }.then(byTitle)
        SortBy.LENGTH -> compareBy<Book> { it.durationMs }.then(byTitle)
    }
    if (o.descending) cmp = cmp.reversed()
    val sorted = books.sortedWith(cmp)
    if (!o.groupByAuthor) return sorted.map { LibItem.Item(it) }
    // Gruppen nach Autor (alphabetisch bzw. umgekehrt), innerhalb der Gruppe die gewählte Sortierung
    val groups = sorted.groupBy { authorKey(it) }
    val keys = groups.keys.sortedWith { a, b ->
        when {
            a.isEmpty() && b.isEmpty() -> 0
            a.isEmpty() -> 1
            b.isEmpty() -> -1
            else -> naturalOrder.compare(a, b) * (if (o.descending && o.by == SortBy.AUTHOR) -1 else 1)
        }
    }
    return keys.flatMap { k ->
        val list = groups.getValue(k)
        val title = list.first().author.takeIf { it.isNotBlank() }?.let { Names.parse(it).display(o.lastNameFirst) } ?: ""
        listOf(LibItem.Header(title, list.first().author, list.size)) + list.map { LibItem.Item(it) }
    }
}

/** Autor so anzeigen, wie es die Sortier-Einstellung vorgibt (bei mehreren Autoren unverändert). */
fun authorLabel(raw: String, lastFirst: Boolean): String {
    if (raw.isBlank()) return ""
    if (coAuthors.containsMatchIn(raw)) return raw
    return Names.parse(raw).display(lastFirst)
}
