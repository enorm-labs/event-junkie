package de.norm.events.importing

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import de.norm.events.event.EventEntity
import de.norm.events.scraper.HttpFetchException
import de.norm.events.scraper.ImportResult
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import java.time.LocalDate

/** When an import removes stored events, and when a collapsed scrape keeps them. */
class EventImportServiceCleanupTest : EventImportServiceTestBase() {
    @Nested
    inner class StaleEventCleanup {
        @Test
        fun `removes stale events no longer listed by source`() =
            runTest {
                val src = source()
                val eventDate = LocalDate.of(2026, 6, 15)

                // Currently scraped events
                val scrapedEvents =
                    listOf(
                        scrapedEvent(title = "Active Event", sourceId = "cassiopeia:active", eventDate = eventDate)
                    )

                // Existing events in DB — one is stale (not in scraped list)
                val activeEvent =
                    EventEntity(
                        id = 1L,
                        venueId = 10L,
                        title = "Active Event",
                        slug = "active",
                        eventDate = eventDate,
                        sourceId = "cassiopeia:active",
                        eventSourceId = 1L
                    )
                val staleEvent =
                    EventEntity(
                        id = 2L,
                        venueId = 10L,
                        title = "Removed Event",
                        slug = "removed",
                        eventDate = eventDate,
                        sourceId = "cassiopeia:removed",
                        eventSourceId = 1L
                    )

                coEvery { cassiopeiaImporter.importEvents(any(), any(), any()) } returns
                    ImportResult.Success(events = scrapedEvents, etag = null, lastModified = null)
                coEvery {
                    eventRepository.findByEventSourceIdAndEventDateBetween(any(), any(), any())
                } returns listOf(activeEvent, staleEvent).asFlow()

                service.importFromSource(src)

                coVerify {
                    eventRepository.deleteByIdIn(match { 2L in it })
                }
            }

        @Test
        fun `opens the cleanup window when the importer lists its whole programme`() =
            runTest {
                val src = source()
                val scrapedEvents = listOf(scrapedEvent(title = "Active Event", sourceId = "cassiopeia:active", eventDate = LocalDate.of(2026, 6, 15)))
                coEvery { cassiopeiaImporter.listsWholeProgramme } returns true
                coEvery { cassiopeiaImporter.importEvents(any(), any(), any()) } returns
                    ImportResult.Success(events = scrapedEvents, etag = null, lastModified = null)
                coEvery { eventRepository.findByEventSourceIdAndEventDateGreaterThanEqual(any(), any()) } returns emptyFlow()

                service.importFromSource(src)

                coVerify { eventRepository.findByEventSourceIdAndEventDateGreaterThanEqual(any(), any()) }
                coVerify(exactly = 0) { eventRepository.findByEventSourceIdAndEventDateBetween(any(), any(), any()) }
            }

        @Test
        fun `skips the cleanup when the scrape is incomplete, even for a whole programme`() =
            runTest {
                val src = source()
                val scrapedEvents = listOf(scrapedEvent(title = "Active Event", sourceId = "cassiopeia:active", eventDate = LocalDate.of(2026, 6, 15)))
                coEvery { cassiopeiaImporter.listsWholeProgramme } returns true
                coEvery { cassiopeiaImporter.importEvents(any(), any(), any()) } returns
                    ImportResult.Success(events = scrapedEvents, etag = null, lastModified = null, complete = false)

                service.importFromSource(src)

                coVerify(exactly = 0) { eventRepository.findByEventSourceIdAndEventDateGreaterThanEqual(any(), any()) }
                coVerify(exactly = 0) { eventRepository.findByEventSourceIdAndEventDateBetween(any(), any(), any()) }
                coVerify(exactly = 0) { eventRepository.deleteByIdIn(any()) }
            }

        @Test
        fun `keeps a stored event whose dateless row was dropped for a failed page, and still removes one the venue took down`() =
            runTest {
                val src = source()
                val eventDate = LocalDate.of(2026, 6, 15)
                val scrapedEvents = listOf(scrapedEvent(title = "Active Event", sourceId = "cassiopeia:active", eventDate = eventDate))

                fun stored(
                    id: Long,
                    sourceId: String
                ) = EventEntity(id = id, venueId = 10L, title = sourceId, slug = sourceId, eventDate = eventDate, sourceId = sourceId, eventSourceId = 1L)

                coEvery { cassiopeiaImporter.listsWholeProgramme } returns true
                coEvery { cassiopeiaImporter.importEvents(any(), any(), any()) } returns
                    ImportResult.Success(events = scrapedEvents, etag = null, lastModified = null, spared = setOf("cassiopeia:dateless"))
                coEvery { eventRepository.findByEventSourceIdAndEventDateGreaterThanEqual(any(), any()) } returns
                    listOf(stored(1L, "cassiopeia:active"), stored(2L, "cassiopeia:dateless"), stored(3L, "cassiopeia:removed")).asFlow()

                service.importFromSource(src)

                coVerify(exactly = 1) { eventRepository.deleteByIdIn(listOf(3L)) }
                coVerify(exactly = 0) { eventRepository.deleteByIdIn(match { 2L in it }) }
            }

        @Test
        fun `does not delete events when scraped list is empty`() =
            runTest {
                val src = source()

                coEvery { cassiopeiaImporter.importEvents(any(), any(), any()) } returns
                    ImportResult.Success(events = emptyList(), etag = null, lastModified = null)

                service.importFromSource(src)

                coVerify(exactly = 0) {
                    eventRepository.deleteByIdIn(any())
                }
            }
    }

    /** The collapse guard's streak, counter and log line (#5934); the judgement itself is [EventUpsertServiceStaleCleanupTest]'s. */
    @Nested
    inner class CollapseStreak {
        private val today = LocalDate.of(2026, 6, 15)

        /** 30 rows held in the window, of which the scrape lists [listed]. */
        private fun scrapeListing(
            src: EventSourceEntity,
            listed: Int
        ) {
            val held =
                (1..30).map {
                    EventEntity(
                        id = it.toLong(),
                        venueId = 10L,
                        title = "Held $it",
                        slug = "held-$it",
                        eventDate = today,
                        sourceId = "cassiopeia:$it",
                        eventSourceId = 1L
                    )
                }
            coEvery { eventRepository.findByEventSourceIdAndEventDateBetween(any(), any(), any()) } returns held.asFlow()
            coEvery { cassiopeiaImporter.importEvents(src.url, any(), any()) } returns
                ImportResult.Success(
                    events = held.take(listed).map { scrapedEvent(title = it.title, sourceId = it.sourceId) },
                    etag = null,
                    lastModified = null
                )
        }

        private suspend fun captureLogs(block: suspend () -> Unit): List<ILoggingEvent> {
            val log = LoggerFactory.getLogger(EventImportService::class.java) as Logger
            val appender = ListAppender<ILoggingEvent>().apply { start() }
            log.addAppender(appender)
            try {
                block()
            } finally {
                log.detachAppender(appender)
                appender.stop()
            }
            return appender.list.toList()
        }

        private fun collapses(slug: String) =
            registry
                .find("importer.source.collapses")
                .tag("source", slug)
                .counter()
                ?.count()

        @Test
        fun `a collapsed run keeps the rows, counts the collapse, writes the streak and logs a WARN with the slug and both counts`() =
            runTest {
                val src = source(slug = "uber-arena")
                scrapeListing(src, listed = 9)

                val logs = captureLogs { service.importFromSource(src) }

                coVerify(exactly = 0) { eventRepository.deleteByIdIn(any()) }
                coVerify { eventSourceRepository.save(match { it.status == ImportStatus.SUCCESS.name && it.collapseStreak == 1 }) }
                collapses("uber-arena") shouldBe 1.0
                val warn = logs.single { it.level == Level.WARN }
                warn.formattedMessage shouldBe
                    "Skipped the stale cleanup for 'uber-arena', collapse 1 in a row: 21 of the 30 upcoming event(s) held are no longer listed"
            }

        @Test
        fun `the third collapse in a row runs the cleanup and logs the acceptance at INFO`() =
            runTest {
                val src = source(slug = "uber-arena", collapseStreak = 2)
                scrapeListing(src, listed = 9)

                val logs = captureLogs { service.importFromSource(src) }

                coVerify { eventRepository.deleteByIdIn(match { it.size == 21 }) }
                coVerify { eventSourceRepository.save(match { it.collapseStreak == 3 }) }
                logs.none { it.level == Level.WARN } shouldBe true
                logs.single { it.formattedMessage.startsWith("Accepted the collapse of 'uber-arena' after 3 runs in a row") }.level shouldBe Level.INFO
            }

        @Test
        fun `a normal run resets the streak to 0 and counts nothing`() =
            runTest {
                val src = source(slug = "uber-arena", collapseStreak = 2)
                scrapeListing(src, listed = 30)

                service.importFromSource(src)

                coVerify { eventSourceRepository.save(match { it.status == ImportStatus.SUCCESS.name && it.collapseStreak == 0 }) }
                collapses("uber-arena") shouldBe null
            }

        @Test
        fun `an incomplete scrape leaves the streak and deletes nothing`() =
            runTest {
                val src = source(slug = "uber-arena", collapseStreak = 2)
                scrapeListing(src, listed = 9)
                coEvery { cassiopeiaImporter.importEvents(src.url, any(), any()) } returns
                    ImportResult.Success(events = listOf(scrapedEvent()), etag = null, lastModified = null, complete = false)

                service.importFromSource(src)

                coVerify(exactly = 0) { eventRepository.deleteByIdIn(any()) }
                coVerify { eventSourceRepository.save(match { it.status == ImportStatus.SUCCESS.name && it.collapseStreak == 2 }) }
            }

        @Test
        fun `a 304 carries the streak forward`() =
            runTest {
                val src = source(slug = "uber-arena", etag = "\"e\"", collapseStreak = 2)
                coEvery { cassiopeiaImporter.importEvents(any(), any(), any()) } returns ImportResult.NotModified

                service.importFromSource(src)

                coVerify { eventSourceRepository.save(match { it.status == ImportStatus.SUCCESS.name && it.collapseStreak == 2 }) }
            }

        @Test
        fun `a failed run leaves the streak`() =
            runTest {
                val src = source(slug = "uber-arena", collapseStreak = 1)
                coEvery { cassiopeiaImporter.importEvents(any(), any(), any()) } throws HttpFetchException(503, src.url)

                service.importFromSource(src)

                coVerify { eventSourceRepository.save(match { it.status == ImportStatus.FAILED.name && it.collapseStreak == 1 }) }
            }
    }
}
