package io.github.ridgebackattack.oaktales

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

class Mp4Test {
    private fun box(type: String, vararg body: ByteArray): ByteArray {
        val content = body.fold(ByteArray(0)) { a, b -> a + b }
        return ByteBuffer.allocate(8).putInt(8 + content.size).array().also { "${type}".toByteArray(Charsets.ISO_8859_1).copyInto(it, 4) } + content
    }

    @Test
    fun readsNeroChaptersTitleAndDuration() {
        // mvhd v0: version/flags(4) creation(4) modification(4) timescale(4) duration(4)
        val mvhd = box("mvhd", ByteBuffer.allocate(20).putInt(0).putInt(0).putInt(0).putInt(1000).putInt(7_200_000).array())
        val chpl = ByteArrayOutputStream().apply {
            write(byteArrayOf(1, 0, 0, 0)); write(ByteArray(4)); write(2)
            for ((start, t) in listOf(0L to "Anfang", 36_000_000_000L to "Mitte")) {
                write(ByteBuffer.allocate(8).putLong(start).array()); write(t.length); write(t.toByteArray())
            }
        }.toByteArray()
        val data = box("data", ByteArray(8), "Föhnlage".toByteArray())
        val ilst = box("ilst", box("\u00a9nam", data))
        val meta = box("meta", ByteArray(4), ilst)
        val moov = mvhd + box("udta", meta, box("chpl", chpl))
        val info = Mp4.parse(moov, 0) { _, _ -> ByteArray(0) }
        assertEquals(7_200_000L, info.durationMs)
        assertEquals("Föhnlage", info.title)
        assertEquals(listOf(0L to "Anfang", 3_600_000L to "Mitte"), info.chapters)
    }
}
