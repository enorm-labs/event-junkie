package de.norm.events.importing

import de.norm.events.event.EventEntity
import de.norm.events.event.EventRepository
import de.norm.events.event.EventStatus
import de.norm.events.event.EventType
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.collapseShowRuns
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.nulls.shouldBeNull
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
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.EnumSource
import java.time.Clock
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset

/**
 * A show run whose listing fell below ten performances: the Wintergarten's ZIMT & ZAUBER, stored as a run from 22.11 to
 * 24.01, then listed with nine performances. The run stays one row, and the performance rows of the run before go (#7586).
 */
class EventUpsertServiceStoredShowRunTest {
    private val eventRepository: EventRepository = mockk(relaxed = true)

    private val today = LocalDate.of(2026, 12, 29)
    private val opening = LocalDate.of(2026, 11, 22)
    private val closing = LocalDate.of(2027, 1, 24)
    private val fixedClock: Clock = Clock.fixed(today.atTime(10, 0).toInstant(ZoneOffset.UTC), ZoneOffset.UTC)

    private val venueId = 10L
    private val eventSourceId = 1L
    private val runId = "wintergarten:zimt-und-zauber"
    private val title = "ZIMT & ZAUBER"

    /** The nine performances the Spielplan lists on 2026-12-29. */
    private val listed =
        listOf(
            today to LocalTime.of(12, 0),
            today to LocalTime.of(15, 0),
            LocalDate.of(2027, 1, 10) to LocalTime.of(11, 0),
            LocalDate.of(2027, 1, 10) to LocalTime.of(14, 0),
            LocalDate.of(2027, 1, 17) to LocalTime.of(11, 0),
            LocalDate.of(2027, 1, 17) to LocalTime.of(14, 0),
            LocalDate.of(2027, 1, 24) to LocalTime.of(11, 0),
            LocalDate.of(2027, 1, 24) to LocalTime.of(14, 0),
            LocalDate.of(2027, 1, 3) to LocalTime.of(14, 0)
        )

    private lateinit var service: EventUpsertService

    private fun storedRun(endDate: LocalDate = closing) =
        EventEntity(
            id = 20587L,
            venueId = venueId,
            title = title,
            slug = "$opening-wintergarten-variete-zimt-zauber",
            eventDate = opening,
            endDate = endDate,
            sourceId = runId,
            eventSourceId = eventSourceId,
            eventType = EventType.SHOW.name
        )

    private fun sourceId(
        date: LocalDate,
        time: LocalTime
    ) = "$runId-$date-${time.toString().replace(":", "")}"

    /** The performance rows the import before this fix stored, from tomorrow on. */
    private fun storedPerformances(): List<EventEntity> =
        listed.filter { (date, _) -> date > today }.mapIndexed { i, (date, time) ->
            EventEntity(
                id = 21697L + i,
                venueId = venueId,
                title = title,
                slug = "$date-wintergarten-variete-zimt-zauber-${time.hour}",
                eventDate = date,
                startTime = time,
                sourceId = sourceId(date, time),
                eventSourceId = eventSourceId,
                eventType = EventType.SHOW.name
            )
        }

    /** What the Spielplan scraper hands over: too few performances for a run, so each names its run. */
    private fun scraped(status: EventStatus = EventStatus.SCHEDULED): List<ScrapedEvent> =
        listed
            .map { (date, time) ->
                ScrapedEvent(
                    title = title,
                    eventType = EventType.SHOW.name,
                    eventDate = date,
                    startTime = time,
                    status = status.name,
                    sourceUrl = "https://wintergarten-berlin.de/shows-und-tickets/zimt-und-zauber/",
                    sourceId = sourceId(date, time),
                    ticketUrl = "https://www.eventim-light.com/de/a/$date-$time"
                )
            }.collapseShowRuns { it.sourceId.substringBefore("-${it.eventDate}") }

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
        coEvery { eventRepository.findByEventSourceIdAndEventDateBetween(any(), any(), any()) } returns emptyFlow()
    }

    private suspend fun upsert(
        run: EventEntity,
        rows: List<ScrapedEvent> = scraped()
    ): List<EventEntity> {
        val stored = listOf(run) + storedPerformances()
        coEvery { eventRepository.findBySourceIdIn(any()) } answers {
            val ids = firstArg<Collection<String>>()
            stored.filter { row -> row.sourceId in ids }.asFlow()
        }
        coEvery { eventRepository.findByEventSourceIdAndEventDateGreaterThanEqual(any(), any()) } answers {
            val from = secondArg<LocalDate>()
            stored.filter { row -> row.eventDate >= from }.asFlow()
        }
        val saved = slot<Iterable<EventEntity>>()
        coEvery { eventRepository.saveAll(capture(saved)) } answers { firstArg<Iterable<EventEntity>>().asFlow() }
        service.upsertAndCleanup(rows, venueId, "wintergarten-variete", eventSourceId, staleCleanup = StaleCleanup.OPEN_ENDED)
        return saved.captured.toList()
    }

    @Test
    fun `nine listed performances of a stored run stay one run, and the performance rows go`() =
        runTest {
            val saved = upsert(storedRun())

            val run = saved.single()
            run.id shouldBe 20587L
            run.sourceId shouldBe runId
            run.eventDate shouldBe opening
            run.endDate shouldBe closing
            run.startTime.shouldBeNull()
            run.ticketUrl.shouldBeNull()
            coVerify { eventRepository.deleteByIdIn(storedPerformances().map { it.id!! }) }
        }

    @Test
    fun `a stored run that is over takes no performances`() =
        runTest {
            val saved = upsert(storedRun(endDate = today.minusDays(1)))

            saved.none { it.sourceId == runId } shouldBe true
            saved.filter { it.eventDate == today }.map { it.sourceId } shouldContainExactlyInAnyOrder
                listOf(sourceId(today, LocalTime.of(12, 0)), sourceId(today, LocalTime.of(15, 0)))
            coVerify(exactly = 0) { eventRepository.deleteByIdIn(any()) }
        }

    @ParameterizedTest
    @EnumSource(EventStatus::class)
    fun `the run takes the status every listed performance shares`(status: EventStatus) =
        runTest {
            upsert(storedRun(), scraped(status)).single().status shouldBe status.name
        }

    @Test
    fun `one cancelled performance does not cancel the run`() =
        runTest {
            val rows = scraped().mapIndexed { i, row -> if (i == 2) row.copy(status = EventStatus.CANCELLED.name) else row }

            upsert(storedRun(), rows).single().status shouldBe EventStatus.SCHEDULED.name
        }
}
