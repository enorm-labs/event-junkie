package de.norm.events.scraper.zurklappe

import de.norm.events.common.ArtistLinkKind
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.scraper.fixtureDocument
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.maps.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import tools.jackson.databind.json.JsonMapper
import java.time.Instant
import java.time.LocalDate

/** Unit tests for [ZurKlappeEventPageScraper], against the saved page of New Year's Eve 2026. */
class ZurKlappeEventPageScraperTest {
    private val scraper = ZurKlappeEventPageScraper()
    private val pageUrl = "https://zurklappe.org/events/golden-groove-nye-edition-2026-12-31"

    private fun night(vararg artists: ScrapedArtist) =
        ScrapedEvent(
            title = "Golden Groove",
            eventType = "PARTY",
            eventDate = LocalDate.of(2026, 12, 31),
            sourceUrl = pageUrl,
            sourceId = "zur_klappe:golden-groove-nye-edition-2026-12-31",
            artists = artists.toList()
        )

    private fun billed(vararg names: String) = night(*names.map { ScrapedArtist(name = it) }.toTypedArray())

    private fun enrichFromFixture(event: ScrapedEvent) =
        scraper.enrich(event, fixtureDocument("zurklappe/zurklappe-event-nye-2026.html", pageUrl)).shouldNotBeNull()

    private fun enrichFromPayload(
        event: ScrapedEvent,
        payload: String
    ): ScrapedEvent? {
        val chunk = JsonMapper.builder().build().writeValueAsString(payload)
        return scraper.enrich(event, Jsoup.parse("<html><body><script>self.__next_f.push([1,$chunk])</script></body></html>", pageUrl))
    }

    @Test
    fun `each act of a b2b slot gets its own link, and an act without one gets none`() {
        val event = enrichFromFixture(billed("Nadine", "unDs b2b FRÆDO", "David Silver b2b Marc Brauner", "Bretter Max", "Luca Garcia"))

        // The page also links David Silver's Resident Advisor profile, but on the slot, which does not say whose it is.
        event.artists.map { it.name to it.links } shouldContainExactly
            listOf(
                "Nadine" to mapOf(ArtistLinkKind.SOUNDCLOUD to "https://soundcloud.com/nadine_hennig"),
                "unDs" to mapOf(ArtistLinkKind.SOUNDCLOUD to "https://soundcloud.com/fflop"),
                "FRÆDO" to emptyMap(),
                "David Silver" to mapOf(ArtistLinkKind.SOUNDCLOUD to "https://soundcloud.com/silver88"),
                "Marc Brauner" to mapOf(ArtistLinkKind.SOUNDCLOUD to "https://soundcloud.com/marcbrauner"),
                "Bretter Max" to mapOf(ArtistLinkKind.SOUNDCLOUD to "https://soundcloud.com/bretter-max"),
                "Luca Garcia" to emptyMap()
            )
    }

    @Test
    fun `a split slot keeps its set times and its b2b mark`() {
        val start = Instant.parse("2027-01-01T03:30:00Z")
        val end = Instant.parse("2027-01-01T06:30:00Z")

        val artists = enrichFromFixture(night(ScrapedArtist(name = "David Silver b2b Marc Brauner", setStart = start, setEnd = end))).artists

        artists.map { listOf(it.name, it.setStart, it.setEnd, it.b2bWithPrevious) } shouldContainExactly
            listOf(listOf("David Silver", start, end, false), listOf("Marc Brauner", start, end, true))
    }

    @Test
    fun `the links of a slot with one act are that act's`() {
        val event =
            enrichFromPayload(
                billed("Anna Muster"),
                """{"djs":[{"name":"ANNA MUSTER","acts":[{"name":"ANNA MUSTER","soundcloudUrl":"${'$'}undefined",
                "spotifyUrl":"https://open.spotify.com/artist/4tZwfgrHOc3mvqYlEYSvVi?si=1"}],
                "links":[{"kind":"Resident Advisor","url":"https://ra.co/dj/annamuster"}]}]}"""
            ).shouldNotBeNull()

        event.artists.single().links shouldBe
            mapOf(
                ArtistLinkKind.SPOTIFY to "https://open.spotify.com/artist/4tZwfgrHOc3mvqYlEYSvVi",
                ArtistLinkKind.RESIDENT_ADVISOR to "https://ra.co/dj/annamuster"
            )
    }

    @Test
    fun `an act the night does not bill adds nothing`() {
        val artist = enrichFromFixture(billed("Somebody Else")).artists.single()

        artist.name shouldBe "Somebody Else"
        artist.links.shouldBeEmpty()
    }

    @Test
    fun `a page without a line-up gives null`() {
        enrichFromPayload(billed("Anna Muster"), """{"events":[]}""").shouldBeNull()
    }
}
