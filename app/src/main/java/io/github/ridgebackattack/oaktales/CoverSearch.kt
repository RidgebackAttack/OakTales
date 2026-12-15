package io.github.ridgebackattack.oaktales

import android.net.Uri
import android.util.Log
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Request

/**
 * Cover für Bücher ohne eigenes Bild suchen – bei Open Library (Internet Archive): frei, ohne Konto,
 * ohne Werbe-Tracking. Übertragen werden nur Titel und Autor des Buchs.
 */
object CoverSearch {
    /** Typische Zusätze von Hörbuch-Dateinamen, die die Suche stören. */
    private val noise = listOf(
        Regex("""\((ungekürzt|gekürzt|unabridged|abridged|hörbuch|audiobook|lesung)[^)]*\)""", RegexOption.IGNORE_CASE),
        Regex("""\[[^]]*]"""),
        Regex("""\b(ungekürzt|hörbuch|audiobook|mp3|cd\s*\d+)\b""", RegexOption.IGNORE_CASE),
        Regex("""^\s*\d+\s*[-_.]\s*"""),
    )

    fun cleanTitle(t: String): String {
        var s = t.replace('_', ' ')
        noise.forEach { s = it.replace(s, " ") }
        return s.replace(Regex("\\s+"), " ").trim(' ', '-', '–', ':', '.')
    }

    /** Liefert die Bilddaten oder null. */
    fun find(title: String, author: String): ByteArray? {
        val t = cleanTitle(title)
        if (t.length < 2) return null
        return query(t, author) ?: if (author.isNotBlank()) query(t, "") else null
    }

    private fun query(title: String, author: String): ByteArray? = runCatching {
        val url = Uri.parse("https://openlibrary.org/search.json").buildUpon()
            .appendQueryParameter("title", title)
            .apply { if (author.isNotBlank()) appendQueryParameter("author", author) }
            .appendQueryParameter("fields", "cover_i,title")
            .appendQueryParameter("limit", "5")
            .build().toString()
        val id = Http.client.newCall(Request.Builder().url(url).build()).execute().use { r ->
            if (!r.isSuccessful) return@runCatching null
            val docs = Json.parseToJsonElement(r.body.string()).jsonObject["docs"]?.jsonArray ?: return@runCatching null
            docs.firstNotNullOfOrNull { it.jsonObject["cover_i"]?.jsonPrimitive?.intOrNull?.takeIf { id -> id > 0 } }
        } ?: return@runCatching null
        Http.client.newCall(Request.Builder().url("https://covers.openlibrary.org/b/id/$id-L.jpg").build()).execute().use { r ->
            if (!r.isSuccessful) return@runCatching null
            r.body.bytes().takeIf { it.size > 1000 } // winzige Platzhalterbilder ignorieren
        }
    }.onFailure { Log.w("OakTales", "Cover-Suche fehlgeschlagen", it) }.getOrNull()
}
