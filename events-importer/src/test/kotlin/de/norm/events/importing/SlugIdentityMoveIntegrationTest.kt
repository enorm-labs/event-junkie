package de.norm.events.importing

import de.norm.events.BaseControllerTest
import de.norm.events.common.BERLIN
import de.norm.events.event.EventEntity
import de.norm.events.event.EventRepository
import de.norm.events.scraper.ScrapedEvent
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import java.time.Clock
import java.time.LocalDate
import java.time.LocalTime

/**
 * An event whose identity moves while its slug stands still, against a real PostgreSQL
 * (Testcontainers).
 *
 * **The `event_slug_key` constraint is the point, so a repository double cannot stand in for it.**
 * UFO im Velodrom went dark for a day because the venue moved a published start time: Velomax puts
 * the session time in the `sourceId` and not in the slug, the upsert found no match and built an
 * INSERT, and that INSERT landed on the slug the stored row still held (#1719). One `executeMany`
 * carries the whole run, so thirteen events were lost with one row.
 *
 * The event is dated **today** deliberately: [EventUpsertService] frees a slug by deleting the stale
 * row first, but its cleanup window starts tomorrow, so a same-day move is the case that reaches the
 * database. Before 06:00 the window starts today, so the clock is pinned to midday (#7245).
 */
@Import(SlugIdentityMoveIntegrationTest.MiddayClockConfiguration::class)
class SlugIdentityMoveIntegrationTest : BaseControllerTest() {
    @Autowired
    private lateinit var eventUpsertService: EventUpsertService

    @Autowired
    private lateinit var eventRepository: EventRepository

    private var venueId: Long = 0
    private var eventSourceId: Long = 0

    private val venueSlug = "ufo-im-velodrom"
    private val today: LocalDate = LocalDate.now(MIDDAY)

    @BeforeEach
    fun setUpFixtures() {
        runBlocking {
            val seeded = seedSource(name = "UFO im Velodrom", slug = venueSlug, sourceType = "VELOMAX", url = "https://www.ufo-velodrom.de/events/")
            venueId = seeded.venueId
            eventSourceId = seeded.sourceId
        }
    }

    private fun scraped(
        sourceId: String,
        startTime: LocalTime,
        title: String = "Spiritbox"
    ) = ScrapedEvent(
        title = title,
        eventDate = today,
        startTime = startTime,
        sourceId = sourceId,
        sourceUrl = "https://www.ufo-velodrom.de/events/event/spiritbox-ufo",
        eventType = "CONCERT"
    )

    private suspend fun upsert(vararg events: ScrapedEvent) = eventUpsertService.upsertAndCleanup(events.toList(), venueId, venueSlug, eventSourceId)

    @Test
    fun `a start time the venue moved renames the row instead of colliding with its own slug`() {
        runBlocking {
            upsert(scraped(sourceId = "ufo_im_velodrom:spiritbox-2000", startTime = LocalTime.of(20, 0))).inserted shouldBe 1
            val stored = eventRepository.findAll().toList().single()

            val outcome = upsert(scraped(sourceId = "ufo_im_velodrom:spiritbox-1900", startTime = LocalTime.of(19, 0)))

            outcome.inserted shouldBe 0
            outcome.updated shouldBe 1
            val after = eventRepository.findAll().toList().single()
            after.id shouldBe stored.id
            after.slug shouldBe stored.slug
            after.sourceId shouldBe "ufo_im_velodrom:spiritbox-1900"
            after.startTime shouldBe LocalTime.of(19, 0)
        }
    }

    @Test
    fun `an event another source already holds the slug of is refused, and the rest of the batch is saved`() {
        runBlocking {
            val other = seedSource(name = "Velodrom", slug = "velodrom", sourceType = "VELOMAX", url = "https://www.velodrom.de/events/")
            // A foreign row on the slug the incoming Spiritbox event would need.
            eventRepository.save(
                EventEntity(
                    venueId = other.venueId,
                    eventSourceId = other.sourceId,
                    title = "Spiritbox",
                    slug = "$today-$venueSlug-spiritbox",
                    eventDate = today,
                    sourceId = "velodrom:spiritbox-2000"
                )
            )

            val outcome =
                upsert(
                    scraped(sourceId = "ufo_im_velodrom:spiritbox-1900", startTime = LocalTime.of(19, 0)),
                    scraped(sourceId = "ufo_im_velodrom:trettmann-2000", startTime = LocalTime.of(20, 0), title = "Trettmann")
                )

            outcome.droppedSlugConflict shouldBe 1
            outcome.inserted shouldBe 1
            eventRepository.findAll().toList().map { it.sourceId } shouldBe
                listOf("velodrom:spiritbox-2000", "ufo_im_velodrom:trettmann-2000")
        }
    }

    @Test
    fun `a retitled event whose new slug an unlisted row holds keeps its slug, and the batch is saved`() {
        runBlocking {
            // DISTEL relisted a postponed night under a new URL; its cleaned title moved its slug onto
            // the old row, which the scrape no longer lists and the sweep keeps until tomorrow (#7191).
            upsert(
                scraped(sourceId = "distel:fil-1930", startTime = LocalTime.of(19, 30), title = "FIL"),
                scraped(sourceId = "distel:fil-verschoben-0000", startTime = LocalTime.MIDNIGHT, title = "FIL Leider")
            ).inserted shouldBe 2
            val before = eventRepository.findAll().toList().associateBy { it.sourceId }

            val outcome =
                upsert(
                    scraped(sourceId = "distel:fil-verschoben-0000", startTime = LocalTime.MIDNIGHT, title = "FIL"),
                    scraped(sourceId = "distel:trettmann-2000", startTime = LocalTime.of(20, 0), title = "Trettmann")
                )

            outcome.updated shouldBe 1
            outcome.inserted shouldBe 1
            val after = eventRepository.findAll().toList().associateBy { it.sourceId }
            after.getValue("distel:fil-1930") shouldBe before.getValue("distel:fil-1930")
            after.getValue("distel:fil-verschoben-0000").title shouldBe "FIL"
            after.getValue("distel:fil-verschoben-0000").slug shouldBe before.getValue("distel:fil-verschoben-0000").slug
        }
    }

    @Test
    fun `two events retitled onto each other's slug keep their slugs`() {
        runBlocking {
            upsert(
                scraped(sourceId = "distel:a", startTime = LocalTime.of(18, 0), title = "Alpha"),
                scraped(sourceId = "distel:b", startTime = LocalTime.of(21, 0), title = "Beta")
            )
            val before = eventRepository.findAll().toList().associate { it.sourceId to it.slug }

            upsert(
                scraped(sourceId = "distel:a", startTime = LocalTime.of(18, 0), title = "Beta"),
                scraped(sourceId = "distel:b", startTime = LocalTime.of(21, 0), title = "Alpha")
            ).updated shouldBe 2

            val after = eventRepository.findAll().toList().associateBy { it.sourceId }
            after.mapValues { it.value.slug } shouldBe before
            after.getValue("distel:a").title shouldBe "Beta"
        }
    }

    @TestConfiguration
    class MiddayClockConfiguration {
        @Bean
        @Primary
        fun middayClock(): Clock = MIDDAY
    }

    private companion object {
        /** Today at noon in Berlin: the real date, so a component on the system clock agrees, at an hour after the night window. */
        val MIDDAY: Clock =
            Clock.fixed(
                LocalDate
                    .now(BERLIN)
                    .atTime(12, 0)
                    .atZone(BERLIN)
                    .toInstant(),
                BERLIN
            )
    }
}
