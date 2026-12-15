package io.github.ridgebackattack.oaktales

import org.junit.Assert.assertEquals
import org.junit.Test

class ChaptersTest {
    @Test
    fun txt() {
        val l = Chapters.parseTxt("# Kommentar\n00:00:00.000 Kapitel 1\n01:02:03.5 Der Deichbau\n12:34 Kurz\n")
        assertEquals(listOf(0L to "Kapitel 1", 754_000L to "Kurz", 3_723_500L to "Der Deichbau"), l)
    }

    @Test
    fun cue() {
        val cue = """
            FILE "buch.mp3" MP3
              TRACK 01 AUDIO
                TITLE "Anfang"
                INDEX 01 00:00:00
              TRACK 02 AUDIO
                TITLE "Mitte"
                INDEX 01 61:30:37
        """.trimIndent()
        assertEquals(listOf(0L to "Anfang", 3_690_493L to "Mitte"), Chapters.parseCue(cue))
    }

    @Test
    fun roundTrip() {
        val l = listOf(0L to "Eins", 3_723_500L to "Zwei")
        assertEquals(l, Chapters.parseTxt(Chapters.toTxt(l)))
    }
}
