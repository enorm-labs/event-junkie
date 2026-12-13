package de.norm.events.importing

import de.norm.events.artist.ArtistEntity
import de.norm.events.event.ArtistRole
import de.norm.events.event.EventArtistEntity
import de.norm.events.event.EventEntity
import de.norm.events.scraper.ImportResult
import de.norm.events.scraper.ScrapedArtist
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import java.time.LocalDate

/** How scraped events become rows: inserts, updates, artists, duplicates and enum fallbacks. */
class EventImportServiceUpsertTest : EventImportServiceTestBase() {
    @Nested
    inner class UpsertAndArtistCreation {
        @Test
        fun `auto-creates unknown artists during import`() =
            runTest {
                val src = source()
                val events =
                    listOf(
                        scrapedEvent(
                            title = "Concert Night",
                            sourceId = "cassiopeia:concert-night",
                            artists = listOf(ScrapedArtist(name = "New Band", role = ArtistRole.HEADLINER))
                        )
                    )

                coEvery { cassiopeiaImporter.importEvents(any(), any(), any()) } returns
                    ImportResult.Success(events = events, etag = null, lastModified = null)

                service.importFromSource(src)

                coVerify {
                    artistRepository.insertIfAbsent("New Band", "new-band")
                }
            }

        @Test
        fun `reuses existing artist by slug instead of creating duplicate`() =
            runTest {
                val src = source()
                val existingArtist = ArtistEntity(id = 50L, name = "Existing Band", slug = "existing-band")

                coEvery { artistRepository.findBySlugIn(any()) } returns listOf(existingArtist).asFlow()

                val events =
                    listOf(
                        scrapedEvent(
                            title = "Show",
                            sourceId = "cassiopeia:show",
                            artists = listOf(ScrapedArtist(name = "Existing Band", role = ArtistRole.HEADLINER))
                        )
                    )

                coEvery { cassiopeiaImporter.importEvents(any(), any(), any()) } returns
                    ImportResult.Success(events = events, etag = null, lastModified = null)

                service.importFromSource(src)

                coVerify(exactly = 0) {
                    artistRepository.insertIfAbsent(any(), any())
                }

                coVerify {
                    eventArtistRepository.saveAll(
                        match<Iterable<EventArtistEntity>> { entities ->
                            entities.any { it.artistId == 50L }
                        }
                    )
                }
            }

        @Test
        fun `updates existing event instead of creating duplicate`() =
            runTest {
                val src = source()
                val existingEvent =
                    EventEntity(
                        id = 42L,
                        venueId = 10L,
                        title = "Old Title",
                        slug = "old-slug",
                        eventDate = LocalDate.of(2026, 6, 15),
                        sourceId = "cassiopeia:show",
                        eventSourceId = 1L
                    )

                coEvery { eventRepository.findBySourceIdIn(any()) } returns listOf(existingEvent).asFlow()

                val events =
                    listOf(
                        scrapedEvent(
                            title = "Updated Title",
                            sourceId = "cassiopeia:show",
                            eventDate = LocalDate.of(2026, 6, 15)
                        )
                    )

                coEvery { cassiopeiaImporter.importEvents(any(), any(), any()) } returns
                    ImportResult.Success(events = events, etag = null, lastModified = null)

                service.importFromSource(src)

                coVerify {
                    eventRepository.saveAll(
                        match<Iterable<EventEntity>> { entities ->
                            entities.any { it.id == 42L && it.title == "Updated Title" }
                        }
                    )
                }
            }

        @Test
        fun `skips saving unchanged events to avoid unnecessary database writes`() =
            runTest {
                val src = source()
                // Existing event in DB matches exactly what the scraper returns — no changes
                val existingEvent =
                    EventEntity(
                        id = 42L,
                        venueId = 10L,
                        title = "Concert Night",
                        slug = "2026-06-15-test-venue-concert-night",
                        eventDate = LocalDate.of(2026, 6, 15),
                        sourceId = "cassiopeia:show",
                        sourceUrl = "https://example.com/event/test",
                        eventSourceId = 1L,
                        eventType = "CONCERT",
                        status = "SCHEDULED"
                    )

                coEvery { eventRepository.findBySourceIdIn(any()) } returns listOf(existingEvent).asFlow()

                val events =
                    listOf(
                        scrapedEvent(
                            title = "Concert Night",
                            sourceId = "cassiopeia:show",
                            eventDate = LocalDate.of(2026, 6, 15)
                        )
                    )

                coEvery { cassiopeiaImporter.importEvents(any(), any(), any()) } returns
                    ImportResult.Success(events = events, etag = null, lastModified = null)

                val result = service.importFromSource(src)

                result.imported shouldBe true
                result.eventCount shouldBe 1

                coVerify(exactly = 0) {
                    eventRepository.saveAll(any<Iterable<EventEntity>>())
                }
            }

        @Test
        fun `creates event-artist associations with correct billing order`() =
            runTest {
                val src = source()
                val events =
                    listOf(
                        scrapedEvent(
                            title = "Multi-Artist Show",
                            sourceId = "cassiopeia:multi",
                            artists =
                                listOf(
                                    ScrapedArtist(name = "Headliner", role = ArtistRole.HEADLINER),
                                    ScrapedArtist(name = "Maid of Ace", role = ArtistRole.SUPPORT)
                                )
                        )
                    )

                coEvery { cassiopeiaImporter.importEvents(any(), any(), any()) } returns
                    ImportResult.Success(events = events, etag = null, lastModified = null)

                val savedAssociations = mutableListOf<EventArtistEntity>()
                coEvery { eventArtistRepository.saveAll(any<Iterable<EventArtistEntity>>()) } answers {
                    firstArg<Iterable<EventArtistEntity>>()
                        .mapIndexed { index, entity ->
                            entity.also { savedAssociations.add(it) }.copy(id = (300L + index))
                        }.asFlow()
                }

                service.importFromSource(src)

                savedAssociations.size shouldBe 2
                savedAssociations[0].billingOrder shouldBe 0
                savedAssociations[0].role shouldBe "HEADLINER"
                savedAssociations[1].billingOrder shouldBe 1
                savedAssociations[1].role shouldBe "SUPPORT"
            }
    }

    @Nested
    inner class Deduplication {
        @Test
        fun `deduplicates scraped events with same date and title`() =
            runTest {
                val src = source()
                val events =
                    listOf(
                        scrapedEvent(title = "Dup Event", eventDate = LocalDate.of(2026, 6, 15), sourceId = "cassiopeia:dup-1"),
                        scrapedEvent(title = "Dup Event", eventDate = LocalDate.of(2026, 6, 15), sourceId = "cassiopeia:dup-2")
                    )

                coEvery { cassiopeiaImporter.importEvents(any(), any(), any()) } returns
                    ImportResult.Success(events = events, etag = null, lastModified = null)

                val result = service.importFromSource(src)

                result.eventCount shouldBe 1
            }
    }

    @Nested
    inner class EnumParsing {
        @Test
        fun `unknown event type falls back to OTHER`() =
            runTest {
                val src = source()
                val events =
                    listOf(
                        scrapedEvent(title = "Weird Type", sourceId = "cassiopeia:weird", eventType = "UNKNOWN_TYPE")
                    )

                coEvery { cassiopeiaImporter.importEvents(any(), any(), any()) } returns
                    ImportResult.Success(events = events, etag = null, lastModified = null)

                val savedEvents = mutableListOf<EventEntity>()
                coEvery { eventRepository.saveAll(any<Iterable<EventEntity>>()) } answers {
                    firstArg<Iterable<EventEntity>>()
                        .map { entity ->
                            entity.copy(id = entity.id ?: 100L).also { savedEvents.add(it) }
                        }.asFlow()
                }

                service.importFromSource(src)

                savedEvents.first().eventType shouldBe "OTHER"
            }

        @Test
        fun `unknown event status falls back to SCHEDULED`() =
            runTest {
                val src = source()
                val events =
                    listOf(
                        scrapedEvent(title = "Bad Status", sourceId = "cassiopeia:bad", status = "INVALID_STATUS")
                    )

                coEvery { cassiopeiaImporter.importEvents(any(), any(), any()) } returns
                    ImportResult.Success(events = events, etag = null, lastModified = null)

                val savedEvents = mutableListOf<EventEntity>()
                coEvery { eventRepository.saveAll(any<Iterable<EventEntity>>()) } answers {
                    firstArg<Iterable<EventEntity>>()
                        .map { entity ->
                            entity.copy(id = entity.id ?: 100L).also { savedEvents.add(it) }
                        }.asFlow()
                }

                service.importFromSource(src)

                savedEvents.first().status shouldBe "SCHEDULED"
            }
    }
}
