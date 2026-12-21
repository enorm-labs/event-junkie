package de.norm.events.importing

import de.norm.events.event.EventEntity
import de.norm.events.event.EventRepository
import de.norm.events.event.EventStatus
import de.norm.events.event.EventType
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.collapseExhibitionRuns
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import java.time.Clock
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * The upsert of an exhibition run whose listing drops each day once it is over. Berghain lists one page per open day, so the
 * first listed day moved the stored opening and the slug later on every import (#2940).
 */
class EventUpsertServiceStoredOpeningTest {
    private val eventRepository: EventRepository = mockk(relaxed = true)

    private val today = LocalDate.of(2026, 10, 9)
    private val opening = today.minusDays(7)
    private val closing = LocalDate.of(2026, 10, 18)
    private val fixedClock: Clock = Clock.fixed(today.atTime(12, 0).toInstant(ZoneOffset.UTC), ZoneOffset.UTC)

    private val venueId = 10L
    private val eventSourceId = 1L
    private val runId = "berghain:exhibition-a-shroud-woven-of-solar-threads"
    private val title = "A Shroud Woven of Solar Threads"

    private lateinit var service: EventUpsertService

    private fun storedRun(
        eventDate: LocalDate = opening,
        endDate: LocalDate? = closing,
        eventType: String = EventType.EXHIBITION.name
    ) = EventEntity(
        id = 7L,
        venueId = venueId,
        title = title,
        slug = "$eventDate-berghain-panorama-bar-a-shroud-woven-of-solar-threads",
        eventDate = eventDate,
        endDate = endDate,
        sourceId = runId,
        eventSourceId = eventSourceId,
        eventType = eventType
    )

    /** The run as the importer folds it from the days the overview still lists. */
    private fun listedRun(
        firstListed: LocalDate = today,
        lastListed: LocalDate = closing,
        status: EventStatus = EventStatus.SCHEDULED
    ): ScrapedEvent =
        generateSequence(firstListed) { it.plusDays(1) }
            .takeWhile { it <= lastListed }
            .map { day ->
                ScrapedEvent(
                    title = title,
                    eventType = EventType.EXHIBITION.name,
                    eventDate = day,
                    status = status.name,
                    sourceUrl = "https://www.berghain.berlin/de/event/${83120 + day.dayOfMonth}/",
                    sourceId = "berghain:${83120 + day.dayOfMonth}"
                )
            }.toList()
            .collapseExhibitionRuns { runId }
            .single()

    @BeforeEach
    fun setUp() {
        service =
            EventUpsertService(
                eventRepository,
                mockk(relaxed = true),
                fixedClock,
                PerformerTyping(mockk(), eventRepository),
                mockk(relaxed = true),
                mockk(relaxed = true),
                mockk(relaxed = true),
                mockk(relaxed = true),
                ActTitleCasing(mockk()),
                mockk(relaxed = true)
            )
        coEvery { eventRepository.findBySlugIn(any()) } returns emptyFlow()
        coEvery { eventRepository.findByEventSourceIdAndEventDateGreaterThanEqual(any(), any()) } returns emptyFlow()
        coEvery { eventRepository.findByEventSourceIdAndEventDateBetween(any(), any(), any()) } returns emptyFlow()
    }

    private suspend fun upsertAndCapture(
        stored: EventEntity,
        row: ScrapedEvent
    ): EventEntity {
        coEvery { eventRepository.findBySourceIdIn(any()) } returns listOf(stored).asFlow()
        val saved = slot<Iterable<EventEntity>>()
        coEvery { eventRepository.saveAll(capture(saved)) } answers { firstArg<Iterable<EventEntity>>().asFlow() }
        service.upsertAndCleanup(listOf(row), venueId, "berghain-panorama-bar", eventSourceId, staleCleanup = StaleCleanup.OPEN_ENDED)
        return saved.captured.single()
    }

    @Test
    fun `a run whose past days left the listing keeps its stored opening and slug`() =
        runTest {
            val written = upsertAndCapture(storedRun(), listedRun())

            written.id shouldBe 7L
            written.eventDate shouldBe opening
            written.endDate shouldBe closing
            written.slug shouldBe "$opening-berghain-panorama-bar-a-shroud-woven-of-solar-threads"
        }

    @Test
    fun `a stored opening one day earlier than the first listed day is kept`() =
        runTest {
            val written = upsertAndCapture(storedRun(eventDate = today.minusDays(1)), listedRun(firstListed = today))

            written.eventDate shouldBe today.minusDays(1)
        }

    @Test
    fun `a run that has not opened yet takes the later opening the venue moved it to`() =
        runTest {
            val written = upsertAndCapture(storedRun(eventDate = today.plusDays(1)), listedRun(firstListed = today.plusDays(3)))

            written.eventDate shouldBe today.plusDays(3)
        }

    @Test
    fun `an earlier opening on the listing replaces the stored one`() =
        runTest {
            val written = upsertAndCapture(storedRun(eventDate = today), listedRun(firstListed = opening))

            written.eventDate shouldBe opening
        }

    @Test
    fun `a stored showing that closed before this run opens does not lend it its opening`() =
        runTest {
            val returning = listedRun(firstListed = today.plusDays(30), lastListed = today.plusDays(40))
            val written = upsertAndCapture(storedRun(eventDate = today.minusDays(60), endDate = today.minusDays(50)), returning)

            written.eventDate shouldBe today.plusDays(30)
        }

    @Test
    fun `a long-running show whose past days left the listing keeps its stored opening`() =
        runTest {
            val show = listedRun().copy(eventType = EventType.SHOW.name)
            val written = upsertAndCapture(storedRun(eventType = EventType.SHOW.name), show)

            written.eventDate shouldBe opening
            written.endDate shouldBe closing
        }

    @Test
    fun `a festival takes the listed date`() =
        runTest {
            val festival = listedRun().copy(eventType = EventType.FESTIVAL.name, endDate = closing)
            val written = upsertAndCapture(storedRun(eventType = EventType.FESTIVAL.name), festival)

            written.eventDate shouldBe today
        }

    @Test
    fun `a run whose last day is all the listing still carries keeps its stored opening`() =
        runTest {
            val written = upsertAndCapture(storedRun(endDate = today), listedRun(firstListed = today, lastListed = today))

            written.id shouldBe 7L
            written.eventDate shouldBe opening
            written.endDate shouldBe today
            written.endTime shouldBe null
            written.slug shouldBe "$opening-berghain-panorama-bar-a-shroud-woven-of-solar-threads"
        }

    @Test
    fun `a run the venue closed early on its one listed day ends on that day`() =
        runTest {
            val written = upsertAndCapture(storedRun(), listedRun(firstListed = today, lastListed = today))

            written.eventDate shouldBe opening
            written.endDate shouldBe today
        }

    @ParameterizedTest
    @EnumSource(EventStatus::class)
    fun `the last listed day keeps the stored opening whatever its status`(status: EventStatus) =
        runTest {
            val written = upsertAndCapture(storedRun(endDate = today), listedRun(firstListed = today, lastListed = today, status = status))

            written.eventDate shouldBe opening
            written.endDate shouldBe today
        }

    @Test
    fun `a stored one-day exhibition does not lend a later single day its date`() =
        runTest {
            val written = upsertAndCapture(storedRun(eventDate = today.minusDays(2), endDate = null), listedRun(firstListed = today, lastListed = today))

            written.eventDate shouldBe today
            written.endDate shouldBe null
        }

    @Test
    fun `a single day after the stored run closes takes the listed date`() =
        runTest {
            val later = today.plusDays(3)
            val written = upsertAndCapture(storedRun(endDate = today), listedRun(firstListed = later, lastListed = later))

            written.eventDate shouldBe later
            written.endDate shouldBe null
        }

    @Test
    fun `a run that has not opened yet and shrinks to one day takes that day`() =
        runTest {
            val day = today.plusDays(3)
            val written =
                upsertAndCapture(storedRun(eventDate = today.plusDays(1), endDate = today.plusDays(5)), listedRun(firstListed = day, lastListed = day))

            written.eventDate shouldBe day
            written.endDate shouldBe null
        }

    @Test
    fun `a single festival day takes the listed date`() =
        runTest {
            val festivalDay = listedRun(firstListed = today, lastListed = today).copy(eventType = EventType.FESTIVAL.name)
            val written = upsertAndCapture(storedRun(eventType = EventType.FESTIVAL.name), festivalDay)

            written.eventDate shouldBe today
            written.endDate shouldBe null
        }
}
