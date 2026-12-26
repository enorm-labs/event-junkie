package de.norm.events.event

import de.norm.events.BaseControllerTest
import de.norm.events.common.BERLIN
import kotlinx.coroutines.reactive.awaitSingle
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import java.time.LocalDate

/** `GET /events/regulars`: the acts a promoter keeps booking, and the promoters an act keeps playing for (#7373). */
class EventRegularsTest : BaseControllerTest() {
    private val today: LocalDate = LocalDate.now(BERLIN)

    private var night = 0

    /** The first of this month: a night's [month] is counted from it, so two nights fall in the months a test names. */
    private val thisMonth: LocalDate = today.withDayOfMonth(1)

    /** A night at [venue] presented by [promoter] with [artists] on the bill, on [day] of the [month]th month from now. */
    private suspend fun night(
        venue: Long,
        promoter: Long,
        vararg artists: Long,
        month: Long = 1,
        day: Int = 1
    ): Long {
        night++
        val event = insertEvent(venue, "Night $night", "night-$night", thisMonth.plusMonths(month).withDayOfMonth(day))
        linkPromoter(event, promoter)
        artists.forEach { linkArtist(event, it) }
        return event
    }

    private suspend fun setKind(
        promoter: Long,
        kind: String
    ) {
        databaseClient
            .sql("UPDATE events.promoter SET kind = :kind WHERE id = :id")
            .bind("kind", kind)
            .bind("id", promoter)
            .fetch()
            .rowsUpdated()
            .awaitSingle()
    }

    private fun expectRegulars(
        query: String,
        slugs: List<String>
    ) = webTestClient
        .get()
        .uri("/events/regulars?$query")
        .exchange()
        .expectStatus()
        .isOk
        .expectBody()
        .jsonPath("$[*].slug")
        .isEqualTo(slugs)

    @Test
    fun `lists an act with nights in two months both ways, past nights included, and leaves out a single guest spot`(): Unit =
        runBlocking {
            val lido = insertVenue("Lido", "lido")
            val puschen = insertPromoter("Puschen", "puschen")
            val resident = insertArtist("Resident", "resident")
            val guest = insertArtist("Guest", "guest")
            night(lido, puschen, resident, guest, month = -2)
            night(lido, puschen, resident, month = 1)

            webTestClient
                .get()
                .uri("/events/regulars?promoter=puschen")
                .exchange()
                .expectStatus()
                .isOk
                .expectBody()
                .jsonPath("$[*].slug")
                .isEqualTo(listOf("resident"))
                .jsonPath("$[0].name")
                .isEqualTo("Resident")
                .jsonPath("$[0].monthCount")
                .isEqualTo(2)
            expectRegulars("artist=resident", listOf("puschen"))
            expectRegulars("artist=guest", emptyList())
        }

    @Test
    fun `counts a run of dates in one month once`(): Unit =
        runBlocking {
            val lido = insertVenue("Lido", "lido")
            val puschen = insertPromoter("Puschen", "puschen")
            val act = insertArtist("Act", "act")
            night(lido, puschen, act, month = 1, day = 1)
            night(lido, puschen, act, month = 1, day = 2)
            night(lido, puschen, act, month = 1, day = 28)

            expectRegulars("promoter=puschen", emptyList())
        }

    @Test
    fun `orders by months, then by the latest shared night, then by name`(): Unit =
        runBlocking {
            val lido = insertVenue("Lido", "lido")
            val puschen = insertPromoter("Puschen", "puschen")
            val three = insertArtist("Three Nights", "three")
            // First by name, last by date: its latest night with the promoter is the oldest.
            val aaron = insertArtist("Aaron", "aaron")
            val beta = insertArtist("Beta", "beta")
            val alpha = insertArtist("Alpha", "alpha")
            repeat(3) { night(lido, puschen, three, month = -1L - it) }
            night(lido, puschen, aaron, month = -4)
            night(lido, puschen, aaron, month = 1)
            night(lido, puschen, beta, alpha, month = 3)
            night(lido, puschen, beta, alpha, month = 2)

            expectRegulars("promoter=puschen", listOf("three", "alpha", "beta", "aaron"))
        }

    @Test
    fun `never pairs a promoter credited as an act, a venue, a media partner or a sponsor, and keeps one with no kind`(): Unit =
        runBlocking {
            val lido = insertVenue("Lido", "lido")
            val act = insertArtist("Act", "act")
            listOf("artist", "venue", "media", "sponsor", "collective").forEach { kind ->
                val promoter = insertPromoter("Kind $kind", "kind-$kind")
                setKind(promoter, kind)
                repeat(2) { night(lido, promoter, act, month = it + 1L) }
            }
            val unreviewed = insertPromoter("Unreviewed", "unreviewed")
            repeat(2) { night(lido, unreviewed, act, month = it + 1L) }

            expectRegulars("artist=act", listOf("kind-collective", "unreviewed"))
            expectRegulars("promoter=kind-venue", emptyList())
        }

    @Test
    fun `does not count a cancelled night`(): Unit =
        runBlocking {
            val lido = insertVenue("Lido", "lido")
            val puschen = insertPromoter("Puschen", "puschen")
            val act = insertArtist("Act", "act")
            night(lido, puschen, act, month = 1)
            val cancelled = night(lido, puschen, act, month = 2)
            databaseClient
                .sql("UPDATE events.event SET status = 'CANCELLED' WHERE id = :id")
                .bind("id", cancelled)
                .fetch()
                .rowsUpdated()
                .awaitSingle()

            expectRegulars("promoter=puschen", emptyList())
        }

    @Test
    fun `stops at eight acts for a promoter and five promoters for an act`(): Unit =
        runBlocking {
            val lido = insertVenue("Lido", "lido")
            val puschen = insertPromoter("Puschen", "puschen")
            val acts = (1..9).map { insertArtist("Act $it", "act-$it") }.toLongArray()
            repeat(2) { night(lido, puschen, *acts, month = it + 1L) }
            repeat(6) {
                val other = insertPromoter("Promoter $it", "promoter-$it")
                repeat(2) { month -> night(lido, other, acts[0], month = month + 1L) }
            }

            expectRegulars("promoter=puschen", (1..8).map { "act-$it" })
            webTestClient
                .get()
                .uri("/events/regulars?artist=act-1")
                .exchange()
                .expectStatus()
                .isOk
                .expectBody()
                .jsonPath("$.length()")
                .isEqualTo(5)
        }

    @Test
    fun `is an empty list for an unknown slug`() {
        expectRegulars("promoter=nobody", emptyList())
    }

    @Test
    fun `lists an act with nights at a venue in two months both ways, and leaves out a single visit`(): Unit =
        runBlocking {
            val minimal = insertVenue("Minimal Bar", "minimal-bar")
            val puschen = insertPromoter("Puschen", "puschen")
            val resident = insertArtist("Resident", "resident")
            val guest = insertArtist("Guest", "guest")
            night(minimal, puschen, resident, guest, month = -3)
            night(minimal, puschen, resident, month = 2)

            expectRegulars("venue=minimal-bar", listOf("resident"))
            expectRegulars("artist=resident&with=venue", listOf("minimal-bar"))
            expectRegulars("artist=guest&with=venue", emptyList())
        }

    @Test
    fun `keeps answering promoters for an artist, with or without with=promoter`(): Unit =
        runBlocking {
            val lido = insertVenue("Lido", "lido")
            val puschen = insertPromoter("Puschen", "puschen")
            val act = insertArtist("Act", "act")
            repeat(2) { night(lido, puschen, act, month = it + 1L) }

            expectRegulars("artist=act", listOf("puschen"))
            expectRegulars("artist=act&with=promoter", listOf("puschen"))
            expectRegulars("artist=act&with=venue", listOf("lido"))
        }

    @Test
    fun `does not count a relocated night for the venue it left, but does for its promoter`(): Unit =
        runBlocking {
            val lido = insertVenue("Lido", "lido")
            val puschen = insertPromoter("Puschen", "puschen")
            val act = insertArtist("Act", "act")
            night(lido, puschen, act, month = 1)
            val moved = night(lido, puschen, act, month = 2)
            databaseClient
                .sql("UPDATE events.event SET status = 'RELOCATED' WHERE id = :id")
                .bind("id", moved)
                .fetch()
                .rowsUpdated()
                .awaitSingle()

            expectRegulars("venue=lido", emptyList())
            expectRegulars("promoter=puschen", listOf("act"))
        }

    @Test
    fun `stops at eight acts for a venue and five venues for an act, most months first`(): Unit =
        runBlocking {
            val puschen = insertPromoter("Puschen", "puschen")
            val lido = insertVenue("Lido", "lido")
            val acts = (1..9).map { insertArtist("Act $it", "act-$it") }.toLongArray()
            repeat(2) { night(lido, puschen, *acts, month = it + 1L) }
            // A third month puts act-9 first, ahead of the names that sort before it.
            night(lido, puschen, acts[8], month = 3)
            repeat(6) {
                val venue = insertVenue("Venue $it", "venue-$it")
                repeat(2) { month -> night(venue, puschen, acts[0], month = month + 1L) }
            }

            expectRegulars("venue=lido", listOf("act-9") + (1..7).map { "act-$it" })
            webTestClient
                .get()
                .uri("/events/regulars?artist=act-1&with=venue")
                .exchange()
                .expectStatus()
                .isOk
                .expectBody()
                .jsonPath("$.length()")
                .isEqualTo(5)
        }

    @Test
    fun `answers 400 to more or fewer than one subject, to a misplaced or unknown with, and to an unknown parameter`() {
        listOf(
            "promoter=a&artist=b",
            "venue=a&promoter=b",
            "",
            "promoter=",
            "with=venue",
            "venue=a&with=venue",
            "promoter=a&with=promoter",
            "artist=a&with=label",
            "promoter=a&genre=b"
        ).forEach { query ->
            webTestClient
                .get()
                .uri("/events/regulars?$query")
                .exchange()
                .expectStatus()
                .isBadRequest
        }
    }
}
