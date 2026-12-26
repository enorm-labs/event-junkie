package de.norm.events.event

import de.norm.events.BaseControllerTest
import de.norm.events.festival.FestivalLinker
import de.norm.events.festival.FestivalRequest
import de.norm.events.festival.FestivalResponse
import de.norm.events.venue.VenueResponse
import io.kotest.assertions.assertSoftly
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import io.kotest.matchers.string.shouldContain
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.r2dbc.core.await
import org.springframework.r2dbc.core.awaitSingle
import org.springframework.test.web.reactive.server.expectBody
import java.time.LocalDate

/** A festival's match terms: what a save links, what an import links, and the terms the request refuses. */
class EventFestivalMatchTest : BaseControllerTest() {
    @Autowired
    private lateinit var linker: FestivalLinker

    private val firstDay = LocalDate.of(2027, 1, 22)
    private val lastDay = LocalDate.of(2027, 1, 31)

    private fun festivalRequest(
        name: String,
        matchTerms: List<String>?
    ) = FestivalRequest(
        name = name,
        url = "https://festival.example/",
        firstDay = firstDay,
        lastDay = lastDay,
        noticeDe = "Auf Deutsch.",
        noticeEn = "In English.",
        matchTerms = matchTerms
    )

    private fun createFestival(
        name: String,
        matchTerms: List<String>? = null
    ): FestivalResponse =
        webTestClient
            .post()
            .uri("/api/admin/festivals")
            .bodyValue(festivalRequest(name, matchTerms))
            .exchange()
            .expectStatus()
            .isCreated
            .expectBody<FestivalResponse>()
            .returnResult()
            .responseBody!!

    private fun createEvent(
        venue: VenueResponse,
        sourceId: String,
        title: String,
        date: LocalDate,
        festivalId: Long? = null
    ): Long =
        webTestClient
            .post()
            .uri("/api/admin/events")
            .bodyValue(
                EventRequestFixtures
                    .create(venueId = venue.id, sourceId = sourceId, eventDate = date, title = title)
                    .asJsonObject()
                    .also { body -> festivalId?.let { body.put("festivalId", it) } }
                    .toString()
            ).header("Content-Type", "application/json")
            .exchange()
            .expectStatus()
            .isCreated
            .expectBody<EventResponse>()
            .returnResult()
            .responseBody!!
            .id

    private fun festivalOf(eventId: Long): Long? = runBlocking { festivalIdOf(eventId) }

    private suspend fun festivalIdOf(eventId: Long): Long? =
        databaseClient
            // A row mapping cannot answer null, so an unlinked event reads as 0.
            .sql("SELECT coalesce(festival_id, 0) AS festival_id FROM events.event WHERE id = :id")
            .bind("id", eventId)
            .map { row -> row.get("festival_id", Long::class.javaObjectType)!! }
            .awaitSingle()
            .takeIf { it != 0L }

    @Test
    fun `saving a festival links each unlinked event whose title holds a term as a word, within its days`() {
        val venue = createVenue("Match Venue")
        val other = createFestival("Other Festival")
        val opening = createEvent(venue, "test:m-opening", "CTM 2027: Opening Concert", firstDay)
        val lowerCase = createEvent(venue, "test:m-lower", "daad x ctm festival", lastDay)
        val before = createEvent(venue, "test:m-before", "CTM 2027: Preview", firstDay.minusDays(1))
        val inWord = createEvent(venue, "test:m-inword", "CTMX Night", firstDay)
        val unrelated = createEvent(venue, "test:m-unrelated", "Klubnacht", firstDay)
        val manual = createEvent(venue, "test:m-manual", "CTM Afterparty", firstDay, festivalId = other.id)

        val ctm = createFestival("CTM Festival 2027", listOf(" CTM ", "ctm", ""))

        assertSoftly {
            ctm.matchTerms shouldBe listOf("CTM")
            ctm.eventCount shouldBe 2L
            festivalOf(opening) shouldBe ctm.id
            festivalOf(lowerCase) shouldBe ctm.id
            festivalOf(before) shouldBe null
            festivalOf(inWord) shouldBe null
            festivalOf(unrelated) shouldBe null
            festivalOf(manual) shouldBe other.id
        }
    }

    @Test
    fun `an event created or retitled by hand after the festival is linked by the save, and a festival set by hand stays`() {
        val venue = createVenue("Hand Match Venue")
        val ctm = createFestival("Hand Festival 2027", listOf("CTM"))
        val other = createFestival("Other Hand Festival")
        val created = createEvent(venue, "manual:hand:created", "CTM 2027: Modeselektor", firstDay.plusDays(2))
        val chosen = createEvent(venue, "manual:hand:chosen", "CTM Afterparty", firstDay, festivalId = other.id)
        val retitled = createEvent(venue, "manual:hand:retitled", "Klubnacht", firstDay.plusDays(3))
        festivalOf(retitled) shouldBe null

        webTestClient
            .put()
            .uri("/api/admin/events/$retitled")
            .bodyValue(
                EventRequestFixtures
                    .create(venueId = venue.id, sourceId = "manual:hand:retitled", eventDate = firstDay.plusDays(3), title = "CTM Klubnacht")
            ).exchange()
            .expectStatus()
            .isOk

        assertSoftly {
            festivalOf(created) shouldBe ctm.id
            festivalOf(retitled) shouldBe ctm.id
            festivalOf(chosen) shouldBe other.id
        }
    }

    @Test
    fun `an import links only its own source's events, and an event over several days counts from its end`(): Unit =
        runBlocking {
            val venue = createVenue("Import Match Venue")
            createFestival("Import Festival 2027", listOf("Processing", "CTM"))
            val sourceId =
                databaseClient
                    .sql(
                        "INSERT INTO events.event_source (venue_id, name, slug, url, source_type) " +
                            "VALUES (:venueId, 'Match Source', 'match-source', 'https://source.example/', 'CASSIOPEIA') RETURNING id"
                    ).bind("venueId", venue.id)
                    .map { row -> row.get("id", Long::class.javaObjectType)!! }
                    .awaitSingle()
            val ours = createEvent(venue, "test:i-ours", "CTM Club Night", firstDay.minusDays(2))
            val theirs = createEvent(venue, "test:i-theirs", "CTM Club Night", firstDay.plusDays(1))
            databaseClient
                .sql("UPDATE events.event SET event_source_id = :sourceId, end_date = :endDate WHERE id = :id")
                .bind("sourceId", sourceId)
                .bind("endDate", firstDay)
                .bind("id", ours)
                .await()
            // Each admin save linked its event; clear both, so the import is what links.
            databaseClient
                .sql("UPDATE events.event SET festival_id = NULL WHERE id IN (:ids)")
                .bind("ids", listOf(ours, theirs))
                .await()

            linker.linkSource(sourceId) shouldBe 1L
            assertSoftly {
                festivalIdOf(ours) shouldNotBe null
                festivalIdOf(theirs) shouldBe null
            }
        }

    @Test
    fun `an event whose title names the work links by the festival its importer read off the page`(): Unit =
        runBlocking {
            val venue = createVenue("Hint Match Venue")
            val maerz = createFestival("MaerzMusik 2027", listOf("MaerzMusik"))
            val hinted = createEvent(venue, "test:h-hinted", "11000 Saiten", firstDay.plusDays(1))
            val otherHint = createEvent(venue, "test:h-other", "Archives of Feelings", firstDay.plusDays(1))
            val bare = createEvent(venue, "test:h-bare", "2020", firstDay.plusDays(1))
            databaseClient
                .sql("UPDATE events.event SET festival_hint = :hint WHERE id = :id")
                .bind("hint", "MaerzMusik")
                .bind("id", hinted)
                .await()
            databaseClient
                .sql("UPDATE events.event SET festival_hint = :hint WHERE id = :id")
                .bind("hint", "Theatertreffen")
                .bind("id", otherHint)
                .await()

            // No count: linkAll also links what other tests in this database left unlinked.
            linker.linkAll()
            assertSoftly {
                festivalIdOf(hinted) shouldBe maerz.id
                festivalIdOf(otherHint) shouldBe null
                festivalIdOf(bare) shouldBe null
            }
        }

    @Test
    fun `a term with a regex character, or more than ten terms, is a 400 that says why`() {
        for ((terms, reason) in listOf(
            listOf("CTM.*") to "may hold only letters",
            (1..11).map { "Term$it" } to "At most 10 match terms"
        )) {
            webTestClient
                .post()
                .uri("/api/admin/festivals")
                .bodyValue(festivalRequest("Refused ${terms.size}", terms))
                .exchange()
                .expectStatus()
                .isBadRequest
                .expectBody()
                .jsonPath("$.detail")
                .value<String> { it shouldContain reason }
        }
    }
}
