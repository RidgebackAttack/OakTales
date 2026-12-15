package io.github.ridgebackattack.oaktales

import java.util.Locale

/**
 * Kapitel-Dateien neben einer Audiodatei.
 * - „Buch.chapters.txt“: je Zeile „HH:MM:SS.mmm Titel“ (wie mp3chaps; auch „MM:SS Titel“)
 * - „Buch.cue“: CUE-Sheet (TRACK/TITLE/INDEX 01 mm:ss:ff), z. B. von CD-Rips
 */
object Chapters {
    private val line = Regex("""^\s*(?:(\d+):)?(\d{1,2}):(\d{2})(?:[.,](\d{1,3}))?\s*(?:[-–|]\s*)?(.*)$""")

    fun parseTxt(text: String): List<Pair<Long, String>> = text.lineSequence().mapNotNull { l ->
        if (l.isBlank() || l.trimStart().startsWith("#")) return@mapNotNull null
        val m = line.find(l) ?: return@mapNotNull null
        val (h, mi, s, frac, title) = m.destructured
        val ms = ((h.ifEmpty { "0" }.toLong() * 60 + mi.toLong()) * 60 + s.toLong()) * 1000 +
            (frac.padEnd(3, '0').ifEmpty { "0" }.toLong())
        ms to title.trim()
    }.sortedBy { it.first }.toList().let { numberUntitled(it) }

    fun parseCue(text: String): List<Pair<Long, String>> {
        val out = mutableListOf<Pair<Long, String>>()
        var title = ""
        var inTrack = false
        for (raw in text.lineSequence()) {
            val l = raw.trim()
            when {
                l.startsWith("TRACK ", true) -> { inTrack = true; title = "" }
                inTrack && l.startsWith("TITLE ", true) -> title = l.substring(6).trim().trim('"')
                inTrack && l.startsWith("INDEX 01 ", true) -> {
                    val p = l.substring(9).trim().split(':')
                    if (p.size == 3) {
                        val ms = (p[0].toLong() * 60 + p[1].toLong()) * 1000 + p[2].toLong() * 1000 / 75
                        out += ms to title
                    }
                }
            }
        }
        return numberUntitled(out.sortedBy { it.first })
    }

    private fun numberUntitled(l: List<Pair<Long, String>>) = l.mapIndexed { i, (ms, t) -> ms to t.ifEmpty { "${i + 1}" } }

    /** Für das spätere Speichern aus der App. */
    fun toTxt(list: List<Pair<Long, String>>): String = list.joinToString("\n", postfix = "\n") { (ms, t) ->
        val s = ms / 1000
        String.format(Locale.ROOT, "%02d:%02d:%02d.%03d %s", s / 3600, (s % 3600) / 60, s % 60, ms % 1000, t)
    }
}
