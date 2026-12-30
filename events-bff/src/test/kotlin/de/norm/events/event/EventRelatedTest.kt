package de.norm.events.event

import de.norm.events.BaseControllerTest
import de.norm.events.common.BERLIN
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.springframework.r2dbc.core.await
import java.time.LocalDate

/**
 * `GET /events/{slug}/related`: upcoming events of the same kind sharing artists, promoters, the venue, genre tags
 * or a similar title, a near date first (#359, #3337, #3338).
 */
class EventRelatedTest : BaseControllerTest() {
    /** The BFF's day, not the runner's: they differ between midnight in Berlin and midnight UTC. */
    private val today: LocalDate = LocalDate.now(BERLIN)

    @Test
    fun `ranks a shared artist above a genre at another venue, and that genre above the venue alone`(): Unit =
        runBlocking {
            val lido = insertVenue("Lido", "lido")
            val sameHeaven = insertVenue("SameHeaven", "sameheaven")
            val artist = insertArtist("Sam Prekop", "sam-prekop")
            val ambient = insertGenreTag("Ambient", "ambient")
            val rock = insertGenreTag("Rock", "rock")

            val event = insertEvent(lido, "Source", "source", today.plusDays(1))
            linkArtist(event, artist)
            linkGenre(event, ambient)
            // Another tagged event, so Ambient is not on every tagged event and outweighs the venue.
            linkGenre(insertEvent(sameHeaven, "Tagged", "tagged", today.plusDays(1), eventType = "SCREENING"), rock)

            // Inserted in reverse rank, with the best match latest, so the order is not the insert order.
            insertEvent(lido, "Same Venue", "same-venue", today.plusDays(2))
            linkGenre(insertEvent(sameHeaven, "Same Genre", "same-genre", today.plusDays(3)), ambient)
            linkArtist(insertEvent(sameHeaven, "Same Artist", "same-artist", today.plusDays(4)), artist)
            insertEvent(sameHeaven, "Unrelated", "unrelated", today.plusDays(1))

            relatedSlugs().isEqualTo(listOf("same-artist", "same-genre", "same-venue"))
        }

    @Test
    fun `weighs a rare genre above a common one, counting only the events that are not over`(): Unit =
        runBlocking {
            val lido = insertVenue("Lido", "lido")
            val sameHeaven = insertVenue("SameHeaven", "sameheaven")
            val postHardcore = insertGenreTag("Post Hardcore", "post-hardcore")
            val rock = insertGenreTag("Rock", "rock")

            val event = insertEvent(lido, "Source", "source", today.plusDays(1))
            linkGenre(event, postHardcore)
            linkGenre(event, rock)

            linkGenre(insertEvent(sameHeaven, "Rock 1", "rock-1", today.plusDays(2)), rock)
            linkGenre(insertEvent(sameHeaven, "Rare", "rare", today.plusDays(5)), postHardcore)
            linkGenre(insertEvent(sameHeaven, "Rock 2", "rock-2", today.plusDays(6)), rock)
            linkGenre(insertEvent(sameHeaven, "Rock 3", "rock-3", today.plusDays(7)), rock)
            // Counted, these would make Post Hardcore the commoner tag.
            (1..3).forEach { linkGenre(insertEvent(sameHeaven, "Past $it", "past-$it", today.minusDays(it + 1L)), postHardcore) }

            relatedSlugs().isEqualTo(listOf("rare", "rock-1", "rock-2", "rock-3"))
        }

    @Test
    fun `adds up every match, and breaks a tie by date`(): Unit =
        runBlocking {
            val lido = insertVenue("Lido", "lido")
            val sameHeaven = insertVenue("SameHeaven", "sameheaven")
            val ambient = insertGenreTag("Ambient", "ambient")
            val drone = insertGenreTag("Drone", "drone")

            val event = insertEvent(lido, "Source", "source", today.plusDays(1))
            linkGenre(event, ambient)
            linkGenre(event, drone)

            val bothGenres = insertEvent(sameHeaven, "Both Genres", "both-genres", today.plusDays(5))
            linkGenre(bothGenres, ambient)
            linkGenre(bothGenres, drone)
            insertEvent(lido, "Same Venue", "same-venue", today.plusDays(4))
            // Drone is on every tagged event, so it weighs as much as the venue, and the earlier date leads.
            linkGenre(insertEvent(sameHeaven, "Drone Elsewhere", "drone-elsewhere", today.plusDays(3)), drone)
            linkGenre(insertEvent(lido, "Venue And Genre", "venue-and-genre", today.plusDays(9)), drone)

            relatedSlugs().isEqualTo(listOf("both-genres", "venue-and-genre", "drone-elsewhere", "same-venue"))
        }

    @Test
    fun `ranks a shared promoter at another venue above the venue alone`(): Unit =
        runBlocking {
            val lido = insertVenue("Lido", "lido")
            val sameHeaven = insertVenue("SameHeaven", "sameheaven")
            val promoter = insertPromoter("Puschen", "puschen")
            linkPromoter(insertEvent(lido, "Source", "source", today.plusDays(1)), promoter)

            insertEvent(lido, "Same Venue", "same-venue", today.plusDays(2))
            linkPromoter(insertEvent(sameHeaven, "Same Promoter", "same-promoter", today.plusDays(3)), promoter)

            relatedSlugs().isEqualTo(listOf("same-promoter", "same-venue"))
        }

    @Test
    fun `finds a series by its title at another venue`(): Unit =
        runBlocking {
            val lido = insertVenue("Lido", "lido")
            val sameHeaven = insertVenue("SameHeaven", "sameheaven")
            insertEvent(lido, "Kantine Deluxe Vol. 12", "source", today.plusDays(1), eventType = "PARTY")

            insertEvent(lido, "Same Venue", "same-venue", today.plusDays(2), eventType = "PARTY")
            insertEvent(sameHeaven, "Kantine Deluxe Vol. 13", "next-in-series", today.plusDays(3), eventType = "PARTY")
            insertEvent(sameHeaven, "Kantinenfest", "unlike-title", today.plusDays(2), eventType = "PARTY")

            relatedSlugs().isEqualTo(listOf("next-in-series", "same-venue"))
        }

    @Test
    fun `finds a series by a title of several hundred characters`(): Unit =
        runBlocking {
            val lido = insertVenue("Lido", "lido")
            val sameHeaven = insertVenue("SameHeaven", "sameheaven")
            val lineup = (1..40).joinToString(" b2b ") { "Resident DJ Number $it" }
            insertEvent(lido, "Marathon: $lineup", "source", today.plusDays(1), eventType = "PARTY")

            insertEvent(sameHeaven, "Marathon Reprise: $lineup", "next-in-series", today.plusDays(3), eventType = "PARTY")
            insertEvent(sameHeaven, "Kantinenfest", "unlike-title", today.plusDays(2), eventType = "PARTY")

            relatedSlugs().isEqualTo(listOf("next-in-series"))
        }

    @Test
    fun `leaves out the night's own dates, which the page lists as more dates (#6939)`(): Unit =
        runBlocking {
            val orwo = insertVenue("ORWOhaus", "orwohaus")
            val sameHeaven = insertVenue("SameHeaven", "sameheaven")
            val jazz = insertGenreTag("Jazz", "jazz")
            linkGenre(insertEvent(orwo, "Jamsession mit Trio A", "source", today.plusDays(1)), jazz)
            linkGenre(insertEvent(orwo, "Jamsession mit Trio B", "own-date", today.plusDays(15)), jazz)
            linkGenre(insertEvent(orwo, "JAMSESSION", "own-date-shouted", today.plusDays(29)), jazz)

            linkGenre(insertEvent(sameHeaven, "Jazz am Sonntag", "other-night", today.plusDays(5)), jazz)
            insertEvent(sameHeaven, "Jamsession", "same-title-elsewhere", today.plusDays(8))

            relatedSlugs().isEqualTo(listOf("same-title-elsewhere", "other-night"))
        }

    @Test
    fun `suggests only an event that takes place, a relocated one included (#7683)`(): Unit =
        runBlocking {
            val lido = insertVenue("Lido", "lido")
            insertEvent(lido, "Source", "source", today.plusDays(1))
            // Every status, so a new one fails here until someone decides whether it takes place.
            val takesPlace = setOf(EventStatus.SCHEDULED, EventStatus.RELOCATED)
            EventStatus.entries.forEachIndexed { i, status ->
                val slug = status.name.lowercase()
                setStatus(insertEvent(lido, "Night $slug", slug, today.plusDays(i + 2L)), status)
            }

            relatedSlugs().isEqualTo(EventStatus.entries.filter { it in takesPlace }.map { it.name.lowercase() })
        }

    @Test
    fun `answers a cancelled event with events that take place (#7683)`(): Unit =
        runBlocking {
            val lido = insertVenue("Lido", "lido")
            setStatus(insertEvent(lido, "Source", "source", today.plusDays(1)), EventStatus.CANCELLED)
            setStatus(insertEvent(lido, "Also Cancelled", "also-cancelled", today.plusDays(2)), EventStatus.CANCELLED)
            insertEvent(lido, "Scheduled", "scheduled", today.plusDays(3))

            relatedSlugs().isEqualTo(listOf("scheduled"))
        }

    @Test
    fun `ranks two otherwise equal matches by how near their date is`(): Unit =
        runBlocking {
            val lido = insertVenue("Lido", "lido")
            insertEvent(lido, "Source", "source", today.plusDays(30))

            // Inserted earliest first, so the date bonus and not the date tie-break decides.
            insertEvent(lido, "Weeks Before", "weeks-before", today.plusDays(2))
            insertEvent(lido, "Fortnight Before", "fortnight-before", today.plusDays(14))
            insertEvent(lido, "Days After", "days-after", today.plusDays(33))

            relatedSlugs().isEqualTo(listOf("days-after", "fortnight-before", "weeks-before"))
        }

    @Test
    fun `never suggests an event for its date alone`(): Unit =
        runBlocking {
            val lido = insertVenue("Lido", "lido")
            insertEvent(lido, "Source", "source", today.plusDays(1))

            insertEvent(insertVenue("SameHeaven", "sameheaven"), "Same Night", "same-night", today.plusDays(1))
            insertEvent(lido, "Next Month", "next-month", today.plusDays(40))

            relatedSlugs().isEqualTo(listOf("next-month"))
        }

    @Test
    fun `keeps a shared promoter out when the event is of another kind`(): Unit =
        runBlocking {
            val lido = insertVenue("Lido", "lido")
            val sameHeaven = insertVenue("SameHeaven", "sameheaven")
            val promoter = insertPromoter("Puschen", "puschen")
            linkPromoter(insertEvent(lido, "Source", "source", today.plusDays(1)), promoter)

            linkPromoter(insertEvent(sameHeaven, "Reading", "reading", today.plusDays(2), eventType = "READING"), promoter)
            linkPromoter(insertEvent(sameHeaven, "Party", "party", today.plusDays(3), eventType = "PARTY"), promoter)

            relatedSlugs().isEqualTo(listOf("party"))
        }

    @Test
    fun `suggests only the same kind of event, the exact type first`(): Unit =
        runBlocking {
            val festsaal = insertVenue("Festsaal", "festsaal")
            insertEvent(festsaal, "Podcast Live", "source", today.plusDays(1), eventType = "SHOW")

            insertEvent(festsaal, "Concert", "concert", today.plusDays(1))
            insertEvent(festsaal, "Film", "film", today.plusDays(2), eventType = "SCREENING")
            insertEvent(festsaal, "Stand-up", "stand-up", today.plusDays(3), eventType = "COMEDY")
            insertEvent(festsaal, "Another Show", "another-show", today.plusDays(4), eventType = "SHOW")

            relatedSlugs().isEqualTo(listOf("another-show", "stand-up"))
        }

    @Test
    fun `keeps a shared artist out when the event is of another kind`(): Unit =
        runBlocking {
            val lido = insertVenue("Lido", "lido")
            val artist = insertArtist("Sam Prekop", "sam-prekop")
            linkArtist(insertEvent(lido, "Source", "source", today.plusDays(1)), artist)
            linkArtist(insertEvent(lido, "Reading", "reading", today.plusDays(2), eventType = "READING"), artist)
            insertEvent(lido, "Party", "party", today.plusDays(3), eventType = "PARTY")

            relatedSlugs().isEqualTo(listOf("party"))
        }

    @Test
    fun `matches an event of no known kind only with another`(): Unit =
        runBlocking {
            val lido = insertVenue("Lido", "lido")
            insertEvent(lido, "Source", "source", today.plusDays(1), eventType = "OTHER")
            insertEvent(lido, "Concert", "concert", today.plusDays(2))
            insertEvent(lido, "Market", "market", today.plusDays(3), eventType = "OTHER")

            relatedSlugs().isEqualTo(listOf("market"))
        }

    @Test
    fun `leaves out the event itself, past events, and anything past four`(): Unit =
        runBlocking {
            val lido = insertVenue("Lido", "lido")
            insertEvent(lido, "Source", "source", today.plusDays(1))
            insertEvent(lido, "Last Week", "last-week", today.minusDays(7))
            (1..5).forEach { insertEvent(lido, "Night $it", "night-$it", today.plusDays(it + 1L)) }

            webTestClient
                .get()
                .uri("/events/source/related")
                .exchange()
                .expectStatus()
                .isOk
                .expectBody()
                .jsonPath("$[*].slug")
                .isEqualTo(listOf("night-1", "night-2", "night-3", "night-4"))
        }

    @Test
    fun `answers a past event with what is still to come`(): Unit =
        runBlocking {
            val lido = insertVenue("Lido", "lido")
            insertEvent(lido, "Source", "source", today.minusDays(3))
            insertEvent(lido, "Next", "next", today.plusDays(3))

            webTestClient
                .get()
                .uri("/events/source/related")
                .exchange()
                .expectStatus()
                .isOk
                .expectBody()
                .jsonPath("$[*].slug")
                .isEqualTo(listOf("next"))
        }

    @Test
    fun `is an empty list when nothing matches`(): Unit =
        runBlocking {
            insertEvent(insertVenue("Lido", "lido"), "Source", "source", today.plusDays(1))
            insertEvent(insertVenue("SameHeaven", "sameheaven"), "Other", "other", today.plusDays(1))

            webTestClient
                .get()
                .uri("/events/source/related")
                .exchange()
                .expectStatus()
                .isOk
                .expectBody()
                .json("[]")
        }

    @Test
    fun `is cached apart from the event's own detail`(): Unit =
        runBlocking {
            val lido = insertVenue("Lido", "lido")
            insertEvent(lido, "Source", "source", today.plusDays(1))
            insertEvent(lido, "First", "first", today.plusDays(2))

            webTestClient
                .get()
                .uri("/events/source")
                .exchange()
                .expectStatus()
                .isOk
            val related = {
                webTestClient
                    .get()
                    .uri("/events/source/related")
                    .exchange()
                    .expectBody()
                    .jsonPath("$[*].slug")
            }
            related().isEqualTo(listOf("first"))
            // Inside the TTL a new match stays unseen: the list came from the cache.
            insertEvent(lido, "Earlier", "earlier", today.plusDays(1))
            related().isEqualTo(listOf("first"))
        }

    @Test
    fun `is a 404 for an unknown slug`() {
        webTestClient
            .get()
            .uri("/events/no-such-event/related")
            .exchange()
            .expectStatus()
            .isNotFound
    }

    @Test
    fun `rejects a query parameter`(): Unit =
        runBlocking {
            insertEvent(insertVenue("Lido", "lido"), "Source", "source", today.plusDays(1))

            webTestClient
                .get()
                .uri("/events/source/related?limit=10")
                .exchange()
                .expectStatus()
                .isBadRequest
        }

    private suspend fun setStatus(
        id: Long,
        status: EventStatus
    ) {
        databaseClient
            .sql("UPDATE events.event SET status = :status WHERE id = :id")
            .bind("status", status.name)
            .bind("id", id)
            .await()
    }

    private fun relatedSlugs() =
        webTestClient
            .get()
            .uri("/events/source/related")
            .exchange()
            .expectStatus()
            .isOk
            .expectBody()
            .jsonPath("$[*].slug")
}
