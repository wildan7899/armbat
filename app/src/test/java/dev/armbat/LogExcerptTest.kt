package dev.armbat

import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class LogExcerptTest {
    @get:Rule val temporaryFolder = TemporaryFolder()

    private fun read(text: String, maxBytes: Int): LogExcerpt {
        val log = temporaryFolder.newFile()
        log.writeText(text)
        return readLogTail(log, maxBytes)
    }

    @Test fun emptyFile() {
        assertEquals(LogExcerpt("", false), read("", 16))
    }

    @Test fun wholeLogUnderLimit() {
        assertEquals(LogExcerpt("first\nlatest\n", false), read("first\nlatest\n", 32))
    }

    @Test fun tailStartingPartwayThroughOlderLineSkipsPartialLine() {
        assertEquals(LogExcerpt("latest\n", true), read("older line\nlatest\n", 10))
    }

    @Test fun tailStartingOnLineBoundaryKeepsThatLine() {
        assertEquals(LogExcerpt("latest\n", true), read("first\nlatest\n", 7))
    }

    @Test fun longSingleLineDoesNotBeginWithCorruptUtf8() {
        assertEquals(LogExcerpt("AB", true), read("first🙂AB", 4))
    }
}
