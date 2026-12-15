package io.github.ridgebackattack.oaktales

import java.nio.charset.Charset

/** Was sich aus dem Anfang einer MP3-Datei lesen lässt, ohne die ganze Datei zu laden. */
data class Mp3Info(
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val cover: ByteArray? = null,
    /** Kapitel aus ID3-CHAP-Rahmen: Start in ms und Titel. */
    val chapters: List<Pair<Long, String>> = emptyList(),
    val durationMs: Long = 0,
    /** Tracknummer (TRCK) und CD-Nummer (TPOS), 0 = nicht angegeben */
    val track: Int = 0,
    val disc: Int = 0,
)

/**
 * Liest ID3v2-Angaben (Titel, Autor, Cover, Kapitel) und die Spieldauer einer MP3-Datei.
 * Gelesen wird nur der Anfang der Datei (Tag + erster Audio-Rahmen) – auch bei Dateien mit mehreren GB.
 */
object Id3 {
    private const val FIRST_READ = 64 * 1024L
    private const val MAX_TAG = 12L * 1024 * 1024

    fun read(dav: WebDav, path: String, fileSize: Long): Mp3Info {
        if (fileSize <= 0) return Mp3Info()
        var head = dav.range(path, 0, minOf(FIRST_READ, fileSize) - 1)
        val tagSize = tagSize(head)
        if (tagSize + 4096 > head.size && head.size < fileSize) {
            val want = minOf(tagSize + 8192, MAX_TAG, fileSize)
            head = dav.range(path, 0, want - 1)
        }
        return parse(head, fileSize)
    }

    /** Größe des ID3v2-Tags samt Kopf (0 = keiner). */
    fun tagSize(b: ByteArray): Long {
        if (b.size < 10 || b[0] != 'I'.code.toByte() || b[1] != 'D'.code.toByte() || b[2] != '3'.code.toByte()) return 0
        val footer = if ((b[5].toInt() and 0x10) != 0) 10 else 0
        return 10L + syncsafe(b, 6) + footer
    }

    fun parse(b: ByteArray, fileSize: Long): Mp3Info {
        val tag = tagSize(b)
        var info = Mp3Info()
        if (tag > 0) info = runCatching { parseTag(b, minOf(tag, b.size.toLong()).toInt()) }.getOrDefault(Mp3Info())
        val dur = runCatching { duration(b, tag.toInt(), fileSize) }.getOrDefault(0L)
        return info.copy(durationMs = dur)
    }

    private fun syncsafe(b: ByteArray, o: Int): Int =
        ((b[o].toInt() and 0x7f) shl 21) or ((b[o + 1].toInt() and 0x7f) shl 14) or
            ((b[o + 2].toInt() and 0x7f) shl 7) or (b[o + 3].toInt() and 0x7f)

    private fun int32(b: ByteArray, o: Int): Int =
        ((b[o].toInt() and 0xff) shl 24) or ((b[o + 1].toInt() and 0xff) shl 16) or
            ((b[o + 2].toInt() and 0xff) shl 8) or (b[o + 3].toInt() and 0xff)

    private fun int24(b: ByteArray, o: Int): Int =
        ((b[o].toInt() and 0xff) shl 16) or ((b[o + 1].toInt() and 0xff) shl 8) or (b[o + 2].toInt() and 0xff)

    private class Frame(val id: String, val start: Int, val size: Int)

    /** Rahmen im Bereich [from, end) – für das Tag selbst und für Unterrahmen von CHAP. */
    private fun frames(b: ByteArray, from: Int, end: Int, ver: Int): List<Frame> {
        val out = mutableListOf<Frame>()
        var p = from
        val hdr = if (ver == 2) 6 else 10
        while (p + hdr <= end) {
            if (b[p].toInt() == 0) break // Auffüllung
            val idLen = if (ver == 2) 3 else 4
            val id = String(b, p, idLen, Charsets.ISO_8859_1)
            if (!id.all { it in 'A'..'Z' || it in '0'..'9' }) break
            val size = when (ver) {
                2 -> int24(b, p + 3)
                4 -> syncsafe(b, p + 4)
                else -> int32(b, p + 4)
            }
            if (size < 0 || p + hdr + size > end) break
            out += Frame(id, p + hdr, size)
            p += hdr + size
        }
        return out
    }

    private fun parseTag(b: ByteArray, tagEnd: Int): Mp3Info {
        val ver = b[3].toInt()
        val flags = b[5].toInt()
        var p = 10
        if ((flags and 0x40) != 0 && ver >= 3) {
            p += if (ver == 4) syncsafe(b, 10) else int32(b, 10) + 4
        }
        var title: String? = null
        var artist: String? = null
        var album: String? = null
        var albumArtist: String? = null
        var track = 0
        var disc = 0
        var cover: ByteArray? = null
        var coverType = -1
        val chapters = mutableListOf<Pair<Long, String>>()
        for (f in frames(b, p, tagEnd, ver)) {
            when (f.id) {
                "TIT2", "TT2" -> title = text(b, f.start, f.size)
                "TPE1", "TP1" -> artist = text(b, f.start, f.size)
                "TPE2", "TP2" -> albumArtist = text(b, f.start, f.size)
                "TALB", "TAL" -> album = text(b, f.start, f.size)
                "TRCK", "TRK" -> track = leadingNumber(text(b, f.start, f.size))
                "TPOS", "TPA" -> disc = leadingNumber(text(b, f.start, f.size))
                "APIC", "PIC" -> picture(b, f.start, f.size, ver)?.let { (type, data) ->
                    // Vorderseite (3) bevorzugen, sonst das erste Bild
                    if (cover == null || (type == 3 && coverType != 3)) { cover = data; coverType = type }
                }
                "CHAP" -> chapter(b, f.start, f.size, ver)?.let { chapters += it }
            }
        }
        return Mp3Info(
            title = title?.takeIf { it.isNotBlank() },
            artist = (artist ?: albumArtist)?.takeIf { it.isNotBlank() },
            album = album?.takeIf { it.isNotBlank() },
            cover = cover,
            chapters = chapters.sortedBy { it.first },
            track = track,
            disc = disc,
        )
    }

    /** „3/12“ → 3 */
    private fun leadingNumber(s: String?): Int = s?.trim()?.takeWhile { it.isDigit() }?.toIntOrNull() ?: 0

    private fun charset(enc: Int): Charset = when (enc) {
        1 -> Charsets.UTF_16
        2 -> Charsets.UTF_16BE
        3 -> Charsets.UTF_8
        else -> Charsets.ISO_8859_1
    }

    private fun text(b: ByteArray, start: Int, size: Int): String? {
        if (size < 2) return null
        val enc = b[start].toInt()
        return String(b, start + 1, size - 1, charset(enc)).trim('\u0000', ' ', '\uFEFF')
            .substringBefore('\u0000').trim()
    }

    /** Ende eines nullterminierten Textes ab [p] (Länge des Terminators je nach Kodierung). */
    private fun skipTerminated(b: ByteArray, p0: Int, end: Int, enc: Int): Int {
        var p = p0
        if (enc == 1 || enc == 2) {
            while (p + 1 < end && !(b[p].toInt() == 0 && b[p + 1].toInt() == 0)) p += 2
            return p + 2
        }
        while (p < end && b[p].toInt() != 0) p++
        return p + 1
    }

    private fun picture(b: ByteArray, start: Int, size: Int, ver: Int): Pair<Int, ByteArray>? {
        val end = start + size
        val enc = b[start].toInt()
        var p = start + 1
        p = if (ver == 2) p + 3 else skipTerminated(b, p, end, 0) // MIME-Typ
        if (p >= end) return null
        val type = b[p].toInt() and 0xff
        p = skipTerminated(b, p + 1, end, enc) // Beschreibung
        if (p >= end) return null
        return type to b.copyOfRange(p, end)
    }

    private fun chapter(b: ByteArray, start: Int, size: Int, ver: Int): Pair<Long, String>? {
        val end = start + size
        var p = skipTerminated(b, start, end, 0) // Element-ID
        if (p + 16 > end) return null
        val startMs = int32(b, p).toLong() and 0xffffffffL
        p += 16
        var title = ""
        for (f in frames(b, p, end, ver)) if (f.id == "TIT2") title = text(b, f.start, f.size) ?: ""
        return startMs to title
    }

    // ---- Spieldauer aus dem ersten MPEG-Rahmen (Xing/Info/VBRI oder konstante Bitrate) ----

    private val BITRATE_V1 = intArrayOf(0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320)
    private val BITRATE_V2 = intArrayOf(0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160)

    fun duration(b: ByteArray, audioStart: Int, fileSize: Long): Long {
        var p = audioStart
        while (p + 4 < b.size && !((b[p].toInt() and 0xff) == 0xff && (b[p + 1].toInt() and 0xe0) == 0xe0)) p++
        if (p + 4 >= b.size) return 0
        val h1 = b[p + 1].toInt() and 0xff
        val h2 = b[p + 2].toInt() and 0xff
        val h3 = b[p + 3].toInt() and 0xff
        val version = (h1 shr 3) and 3 // 3 = MPEG1, 2 = MPEG2, 0 = MPEG2.5
        val layer = (h1 shr 1) and 3   // 1 = Layer III
        if (version == 1 || layer != 1) return 0
        val brIdx = (h2 shr 4) and 0xf
        val srIdx = (h2 shr 2) and 3
        if (brIdx == 0 || brIdx == 15 || srIdx == 3) return 0
        val mpeg1 = version == 3
        val bitrate = (if (mpeg1) BITRATE_V1 else BITRATE_V2)[brIdx] * 1000
        val baseRate = intArrayOf(44100, 48000, 32000)[srIdx]
        val sampleRate = when (version) { 3 -> baseRate; 2 -> baseRate / 2; else -> baseRate / 4 }
        val mono = ((h3 shr 6) and 3) == 3
        val spf = if (mpeg1) 1152 else 576

        val xingOff = p + 4 + if (mpeg1) (if (mono) 17 else 32) else (if (mono) 9 else 17)
        if (xingOff + 12 <= b.size) {
            val id = String(b, xingOff, 4, Charsets.ISO_8859_1)
            if (id == "Xing" || id == "Info") {
                val flags = int32(b, xingOff + 4)
                if ((flags and 1) != 0) {
                    val frames = int32(b, xingOff + 8).toLong() and 0xffffffffL
                    if (frames > 0) return frames * spf * 1000 / sampleRate
                }
            }
        }
        val vbri = p + 4 + 32
        if (vbri + 18 <= b.size && String(b, vbri, 4, Charsets.ISO_8859_1) == "VBRI") {
            val frames = int32(b, vbri + 14).toLong() and 0xffffffffL
            if (frames > 0) return frames * spf * 1000 / sampleRate
        }
        // Konstante Bitrate: aus der Dateigröße hochrechnen
        return (fileSize - p) * 8 * 1000 / bitrate
    }
}
