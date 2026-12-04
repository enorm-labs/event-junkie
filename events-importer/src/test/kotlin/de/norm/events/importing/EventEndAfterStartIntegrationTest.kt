package de.norm.events.importing

import de.norm.events.BaseControllerTest
import de.norm.events.common.BERLIN
import de.norm.events.event.EventRepository
import de.norm.events.event.endsBeforeStartSameDay
import de.norm.events.scraper.ScrapedEvent
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.r2dbc.core.await
import java.time.LocalDate
import java.time.LocalTime

/** A row that ends on its start day before its start is stored ending the next morning, whichever side set the times. */
class EventEndAfterStartIntegrationTest : BaseControllerTest() {
    @Autowired
    private lateinit var eventUpsertService: EventUpsertService

    @Autowired
    private lateinit var eventRepository: EventRepository

    private var venueId: Long = 0
    private var eventSourceId: Long = 0
    private val venueSlug = "kater"
    private val date: LocalDate = LocalDate.now(BERLIN).plusDays(7)

    @BeforeEach
    fun setUpFixtures() {
        runBlocking {
            val seeded = seedSource(name = "Kater", slug = venueSlug, sourceType = "KATER", url = "https://www.katerclub.de/")
            venueId = seeded.venueId
            eventSourceId = seeded.sourceId
        }
    }

    private fun night(
        start: LocalTime,
        end: LocalTime
    ) = ScrapedEvent(
        title = "Night",
        eventType = "PARTY",
        eventDate = date,
        startTime = start,
        endDate = date,
        endTime = end,
        sourceId = "kater:event-1978",
        sourceUrl = "https://www.katerclub.de/#event-1978"
    )

    private suspend fun import(event: ScrapedEvent) = eventUpsertService.upsertAndCleanup(listOf(event), venueId, venueSlug, eventSourceId)

    private suspend fun stored() = eventRepository.findBySourceIdIn(listOf("kater:event-1978")).toList().single()

    @Test
    fun `endsBeforeStartSameDay is true only for an end on the start day before the start`() {
        val day = LocalDate.of(2026, 12, 4)
        endsBeforeStartSameDay(day, LocalTime.of(22, 0), day, LocalTime.of(8, 0)) shouldBe true
        endsBeforeStartSameDay(day, LocalTime.of(22, 0), day.plusDays(1), LocalTime.of(8, 0)) shouldBe false
        endsBeforeStartSameDay(day, LocalTime.of(19, 0), day, LocalTime.of(22, 0)) shouldBe false
        endsBeforeStartSameDay(day, LocalTime.of(22, 0), day, LocalTime.of(22, 0)) shouldBe false
        endsBeforeStartSameDay(day, null, day, LocalTime.of(8, 0)) shouldBe false
        endsBeforeStartSameDay(day, LocalTime.of(22, 0), day, null) shouldBe false
    }

    @Test
    fun `an end printed on the start day before the start is stored on the next day`(): Unit =
        runBlocking {
            import(night(start = LocalTime.of(22, 0), end = LocalTime.of(8, 0)))

            stored().endDate shouldBe date.plusDays(1)
            stored().endTime shouldBe LocalTime.of(8, 0)
        }

    @Test
    fun `a pinned start after the source's end moves the end to the next day instead of failing the import`(): Unit =
        runBlocking {
            import(night(start = LocalTime.of(20, 0), end = LocalTime.of(23, 0)))
            databaseClient
                .sql(
                    "UPDATE events.event SET start_time = TIME '23:30', end_date = event_date + 1, pinned_fields = '{startTime}' " +
                        "WHERE source_id = 'kater:event-1978'"
                ).await()

            import(night(start = LocalTime.of(20, 0), end = LocalTime.of(23, 0)))

            stored().startTime shouldBe LocalTime.of(23, 30)
            stored().endDate shouldBe date.plusDays(1)
        }
}
