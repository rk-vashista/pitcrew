package dev.pitcrew.core.log

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RedactTest {
    @Test
    fun theSameValueGivesTheSameTagAndDifferentValuesDiffer() {
        assertEquals(Redact.tag("Rahul"), Redact.tag(" rahul "))
        assertNotEquals(Redact.tag("Rahul"), Redact.tag("Priya"))
    }

    @Test
    fun aTagRevealsNothingOfTheOriginal() {
        val tag = Redact.tag("Rahul Sharma")
        assertFalse(tag.contains("rahul", ignoreCase = true))
        assertTrue(Regex("#[0-9a-f]{6}").matches(tag))
    }

    @Test
    fun aNumberIsHashedWhateverItsFormatting() {
        assertEquals(Redact.number("+49 151 1234 5678"), Redact.number("+4915112345678"))
        assertFalse(Redact.number("+4915112345678").contains("4915"))
        assertTrue(Redact.number("+4915112345678").endsWith("(13 digits)"))
    }

    @Test
    fun missingValuesAreSaidSo() {
        assertEquals("none", Redact.tag(null))
        assertEquals("none", Redact.number(" "))
        assertEquals("none", Redact.text(""))
    }
}
