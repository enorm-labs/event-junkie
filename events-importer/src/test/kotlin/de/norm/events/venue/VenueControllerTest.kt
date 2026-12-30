package de.norm.events.venue

import de.norm.events.BaseControllerTest
import de.norm.events.common.PageResponse
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.ints.shouldBeGreaterThanOrEqual
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.r2dbc.core.await
import org.springframework.test.web.reactive.server.expectBody
import java.time.Instant
import java.time.LocalDate

class VenueControllerTest : BaseControllerTest() {
    private fun deleteVenue(id: Long) {
        webTestClient
            .delete()
            .uri("/api/admin/venues/$id")
            .exchange()
            .expectStatus()
            .isNoContent
    }

    @Test
    fun `POST, GET, PUT, DELETE venue lifecycle`() {
        val created = createVenue()

        created.name shouldBe "Astra Kulturhaus"
        created.slug shouldBe "astra-kulturhaus"

        val id = created.id

        webTestClient
            .get()
            .uri("/api/admin/venues/$id")
            .exchange()
            .expectStatus()
            .isOk
            .expectBody<VenueResponse>()
            .consumeWith { result ->
                val venue = result.responseBody!!
                venue.name shouldBe "Astra Kulturhaus"
                // District round-trips through create → persist → read.
                venue.district shouldBe "friedrichshain"
                // Description round-trips through create → persist → read.
                venue.description shouldBe "A large concert hall on the RAW-Gelände in Friedrichshain."
                venue.venueTypes shouldBe listOf("live-venue", "club")
                venue.capacity shouldBe 1500
                venue.programmeFamilies shouldBe emptyList()
            }

        webTestClient
            .put()
            .uri("/api/admin/venues/$id")
            .bodyValue(VenueRequestFixtures.astra(name = "Astra Berlin"))
            .exchange()
            .expectStatus()
            .isOk
            .expectBody<VenueResponse>()
            .consumeWith { result ->
                val venue = result.responseBody!!
                venue.name shouldBe "Astra Berlin"
                venue.slug shouldBe "astra-berlin"
            }

        deleteVenue(id)

        webTestClient
            .get()
            .uri("/api/admin/venues/$id")
            .exchange()
            .expectStatus()
            .isNotFound
    }

    @Test
    fun `GET venue by non-existent ID returns 404`() {
        webTestClient
            .get()
            .uri("/api/admin/venues/99999")
            .exchange()
            .expectStatus()
            .isNotFound
    }

    @Test
    fun `GET venue by non-numeric ID returns 400, not 500`() {
        // Passing a slug where the API takes a numeric id is a client error. WebFlux raises a
        // ServerWebInputException carrying 400, but its cause chain ends in a NumberFormatException;
        // before GlobalExceptionHandler.handleInvalidInput existed, the cause-chain fallback let the
        // IllegalArgumentException handler answer 500 with the raw converter message instead.
        webTestClient
            .get()
            .uri("/api/admin/venues/bar-jeder-vernunft")
            .exchange()
            .expectStatus()
            .isBadRequest
            .expectBody()
            .jsonPath("$.detail")
            .isEqualTo("Invalid value 'bar-jeder-vernunft': expected a valid Long.")
    }

    @Test
    fun `DELETE venue by non-numeric ID returns 400, not 500`() {
        // The handler is global, so every /{id} endpoint and verb is covered by the same fix.
        webTestClient
            .delete()
            .uri("/api/admin/venues/bar-jeder-vernunft")
            .exchange()
            .expectStatus()
            .isBadRequest
    }

    @Test
    fun `GET all venues returns list`() {
        val created = createVenue("Cassiopeia")

        val venues =
            webTestClient
                .get()
                .uri("/api/admin/venues")
                .exchange()
                .expectStatus()
                .isOk
                .expectBody<PageResponse<VenueResponse>>()
                .returnResult()
                .responseBody!!

        // `.content`, never `.size`: on the envelope that field is the *page* size, so an assertion
        // written against it passes whatever the listing returned (#810).
        venues.content.size shouldBeGreaterThanOrEqual 1
        venues.content.map { it.id } shouldContain created.id
        // Everything created here fits on one page, so the total must equal what came back.
        venues.totalElements shouldBe venues.content.size.toLong()
    }

    @Test
    fun `reports the whole table when a page holds only part of it`() {
        // #810: a client that reads once must be able to tell 3 rows from 3-of-5.
        repeat(5) { createVenue("Truncation Venue $it") }

        val page =
            webTestClient
                .get()
                .uri("/api/admin/venues?size=3&sort=name,asc")
                .exchange()
                .expectStatus()
                .isOk
                .expectBody<PageResponse<VenueResponse>>()
                .returnResult()
                .responseBody!!

        page.content shouldHaveSize 3
        page.totalElements shouldBe 5L
        page.totalPages shouldBe 2
        page.page shouldBe 0
        page.size shouldBe 3
    }

    @Test
    fun `clamps an oversized page size, and the total still reports the whole table`() {
        // The wiring is what this covers: WebFluxConfiguration constructs the resolver by hand, so
        // the cap reaches a request only if it is passed in. Spring's servlet-only
        // `spring.data.web.pageable.max-page-size` cannot do it here.
        createVenue("Cap Venue")

        val page =
            webTestClient
                .get()
                .uri("/api/admin/venues?size=5000")
                .exchange()
                .expectStatus()
                .isOk
                .expectBody<PageResponse<VenueResponse>>()
                .returnResult()
                .responseBody!!

        page.size shouldBe 100
        page.totalElements shouldBe page.content.size.toLong()
    }

    @Test
    fun `POST venue with duplicate name returns 409 with descriptive message`() {
        createVenue(VenueRequestFixtures.astra())

        // Second venue with the same name should conflict on slug
        webTestClient
            .post()
            .uri("/api/admin/venues")
            .bodyValue(VenueRequestFixtures.astra())
            .exchange()
            .expectStatus()
            .isEqualTo(409)
            .expectBody()
            .jsonPath("$.detail")
            .isEqualTo("A venue with slug 'astra-kulturhaus' already exists (generated from name 'Astra Kulturhaus')")
    }

    @Test
    fun `PUT venue with name that collides with existing slug returns 409`() {
        val first = createVenue("Über Club")
        val second = createVenue("Unique Venue")

        // Renaming second venue to a name whose slug collides with the first
        webTestClient
            .put()
            .uri("/api/admin/venues/${second.id}")
            .bodyValue(VenueRequestFixtures.create(name = "Uber Club"))
            .exchange()
            .expectStatus()
            .isEqualTo(409)
            .expectBody()
            .jsonPath("$.detail")
            .isEqualTo("A venue with slug 'uber-club' already exists (generated from name 'Uber Club')")

        // Clean up
        deleteVenue(first.id)
        deleteVenue(second.id)
    }

    @Test
    fun `POST venue with blank name returns 400 with structured field errors`() {
        webTestClient
            .post()
            .uri("/api/admin/venues")
            .bodyValue(VenueRequestFixtures.create(name = ""))
            .exchange()
            .expectStatus()
            .isBadRequest
            .expectBody()
            .jsonPath("$.detail")
            .isEqualTo("Validation failed")
            .jsonPath("$.errors")
            .isArray
            .jsonPath("$.errors[?(@.field == 'name')]")
            .exists()
    }

    @Test
    fun `POST venue with an unknown venue type returns 400`() {
        webTestClient
            .post()
            .uri("/api/admin/venues")
            .header("Content-Type", "application/json")
            .bodyValue("""{"name": "Test Venue", "venueTypes": ["stadium"]}""")
            .exchange()
            .expectStatus()
            .isBadRequest
    }

    @Test
    fun `POST venue with a capacity of zero returns 400`() {
        webTestClient
            .post()
            .uri("/api/admin/venues")
            .bodyValue(VenueRequestFixtures.astra(capacity = 0))
            .exchange()
            .expectStatus()
            .isBadRequest
            .expectBody()
            .jsonPath("$.errors[?(@.field == 'capacity')]")
            .exists()
    }

    @Test
    fun `POST venue with a size class its capacity contradicts returns 400, and without a capacity stores it`() {
        webTestClient
            .post()
            .uri("/api/admin/venues")
            .bodyValue(VenueRequestFixtures.astra(sizeClass = SizeClass.SMALL))
            .exchange()
            .expectStatus()
            .isBadRequest
            .expectBody()
            .jsonPath("$.errors[?(@.field == 'sizeClass')]")
            .exists()

        createVenue(VenueRequestFixtures.astra(capacity = null, sizeClass = SizeClass.MEDIUM)).sizeClass shouldBe "medium"
    }

    @Test
    fun `the table refuses an unknown size class and one the capacity contradicts`(): Unit =
        runBlocking {
            val id = createVenue().id
            listOf(
                "UPDATE events.venue SET size_class = 'tiny', capacity = NULL WHERE id = $id" to "venue_size_class_valid",
                "UPDATE events.venue SET size_class = 'small' WHERE id = $id" to "venue_size_class_matches_capacity"
            ).forEach { (sql, constraint) ->
                shouldThrow<DataIntegrityViolationException> { databaseClient.sql(sql).await() }.message shouldContain constraint
            }
            databaseClient.sql("UPDATE events.venue SET size_class = 'large' WHERE id = $id").await()
        }

    @Test
    fun `stores a programme link and a review date, and refuses a link that is not http`() {
        val reviewed = Instant.parse("2026-10-06T18:00:00Z")
        val created =
            createVenue(VenueRequestFixtures.astra().copy(programmeUrl = "https://ra.co/clubs/185172", reviewedAt = reviewed))
        created.programmeUrl shouldBe "https://ra.co/clubs/185172"
        created.reviewedAt shouldBe reviewed

        webTestClient
            .post()
            .uri("/api/admin/venues")
            .bodyValue(VenueRequestFixtures.astra(name = "Other").copy(programmeUrl = "javascript:alert(1)"))
            .exchange()
            .expectStatus()
            .isBadRequest
            .expectBody()
            .jsonPath("$.errors[?(@.field == 'programmeUrl')]")
            .exists()
    }

    @Test
    fun `stores the Instagram and Facebook links, and a PUT without them clears both`() {
        val created =
            createVenue(
                VenueRequestFixtures.astra().copy(
                    instagramUrl = "https://www.instagram.com/astra_kulturhaus/",
                    facebookUrl = "https://www.facebook.com/astrakulturhaus/"
                )
            )
        created.instagramUrl shouldBe "https://www.instagram.com/astra_kulturhaus/"
        created.facebookUrl shouldBe "https://www.facebook.com/astrakulturhaus/"

        webTestClient
            .put()
            .uri("/api/admin/venues/${created.id}")
            .bodyValue(VenueRequestFixtures.astra())
            .exchange()
            .expectStatus()
            .isOk
            .expectBody()
            .jsonPath("$.instagramUrl")
            .doesNotExist()
            .jsonPath("$.facebookUrl")
            .doesNotExist()
    }

    @Test
    fun `refuses a social link on the wrong host, without https, or with no profile path`() {
        val refused =
            listOf(
                "instagramUrl" to VenueRequestFixtures.astra(name = "Swapped").copy(instagramUrl = "https://www.facebook.com/astra/"),
                "facebookUrl" to VenueRequestFixtures.astra(name = "Swapped").copy(facebookUrl = "https://www.instagram.com/astra/"),
                "instagramUrl" to VenueRequestFixtures.astra(name = "Plain").copy(instagramUrl = "http://www.instagram.com/astra/"),
                "instagramUrl" to VenueRequestFixtures.astra(name = "Bare").copy(instagramUrl = "https://www.instagram.com/"),
                "facebookUrl" to VenueRequestFixtures.astra(name = "Lookalike").copy(facebookUrl = "https://notfacebook.com/astra/"),
                "facebookUrl" to VenueRequestFixtures.astra(name = "Script").copy(facebookUrl = "javascript:alert(1)")
            )
        refused.forEach { (field, request) ->
            webTestClient
                .post()
                .uri("/api/admin/venues")
                .bodyValue(request)
                .exchange()
                .expectStatus()
                .isBadRequest
                .expectBody()
                .jsonPath("$.errors[?(@.field == '$field')]")
                .exists()
        }
        // A mobile or localised Facebook host is still Facebook.
        createVenue(VenueRequestFixtures.astra(name = "Mobile").copy(facebookUrl = "https://m.facebook.com/astrakulturhaus")).facebookUrl shouldBe
            "https://m.facebook.com/astrakulturhaus"
    }

    @Test
    fun `stores the last day of a closed venue, and a PUT without it reopens the venue`() {
        val created = createVenue(VenueRequestFixtures.astra().copy(closedOn = LocalDate.of(2026, 10, 31)))
        created.closedOn shouldBe LocalDate.of(2026, 10, 31)

        webTestClient
            .put()
            .uri("/api/admin/venues/${created.id}")
            .bodyValue(VenueRequestFixtures.astra())
            .exchange()
            .expectStatus()
            .isOk
            .expectBody()
            .jsonPath("$.closedOn")
            .doesNotExist()
    }

    @Test
    fun `PUT venue keeps the derived programme it does not carry`() {
        val created = createVenue()
        databaseClient
            .sql("UPDATE events.venue SET programme_families = '{rock,punk}', programme_event_types = '{CONCERT}' WHERE id = :id")
            .bind("id", created.id)
            .then()
            .block()

        webTestClient
            .put()
            .uri("/api/admin/venues/${created.id}")
            .bodyValue(VenueRequestFixtures.astra(venueTypes = listOf(VenueType.LIVE_VENUE)))
            .exchange()
            .expectStatus()
            .isOk
            .expectBody<VenueResponse>()
            .consumeWith { result ->
                val venue = result.responseBody!!
                venue.venueTypes shouldBe listOf("live-venue")
                venue.programmeFamilies shouldBe listOf("rock", "punk")
                venue.programmeEventTypes shouldBe listOf("CONCERT")
            }
    }

    @Test
    fun `POST venue with whitespace-only name returns 400`() {
        webTestClient
            .post()
            .uri("/api/admin/venues")
            .bodyValue(VenueRequestFixtures.create(name = "   "))
            .exchange()
            .expectStatus()
            .isBadRequest
    }

    @Test
    fun `PUT venue with blank name returns 400`() {
        val created = createVenue()

        webTestClient
            .put()
            .uri("/api/admin/venues/${created.id}")
            .bodyValue(VenueRequestFixtures.create(name = ""))
            .exchange()
            .expectStatus()
            .isBadRequest
    }
}
