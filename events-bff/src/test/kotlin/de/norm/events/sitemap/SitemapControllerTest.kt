package de.norm.events.sitemap

import de.norm.events.BaseControllerTest
import de.norm.events.common.BERLIN
import kotlinx.coroutines.runBlocking
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.core.io.buffer.DataBuffer
import org.springframework.core.io.buffer.DataBufferUtils
import org.springframework.http.CacheControl
import org.springframework.http.MediaType
import org.springframework.r2dbc.core.await
import java.time.Duration
import java.time.LocalDate

class SitemapControllerTest : BaseControllerTest() {
    private val today = LocalDate.now(BERLIN)

    private fun sitemap(kind: String): String =
        webTestClient
            .get()
            .uri("/sitemaps/$kind.xml")
            .exchange()
            .expectStatus()
            .isOk
            .expectHeader()
            .contentTypeCompatibleWith(MediaType.APPLICATION_XML)
            .expectHeader()
            .cacheControl(CacheControl.maxAge(Duration.ofHours(1)).cachePublic())
            .expectBody(String::class.java)
            .returnResult()
            .responseBody!!

    /** Every part of the events sitemap, in index order, as one list of page paths. */
    private fun eventLocs(): List<String> = EventsSitemapPart.ALL.flatMap { locs(sitemap("events-${it.path}")) }

    private fun partOf(date: LocalDate) = "events-${EventsSitemapPart.Month(date.monthValue).path}"

    /** The page paths a sitemap lists, in order, without the origin. */
    private fun locs(xml: String): List<String> = Regex("<loc>https://event-junkie\\.de(/[^<]*)</loc>").findAll(xml).map { it.groupValues[1] }.toList()

    @Test
    fun `lists an event until it is over, in both locales, and drops it after`(): Unit =
        runBlocking {
            val venueId = insertVenue("Lido", "lido")
            insertEvent(venueId, "Tonight", "tonight", today)
            insertEvent(venueId, "Running", "running", today.minusDays(3), endDate = today.plusDays(1))
            insertEvent(venueId, "Gone", "gone", today.minusDays(1))

            assertThat(eventLocs()).containsExactlyInAnyOrder(
                "/en/events/running",
                "/de/events/running",
                "/en/events/tonight",
                "/de/events/tonight"
            )
        }

    @Test
    fun `stamps each event url with when its content changed, and a venue url with nothing`(): Unit =
        runBlocking {
            val venueId = insertVenue("Lido", "lido")
            insertEvent(venueId, "Changed", "changed", today.plusDays(1))
            insertEvent(venueId, "Unstamped", "unstamped", today.plusDays(2))
            databaseClient
                .sql("UPDATE events.event SET content_changed_at = TIMESTAMPTZ '2026-10-06 22:31:40.123456+02' WHERE slug = 'changed'")
                .await()

            val xml = EventsSitemapPart.ALL.joinToString("") { sitemap("events-${it.path}") }

            val urls = xml.split("</url>").filter { "<loc>" in it }
            assertThat(urls).hasSize(4)
            assertThat(urls.filter { "/events/changed<" in it }).allSatisfy {
                assertThat(it).containsPattern("</loc>\\s*<lastmod>2026-10-06T20:31:40Z</lastmod>")
            }
            assertThat(urls.filter { "/events/unstamped<" in it }).noneMatch { "<lastmod>" in it }
            assertThat(sitemap("venues")).doesNotContain("<lastmod>")
        }

    @Test
    fun `gives every url the full hreflang set, x-default included, so the annotation is two-way`(): Unit =
        runBlocking {
            insertVenue("Lido", "lido")

            val xml = sitemap("venues")

            val german = xml.substringAfter("<loc>https://event-junkie.de/de/venues/lido</loc>").substringBefore("</url>")
            assertThat(german)
                .contains("""<xhtml:link href="https://event-junkie.de/en/venues/lido" hreflang="en" rel="alternate"/>""")
                .contains("""<xhtml:link href="https://event-junkie.de/de/venues/lido" hreflang="de" rel="alternate"/>""")
                .contains("""<xhtml:link href="https://event-junkie.de/en/venues/lido" hreflang="x-default" rel="alternate"/>""")
            assertThat(xml).startsWith("""<?xml version="1.0" encoding="UTF-8"?>""")
        }

    @Test
    fun `puts each event in the part of the month it ends in`(): Unit =
        runBlocking {
            val venueId = insertVenue("Lido", "lido")
            val nextMonth = today.plusMonths(1).withDayOfMonth(1)
            insertEvent(venueId, "Now", "now", today)
            insertEvent(venueId, "Soon", "soon", nextMonth)
            insertEvent(venueId, "Across", "across", today, endDate = nextMonth.plusDays(1))
            insertEvent(venueId, "Far", "far", today.plusMonths(13).withDayOfMonth(1))

            assertThat(locs(sitemap(partOf(today)))).containsExactly("/en/events/now", "/de/events/now")
            assertThat(locs(sitemap(partOf(nextMonth))))
                .containsExactly("/en/events/across", "/de/events/across", "/en/events/soon", "/de/events/soon")
            assertThat(locs(sitemap("events-later"))).containsExactly("/en/events/far", "/de/events/far")
        }

    @Test
    fun `an events part with no events is a valid empty sitemap`(): Unit =
        runBlocking {
            insertEvent(insertVenue("Lido", "lido"), "Now", "now", today)

            val xml = sitemap(partOf(today.plusMonths(6)))

            assertThat(locs(xml)).isEmpty()
            assertThat(xml).contains("<urlset").contains("</urlset>")
        }

    @Test
    fun `lists every venue, with or without events`(): Unit =
        runBlocking {
            insertVenue("Lido", "lido")
            insertVenue("Astra", "astra")

            assertThat(locs(sitemap("venues"))).containsExactly(
                "/en/venues/astra",
                "/de/venues/astra",
                "/en/venues/lido",
                "/de/venues/lido"
            )
        }

    @Test
    fun `lists an artist or promoter only while they have an event that is not over`(): Unit =
        runBlocking {
            val venueId = insertVenue("Lido", "lido")
            val upcoming = insertEvent(venueId, "Soon", "soon", today.plusDays(5))
            val past = insertEvent(venueId, "Gone", "gone", today.minusDays(5))
            linkArtist(upcoming, insertArtist("Active Act", "active-act"))
            linkArtist(past, insertArtist("Former Act", "former-act"))
            insertArtist("Idle Act", "idle-act")
            linkPromoter(upcoming, insertPromoter("Active Promoter", "active-promoter"))
            linkPromoter(past, insertPromoter("Former Promoter", "former-promoter"))

            assertThat(locs(sitemap("artists"))).containsExactly("/en/artists/active-act", "/de/artists/active-act")
            assertThat(locs(sitemap("promoters")))
                .containsExactly("/en/promoters/active-promoter", "/de/promoters/active-promoter")
        }

    @Test
    fun `an empty kind is a valid empty sitemap, not an error`(): Unit =
        runBlocking {
            val xml = sitemap("artists")

            assertThat(locs(xml)).isEmpty()
            assertThat(xml).contains("<urlset").contains("</urlset>")
        }

    /**
     * `testUnderDirectMemoryCap` runs this under production's 64 MiB direct-memory cap (`events-bff/build.gradle.kts`).
     * As one `String`, this sitemap needed about three times that, and the request hung (#7693). Every event is in
     * one part, next month's, so one part is at Google's 50,000-URL limit twice over.
     */
    @Test
    fun `streams an events sitemap of 50k events under the direct-memory cap`(): Unit =
        runBlocking {
            val venueId = insertVenue("Lido", "lido")
            val nextMonth = today.plusMonths(1).withDayOfMonth(1)
            databaseClient
                .sql(
                    "INSERT INTO events.event (venue_id, title, slug, event_date, source_id, event_type) " +
                        "SELECT :venueId, 'Night ' || n, 'night-' || n, CAST(:month AS date) + n % 28, 'test:night-' || n, 'CONCERT' " +
                        "FROM generate_series(1, $LARGE) n"
                ).bind("venueId", venueId)
                .bind("month", nextMonth)
                .await()

            var urls = 0
            var tail = ""
            webTestClient
                .get()
                .uri("/sitemaps/${partOf(nextMonth)}.xml")
                .exchange()
                .expectStatus()
                .isOk
                .returnResult(DataBuffer::class.java)
                .responseBody
                .doOnNext { buffer ->
                    val text = tail + buffer.toString(Charsets.UTF_8)
                    DataBufferUtils.release(buffer)
                    val ends = Regex(URL_END).findAll(text).toList()
                    urls += ends.size
                    // Too short to hold a whole end tag, so one cut by the chunk boundary is counted once, with the next chunk.
                    tail =
                        text.substring(
                            maxOf(
                                ends
                                    .lastOrNull()
                                    ?.range
                                    ?.last
                                    ?.plus(1) ?: 0,
                                text.length - URL_END.length + 1
                            )
                        )
                }.blockLast()

            assertThat(urls).isEqualTo(2 * LARGE)
        }

    @Test
    fun `answers 404 for a kind that has no detail pages, the unsplit events sitemap and a part that does not exist`() {
        for (path in listOf("genres", "events", "events-13", "events-1", "events-00")) {
            webTestClient
                .get()
                .uri("/sitemaps/$path.xml")
                .exchange()
                .expectStatus()
                .isNotFound
        }
    }

    private companion object {
        const val LARGE = 50_000
        const val URL_END = "</url>"
    }
}
