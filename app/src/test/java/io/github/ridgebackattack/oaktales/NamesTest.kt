package io.github.ridgebackattack.oaktales

import org.junit.Assert.assertEquals
import org.junit.Test

class NamesTest {
    @Test
    fun parse() {
        assertEquals(Person("Theodor", "Fontane"), Names.parse("Theodor Fontane"))
        assertEquals(Person("Theodor", "Fontane"), Names.parse("Fontane, Theodor"))
        assertEquals(Person("R. L.", "Stevenson"), Names.parse("R. L. Stevenson"))
        assertEquals(Person("", "Homer"), Names.parse("Homer"))
        assertEquals(Person("Johann Wolfgang von", "Goethe"), Names.parse("Johann Wolfgang von Goethe & Friedrich Schiller"))
    }

    @Test
    fun display() {
        assertEquals("Fontane, Theodor", authorLabel("Theodor Fontane", true))
        assertEquals("Theodor Fontane", authorLabel("Fontane, Theodor", false))
        assertEquals("Goethe & Schiller", authorLabel("Goethe & Schiller", true))
    }

    @Test
    fun sortByLastName() {
        fun b(t: String, a: String) = Book(id = t, title = t, author = a, tracks = emptyList())
        val books = listOf(b("Faust", "Johann Wolfgang von Goethe"), b("Effi Briest", "Theodor Fontane"), b("Ohne", ""), b("Märchen", "Brüder Grimm"))
        val byLast = arrange(books, SortOptions(SortBy.AUTHOR, groupByAuthor = false, lastNameFirst = true), emptyMap()).map { (it as LibItem.Item).book.title }
        assertEquals(listOf("Effi Briest", "Faust", "Märchen", "Ohne"), byLast)
        val byFirst = arrange(books, SortOptions(SortBy.AUTHOR, groupByAuthor = false, lastNameFirst = false), emptyMap()).map { (it as LibItem.Item).book.title }
        assertEquals(listOf("Märchen", "Faust", "Effi Briest", "Ohne"), byFirst)
    }
}

class VolumeTest {
    @Test
    fun splitNumber() {
        assertEquals(15 to "Der Titel", Library.splitNumber("15 Der Titel"))
        assertEquals(3 to "Titel", Library.splitNumber("03 - Titel"))
        assertEquals(7 to "Titel", Library.splitNumber("007. Titel"))
        assertEquals(0 to "1984", Library.splitNumber("1984"))
        assertEquals(0 to "Effi Briest", Library.splitNumber("Effi Briest"))
    }

    @Test
    fun sortsVolumesWithinAuthor() {
        fun b(t: String, i: Int) = Book(id = t, title = t, author = "Theodor Storm", tracks = emptyList(), series = "Reihe", seriesIndex = i)
        val r = arrange(listOf(b("Zehn", 10), b("Zwei", 2), b("Eins", 1)), SortOptions(SortBy.AUTHOR, groupByAuthor = false), emptyMap())
            .map { (it as LibItem.Item).book.title }
        assertEquals(listOf("Eins", "Zwei", "Zehn"), r)
    }
}
