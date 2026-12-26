package de.norm.events.enrichment

import de.norm.events.BaseControllerTest
import de.norm.events.artist.ArtistDiscogsRepository
import de.norm.events.artist.ArtistEntity
import de.norm.events.artist.ArtistRepository
import de.norm.events.artist.MusicBrainzMatch
import de.norm.events.artist.MusicBrainzRejectionStore
import de.norm.events.musicbrainz.MusicBrainzAlias
import de.norm.events.musicbrainz.MusicBrainzCandidate
import de.norm.events.musicbrainz.MusicBrainzClient
import de.norm.events.musicbrainz.MusicBrainzProperties
import de.norm.events.musicbrainz.MusicBrainzUnavailableException
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.r2dbc.core.await

/**
 * The lookup by Discogs link against a real PostgreSQL, with MusicBrainz scripted: which rows the queue holds, what
 * each outcome stores, and that every outcome takes the row out of the queue.
 */
class MusicBrainzDiscogsLinkServiceIntegrationTest : BaseControllerTest() {
    @Autowired
    private lateinit var artistRepository: ArtistRepository

    @Autowired
    private lateinit var discogsRepository: ArtistDiscogsRepository

    @Autowired
    private lateinit var rejectionStore: MusicBrainzRejectionStore

    private val client = mockk<MusicBrainzClient>()
    private val metricsRegistry = SimpleMeterRegistry()

    private fun service(enabled: Boolean = true) =
        MusicBrainzDiscogsLinkService(
            discogsRepository = discogsRepository,
            artistRepository = artistRepository,
            client = client,
            rejectionStore = rejectionStore,
            properties = MusicBrainzProperties(enabled = enabled),
            metrics = EnrichmentMetrics(metricsRegistry)
        )

    /** A NONE row with an EXACT Discogs match, its MusicBrainz verdict a minute older than the Discogs one. */
    private suspend fun owed(
        name: String,
        discogsId: Long
    ): Long {
        val id = requireNotNull(artistRepository.save(ArtistEntity(name = name, slug = name.lowercase().replace(' ', '-'))).id)
        artistRepository.storeMusicBrainzVerdict(id, MusicBrainzMatch.NONE.name, null)
        discogsRepository.storeDiscogsVerdict(id, MusicBrainzMatch.EXACT.name, discogsId, "https://www.discogs.com/artist/$discogsId-${name.replace(' ', '-')}")
        databaseClient
            .sql("UPDATE events.artist SET musicbrainz_checked_at = discogs_checked_at - interval '1 minute' WHERE id = :id")
            .bind("id", id)
            .await()
        return id
    }

    private companion object {
        const val REJECTED = "0d2b4c1e-6a41-4f0e-9a7a-3c1e2d4b5f60"
    }

    private fun page(discogsId: Long) = "https://www.discogs.com/artist/$discogsId"

    private suspend fun stored(id: Long) = requireNotNull(artistRepository.findById(id))

    private fun links(state: String) =
        metricsRegistry
            .find(EnrichmentMetrics.MUSICBRAINZ_BY_DISCOGS_LINK)
            .tag("state", state)
            .counter()
            ?.count() ?: 0.0

    // Block bodies, not `= runBlocking { … }`: an expression body whose last statement returns
    // non-Unit makes JUnit silently skip the test.
    @Test
    fun `one linked artist whose alias is the stored name is EXACT, and the row leaves the queue`() {
        runBlocking {
            val id = owed("Aki Takase", 101)
            coEvery { client.artistsLinkedTo(page(101)) } returns listOf("mbid-aki")
            coEvery { client.candidate("mbid-aki") } returns
                MusicBrainzCandidate(id = "mbid-aki", name = "高瀬アキ", aliases = listOf(MusicBrainzAlias("Aki Takase")))

            service().sweep().stored shouldBe 1

            stored(id).musicbrainzMatch shouldBe MusicBrainzMatch.EXACT.name
            stored(id).musicbrainzId shouldBe "mbid-aki"
            stored(id).name shouldBe "Aki Takase"
            discogsRepository.findOwedMusicBrainzLookupByDiscogsLink(10).toList() shouldBe emptyList()
            links("exact") shouldBe 1.0
        }
    }

    @Test
    fun `one linked artist with no name like the stored one is AMBIGUOUS, for review`() {
        runBlocking {
            val id = owed("Arno Zillmer", 102)
            coEvery { client.artistsLinkedTo(page(102)) } returns listOf("mbid-arno")
            coEvery { client.candidate("mbid-arno") } returns MusicBrainzCandidate(id = "mbid-arno", name = "Arno")

            service().sweep()

            stored(id).musicbrainzMatch shouldBe MusicBrainzMatch.AMBIGUOUS.name
            stored(id).musicbrainzId.shouldBeNull()
            links("ambiguous") shouldBe 1.0
        }
    }

    @Test
    fun `no linked artist, or two, leave the row NONE and out of the queue`() {
        runBlocking {
            val unknown = owed("Unknown", 103)
            val shared = owed("Shared", 104)
            coEvery { client.artistsLinkedTo(page(103)) } returns emptyList()
            coEvery { client.artistsLinkedTo(page(104)) } returns listOf("mbid-a", "mbid-b")

            service().sweep().stored shouldBe 2

            stored(unknown).musicbrainzMatch shouldBe MusicBrainzMatch.NONE.name
            stored(shared).musicbrainzMatch shouldBe MusicBrainzMatch.NONE.name
            discogsRepository.findOwedMusicBrainzLookupByDiscogsLink(10).toList() shouldBe emptyList()
            coVerify(exactly = 0) { client.candidate(any()) }
            links("none") shouldBe 2.0
        }
    }

    @Test
    fun `an MBID the row rejected stays out, and one another row holds goes to review`() {
        runBlocking {
            val rejecting = owed("Rejecting", 105)
            rejectionStore.add(rejecting, REJECTED)
            val holder = requireNotNull(artistRepository.save(ArtistEntity(name = "Holder", slug = "holder")).id)
            artistRepository.storeMusicBrainzVerdict(holder, MusicBrainzMatch.EXACT.name, "mbid-held")
            val second = owed("Held", 106)
            coEvery { client.artistsLinkedTo(page(105)) } returns listOf(REJECTED)
            coEvery { client.candidate(REJECTED) } returns MusicBrainzCandidate(id = REJECTED, name = "Rejecting")
            coEvery { client.artistsLinkedTo(page(106)) } returns listOf("mbid-held")
            coEvery { client.candidate("mbid-held") } returns MusicBrainzCandidate(id = "mbid-held", name = "Held")

            service().sweep()

            stored(rejecting).musicbrainzMatch shouldBe MusicBrainzMatch.NONE.name
            stored(second).musicbrainzMatch shouldBe MusicBrainzMatch.AMBIGUOUS.name
        }
    }

    @Test
    fun `a row whose MusicBrainz verdict is newer than its Discogs one, or with no EXACT Discogs match, is not asked`() {
        runBlocking {
            val asked = owed("Asked Since", 107)
            artistRepository.storeMusicBrainzVerdict(asked, MusicBrainzMatch.NONE.name, null)
            val noDiscogs = requireNotNull(artistRepository.save(ArtistEntity(name = "No Discogs", slug = "no-discogs")).id)
            artistRepository.storeMusicBrainzVerdict(noDiscogs, MusicBrainzMatch.NONE.name, null)

            service().sweep().owed shouldBe 0

            coVerify(exactly = 0) { client.artistsLinkedTo(any()) }
        }
    }

    @Test
    fun `an outage leaves the row in the queue for the next tick, and a switched-off MusicBrainz asks nothing`() {
        runBlocking {
            val id = owed("Outage", 108)
            coEvery { client.artistsLinkedTo(page(108)) } throws MusicBrainzUnavailableException("down")

            service(enabled = false).sweep() shouldBe LookupPass.OFF
            service().sweep().stored shouldBe 0

            stored(id).musicbrainzMatch shouldBe MusicBrainzMatch.NONE.name
            discogsRepository.findOwedMusicBrainzLookupByDiscogsLink(10).toList().map { it.id } shouldBe listOf(id)
            links("error") shouldBe 1.0
        }
    }

    @Test
    fun `the page is the bare artist id MusicBrainz stores, and a link that is no artist page is none`() {
        MusicBrainzDiscogsLinkService.discogsArtistPage("https://www.discogs.com/artist/4286040-LCAO") shouldBe page(4286040)
        MusicBrainzDiscogsLinkService.discogsArtistPage("https://discogs.com/de/artist/7") shouldBe page(7)
        MusicBrainzDiscogsLinkService.discogsArtistPage("https://www.discogs.com/label/7-Some-Label").shouldBeNull()
        MusicBrainzDiscogsLinkService.discogsArtistPage(null).shouldBeNull()
    }
}
