package io.github.ridgebackattack.oaktales

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream

class Id3Test {
    private fun be32(v: Int) = byteArrayOf((v ushr 24).toByte(), (v ushr 16).toByte(), (v ushr 8).toByte(), v.toByte())
    private fun syncsafe(v: Int) = byteArrayOf(((v shr 21) and 0x7f).toByte(), ((v shr 14) and 0x7f).toByte(), ((v shr 7) and 0x7f).toByte(), (v and 0x7f).toByte())

    private fun frame(id: String, body: ByteArray): ByteArray =
        id.toByteArray(Charsets.ISO_8859_1) + be32(body.size) + byteArrayOf(0, 0) + body

    private fun text(s: String) = byteArrayOf(3) + s.toByteArray(Charsets.UTF_8)

    private fun chap(id: String, start: Int, end: Int, title: String): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(id.toByteArray(Charsets.ISO_8859_1)); out.write(0)
        out.write(be32(start)); out.write(be32(end)); out.write(be32(-1)); out.write(be32(-1))
        out.write(frame("TIT2", text(title)))
        return frame("CHAP", out.toByteArray())
    }

    /** Ein MPEG-1-Layer-III-Rahmen (128 kbit/s, 44,1 kHz, Stereo) mit Xing-Kopf und [frames] Rahmen. */
    private fun xingFrame(frames: Int): ByteArray {
        val f = ByteArray(417)
        f[0] = 0xff.toByte(); f[1] = 0xfb.toByte(); f[2] = 0x90.toByte(); f[3] = 0x00
        val off = 4 + 32
        "Xing".toByteArray().copyInto(f, off)
        be32(1).copyInto(f, off + 4)
        be32(frames).copyInto(f, off + 8)
        return f
    }

    @Test
    fun readsTagChaptersCoverAndDuration() {
        val cover = byteArrayOf(1, 2, 3, 4, 5)
        val apic = byteArrayOf(0) + "image/jpeg".toByteArray() + byteArrayOf(0, 3) + "c".toByteArray() + byteArrayOf(0) + cover
        val body = frame("TIT2", text("Der Schimmelreiter")) + frame("TPE1", text("Theodor Storm")) + frame("TRCK", text("3/12")) + frame("TPOS", text("2")) +
            frame("APIC", apic) + chap("ch2", 600_000, 1_200_000, "Zwei") + chap("ch1", 0, 600_000, "Eins")
        val tag = "ID3".toByteArray() + byteArrayOf(3, 0, 0) + syncsafe(body.size) + body
        // 1 Stunde = 3600 s * 44100 / 1152 Rahmen
        val frames = 3600 * 44100 / 1152
        val file = tag + xingFrame(frames)
        val info = Id3.parse(file, 50_000_000)
        assertEquals("Der Schimmelreiter", info.title)
        assertEquals("Theodor Storm", info.artist)
        assertEquals(3, info.track)
        assertEquals(2, info.disc)
        assertNotNull(info.cover)
        assertTrue(info.cover!!.contentEquals(cover))
        assertEquals(listOf(0L to "Eins", 600_000L to "Zwei"), info.chapters)
        assertTrue("Dauer ${info.durationMs}", kotlin.math.abs(info.durationMs - 3_600_000) < 2000)
    }

    @Test
    fun constantBitrateWithoutTag() {
        val f = ByteArray(417)
        f[0] = 0xff.toByte(); f[1] = 0xfb.toByte(); f[2] = 0x90.toByte(); f[3] = 0x00 // 128 kbit/s
        // 1 GB bei 128 kbit/s ≈ 18,6 Stunden
        val size = 1_000_000_000L
        val dur = Id3.duration(f, 0, size)
        assertEquals(size * 8 * 1000 / 128_000, dur)
    }

    @Test
    fun naturalSort() {
        val l = listOf("Teil 10", "Teil 2", "Teil 1").sortedWith(naturalOrder)
        assertEquals(listOf("Teil 1", "Teil 2", "Teil 10"), l)
    }
}
