package de.norm.events.importing

import de.norm.events.event.EventEntity
import de.norm.events.event.EventRepository
import de.norm.events.event.EventType
import de.norm.events.scraper.ScrapedEvent
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset

/**
 * The upsert of a night whose listing drops the start time once the night begins. MS Hoppetosse prints it only for the
 * nights still to come, so the import on the day blanked the stored one (#7884).
 */
class EventUpsertServiceStoredStartTest {
    private val eventRepository: EventRepository = mockk(relaxed = true)

    private val today = LocalDate.of(2027, 1, 8)
    private val fixedClock: Clock = Clock.fixed(today.atTime(12, 0).toInstant(ZoneOffset.UTC), ZoneOffset.UTC)
    private val storedStart = LocalTime.of(23, 0)

    private val venueId = 10L
    private val eventSourceId = 1L
    private val venueSlug = "ms-hoppetosse"
    private val saved = slot<Iterable<EventEntity>>()

    private lateinit var service: EventUpsertService

    private fun scraped(
        eventDate: LocalDate,
        startTime: LocalTime? = null,
        endDate: LocalDate? = null
    ) = ScrapedEvent(
        title = "Axial",
        eventType = EventType.PARTY.name,
        eventDate = eventDate,
        startTime = startTime,
        endDate = endDate,
        sourceUrl = "https://hoppetosse.berlin/program/",
        sourceId = "ms_hoppetosse:7257"
    )

    /** The row an earlier import stored for [listed], with its start time. */
    private fun storedRow(listed: ScrapedEvent): EventEntity =
        listed
            .copy(startTime = storedStart)
            .toEventEntity(venueId, venueSlug, eventSourceId, null)
            .copy(id = 7L)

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
        coEvery { eventRepository.saveAll(capture(saved)) } answers { firstArg<Iterable<EventEntity>>().asFlow() }
    }

    private suspend fun upsert(
        stored: EventEntity,
        listed: ScrapedEvent
    ): UpsertOutcome {
        coEvery { eventRepository.findBySourceIdIn(any()) } returns listOf(stored).asFlow()
        return service.upsertAndCleanup(listOf(listed), venueId, venueSlug, eventSourceId)
    }

    @Test
    fun `a night of today keeps its stored start and is not written`() =
        runTest {
            val tonight = scraped(today)

            upsert(storedRow(tonight), tonight).skipped shouldBe 1

            coVerify(exactly = 0) { eventRepository.saveAll(any<Iterable<EventEntity>>()) }
        }

    @Test
    fun `a running party that started on an earlier day keeps its stored start`() =
        runTest {
            val running = scraped(today.minusDays(1), endDate = today.plusDays(1))

            upsert(storedRow(running), running).skipped shouldBe 1
        }

    @Test
    fun `a night of tomorrow loses the start the venue removed`() =
        runTest {
            val tomorrow = scraped(today.plusDays(1))

            upsert(storedRow(tomorrow), tomorrow).updated shouldBe 1

            saved.captured.single().startTime shouldBe null
        }

    @Test
    fun `a new start on the day replaces the stored one`() =
        runTest {
            val tonight = scraped(today)

            upsert(storedRow(tonight), tonight.copy(startTime = LocalTime.of(22, 0))).updated shouldBe 1

            saved.captured.single().startTime shouldBe LocalTime.of(22, 0)
        }

    @Test
    fun `a night moved to today does not take the start of its former date`() =
        runTest {
            upsert(storedRow(scraped(today.plusDays(1))), scraped(today)).updated shouldBe 1

            saved.captured.single().startTime shouldBe null
        }
}
