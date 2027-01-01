package de.norm.events.enrichment

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import de.norm.events.BaseControllerTest
import de.norm.events.artist.ArtistEnrichmentStore
import de.norm.events.artist.ArtistEntity
import de.norm.events.artist.ArtistLinkStore
import de.norm.events.artist.ArtistRepository
import de.norm.events.artist.ArtistRequestFixtures
import de.norm.events.artist.ArtistResponse
import de.norm.events.artist.MusicBrainzMatch
import de.norm.events.event.ArtistRole
import de.norm.events.event.EventEntity
import de.norm.events.event.EventRepository
import de.norm.events.importing.AssociationSyncService
import de.norm.events.musicbrainz.MusicBrainzArea
import de.norm.events.musicbrainz.MusicBrainzArtist
import de.norm.events.musicbrainz.MusicBrainzClient
import de.norm.events.musicbrainz.MusicBrainzLifeSpan
import de.norm.events.musicbrainz.MusicBrainzProperties
import de.norm.events.musicbrainz.MusicBrainzUnavailableException
import de.norm.events.musicbrainz.MusicBrainzUrl
import de.norm.events.musicbrainz.MusicBrainzUrlRelation
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import de.norm.events.wikimedia.CommonsImage
import de.norm.events.wikimedia.WikimediaClient
import de.norm.events.wikimedia.WikipediaExtract
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.dao.DataIntegrityViolationException
import org.springframework.r2dbc.core.await
import org.springframework.test.web.reactive.server.expectBody
import java.time.LocalDate
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TestTimeSource

/**
 * Step C against a real PostgreSQL, with MusicBrainz and Wikimedia replaced by scripted clients.
 * What V040's columns and CHECKs do under a fill, and that the write does not queue the row for
 * another lookup, are the point; a repository double asserts none of it.
 */
class MusicBrainzEnrichmentServiceIntegrationTest : BaseControllerTest() {
    @Autowired
    private lateinit var artistRepository: ArtistRepository

    @Autowired
    private lateinit var store: ArtistEnrichmentStore

    @Autowired
    private lateinit var linkStore: ArtistLinkStore

    @Autowired
    private lateinit var associationSyncService: AssociationSyncService

    @Autowired
    private lateinit var eventRepository: EventRepository

    private val musicBrainz = mockk<MusicBrainzClient>()
    private val wikimedia =
        mockk<WikimediaClient> {
            every { maxBytes } returns 8L * 1024 * 1024
            coEvery { extractsFor(any(), any()) } returns emptyList()
        }
    private val registry = SimpleMeterRegistry()
    private val metrics = EnrichmentMetrics(registry)

    private fun service(maxPerRun: Int = 100) =
        MusicBrainzEnrichmentService(
            artistRepository = artistRepository,
            store = store,
            linkStore = linkStore,
            musicBrainz = musicBrainz,
            wikimedia = wikimedia,
            properties = MusicBrainzProperties(enrichMaxPerRun = maxPerRun),
            metrics = metrics
        )

    /** An EXACT row, the way the lookup leaves one. */
    private suspend fun exact(
        name: String,
        mbid: String = "mbid-${name.lowercase()}",
        websiteUrl: String? = null,
        prefill: (ArtistEntity) -> ArtistEntity = { it }
    ): Long {
        val saved = artistRepository.save(prefill(ArtistEntity(name = name, slug = name.lowercase().replace(' ', '-'), websiteUrl = websiteUrl)))
        val id = requireNotNull(saved.id)
        artistRepository.storeMusicBrainzVerdict(id, MusicBrainzMatch.EXACT.name, mbid)
        return id
    }

    private fun relation(
        type: String,
        url: String,
        ended: Boolean = false
    ) = MusicBrainzUrlRelation(type = type, ended = ended, url = MusicBrainzUrl(url))

    private fun entity(
        mbid: String,
        type: String,
        vararg relations: MusicBrainzUrlRelation
    ) = MusicBrainzArtist(
        id = mbid,
        name = "x",
        type = type,
        country = "DE",
        lifeSpan = MusicBrainzLifeSpan(begin = "1980-04-01"),
        beginArea = MusicBrainzArea(name = "Berlin"),
        relations = relations.toList()
    )

    private fun commons() =
        CommonsImage(
            thumbUrl = "https://upload.wikimedia.org/x.jpg",
            licenceShortName = "CC BY-SA 4.0",
            artistHtml = "<a href=\"x\">Jane Doe</a>",
            descriptionUrl = "https://commons.wikimedia.org/wiki/File:X.jpg",
            size = 1_000,
            mime = "image/jpeg",
            servedOriginal = false
        )

    private suspend fun row(id: Long) = requireNotNull(artistRepository.findById(id))

    private fun enriched(field: String) =
        registry
            .find(EnrichmentMetrics.MUSICBRAINZ_ENRICHED)
            .tag("field", field)
            .counter()
            ?.count() ?: 0.0

    // Block bodies, not `= runBlocking { … }`: an expression body whose last statement returns
    // non-Unit makes JUnit silently skip the test.
    @Test
    fun `fills the links, the type and the picture of a group, and does not queue the row for another lookup`() {
        runBlocking {
            val id = exact("Neubauten")
            coEvery { musicBrainz.artist("mbid-neubauten") } returns
                entity(
                    "mbid-neubauten",
                    "Group",
                    relation("official homepage", "https://neubauten.org/"),
                    relation("social network", "https://twitter.com/neubautenorg"),
                    relation("social network", "https://www.instagram.com/neubautenorg/"),
                    relation("wikidata", "https://www.wikidata.org/wiki/Q11898")
                )
            coEvery { wikimedia.imageFor("Q11898") } returns commons()

            service().sweep(setOf(id)).stored shouldBe 1

            val stored = row(id)
            stored.name shouldBe "Neubauten"
            stored.websiteUrl shouldBe "https://neubauten.org/"
            stored.instagramUrl shouldBe "https://www.instagram.com/neubautenorg/"
            stored.facebookUrl.shouldBeNull()
            stored.wikidataUrl shouldBe "https://www.wikidata.org/wiki/Q11898"
            stored.artistType shouldBe "GROUP"
            stored.founded shouldBe "1980-04-01"
            stored.foundedIn shouldBe "Berlin"
            stored.country shouldBe "DE"
            stored.imageUrl shouldBe "https://upload.wikimedia.org/x.jpg"
            stored.imageAttribution shouldBe "Jane Doe, via Wikimedia Commons"
            stored.imageLicenceId shouldBe "CC-BY-SA-4.0"
            stored.imageSourceUrl shouldBe "https://commons.wikimedia.org/wiki/File:X.jpg"
            stored.musicbrainzEnrichedAt.shouldNotBeNull()
            stored.musicbrainzMatch shouldBe MusicBrainzMatch.EXACT.name
            stored.musicbrainzId shouldBe "mbid-neubauten"
            enriched("image") shouldBe 1.0
            enriched("founded") shouldBe 1.0

            // The write left the name alone, so neither sweep owes the row (V062).
            artistRepository.findNeedingMusicBrainzLookup(setOf(id), MusicBrainzProperties().recheckAfter.seconds).toList() shouldBe emptyList()
            artistRepository.findNeedingMusicBrainzEnrichment(setOf(id), MusicBrainzProperties().rereadAfter.seconds).toList() shouldBe emptyList()
        }
    }

    @Test
    fun `a de-shouted name takes MusicBrainz's capitals, keeps its slug, and the next import does not flatten it (#2317)`() {
        runBlocking {
            val id = exact("Nvst")
            coEvery { musicBrainz.artist("mbid-nvst") } returns MusicBrainzArtist(id = "mbid-nvst", name = "NVST", type = "Person")

            service().sweep(setOf(id)).stored shouldBe 1

            row(id).name shouldBe "NVST"
            row(id).slug shouldBe "nvst"
            enriched("name") shouldBe 1.0
            // The rename moved the verdict's stamp with it, so neither sweep owes the row (V062).
            artistRepository.findNeedingMusicBrainzLookup(setOf(id), MusicBrainzProperties().recheckAfter.seconds).toList() shouldBe emptyList()
            artistRepository.findNeedingMusicBrainzEnrichment(setOf(id), MusicBrainzProperties().rereadAfter.seconds).toList() shouldBe emptyList()

            // A venue bills it shouted, which de-shouts to `Nvst`: the import resolves the row by slug and leaves its name.
            val venueId = seedVenue("Tresor", "tresor-2317")
            val event =
                eventRepository.save(
                    EventEntity(venueId = venueId, title = "T35", slug = "t35-2317", eventDate = LocalDate.of(2026, 10, 2), sourceId = "t35:1")
                )
            associationSyncService.resolveAndSyncAssociations(
                listOf(event),
                listOf(
                    ScrapedEvent(
                        title = "T35",
                        eventDate = LocalDate.of(2026, 10, 2),
                        sourceId = "t35:1",
                        sourceUrl = "https://example.com/t35",
                        eventType = "PARTY",
                        status = "SCHEDULED",
                        artists = listOf(ScrapedArtist(name = "NVST", role = ArtistRole.DJ))
                    )
                )
            )

            artistRepository.findBySlug("nvst")?.id shouldBe id
            row(id).name shouldBe "NVST"
        }
    }

    @Test
    fun `an admin edit pins the name against MusicBrainz's case, and after unpinning the next enrichment writes it (#2636)`() {
        runBlocking {
            val id = exact("Nvst")
            coEvery { musicBrainz.artist("mbid-nvst") } returns MusicBrainzArtist(id = "mbid-nvst", name = "NVST", type = "Person")

            putName(id, "nvst").namePinned shouldBe true
            // The rename queues a fresh verdict (V062), and the lookup finds the same entity again.
            artistRepository.storeMusicBrainzVerdict(id, MusicBrainzMatch.EXACT.name, "mbid-nvst")

            val lines = capturingEnrichmentLogs { service().sweep(setOf(id)).stored shouldBe 1 }

            row(id).name shouldBe "nvst"
            row(id).musicbrainzEnrichedAt.shouldNotBeNull()
            enriched("name") shouldBe 0.0
            val kept = lines.single { it.formattedMessage.startsWith("Kept the pinned name") }
            kept.level shouldBe Level.INFO
            kept.formattedMessage shouldBe "Kept the pinned name 'nvst' of artist $id: MusicBrainz mbid-nvst spells it 'NVST'"

            unpinName(id)
            row(id).namePinned shouldBe false
            row(id).musicbrainzEnrichedAt.shouldBeNull()

            // No import touches the row: the backfill finds it again.
            service().sweep(emptySet()).stored shouldBe 1

            row(id).name shouldBe "NVST"
            row(id).slug shouldBe "nvst"
        }
    }

    @Test
    fun `an edit that keeps the name pins nothing, and unpinning an unpinned row is no error`() {
        runBlocking {
            val id = exact("Biji")

            putName(id, "Biji").namePinned shouldBe false
            unpinName(id)
            webTestClient
                .delete()
                .uri("/api/admin/artists/999999/pins/name")
                .exchange()
                .expectStatus()
                .isNotFound
        }
    }

    private fun putName(
        id: Long,
        name: String
    ): ArtistResponse =
        webTestClient
            .put()
            .uri("/api/admin/artists/$id")
            .bodyValue(ArtistRequestFixtures.adicts(name = name, description = null, websiteUrl = null))
            .exchange()
            .expectStatus()
            .isOk
            .expectBody<ArtistResponse>()
            .returnResult()
            .responseBody!!

    private fun unpinName(id: Long) {
        webTestClient
            .delete()
            .uri("/api/admin/artists/$id/pins/name")
            .exchange()
            .expectStatus()
            .isNoContent
    }

    /** Runs [block] with the enrichment's logger captured. */
    private suspend fun capturingEnrichmentLogs(block: suspend () -> Unit): List<ILoggingEvent> {
        val logger = LoggerFactory.getLogger(MusicBrainzEnrichmentService::class.java) as Logger
        val appender = ListAppender<ILoggingEvent>().apply { start() }
        logger.addAppender(appender)
        try {
            block()
            return appender.list.toList()
        } finally {
            logger.detachAppender(appender)
        }
    }

    @Test
    fun `a person keeps founded null, and the CHECK refuses it even when written by hand`() {
        runBlocking {
            val id = exact("Hausswolff")
            coEvery { musicBrainz.artist("mbid-hausswolff") } returns entity("mbid-hausswolff", "Person")

            service().sweep(setOf(id)).stored shouldBe 1

            val stored = row(id)
            stored.artistType shouldBe "PERSON"
            stored.founded.shouldBeNull()
            stored.foundedIn.shouldBeNull()
            stored.country shouldBe "DE"

            shouldThrow<DataIntegrityViolationException> { store.store(id, mapOf("founded" to "1986-09-06")) }
        }
    }

    @Test
    fun `a value a person set survives, and a second run reads nothing`() {
        runBlocking {
            val id = exact("Klock", websiteUrl = "https://a-person-set-this.test/")
            coEvery { musicBrainz.artist("mbid-klock") } returns entity("mbid-klock", "Person", relation("official homepage", "https://benklock.example/"))

            service().sweep(setOf(id)).stored shouldBe 1
            row(id).websiteUrl shouldBe "https://a-person-set-this.test/"

            service().sweep(setOf(id)).stored shouldBe 0
            coVerify(exactly = 1) { musicBrainz.artist("mbid-klock") }
        }
    }

    @Test
    fun `a row matched again since its read is read again`() {
        runBlocking {
            val id = exact("Renamed")
            coEvery { musicBrainz.artist(any()) } returns entity("mbid-renamed", "Person")
            service().sweep(setOf(id)).stored shouldBe 1

            artistRepository.storeMusicBrainzVerdict(id, MusicBrainzMatch.EXACT.name, "mbid-other")

            service().sweep(setOf(id)).stored shouldBe 1
            coVerify(exactly = 1) { musicBrainz.artist("mbid-other") }
        }
    }

    /** Moves the row's last read, and its verdict and rename before it, [days] into the past. */
    private suspend fun ageRead(
        id: Long,
        days: Int
    ) = databaseClient
        .sql(
            "UPDATE events.artist SET musicbrainz_enriched_at = now() - interval '$days days', " +
                "musicbrainz_checked_at = now() - interval '$days days', name_changed_at = now() - interval '${days + 1} days' WHERE id = $id"
        ).await()

    @Test
    fun `a read older than 180 days is read again, fills an empty column and keeps a set one (#7400)`() {
        runBlocking {
            val stale = exact("Stale Read", websiteUrl = "https://hand.example/")
            val fresh = exact("Fresh Read")
            coEvery { musicBrainz.artist(any()) } returns entity("x", "Person")
            service().sweep(setOf(stale, fresh)).stored shouldBe 2
            ageRead(stale, 181)
            ageRead(fresh, 179)
            coEvery { musicBrainz.artist("mbid-stale read") } returns
                entity(
                    "mbid-stale read",
                    "Person",
                    relation("official homepage", "https://musicbrainz-side.example/"),
                    relation("bandcamp", "https://staleread.bandcamp.com/")
                )

            service().sweep(setOf(stale, fresh)).stored shouldBe 1

            val stored = row(stale)
            stored.bandcampUrl shouldBe "https://staleread.bandcamp.com/"
            stored.websiteUrl shouldBe "https://hand.example/"
            coVerify(exactly = 2) { musicBrainz.artist("mbid-stale read") }
            coVerify(exactly = 1) { musicBrainz.artist("mbid-fresh read") }
            artistRepository.findNeedingMusicBrainzEnrichment(setOf(stale, fresh), MusicBrainzProperties().rereadAfter.seconds).toList() shouldBe emptyList()
        }
    }

    @Test
    fun `a row that is not EXACT is never read, and the backfill drains the oldest EXACT rows`() {
        runBlocking {
            val none = artistRepository.save(ArtistEntity(name = "A Night", slug = "a-night"))
            artistRepository.storeMusicBrainzVerdict(requireNotNull(none.id), MusicBrainzMatch.NONE.name, null)
            val older = exact("Older")
            val newer = exact("Newer")
            coEvery { musicBrainz.artist(any()) } returns entity("x", "Person")

            service(maxPerRun = 1).sweep(emptySet()).stored shouldBe 1

            row(older).musicbrainzEnrichedAt.shouldNotBeNull()
            row(newer).musicbrainzEnrichedAt.shouldBeNull()
            row(none.id).musicbrainzEnrichedAt.shouldBeNull()
            coVerify(exactly = 0) { musicBrainz.artist("mbid-newer") }
        }
    }

    @Test
    fun `an MBID MusicBrainz no longer has is stamped read with nothing filled`() {
        runBlocking {
            val id = exact("Gone")
            coEvery { musicBrainz.artist("mbid-gone") } returns null

            service().sweep(setOf(id)).stored shouldBe 1

            val stored = row(id)
            stored.musicbrainzEnrichedAt.shouldNotBeNull()
            stored.artistType.shouldBeNull()
        }
    }

    @Test
    fun `a read that fails is counted and skipped, and the rows after it are read`() {
        runBlocking {
            val first = exact("First")
            val second = exact("Second")
            coEvery { musicBrainz.artist("mbid-first") } throws MusicBrainzUnavailableException("503 four times")
            coEvery { musicBrainz.artist("mbid-second") } returns entity("mbid-second", "Person")

            service().sweep(setOf(first, second)).stored shouldBe 1

            row(first).musicbrainzEnrichedAt.shouldBeNull()
            row(second).musicbrainzEnrichedAt.shouldNotBeNull()
            enriched("error") shouldBe 1.0
        }
    }

    @Test
    fun `a spent budget reads nothing, and the rows wait for the next tick (#2896)`() {
        runBlocking {
            val id = exact("Late")
            val clock = TestTimeSource()
            val deadline = clock.markNow() + 1.minutes
            clock += 2.minutes

            service().sweep(setOf(id), deadline) shouldBe LookupPass(owed = 1, stored = 0)

            row(id).musicbrainzEnrichedAt.shouldBeNull()
            coVerify(exactly = 0) { musicBrainz.artist(any()) }
        }
    }

    @Test
    fun `a refused picture leaves the row without one, and the links still land`() {
        runBlocking {
            val id = exact("Refused")
            coEvery { musicBrainz.artist("mbid-refused") } returns
                entity(
                    "mbid-refused",
                    "Person",
                    relation("bandcamp", "https://refused.bandcamp.com/"),
                    relation("wikidata", "https://www.wikidata.org/wiki/Q1")
                )
            coEvery { wikimedia.imageFor("Q1") } returns commons().copy(licenceShortName = "GFDL")

            service().sweep(setOf(id)).stored shouldBe 1

            val stored = row(id)
            stored.bandcampUrl shouldBe "https://refused.bandcamp.com/"
            stored.imageUrl.shouldBeNull()
            registry
                .find(EnrichmentMetrics.MUSICBRAINZ_IMAGE_REFUSED)
                .tag("reason", "licence")
                .counter()
                ?.count() shouldBe 1.0
        }
    }

    @Test
    fun `a group without a description takes both Wikipedia leads, its own language first, each with its credit`() {
        runBlocking {
            val id = exact("Neubauten")
            coEvery { musicBrainz.artist("mbid-neubauten") } returns
                entity("mbid-neubauten", "Group", relation("wikidata", "https://www.wikidata.org/wiki/Q11898"))
            coEvery { wikimedia.imageFor("Q11898") } returns null
            val lead = "Einstürzende Neubauten ist eine deutsche Band aus Berlin, die 1980 gegründet wurde und Industrial-Musik spielt."
            val leadEn = "Einstürzende Neubauten is a German band from West Berlin, formed in 1980, known for instruments built from scrap metal."
            coEvery { wikimedia.extractsFor("Q11898", listOf("de", "en")) } returns
                listOf(
                    WikipediaExtract(language = "de", text = lead, pageUrl = "https://de.wikipedia.org/wiki/Einst%C3%BCrzende_Neubauten"),
                    WikipediaExtract(language = "en", text = leadEn, pageUrl = "https://en.wikipedia.org/wiki/Einst%C3%BCrzende_Neubauten")
                )

            service().sweep(setOf(id)).stored shouldBe 1

            val stored = row(id)
            stored.description shouldBe lead
            stored.descriptionLanguage shouldBe "de"
            stored.descriptionAttribution shouldBe "Wikipedia"
            stored.descriptionLicenceId shouldBe "CC-BY-SA-4.0"
            stored.descriptionSourceUrl shouldBe "https://de.wikipedia.org/wiki/Einst%C3%BCrzende_Neubauten"
            stored.descriptionAlt shouldBe leadEn
            stored.descriptionAltLanguage shouldBe "en"
            stored.descriptionAltAttribution shouldBe "Wikipedia"
            stored.descriptionAltLicenceId shouldBe "CC-BY-SA-4.0"
            stored.descriptionAltSourceUrl shouldBe "https://en.wikipedia.org/wiki/Einst%C3%BCrzende_Neubauten"
            enriched("description") shouldBe 1.0
            enriched("description_alt") shouldBe 1.0
        }
    }

    @Test
    fun `a stored Wikipedia lead asks only the other wiki, and takes its lead beside it`() {
        runBlocking {
            val lead = "Einstürzende Neubauten ist eine deutsche Band aus Berlin, die 1980 gegründet wurde und Industrial-Musik spielt."
            val id =
                exact("Neubauten") {
                    it.copy(
                        description = lead,
                        descriptionLanguage = "de",
                        descriptionAttribution = "Wikipedia",
                        descriptionLicenceId = "CC-BY-SA-4.0",
                        descriptionSourceUrl = "https://de.wikipedia.org/wiki/Einst%C3%BCrzende_Neubauten"
                    )
                }
            coEvery { musicBrainz.artist("mbid-neubauten") } returns
                entity("mbid-neubauten", "Group", relation("wikidata", "https://www.wikidata.org/wiki/Q11898"))
            coEvery { wikimedia.imageFor("Q11898") } returns null
            val leadEn = "Einstürzende Neubauten is a German band from West Berlin, formed in 1980, known for instruments built from scrap metal."
            coEvery { wikimedia.extractsFor("Q11898", listOf("en")) } returns
                listOf(WikipediaExtract(language = "en", text = leadEn, pageUrl = "https://en.wikipedia.org/wiki/Einst%C3%BCrzende_Neubauten"))

            service().sweep(setOf(id)).stored shouldBe 1

            val stored = row(id)
            stored.description shouldBe lead
            stored.descriptionAlt shouldBe leadEn
            stored.descriptionAltLanguage shouldBe "en"
            coVerify(exactly = 0) { wikimedia.extractsFor("Q11898", listOf("de", "en")) }
        }
    }

    @Test
    fun `a group whose item links no article is counted as no-article, and a person is never asked`() {
        runBlocking {
            val group = exact("Articleless")
            val person = exact("Solo")
            coEvery { musicBrainz.artist("mbid-articleless") } returns
                entity("mbid-articleless", "Group", relation("wikidata", "https://www.wikidata.org/wiki/Q2"))
            coEvery { musicBrainz.artist("mbid-solo") } returns entity("mbid-solo", "Person", relation("wikidata", "https://www.wikidata.org/wiki/Q3"))
            coEvery { wikimedia.imageFor(any()) } returns null

            service().sweep(setOf(group, person)).stored shouldBe 2

            row(group).description.shouldBeNull()
            registry
                .find(EnrichmentMetrics.WIKIPEDIA_REFUSED)
                .tag("reason", "no-article")
                .counter()
                ?.count() shouldBe 1.0
            coVerify(exactly = 0) { wikimedia.extractsFor("Q3", any()) }
        }
    }

    @Test
    fun `the CHECK refuses a credit without a text, and a partial credit`() {
        runBlocking {
            val id = exact("Uncredited")
            shouldThrow<DataIntegrityViolationException> {
                store.store(id, mapOf("description_attribution" to "Wikipedia", "description_licence_id" to "CC-BY-SA-4.0", "description_source_url" to "x"))
            }
            shouldThrow<DataIntegrityViolationException> {
                store.store(id, mapOf("description" to "Ein Text.", "description_attribution" to "Wikipedia"))
            }
            store.store(id, mapOf("description" to "Ein Text, den eine Person schrieb.")) shouldBe 1L
        }
    }

    @Test
    fun `the CHECK refuses an alt beside a text Wikipedia did not write, and an alt in the text's own language`() {
        runBlocking {
            val alt =
                mapOf(
                    "description_alt" to "A text in English.",
                    "description_alt_origin" to "WIKIPEDIA",
                    "description_alt_attribution" to "Wikipedia",
                    "description_alt_licence_id" to "CC-BY-SA-4.0",
                    "description_alt_source_url" to "https://en.wikipedia.org/wiki/X"
                )
            val own = exact("Own") { it.copy(description = "Ein Text, den eine Person schrieb.", descriptionLanguage = "de") }
            shouldThrow<DataIntegrityViolationException> { store.store(own, alt + ("description_alt_language" to "en")) }

            val wikipedia =
                exact("Wiki") {
                    it.copy(
                        description = "Ein Text aus der Wikipedia.",
                        descriptionLanguage = "de",
                        descriptionAttribution = "Wikipedia",
                        descriptionLicenceId = "CC-BY-SA-4.0",
                        descriptionSourceUrl = "https://de.wikipedia.org/wiki/X"
                    )
                }
            shouldThrow<DataIntegrityViolationException> { store.store(wikipedia, alt + ("description_alt_language" to "de")) }
            shouldThrow<DataIntegrityViolationException> { store.store(wikipedia, alt) }
            store.store(wikipedia, alt + ("description_alt_language" to "en")) shouldBe 1L
        }
    }
}
