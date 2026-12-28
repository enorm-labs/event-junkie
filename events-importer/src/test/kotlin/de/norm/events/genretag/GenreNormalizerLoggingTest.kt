package de.norm.events.genretag

import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory

// #7580: the house genres are normalized once per process, inside whichever import runs first.
class GenreNormalizerLoggingTest {
    private val appender = ListAppender<ILoggingEvent>()
    private val logger = LoggerFactory.getLogger("de.norm.events.genretag.GenreNormalizer") as Logger

    @BeforeEach
    fun attach() {
        appender.start()
        logger.addAppender(appender)
    }

    @AfterEach
    fun detach() {
        logger.detachAppender(appender)
    }

    @Test
    fun `logs an unknown token from a venue's page`() {
        normalizeGenre("Amapiano") shouldContainExactly listOf("Amapiano")

        noSynonymLines() shouldContainExactly listOf("No synonym match for genre token 'Amapiano', using as-is")
    }

    @Test
    fun `keeps a declared genre's unknown token out of the log`() {
        normalizeGenre("Afrobeats, Amapiano, Hip Hop, R&B, Dancehall", logUnknown = false)

        noSynonymLines().shouldBeEmpty()
    }

    private fun noSynonymLines() = appender.list.map { it.formattedMessage }.filter { it.startsWith("No synonym match") }
}
