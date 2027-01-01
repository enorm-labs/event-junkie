package de.norm.events.importing

import de.norm.events.BaseControllerTest
import de.norm.events.artist.ArtistDiscogsRepository
import de.norm.events.artist.ArtistEntity
import de.norm.events.artist.ArtistLinkStore
import de.norm.events.artist.ArtistRepository
import de.norm.events.artist.DiscogsMatch
import de.norm.events.artist.MusicBrainzMatch
import de.norm.events.common.ArtistLinkKind
import de.norm.events.common.ArtistLinkKind.INSTAGRAM
import de.norm.events.common.ArtistLinkKind.SOUNDCLOUD
import de.norm.events.event.EventEntity
import de.norm.events.event.EventRepository
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import java.time.Instant
import java.time.LocalDate

/** The links a venue prints beside an act, from the scrape to the artist row, against a real PostgreSQL (#5564). */
class ArtistLinkSyncIntegrationTest : BaseControllerTest() {
    @Autowired
    private lateinit var associationSyncService: AssociationSyncService

    @Autowired
    private lateinit var artistRepository: ArtistRepository

    @Autowired
    private lateinit var discogsRepository: ArtistDiscogsRepository

    @Autowired
    private lateinit var eventRepository: EventRepository

    @Autowired
    private lateinit var linkStore: ArtistLinkStore

    private val scraped = mapOf(INSTAGRAM to "https://www.instagram.com/anna.berg/", SOUNDCLOUD to "https://soundcloud.com/annaberg")
    private val read = Instant.parse("2026-12-01T12:00:00Z")

    private suspend fun artist(
        name: String = "Anna Berg",
        edit: (ArtistEntity) -> ArtistEntity = { it }
    ): Long {
        val row = ArtistEntity(name = name, slug = name.lowercase().replace(' ', '-'), musicbrainzMatch = MusicBrainzMatch.NONE.name)
        return requireNotNull(artistRepository.save(edit(row)).id)
    }

    private suspend fun import(vararg acts: ScrapedArtist) {
        val venueId = seedVenue("Test Venue", "test-venue-${System.nanoTime()}")
        val pairs =
            acts.mapIndexed { index, act ->
                val sourceId = "links:${System.nanoTime()}-$index"
                val date = LocalDate.of(2027, 3, 1)
                val event = EventEntity(venueId = venueId, title = "Night", slug = sourceId.replace(':', '-'), eventDate = date, sourceId = sourceId)
                eventRepository.save(event) to
                    ScrapedEvent(title = "Night", eventDate = date, sourceId = sourceId, sourceUrl = "https://example.com", artists = listOf(act))
            }
        associationSyncService.resolveAndSyncAssociations(pairs.map { it.first }, pairs.map { it.second })
    }

    private suspend fun row(id: Long) = requireNotNull(artistRepository.findById(id))

    private suspend fun assertNoLinks(id: Long) {
        row(id).instagramUrl.shouldBeNull()
        row(id).soundcloudUrl.shouldBeNull()
    }

    @Test
    fun `fills the empty columns of a looked-up act`() {
        runBlocking {
            val id = artist()

            import(ScrapedArtist("Anna Berg", links = scraped))

            row(id).instagramUrl shouldBe scraped[INSTAGRAM]
            row(id).soundcloudUrl shouldBe scraped[SOUNDCLOUD]
        }
    }

    @Test
    fun `keeps a stored link in its own spelling and fills the other column`() {
        runBlocking {
            val id = artist { it.copy(instagramUrl = "https://instagram.com/Anna.Berg") }

            import(ScrapedArtist("Anna Berg", links = scraped))

            row(id).instagramUrl shouldBe "https://instagram.com/Anna.Berg"
            row(id).soundcloudUrl shouldBe scraped[SOUNDCLOUD]
        }
    }

    @Test
    fun `a stored profile that differs marks a namesake, so the act takes no link at all`() {
        runBlocking {
            val id = artist { it.copy(instagramUrl = "https://www.instagram.com/another.anna/") }

            import(ScrapedArtist("Anna Berg", links = scraped))

            row(id).instagramUrl shouldBe "https://www.instagram.com/another.anna/"
            row(id).soundcloudUrl.shouldBeNull()
        }
    }

    @Test
    fun `a single-word, an ambiguous or a not yet looked-up name takes no link`() {
        runBlocking {
            val single = artist("Mattik")
            val ambiguous = artist("Bea Kurz") { it.copy(musicbrainzMatch = MusicBrainzMatch.AMBIGUOUS.name) }
            val onDiscogs = artist("Cleo Lang") { it.copy(discogsMatch = DiscogsMatch.AMBIGUOUS.name) }
            val unchecked = artist("Dora Wald") { it.copy(musicbrainzMatch = MusicBrainzMatch.UNCHECKED.name) }
            val unread = artist("Eva Stein") { it.exact(enriched = null) }

            listOf("Mattik", "Bea Kurz", "Cleo Lang", "Dora Wald", "Eva Stein").forEach { import(ScrapedArtist(it, links = scraped)) }

            listOf(single, ambiguous, onDiscogs, unchecked, unread).forEach { assertNoLinks(it) }
        }
    }

    @Test
    fun `an exact match whose MusicBrainz links were read takes the links`() {
        runBlocking {
            val id = artist { it.exact(enriched = read.plusSeconds(60)) }

            import(ScrapedArtist("Anna Berg", links = scraped))

            row(id).soundcloudUrl shouldBe scraped[SOUNDCLOUD]
        }
    }

    @Test
    fun `two events that give one act different profiles fill nothing`() {
        runBlocking {
            val id = artist()

            import(
                ScrapedArtist("Anna Berg", links = scraped),
                ScrapedArtist("Anna Berg", links = mapOf(INSTAGRAM to "https://www.instagram.com/another.anna/"))
            )

            assertNoLinks(id)
        }
    }

    @Test
    fun `a billing that holds two acts gives its links to neither`() {
        runBlocking {
            val anna = artist()
            val bea = artist("Bea Kurz")

            import(ScrapedArtist("Anna Berg b2b Bea Kurz", links = scraped))

            listOf(anna, bea).forEach { assertNoLinks(it) }
        }
    }

    @Test
    fun `a link an operator removed stays removed until an edit sets it`() {
        runBlocking {
            val id = artist()
            import(ScrapedArtist("Anna Berg", links = scraped))

            patch(id, """{"instagramUrl":null}""")
            import(ScrapedArtist("Anna Berg", links = scraped))
            row(id).instagramUrl.shouldBeNull()
            row(id).soundcloudUrl shouldBe scraped[SOUNDCLOUD]

            patch(id, """{"instagramUrl":"https://www.instagram.com/anna.berg/"}""")
            linkStore.refusedKinds(listOf(id)) shouldBe emptyMap()
        }
    }

    @Test
    fun `a removed Discogs link is not filled by a later Discogs verdict`() {
        runBlocking {
            val id = artist { it.copy(discogsUrl = "https://www.discogs.com/artist/1") }
            patch(id, """{"discogsUrl":null}""")

            discogsRepository.storeDiscogsVerdict(id, DiscogsMatch.EXACT.name, 1, "https://www.discogs.com/artist/1")

            row(id).discogsUrl.shouldBeNull()
        }
    }

    @Test
    fun `every link kind can be refused`() {
        runBlocking {
            val id = artist()
            ArtistLinkKind.entries.forEach { linkStore.refuse(id, it) }

            linkStore.refusedKinds(listOf(id)) shouldBe mapOf(id to ArtistLinkKind.entries.toSet())
        }
    }

    private fun ArtistEntity.exact(enriched: Instant?): ArtistEntity =
        copy(
            musicbrainzMatch = MusicBrainzMatch.EXACT.name,
            musicbrainzId = "06e3bce0-c612-4a5f-b095-9ffed1e4a656",
            musicbrainzCheckedAt = read,
            musicbrainzEnrichedAt = enriched
        )

    private fun patch(
        id: Long,
        body: String
    ) {
        webTestClient
            .patch()
            .uri("/api/admin/artists/$id")
            .header("Content-Type", "application/json")
            .bodyValue(body)
            .exchange()
            .expectStatus()
            .isOk
    }
}
