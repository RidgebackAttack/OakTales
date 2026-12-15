package io.github.ridgebackattack.oaktales

import java.nio.ByteBuffer

/**
 * Liest Titel, Autor, Cover, Spieldauer und Kapitel aus M4B/M4A-Dateien.
 * Geladen wird nur der „moov“-Block (Inhaltsverzeichnis), nicht die Audiodaten –
 * auch wenn er am Dateiende liegt. Kapitel: Nero-„chpl“ oder QuickTime-Kapitelspur.
 */
object Mp4 {
    private const val MAX_MOOV = 24L * 1024 * 1024

    fun read(dav: WebDav, path: String, fileSize: Long): Mp3Info {
        val moov = findMoov(dav, path, fileSize) ?: return Mp3Info()
        return parse(moov.first, moov.second) { from, to -> dav.range(path, from, to) }
    }

    /** Sucht den moov-Block über die Kopfzeilen der obersten Ebene (wenige kleine Anfragen). */
    private fun findMoov(dav: WebDav, path: String, fileSize: Long): Pair<ByteArray, Long>? {
        var pos = 0L
        repeat(32) {
            if (pos + 8 > fileSize) return null
            val h = dav.range(path, pos, minOf(pos + 15, fileSize - 1))
            if (h.size < 8) return null
            var size = u32(h, 0)
            val type = String(h, 4, 4, Charsets.ISO_8859_1)
            var header = 8
            if (size == 1L && h.size >= 16) { size = u64(h, 8); header = 16 }
            if (size == 0L) size = fileSize - pos
            if (size < header) return null
            if (type == "moov") {
                if (size > MAX_MOOV) return null
                return dav.range(path, pos + header, pos + size - 1) to (pos + header)
            }
            pos += size
        }
        return null
    }

    private fun u32(b: ByteArray, o: Int) = ByteBuffer.wrap(b, o, 4).int.toLong() and 0xffffffffL
    private fun u64(b: ByteArray, o: Int) = ByteBuffer.wrap(b, o, 8).long
    private fun u16(b: ByteArray, o: Int) = ((b[o].toInt() and 0xff) shl 8) or (b[o + 1].toInt() and 0xff)

    private class Box(val type: String, val start: Int, val end: Int)

    private fun children(b: ByteArray, from: Int, to: Int): List<Box> {
        val out = mutableListOf<Box>()
        var p = from
        while (p + 8 <= to) {
            var size = u32(b, p)
            var header = 8
            if (size == 1L && p + 16 <= to) { size = u64(b, p + 8); header = 16 }
            if (size == 0L) size = (to - p).toLong()
            if (size < header || p + size > to) break
            out += Box(String(b, p + 4, 4, Charsets.ISO_8859_1), p + header, (p + size).toInt())
            p += size.toInt()
        }
        return out
    }

    private fun child(b: ByteArray, box: Box?, type: String): Box? =
        box?.let { children(b, it.start, it.end).firstOrNull { c -> c.type == type } }

    /** [b]: Inhalt des moov-Blocks; [readFile]: liest Bytes aus der Datei (für die Kapiteltitel der Kapitelspur). */
    fun parse(b: ByteArray, @Suppress("UNUSED_PARAMETER") moovOffset: Long, readFile: (Long, Long) -> ByteArray): Mp3Info {
        val top = children(b, 0, b.size)
        val mvhd = top.firstOrNull { it.type == "mvhd" }
        val durationMs = mvhd?.let {
            val v = b[it.start].toInt()
            if (v == 1) {
                val ts = u32(b, it.start + 20)
                if (ts > 0) u64(b, it.start + 24) * 1000 / ts else 0
            } else {
                val ts = u32(b, it.start + 12)
                if (ts > 0) u32(b, it.start + 16) * 1000 / ts else 0
            }
        } ?: 0L

        var info = Mp3Info(durationMs = durationMs)
        val udta = top.firstOrNull { it.type == "udta" }
        // iTunes-Angaben: moov/udta/meta/ilst
        child(b, udta, "meta")?.let { meta ->
            // meta ist eine „Full Box“: 4 Bytes Version/Flags vor den Kindern
            val ilst = children(b, meta.start + 4, meta.end).firstOrNull { it.type == "ilst" }
            if (ilst != null) info = readIlst(b, ilst, info)
        }
        // Nero-Kapitel: moov/udta/chpl
        child(b, udta, "chpl")?.let { chpl ->
            val list = readChpl(b, chpl)
            if (list.isNotEmpty()) return info.copy(chapters = list)
        }
        // QuickTime-Kapitelspur: eine Spur verweist per tref/chap auf eine Textspur
        val traks = top.filter { it.type == "trak" }
        val chapId = traks.firstNotNullOfOrNull { t ->
            child(b, child(b, t, "tref"), "chap")?.let { c -> if (c.end - c.start >= 4) u32(b, c.start) else null }
        }
        if (chapId != null) {
            val trak = traks.firstOrNull { t -> child(b, t, "tkhd")?.let { trackId(b, it) } == chapId }
            if (trak != null) runCatching { readChapterTrack(b, trak, readFile) }.getOrNull()
                ?.takeIf { it.isNotEmpty() }?.let { return info.copy(chapters = it) }
        }
        return info
    }

    private fun trackId(b: ByteArray, tkhd: Box): Long = if (b[tkhd.start].toInt() == 1) u32(b, tkhd.start + 20) else u32(b, tkhd.start + 12)

    private fun readIlst(b: ByteArray, ilst: Box, base: Mp3Info): Mp3Info {
        var info = base
        for (item in children(b, ilst.start, ilst.end)) {
            val data = children(b, item.start, item.end).firstOrNull { it.type == "data" } ?: continue
            val payload = data.start + 8 // Typ (4) + Locale (4)
            if (payload > data.end) continue
            fun text() = String(b, payload, data.end - payload, Charsets.UTF_8).trim()
            when (item.type) {
                "©nam" -> info = info.copy(title = text().ifEmpty { null })
                "©ART", "aART" -> if (info.artist == null) info = info.copy(artist = text().ifEmpty { null })
                "©alb" -> info = info.copy(album = text().ifEmpty { null })
                "trkn" -> if (data.end - payload >= 4) info = info.copy(track = u16(b, payload + 2))
                "disk" -> if (data.end - payload >= 4) info = info.copy(disc = u16(b, payload + 2))
                "covr" -> if (info.cover == null) info = info.copy(cover = b.copyOfRange(payload, data.end))
            }
        }
        return info
    }

    /** Wie ffmpeg: Version, Flags, (bei Version 1: 4 Bytes reserviert), Anzahl, je Kapitel Start (100 ns) + Titel. */
    private fun readChpl(b: ByteArray, box: Box): List<Pair<Long, String>> {
        var p = box.start
        val version = b[p].toInt(); p += 4
        if (version != 0) p += 4
        if (p >= box.end) return emptyList()
        val n = b[p].toInt() and 0xff; p += 1
        val out = mutableListOf<Pair<Long, String>>()
        repeat(n) {
            if (p + 9 > box.end) return out
            val start = u64(b, p) / 10_000; p += 8
            val len = b[p].toInt() and 0xff; p += 1
            if (p + len > box.end) return out
            out += start to String(b, p, len, Charsets.UTF_8).trim(); p += len
        }
        return out.sortedBy { it.first }
    }

    private fun readChapterTrack(b: ByteArray, trak: Box, readFile: (Long, Long) -> ByteArray): List<Pair<Long, String>> {
        val mdia = child(b, trak, "mdia") ?: return emptyList()
        val mdhd = child(b, mdia, "mdhd") ?: return emptyList()
        val timescale = if (b[mdhd.start].toInt() == 1) u32(b, mdhd.start + 20) else u32(b, mdhd.start + 12)
        if (timescale <= 0) return emptyList()
        val stbl = child(b, child(b, mdia, "minf"), "stbl") ?: return emptyList()

        // Startzeiten aus stts (Dauer je Sample)
        val starts = mutableListOf<Long>()
        child(b, stbl, "stts")?.let { s ->
            val n = u32(b, s.start + 4).toInt()
            var t = 0L
            for (i in 0 until n) {
                val o = s.start + 8 + i * 8
                if (o + 8 > s.end) break
                val count = u32(b, o)
                val delta = u32(b, o + 4)
                for (k in 0L until count) { starts += t * 1000 / timescale; t += delta }
            }
        }
        // Größen (stsz)
        val sizes = mutableListOf<Long>()
        child(b, stbl, "stsz")?.let { s ->
            val fixed = u32(b, s.start + 4)
            val n = u32(b, s.start + 8).toInt()
            for (i in 0 until n) sizes += if (fixed != 0L) fixed else u32(b, s.start + 12 + i * 4)
        }
        // Chunk-Offsets (stco/co64) und Samples je Chunk (stsc)
        val chunkOffsets = mutableListOf<Long>()
        child(b, stbl, "stco")?.let { s -> for (i in 0 until u32(b, s.start + 4).toInt()) chunkOffsets += u32(b, s.start + 8 + i * 4) }
        child(b, stbl, "co64")?.let { s -> for (i in 0 until u32(b, s.start + 4).toInt()) chunkOffsets += u64(b, s.start + 8 + i * 8) }
        val stsc = mutableListOf<Triple<Int, Int, Int>>() // erster Chunk (1-basiert), Samples je Chunk
        child(b, stbl, "stsc")?.let { s ->
            for (i in 0 until u32(b, s.start + 4).toInt()) {
                val o = s.start + 8 + i * 12
                stsc += Triple(u32(b, o).toInt(), u32(b, o + 4).toInt(), 0)
            }
        }
        if (sizes.isEmpty() || chunkOffsets.isEmpty()) return emptyList()
        // Datei-Offset jedes Samples
        val offsets = mutableListOf<Long>()
        var sample = 0
        for (c in chunkOffsets.indices) {
            val perChunk = stsc.lastOrNull { it.first <= c + 1 }?.second ?: 1
            var off = chunkOffsets[c]
            repeat(perChunk) {
                if (sample < sizes.size) { offsets += off; off += sizes[sample]; sample++ }
            }
        }
        val count = minOf(offsets.size, sizes.size, starts.size)
        if (count == 0) return emptyList()
        // Kapiteltitel liegen meist nah beieinander: in einem Stück lesen, sonst einzeln
        val lo = offsets.take(count).min()
        val hi = (0 until count).maxOf { offsets[it] + sizes[it] }
        val block = if (hi - lo <= 2L * 1024 * 1024) readFile(lo, hi - 1) else null
        val out = mutableListOf<Pair<Long, String>>()
        for (i in 0 until count) {
            val bytes = if (block != null) {
                val s = (offsets[i] - lo).toInt()
                block.copyOfRange(s, minOf(block.size, s + sizes[i].toInt()))
            } else readFile(offsets[i], offsets[i] + sizes[i] - 1)
            // Text-Sample: 2 Bytes Länge, dann UTF-8
            val title = if (bytes.size >= 2) {
                val len = minOf(u16(bytes, 0), bytes.size - 2)
                String(bytes, 2, len, Charsets.UTF_8).trim()
            } else ""
            out += starts[i] to title
        }
        return out
    }
}
