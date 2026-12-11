package de.norm.events.event

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import de.norm.events.BaseControllerTest
import de.norm.events.GlobalExceptionHandler
import de.norm.events.venue.VenueRequestFixtures
import de.norm.events.venue.VenueResponse
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import org.springframework.test.web.reactive.server.WebTestClient
import org.springframework.test.web.reactive.server.expectBody
import java.time.LocalDate

/** A create that collides with a stored event: the slug answers by name and id (#6372), the source ID through its constraint. */
class EventCreateConflictTest : BaseControllerTest() {
    @Test
    fun `POST event whose date, venue and title are stored returns 409 naming the slug and the stored id`() {
        val venue = createVenue("Duplicate Slug Venue")
        val title = "Duplicate Slug Night ".repeat(LONG_TITLE_REPEATS).trim()
        val stored = createEvent(EventRequestFixtures.create(venueId = venue.id, sourceId = "test:slug-first", title = title))

        val warnings =
            handlerWarningsOf {
                post(EventRequestFixtures.create(venueId = venue.id, sourceId = "test:slug-second", title = title))
                    .expectStatus()
                    .isEqualTo(409)
                    .expectBody()
                    .jsonPath("$.detail")
                    .isEqualTo("An event with slug '${stored.slug}' already exists (id ${stored.id})")
            }

        warnings shouldNotContain "Data integrity violation"
    }

    @Test
    fun `POST event with duplicate sourceId returns 409 through the constraint`() {
        val venue = createVenue("Duplicate Source Venue")
        createEvent(EventRequestFixtures.create(venueId = venue.id, sourceId = "test:duplicate-source"))

        // Another title, so the slug is free and the source_id constraint answers.
        val warnings =
            handlerWarningsOf {
                post(EventRequestFixtures.create(venueId = venue.id, sourceId = "test:duplicate-source", title = "Another Event"))
                    .expectStatus()
                    .isEqualTo(409)
                    .expectBody()
                    .jsonPath("$.detail")
                    .isEqualTo("A record with the same source ID already exists.")
            }

        // The capture sees the constraint's WARN, so its absence in the slug test means something.
        warnings shouldContain "Data integrity violation"
    }

    @Test
    fun `POST event with a stored title and venue on another date creates it`() {
        val venue = createVenue("Second Date Venue")
        createEvent(EventRequestFixtures.create(venueId = venue.id, sourceId = "test:first-date", title = "Residency"))

        val second =
            createEvent(
                EventRequestFixtures.create(
                    venueId = venue.id,
                    sourceId = "test:second-date",
                    title = "Residency",
                    eventDate = LocalDate.of(2026, 1, 2)
                )
            )

        second.slug shouldBe "2026-01-02-second-date-venue-residency"
    }

    private fun createVenue(name: String): VenueResponse =
        webTestClient
            .post()
            .uri("/api/admin/venues")
            .bodyValue(VenueRequestFixtures.create(name = name))
            .exchange()
            .expectStatus()
            .isCreated
            .expectBody<VenueResponse>()
            .returnResult()
            .responseBody!!

    private fun post(request: EventRequest): WebTestClient.ResponseSpec =
        webTestClient
            .post()
            .uri("/api/admin/events")
            .bodyValue(request)
            .exchange()

    private fun createEvent(request: EventRequest): EventResponse =
        post(request)
            .expectStatus()
            .isCreated
            .expectBody<EventResponse>()
            .returnResult()
            .responseBody!!

    /** Runs [block] and returns the `WARN` messages [GlobalExceptionHandler] logged meanwhile. */
    private fun handlerWarningsOf(block: () -> Unit): List<String> {
        val logger = LoggerFactory.getLogger(GlobalExceptionHandler::class.java) as Logger
        val appender = ListAppender<ILoggingEvent>().apply { start() }
        logger.addAppender(appender)
        return try {
            block()
            appender.list.filter { it.level == Level.WARN }.map { it.formattedMessage }
        } finally {
            logger.detachAppender(appender)
            appender.stop()
        }
    }

    private companion object {
        /** A title near the 255-character limit, so the look-up is tested on a long slug. */
        const val LONG_TITLE_REPEATS = 12
    }
}
