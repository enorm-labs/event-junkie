package de.norm.events.importing

import de.norm.events.common.BERLIN
import de.norm.events.event.EventChangeLog
import de.norm.events.event.EventEntity
import de.norm.events.event.EventRepository
import de.norm.events.event.EventStatus
import de.norm.events.scraper.ScrapedEvent
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.coVerifyOrder
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.CsvSource
import org.junit.jupiter.params.provider.EnumSource
import java.time.Clock
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset

/**
 * The date-bounded pipeline logic in [EventUpsertService]: `dropPastEvents` on intake and
 * `removeStaleEvents` on cleanup, through [EventUpsertService.upsertAndCleanup] with a clock
 * pinned to 2026-06-15.
 */
class EventUpsertServiceStaleCleanupTest {
    private val eventRepository: EventRepository = mockk(relaxed = true)
    private val associationSyncService: AssociationSyncService = mockk(relaxed = true)
    private val changeLog: EventChangeLog = mockk(relaxed = true)

    /** Fixed "today" for all tests — 2026-06-15. */
    private val today = LocalDate.of(2026, 6, 15)
    private val tomorrow = today.plusDays(1)
    private val yesterday = today.minusDays(1)

    // Noon: before 06:00 the late-night grace (#299) would keep yesterday's timeless rows, which is not what these test.
    private val fixedClock: Clock = Clock.fixed(today.atTime(12, 0).toInstant(ZoneOffset.UTC), ZoneOffset.UTC)

    private lateinit var service: EventUpsertService

    private val venueId = 10L
    private val eventSourceId = 1L

    /** Venue slug used for event slug generation — value doesn't matter for stale cleanup tests. */
    private val venueSlug = "test-venue"

    /** Creates a minimal [ScrapedEvent] for testing. */
    private fun scrapedEvent(
        title: String = "Test Event",
        eventDate: LocalDate,
        sourceId: String,
        startTime: LocalTime? = null
    ) = ScrapedEvent(
        title = title,
        eventDate = eventDate,
        startTime = startTime,
        sourceId = sourceId,
        sourceUrl = "https://example.com/event/test",
        eventType = "CONCERT",
        status = "SCHEDULED"
    )

    /** Creates a minimal [EventEntity] representing a persisted event. */
    private fun existingEvent(
        id: Long,
        eventDate: LocalDate,
        sourceId: String,
        title: String = "Existing Event"
    ) = EventEntity(
        id = id,
        venueId = venueId,
        title = title,
        slug = "slug-$id",
        eventDate = eventDate,
        sourceId = sourceId,
        eventSourceId = eventSourceId
    )

    private fun serviceAt(clock: Clock) =
        EventUpsertService(
            eventRepository = eventRepository,
            associationSyncService = associationSyncService,
            clock = clock,
            performerTyping = PerformerTyping(mockk(), eventRepository),
            contentStamp = mockk(relaxed = true),
            enrichmentRepository = mockk(relaxed = true),
            featureSync = mockk(relaxed = true),
            changeLog = changeLog,
            actTitleCasing = ActTitleCasing(mockk()),
            slugAliases = mockk(relaxed = true)
        )

    @BeforeEach
    fun setUp() {
        service = serviceAt(fixedClock)

        // Default stubs for the upsert pipeline (we're testing stale cleanup, not upsert)
        coEvery { eventRepository.findBySourceIdIn(any()) } returns emptyFlow()
        coEvery { eventRepository.findBySlugIn(any()) } returns emptyFlow()
        coEvery { eventRepository.deleteByIdIn(any()) } returns Unit
        coEvery { eventRepository.saveAll(any<Iterable<EventEntity>>()) } answers {
            firstArg<Iterable<EventEntity>>()
                .mapIndexed { index, entity -> entity.copy(id = entity.id ?: (100L + index)) }
                .asFlow()
        }
    }

    @Nested
    inner class TomorrowLowerBound {
        @Test
        fun `does not delete today's event even if missing from scraped results`() =
            runTest {
                // A today-event exists in the DB but the venue no longer lists it; the scraper returns only a
                // tomorrow event.
                val scrapedEvents =
                    listOf(
                        scrapedEvent(title = "Tomorrow Gig", eventDate = tomorrow, sourceId = "src:tomorrow-gig")
                    )

                val tomorrowEvent = existingEvent(id = 2L, eventDate = tomorrow, sourceId = "src:tomorrow-gig")

                // The query uses tomorrow..maxScrapedDate, so today's event is never returned.
                val fromDateSlot = slot<LocalDate>()
                coEvery {
                    eventRepository.findByEventSourceIdAndEventDateBetween(
                        eventSourceId = eventSourceId,
                        fromDate = capture(fromDateSlot),
                        toDate = any()
                    )
                } returns listOf(tomorrowEvent).asFlow()

                service.upsertAndCleanup(scrapedEvents, venueId, venueSlug, eventSourceId)

                fromDateSlot.captured shouldBe tomorrow

                coVerify(exactly = 0) {
                    eventRepository.deleteByIdIn(match { 1L in it })
                }
            }

        @Test
        fun `deletes stale tomorrow event that is no longer listed`() =
            runTest {
                // Tomorrow's event is gone from the website (genuinely cancelled).
                val dayAfterTomorrow = tomorrow.plusDays(1)

                val scrapedEvents =
                    listOf(
                        scrapedEvent(
                            title = "Day After Tomorrow Gig",
                            eventDate = dayAfterTomorrow,
                            sourceId = "src:day-after"
                        )
                    )

                val staleEvent = existingEvent(id = 1L, eventDate = tomorrow, sourceId = "src:cancelled-gig")
                val activeEvent = existingEvent(id = 2L, eventDate = dayAfterTomorrow, sourceId = "src:day-after")

                coEvery {
                    eventRepository.findByEventSourceIdAndEventDateBetween(any(), any(), any())
                } returns listOf(staleEvent, activeEvent).asFlow()

                service.upsertAndCleanup(scrapedEvents, venueId, venueSlug, eventSourceId)

                coVerify {
                    eventRepository.deleteByIdIn(match { 1L in it && 2L !in it })
                }
            }

        @Test
        fun `does not delete today's cancelled event - it expires naturally`() =
            runTest {
                // Today's event was genuinely cancelled; it stays until it becomes past, the accepted trade-off.
                val threeDaysOut = today.plusDays(3)
                val fourDaysOut = today.plusDays(4)

                val scrapedEvents =
                    listOf(
                        scrapedEvent(title = "Future Gig 1", eventDate = threeDaysOut, sourceId = "src:future-1"),
                        scrapedEvent(title = "Future Gig 2", eventDate = fourDaysOut, sourceId = "src:future-2")
                    )

                // Query starts from tomorrow, so today's event won't be in the result set
                coEvery {
                    eventRepository.findByEventSourceIdAndEventDateBetween(any(), any(), any())
                } returns emptyFlow()

                service.upsertAndCleanup(scrapedEvents, venueId, venueSlug, eventSourceId)

                // No deletions — today's cancelled event is outside the cleanup window
                coVerify(exactly = 0) {
                    eventRepository.deleteByIdIn(any())
                }
            }
    }

    /**
     * A nightly import after midnight: before 06:00 Berlin, a scrape that still lists a today-event
     * starts the window today, so a night the venue replaced is removed (#5239).
     */
    @Nested
    inner class NightImport {
        private val stored = mutableListOf<EventEntity>()

        private fun berlinClockAt(time: LocalTime): Clock = Clock.fixed(today.atTime(time).atZone(BERLIN).toInstant(), BERLIN)

        @BeforeEach
        fun storeRows() {
            stored.clear()
            coEvery {
                eventRepository.findByEventSourceIdAndEventDateBetween(eventSourceId, any(), any())
            } answers { stored.filter { row -> row.eventDate in secondArg<LocalDate>()..thirdArg<LocalDate>() }.asFlow() }
            coEvery {
                eventRepository.findByEventSourceIdAndEventDateGreaterThanEqual(eventSourceId, any())
            } answers { stored.filter { row -> row.eventDate >= secondArg<LocalDate>() }.asFlow() }
        }

        private val replacement = scrapedEvent(title = "Replacement Night", eventDate = today, sourceId = "src:replacement")
        private val replaced = existingEvent(id = 1L, eventDate = today, sourceId = "src:replaced", title = "Replaced Night")

        @Test
        fun `an import at 01-30 whose scrape holds a different today-event removes the missing today-row`() =
            runTest {
                stored += replaced

                serviceAt(berlinClockAt(LocalTime.of(1, 30))).upsertAndCleanup(listOf(replacement), venueId, venueSlug, eventSourceId)

                coVerify { eventRepository.deleteByIdIn(listOf(1L)) }
            }

        @Test
        fun `an import at 01-30 whose scrape holds no today-event keeps the today-row`() =
            runTest {
                stored += replaced
                val later = scrapedEvent(title = "Later", eventDate = tomorrow, sourceId = "src:later")

                serviceAt(berlinClockAt(LocalTime.of(1, 30))).upsertAndCleanup(listOf(later), venueId, venueSlug, eventSourceId)

                coVerify(exactly = 0) { eventRepository.deleteByIdIn(any()) }
            }

        @Test
        fun `an import at 01-30 keeps a today-row the scrape lists under a new source id, for the slug match`() =
            runTest {
                stored += replaced
                val rekeyed = scrapedEvent(title = " replaced  NIGHT ", eventDate = today, sourceId = "src:replaced-v2")

                serviceAt(berlinClockAt(LocalTime.of(1, 30))).upsertAndCleanup(listOf(rekeyed), venueId, venueSlug, eventSourceId)

                coVerify(exactly = 0) { eventRepository.deleteByIdIn(any()) }
            }

        @Test
        fun `an import at 12-00 keeps the today-row`() =
            runTest {
                stored += replaced

                serviceAt(berlinClockAt(LocalTime.NOON)).upsertAndCleanup(listOf(replacement), venueId, venueSlug, eventSourceId)

                coVerify(exactly = 0) { eventRepository.deleteByIdIn(any()) }
            }

        @ParameterizedTest(name = "{0} starts the window {1} days out")
        @CsvSource("00:00, 0", "05:59, 0", "06:00, 1", "23:59, 1")
        fun `the window starts today until 06-00 and tomorrow from then`(
            time: LocalTime,
            daysOut: Long
        ) = runTest {
            val fromDate = slot<LocalDate>()
            coEvery {
                eventRepository.findByEventSourceIdAndEventDateBetween(eventSourceId, capture(fromDate), any())
            } returns emptyFlow()

            serviceAt(berlinClockAt(time)).upsertAndCleanup(listOf(replacement), venueId, venueSlug, eventSourceId)

            fromDate.captured shouldBe today.plusDays(daysOut)
        }

        @ParameterizedTest
        @EnumSource(EventStatus::class)
        fun `removes a missing today-row whatever its status`(status: EventStatus) =
            runTest {
                stored += replaced.copy(status = status.name)

                serviceAt(berlinClockAt(LocalTime.of(1, 30))).upsertAndCleanup(listOf(replacement), venueId, venueSlug, eventSourceId)

                coVerify { eventRepository.deleteByIdIn(listOf(1L)) }
            }

        @Test
        fun `keeps last night's event that runs past midnight`() =
            runTest {
                val overMidnight =
                    existingEvent(id = 2L, eventDate = yesterday, sourceId = "src:last-night").copy(
                        startTime = LocalTime.of(23, 0),
                        endDate = today,
                        endTime = LocalTime.of(6, 0)
                    )
                stored += listOf(overMidnight, replaced)

                serviceAt(berlinClockAt(LocalTime.of(1, 30))).upsertAndCleanup(listOf(replacement), venueId, venueSlug, eventSourceId)

                coVerify { eventRepository.deleteByIdIn(listOf(1L)) }
                coVerify(exactly = 0) { eventRepository.deleteByIdIn(match { 2L in it }) }
            }

        @Test
        fun `starts an open-ended window today too`() =
            runTest {
                val farOut = existingEvent(id = 3L, eventDate = today.plusDays(200), sourceId = "src:far-out")
                stored += listOf(replaced, farOut)

                serviceAt(berlinClockAt(LocalTime.of(1, 30)))
                    .upsertAndCleanup(listOf(replacement), venueId, venueSlug, eventSourceId, staleCleanup = StaleCleanup.OPEN_ENDED)

                coVerify { eventRepository.deleteByIdIn(listOf(1L, 3L)) }
            }

        @Test
        fun `a skipped cleanup deletes nothing at night either`() =
            runTest {
                stored += replaced

                serviceAt(berlinClockAt(LocalTime.of(1, 30)))
                    .upsertAndCleanup(listOf(replacement), venueId, venueSlug, eventSourceId, staleCleanup = StaleCleanup.SKIPPED)

                coVerify(exactly = 0) { eventRepository.deleteByIdIn(any()) }
            }
    }

    /**
     * A source whose `sourceId` shape changed lists every event under a new id. A row whose date and
     * title stand still keeps its `id` through the slug match, and so its RSVPs (#5434).
     */
    @Nested
    inner class Rekey {
        private val stored = mutableListOf<EventEntity>()
        private val saved = slot<Iterable<EventEntity>>()

        @BeforeEach
        fun storeRows() {
            stored.clear()
            coEvery {
                eventRepository.findByEventSourceIdAndEventDateBetween(eventSourceId, any(), any())
            } answers { stored.filter { row -> row.eventDate in secondArg<LocalDate>()..thirdArg<LocalDate>() }.asFlow() }
            coEvery {
                eventRepository.findByEventSourceIdAndEventDateGreaterThanEqual(eventSourceId, any())
            } answers { stored.filter { row -> row.eventDate >= secondArg<LocalDate>() }.asFlow() }
            coEvery { eventRepository.findBySourceIdIn(any()) } answers {
                val ids = firstArg<Collection<String>>()
                stored.filter { row -> row.sourceId in ids }.asFlow()
            }
            coEvery { eventRepository.findBySlugIn(any()) } answers {
                val slugs = firstArg<Collection<String>>()
                stored.filter { row -> row.slug in slugs }.asFlow()
            }
            coEvery { eventRepository.deleteByIdIn(any()) } answers { stored.removeAll { row -> row.id in firstArg<Collection<Long>>() } }
            coEvery { eventRepository.saveAll(capture(saved)) } answers {
                saved.captured.mapIndexed { index, entity -> entity.copy(id = entity.id ?: (100L + index)) }.asFlow()
            }
        }

        private fun storedRow(
            id: Long,
            title: String,
            eventDate: LocalDate,
            sourceId: String,
            slugSuffix: String = ""
        ) = existingEvent(id, eventDate, sourceId, title).copy(slug = "$eventDate-$venueSlug-${title.lowercase()}$slugSuffix")

        @Test
        fun `a row dated tomorrow, re-keyed with date and title unchanged, keeps its id`() =
            runTest {
                stored += storedRow(1L, "Rekeyed", tomorrow, "src:old-shape/1")

                service.upsertAndCleanup(listOf(scrapedEvent("Rekeyed", tomorrow, "src:new-shape/1")), venueId, venueSlug, eventSourceId)

                coVerify(exactly = 0) { eventRepository.deleteByIdIn(any()) }
                saved.captured.map { it.id to it.sourceId } shouldBe listOf(1L to "src:new-shape/1")
                coVerify(exactly = 0) { changeLog.record(any(), match { it.isNotEmpty() }) }
            }

        @Test
        fun `a row dated tomorrow whose title the scrape no longer lists is removed`() =
            runTest {
                stored += storedRow(1L, "Cancelled", tomorrow, "src:old-shape/1")

                service.upsertAndCleanup(listOf(scrapedEvent("Other", tomorrow, "src:new-shape/2")), venueId, venueSlug, eventSourceId)

                coVerify { eventRepository.deleteByIdIn(listOf(1L)) }
                saved.captured.map { it.id to it.sourceId } shouldBe listOf(null to "src:new-shape/2")
            }

        @Test
        fun `a cancelled sitting is removed although its twin is still listed under its known id`() =
            runTest {
                // Velomax keys a sitting on its time: the 20:00 twin keeps its id, so it is no re-key of the 15:00 one.
                stored += storedRow(1L, "Spin", tomorrow, "velomax:spin@1500", "-1500")
                stored += storedRow(2L, "Spin", tomorrow, "velomax:spin@2000", "-2000")

                service.upsertAndCleanup(
                    listOf(scrapedEvent("Spin", tomorrow, "velomax:spin@2000", LocalTime.of(20, 0))),
                    venueId,
                    venueSlug,
                    eventSourceId
                )

                coVerify { eventRepository.deleteByIdIn(listOf(1L)) }
            }

        @Test
        fun `two re-keyed sittings each keep their own id`() =
            runTest {
                stored += storedRow(1L, "Spin", tomorrow, "velomax:spin@1500", "-1500")
                stored += storedRow(2L, "Spin", tomorrow, "velomax:spin@2000", "-2000")

                service.upsertAndCleanup(
                    listOf(
                        scrapedEvent("Spin", tomorrow, "velomax:spin/1500", LocalTime.of(15, 0)),
                        scrapedEvent("Spin", tomorrow, "velomax:spin/2000", LocalTime.of(20, 0))
                    ),
                    venueId,
                    venueSlug,
                    eventSourceId
                )

                coVerify(exactly = 0) { eventRepository.deleteByIdIn(any()) }
                saved.captured.map { it.id to it.sourceId } shouldBe listOf(1L to "velomax:spin/1500", 2L to "velomax:spin/2000")
            }

        @Test
        fun `a re-keyed row whose date moved is removed and its move is logged`() =
            runTest {
                val dayAfter = tomorrow.plusDays(1)
                stored += storedRow(1L, "Moved", tomorrow, "src:moved@$tomorrow")

                service.upsertAndCleanup(listOf(scrapedEvent("Moved", dayAfter, "src:moved@$dayAfter")), venueId, venueSlug, eventSourceId)

                coVerify { eventRepository.deleteByIdIn(listOf(1L)) }
                coVerify { changeLog.record(any(), mapOf(100L to 1L)) }
            }
    }

    /** A source whose scrape is its whole programme, which opens the window past the last scraped date (#1974). */
    @Nested
    inner class WholeProgramme {
        private val lastListed = today.plusDays(30)
        private val farBeyond = today.plusDays(300)

        @Test
        fun `deletes a far-future event the whole programme no longer lists`() =
            runTest {
                val scrapedEvents = listOf(scrapedEvent(title = "Listed", eventDate = lastListed, sourceId = "src:listed"))
                val dropped = existingEvent(id = 1L, eventDate = farBeyond, sourceId = "src:dropped")
                val listed = existingEvent(id = 2L, eventDate = lastListed, sourceId = "src:listed")
                coEvery {
                    eventRepository.findByEventSourceIdAndEventDateGreaterThanEqual(eventSourceId, tomorrow)
                } returns listOf(dropped, listed).asFlow()

                service.upsertAndCleanup(scrapedEvents, venueId, venueSlug, eventSourceId, staleCleanup = StaleCleanup.OPEN_ENDED)

                coVerify { eventRepository.deleteByIdIn(match { 1L in it && 2L !in it }) }
                coVerify(exactly = 0) { eventRepository.findByEventSourceIdAndEventDateBetween(any(), any(), any()) }
            }

        @Test
        fun `keeps the window bounded at the last scraped date when the source is not a whole programme`() =
            runTest {
                val scrapedEvents = listOf(scrapedEvent(title = "Listed", eventDate = lastListed, sourceId = "src:listed"))
                coEvery {
                    eventRepository.findByEventSourceIdAndEventDateBetween(eventSourceId, tomorrow, lastListed)
                } returns emptyFlow()

                service.upsertAndCleanup(scrapedEvents, venueId, venueSlug, eventSourceId)

                coVerify { eventRepository.findByEventSourceIdAndEventDateBetween(eventSourceId, tomorrow, lastListed) }
                coVerify(exactly = 0) { eventRepository.findByEventSourceIdAndEventDateGreaterThanEqual(any(), any()) }
                coVerify(exactly = 0) { eventRepository.deleteByIdIn(any()) }
            }

        @Test
        fun `an empty scrape deletes nothing, even for a whole programme`() =
            runTest {
                coEvery { eventRepository.findByEventSourceIdAndEventDateGreaterThanEqual(eventSourceId, tomorrow) } returns emptyFlow()

                val outcome = service.upsertAndCleanup(emptyList(), venueId, venueSlug, eventSourceId, staleCleanup = StaleCleanup.OPEN_ENDED)

                coVerify(exactly = 0) { eventRepository.deleteByIdIn(any()) }
                outcome.collapse shouldBe null
            }
    }

    /** A scrape whose cleanup would delete more than half of the 20+ rows held in its window skips it until its third run in a row (#5934). */
    @Nested
    inner class Collapse {
        private val held = (1..105).map { existingEvent(id = it.toLong(), eventDate = today.plusDays(it.toLong()), sourceId = "src:$it") }

        /** The first [count] held rows, as the scrape lists them. */
        private fun listing(count: Int) = held.take(count).map { scrapedEvent(title = it.title, eventDate = it.eventDate, sourceId = it.sourceId) }

        private fun holdAll(rows: List<EventEntity> = held) {
            coEvery { eventRepository.findByEventSourceIdAndEventDateGreaterThanEqual(eventSourceId, tomorrow) } returns rows.asFlow()
            coEvery { eventRepository.countByEventSourceIdAndEventDateGreaterThanEqual(eventSourceId, tomorrow) } returns rows.size.toLong()
        }

        private suspend fun importWholeProgramme(
            scraped: List<ScrapedEvent>,
            collapseStreak: Int,
            staleCleanup: StaleCleanup = StaleCleanup.OPEN_ENDED
        ) = service.upsertAndCleanup(scraped, venueId, venueSlug, eventSourceId, staleCleanup = staleCleanup, collapseStreak = collapseStreak)

        @Test
        fun `9 listed of 105 held skips the cleanup and still upserts the 9`() =
            runTest {
                holdAll()

                val outcome = importWholeProgramme(listing(9), collapseStreak = 0)

                coVerify(exactly = 0) { eventRepository.deleteByIdIn(any()) }
                outcome.collapse shouldBe ScrapeCollapse(stale = 96, held = 105, streak = 1)
                outcome.total shouldBe 9
            }

        @Test
        fun `60 items under new source ids against 105 held is a collapse`() =
            runTest {
                holdAll()
                // A parser that reads the page's teasers as events: each a new sourceId, none a held row's title.
                val teasers = (1..60).map { scrapedEvent(title = "Teaser $it", eventDate = today.plusDays(it.toLong()), sourceId = "src:teaser-$it") }

                val outcome = importWholeProgramme(teasers, collapseStreak = 0)

                coVerify(exactly = 0) { eventRepository.deleteByIdIn(any()) }
                outcome.collapse shouldBe ScrapeCollapse(stale = 105, held = 105, streak = 1)
            }

        @Test
        fun `a re-key with unchanged titles is not a collapse`() =
            runTest {
                holdAll()
                val rekeyed = held.map { scrapedEvent(title = it.title, eventDate = it.eventDate, sourceId = "src:new-${it.id}") }

                val outcome = importWholeProgramme(rekeyed, collapseStreak = 0)

                coVerify(exactly = 0) { eventRepository.deleteByIdIn(any()) }
                outcome.collapse shouldBe null
            }

        @Test
        fun `a re-key that renames every title is a collapse`() =
            runTest {
                holdAll()
                val renamed = held.map { scrapedEvent(title = "Renamed ${it.id}", eventDate = it.eventDate, sourceId = "src:new-${it.id}") }

                val outcome = importWholeProgramme(renamed, collapseStreak = 0)

                coVerify(exactly = 0) { eventRepository.deleteByIdIn(any()) }
                outcome.collapse shouldBe ScrapeCollapse(stale = 105, held = 105, streak = 1)
            }

        @Test
        fun `the second collapse in a row still skips the cleanup`() =
            runTest {
                holdAll()

                val outcome = importWholeProgramme(listing(9), collapseStreak = 1)

                coVerify(exactly = 0) { eventRepository.deleteByIdIn(any()) }
                outcome.collapse?.streak shouldBe 2
                outcome.collapse?.accepted shouldBe false
            }

        @Test
        fun `the third collapse in a row accepts the lower count and runs the cleanup`() =
            runTest {
                holdAll()

                val outcome = importWholeProgramme(listing(9), collapseStreak = 2)

                coVerify { eventRepository.deleteByIdIn(match { it.size == 96 && 1L !in it && 105L in it }) }
                outcome.collapse?.streak shouldBe 3
                outcome.collapse?.accepted shouldBe true
            }

        @Test
        fun `a scrape listing half of the rows held is not a collapse`() =
            runTest {
                val rows = held.take(40)
                holdAll(rows)

                val outcome = importWholeProgramme(listing(20), collapseStreak = 2)

                coVerify { eventRepository.deleteByIdIn(match { it.size == 20 }) }
                outcome.collapse shouldBe null
            }

        @Test
        fun `a source holding fewer than 20 rows never collapses`() =
            runTest {
                val rows = held.take(19)
                holdAll(rows)

                val outcome = importWholeProgramme(listing(1), collapseStreak = 0)

                coVerify { eventRepository.deleteByIdIn(match { it.size == 18 }) }
                outcome.collapse shouldBe null
            }

        @Test
        fun `an empty scrape of a source holding 105 rows is a collapse and deletes nothing`() =
            runTest {
                holdAll()

                val outcome = importWholeProgramme(emptyList(), collapseStreak = 5)

                coVerify(exactly = 0) { eventRepository.deleteByIdIn(any()) }
                coVerify(exactly = 0) { eventRepository.findByEventSourceIdAndEventDateGreaterThanEqual(any(), any()) }
                outcome.collapse shouldBe ScrapeCollapse(stale = 105, held = 105, streak = 6, scrapedNothing = true)
                outcome.collapse?.cleaned shouldBe false
            }

        @Test
        fun `an incomplete scrape is never judged`() =
            runTest {
                holdAll()

                val outcome = importWholeProgramme(listing(9), collapseStreak = 2, staleCleanup = StaleCleanup.SKIPPED)

                coVerify(exactly = 0) { eventRepository.findByEventSourceIdAndEventDateGreaterThanEqual(any(), any()) }
                coVerify(exactly = 0) { eventRepository.deleteByIdIn(any()) }
                outcome.collapse shouldBe null
            }

        @Test
        fun `an empty incomplete scrape is never judged`() =
            runTest {
                val outcome = importWholeProgramme(emptyList(), collapseStreak = 0, staleCleanup = StaleCleanup.SKIPPED)

                coVerify(exactly = 0) { eventRepository.countByEventSourceIdAndEventDateGreaterThanEqual(any(), any()) }
                outcome.collapse shouldBe null
            }

        @Test
        fun `a windowed scrape is judged against the rows in its own date range`() =
            runTest {
                // The listing covers the first month; the rows beyond it are outside the cleanup's reach and the count.
                val lastListed = held[29].eventDate
                coEvery {
                    eventRepository.findByEventSourceIdAndEventDateBetween(eventSourceId, tomorrow, lastListed)
                } returns held.take(30).asFlow()

                val outcome = importWholeProgramme(listing(30).filterIndexed { i, _ -> i % 2 == 0 || i == 29 }, 0, StaleCleanup.WINDOWED)

                outcome.collapse shouldBe null
            }

        @Test
        fun `rows spared because their own page failed are not stale`() =
            runTest {
                val rows = held.take(40)
                holdAll(rows)
                val spared = rows.drop(5).take(20).mapTo(mutableSetOf()) { it.sourceId }

                val outcome =
                    service.upsertAndCleanup(
                        listing(5),
                        venueId,
                        venueSlug,
                        eventSourceId,
                        staleCleanup = StaleCleanup.OPEN_ENDED,
                        spared = spared,
                        collapseStreak = 0
                    )

                outcome.collapse shouldBe null
            }
    }

    /** A scrape that lost a page holding events, so an absence proves nothing (#1980). */
    @Nested
    inner class Skipped {
        @Test
        fun `deletes nothing and still upserts what was scraped`() =
            runTest {
                val scrapedEvents = listOf(scrapedEvent(title = "Listed", eventDate = today.plusDays(10), sourceId = "src:listed"))

                val outcome = service.upsertAndCleanup(scrapedEvents, venueId, venueSlug, eventSourceId, staleCleanup = StaleCleanup.SKIPPED)

                coVerify(exactly = 0) { eventRepository.findByEventSourceIdAndEventDateBetween(any(), any(), any()) }
                coVerify(exactly = 0) { eventRepository.findByEventSourceIdAndEventDateGreaterThanEqual(any(), any()) }
                coVerify(exactly = 0) { eventRepository.deleteByIdIn(any()) }
                outcome.total shouldBe 1
            }
    }

    @Nested
    inner class DateRangeBounds {
        @Test
        fun `cleanup window is tomorrow to max scraped date`() =
            runTest {
                val latestDate = today.plusDays(30)

                val scrapedEvents =
                    listOf(
                        scrapedEvent(title = "Near Event", eventDate = tomorrow, sourceId = "src:near"),
                        scrapedEvent(title = "Far Event", eventDate = latestDate, sourceId = "src:far")
                    )

                val fromDateSlot = slot<LocalDate>()
                val toDateSlot = slot<LocalDate>()
                coEvery {
                    eventRepository.findByEventSourceIdAndEventDateBetween(
                        eventSourceId = eventSourceId,
                        fromDate = capture(fromDateSlot),
                        toDate = capture(toDateSlot)
                    )
                } returns emptyFlow()

                service.upsertAndCleanup(scrapedEvents, venueId, venueSlug, eventSourceId)

                fromDateSlot.captured shouldBe tomorrow
                toDateSlot.captured shouldBe latestDate
            }

        @Test
        fun `does not delete events beyond the max scraped date`() =
            runTest {
                // Events beyond the scraper's date range (a previous deeper scrape) are not touched.
                val scrapedDate = tomorrow

                val scrapedEvents =
                    listOf(
                        scrapedEvent(title = "Tomorrow Gig", eventDate = scrapedDate, sourceId = "src:tomorrow")
                    )

                val tomorrowEvent = existingEvent(id = 1L, eventDate = scrapedDate, sourceId = "src:tomorrow")
                // Beyond maxScrapedDate, so not in the query results.

                val toDateSlot = slot<LocalDate>()
                coEvery {
                    eventRepository.findByEventSourceIdAndEventDateBetween(
                        eventSourceId = any(),
                        fromDate = any(),
                        toDate = capture(toDateSlot)
                    )
                } returns listOf(tomorrowEvent).asFlow()

                service.upsertAndCleanup(scrapedEvents, venueId, venueSlug, eventSourceId)

                toDateSlot.captured shouldBe scrapedDate

                // No deletions — the only event in range is still in the scraped list
                coVerify(exactly = 0) {
                    eventRepository.deleteByIdIn(any())
                }
            }

        @Test
        fun `all scraped events on same date uses that date as both min and max`() =
            runTest {
                // All scraped events on one day: the cleanup window collapses to tomorrow..thatDate.
                val scrapedEvents =
                    listOf(
                        scrapedEvent(title = "Festival Act 1", eventDate = tomorrow, sourceId = "src:act-1"),
                        scrapedEvent(title = "Festival Act 2", eventDate = tomorrow, sourceId = "src:act-2")
                    )

                val staleEvent = existingEvent(id = 3L, eventDate = tomorrow, sourceId = "src:cancelled-act")
                val activeEvents =
                    listOf(
                        existingEvent(id = 1L, eventDate = tomorrow, sourceId = "src:act-1"),
                        existingEvent(id = 2L, eventDate = tomorrow, sourceId = "src:act-2")
                    )

                coEvery {
                    eventRepository.findByEventSourceIdAndEventDateBetween(any(), any(), any())
                } returns (activeEvents + staleEvent).asFlow()

                service.upsertAndCleanup(scrapedEvents, venueId, venueSlug, eventSourceId)

                coVerify {
                    eventRepository.deleteByIdIn(match { it == listOf(3L) })
                }
            }
    }

    @Nested
    inner class PastEventFilter {
        @Test
        fun `drops scraped events before today and keeps today onward`() =
            runTest {
                // Calendar-style sources re-list past shows; they are dropped before upsert. Today is kept.
                val scrapedEvents =
                    listOf(
                        scrapedEvent(title = "Old Show", eventDate = today.minusDays(1), sourceId = "src:past"),
                        scrapedEvent(title = "Today Show", eventDate = today, sourceId = "src:today"),
                        scrapedEvent(title = "Future Show", eventDate = tomorrow, sourceId = "src:future")
                    )

                val sourceIdSlot = slot<List<String>>()
                coEvery { eventRepository.findBySourceIdIn(capture(sourceIdSlot)) } returns emptyFlow()

                val upserted = service.upsertAndCleanup(scrapedEvents, venueId, venueSlug, eventSourceId)

                // The past event is dropped before upsert; today + future survive.
                upserted.total shouldBe 2
                // Nothing existed beforehand, so both are inserts, the distinction
                // `importer.events.written{operation}` reports.
                upserted.inserted shouldBe 2
                upserted.updated shouldBe 0
                upserted.skipped shouldBe 0
                sourceIdSlot.captured shouldBe listOf("src:today", "src:future")
            }

        @Test
        fun `upserts nothing and deletes nothing when every scraped event is past`() =
            runTest {
                val scrapedEvents =
                    listOf(
                        scrapedEvent(title = "Old One", eventDate = today.minusDays(2), sourceId = "src:old-1"),
                        scrapedEvent(title = "Old Two", eventDate = today.minusDays(1), sourceId = "src:old-2")
                    )

                val upserted = service.upsertAndCleanup(scrapedEvents, venueId, venueSlug, eventSourceId)

                upserted.total shouldBe 0
                upserted.inserted shouldBe 0
                // With no upcoming events, stale cleanup has nothing to query or delete.
                coVerify(exactly = 0) { eventRepository.findByEventSourceIdAndEventDateBetween(any(), any(), any()) }
                coVerify(exactly = 0) { eventRepository.deleteByIdIn(any()) }
            }
    }

    @Nested
    inner class AllScrapedEventsToday {
        @Test
        fun `skips cleanup when all scraped events are for today`() =
            runTest {
                // Only today's events: the window would be tomorrow..today, an empty range.
                val scrapedEvents =
                    listOf(
                        scrapedEvent(title = "Today Show", eventDate = today, sourceId = "src:today-show")
                    )

                val fromDateSlot = slot<LocalDate>()
                val toDateSlot = slot<LocalDate>()
                coEvery {
                    eventRepository.findByEventSourceIdAndEventDateBetween(
                        eventSourceId = eventSourceId,
                        fromDate = capture(fromDateSlot),
                        toDate = capture(toDateSlot)
                    )
                } returns emptyFlow()

                service.upsertAndCleanup(scrapedEvents, venueId, venueSlug, eventSourceId)

                // An empty range returns no results.
                fromDateSlot.captured shouldBe tomorrow
                toDateSlot.captured shouldBe today

                coVerify(exactly = 0) {
                    eventRepository.deleteByIdIn(any())
                }
            }
    }

    /**
     * Two sittings of one production on one day, and the same night published twice, arrive
     * identical: the start time separates them, and both `event.slug` and `event.source_id` are
     * `UNIQUE`, so getting it wrong loses a real event or fails the whole import.
     */
    @Nested
    inner class SameDayDuplicatesAndSittings {
        @Test
        fun `keeps both sittings of a production and gives each its own slug`() =
            runTest {
                // Theater im Delphi's Schwanensee: 15:00 matinee and 20:00 evening show.
                val scrapedEvents =
                    listOf(
                        scrapedEvent("Schwanensee", tomorrow, "delphi:488/matinee", LocalTime.of(15, 0)),
                        scrapedEvent("Schwanensee", tomorrow, "delphi:488/evening", LocalTime.of(20, 0))
                    )
                val saved = slot<Iterable<EventEntity>>()
                coEvery { eventRepository.saveAll(capture(saved)) } answers { emptyFlow() }

                service.upsertAndCleanup(scrapedEvents, venueId, venueSlug, eventSourceId)

                // Both survive and both carry the time, so neither reads as the real event and page order
                // cannot swap two public URLs.
                saved.captured.map { it.slug } shouldBe
                    listOf(
                        "$tomorrow-test-venue-schwanensee-1500",
                        "$tomorrow-test-venue-schwanensee-2000"
                    )
            }

        @Test
        fun `drops a night the venue published twice at the same time`() =
            runTest {
                // SO36's two-day festival: a combi ticket and a day-one ticket, same 19:30 start; first wins.
                val scrapedEvents =
                    listOf(
                        scrapedEvent("Female-Fronted", tomorrow, "so36:93090", LocalTime.of(19, 30)),
                        scrapedEvent("Female-Fronted", tomorrow, "so36:90006", LocalTime.of(19, 30))
                    )
                val saved = slot<Iterable<EventEntity>>()
                coEvery { eventRepository.saveAll(capture(saved)) } answers { emptyFlow() }

                service.upsertAndCleanup(scrapedEvents, venueId, venueSlug, eventSourceId)

                saved.captured.map { it.sourceId } shouldBe listOf("so36:93090")
                // No discriminator: an event with no same-slug sibling keeps its plain slug.
                saved.captured.map { it.slug } shouldBe listOf("$tomorrow-test-venue-female-fronted")
            }

        @Test
        fun `collapses same-day duplicates that carry no time at all`() =
            runTest {
                // Without times there is nothing to tell two sittings apart, and a venue that publishes none
                // has more likely listed one night twice.
                val scrapedEvents =
                    listOf(
                        scrapedEvent("Untimed Show", tomorrow, "src:a"),
                        scrapedEvent("Untimed Show", tomorrow, "src:b")
                    )
                val saved = slot<Iterable<EventEntity>>()
                coEvery { eventRepository.saveAll(capture(saved)) } answers { emptyFlow() }

                service.upsertAndCleanup(scrapedEvents, venueId, venueSlug, eventSourceId)

                saved.captured.map { it.sourceId } shouldBe listOf("src:a")
            }

        @Test
        fun `collapses two sittings that share one sourceId, whatever their times`() =
            runTest {
                // Admiralspalast keys on the show and date, so its matinee and evening arrive under one id;
                // without this guard saveAll issues two UPDATEs to one row, whose slug flips every import.
                val scrapedEvents =
                    listOf(
                        scrapedEvent("Mamma Mia", tomorrow, "admiralspalast:mamma-mia-2027-09-18", LocalTime.of(15, 0)),
                        scrapedEvent("Mamma Mia", tomorrow, "admiralspalast:mamma-mia-2027-09-18", LocalTime.of(19, 30))
                    )
                val saved = slot<Iterable<EventEntity>>()
                coEvery { eventRepository.saveAll(capture(saved)) } answers { emptyFlow() }

                service.upsertAndCleanup(scrapedEvents, venueId, venueSlug, eventSourceId)

                // One row, no discriminator: its slug must not churn because the venue lists a second sitting.
                saved.captured.map { it.slug } shouldBe listOf("$tomorrow-test-venue-mamma-mia")
            }

        @Test
        fun `frees a stale row's slug before inserting the row that needs it`() =
            runTest {
                // The SO36 failure: a stale row holds the slug an incoming row is about to take, so deleting
                // must happen first.
                val stale = existingEvent(id = 7L, eventDate = tomorrow, sourceId = "so36:90006")
                coEvery {
                    eventRepository.findByEventSourceIdAndEventDateBetween(eventSourceId, any(), any())
                } returns listOf(stale).asFlow()

                service.upsertAndCleanup(
                    listOf(scrapedEvent("Female-Fronted", tomorrow, "so36:93090", LocalTime.of(19, 30))),
                    venueId,
                    venueSlug,
                    eventSourceId
                )

                coVerifyOrder {
                    eventRepository.deleteByIdIn(listOf(7L))
                    eventRepository.saveAll(any<Iterable<EventEntity>>())
                }
            }
    }

    /**
     * The counts `importer.events.dropped` is built from (#982), asserted on [UpsertOutcome] because
     * this service does not hold the source slug the tag needs; `EventImportService` records them.
     */
    @Nested
    inner class DropCounts {
        @Test
        fun `reports past and duplicate drops separately`() =
            runTest {
                val scrapedEvents =
                    listOf(
                        scrapedEvent(title = "Over", eventDate = yesterday, sourceId = "src:over"),
                        scrapedEvent(title = "Gig", eventDate = tomorrow, sourceId = "src:gig"),
                        // Same sourceId as the line above — one row by identity, whatever the title.
                        scrapedEvent(title = "Gig again", eventDate = tomorrow, sourceId = "src:gig")
                    )
                coEvery {
                    eventRepository.findByEventSourceIdAndEventDateBetween(any(), any(), any())
                } returns emptyList<EventEntity>().asFlow()

                val outcome = service.upsertAndCleanup(scrapedEvents, venueId, venueSlug, eventSourceId)

                outcome.droppedPast shouldBe 1
                outcome.droppedDuplicate shouldBe 1
                outcome.dropped shouldBe 2
            }

        @Test
        fun `keeps drops out of total, which feeds lastEventCount`() =
            runTest {
                val scrapedEvents =
                    listOf(
                        scrapedEvent(title = "Over", eventDate = yesterday, sourceId = "src:over"),
                        scrapedEvent(title = "Gig", eventDate = tomorrow, sourceId = "src:gig")
                    )
                coEvery {
                    eventRepository.findByEventSourceIdAndEventDateBetween(any(), any(), any())
                } returns emptyList<EventEntity>().asFlow()

                val outcome = service.upsertAndCleanup(scrapedEvents, venueId, venueSlug, eventSourceId)

                // `total` reaches event_source.last_event_count; a dropped event must not move it.
                outcome.total shouldBe 1
                outcome.droppedPast shouldBe 1
            }
    }
}
