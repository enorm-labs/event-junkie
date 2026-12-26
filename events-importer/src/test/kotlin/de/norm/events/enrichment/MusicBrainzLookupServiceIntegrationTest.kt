package de.norm.events.enrichment

import de.norm.events.BaseControllerTest
import de.norm.events.artist.ArtistDiscogsRepository
import de.norm.events.artist.ArtistEntity
import de.norm.events.artist.ArtistRepository
import de.norm.events.artist.MusicBrainzMatch
import de.norm.events.artist.MusicBrainzRejectionStore
import de.norm.events.musicbrainz.MusicBrainzCandidate
import de.norm.events.musicbrainz.MusicBrainzClient
import de.norm.events.musicbrainz.MusicBrainzProperties
import de.norm.events.musicbrainz.MusicBrainzUnavailableException
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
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
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TestTimeSource

/**
 * The sweep against a real PostgreSQL (Testcontainers), with MusicBrainz replaced by a scripted
 * client. What the columns of V037 do under the verdict is the point — the CHECK constraints, the
 * partial-index query, and that a verdict leaves `name` alone and does not queue the row again
 * — and a repository double would assert none of it.
 */
class MusicBrainzLookupServiceIntegrationTest : BaseControllerTest() {
    @Autowired
    private lateinit var artistRepository: ArtistRepository

    @Autowired
    private lateinit var discogsRepository: ArtistDiscogsRepository

    @Autowired
    private lateinit var rejectionStore: MusicBrainzRejectionStore

    private val client = mockk<MusicBrainzClient>()
    private val metricsRegistry = SimpleMeterRegistry()
    private val metrics = EnrichmentMetrics(metricsRegistry)

    private fun service(
        maxPerRun: Int = 500,
        clock: TestTimeSource = TestTimeSource()
    ) = MusicBrainzLookupService(
        artistRepository = artistRepository,
        client = client,
        rejectionStore = rejectionStore,
        properties = MusicBrainzProperties(maxPerRun = maxPerRun),
        metrics = metrics,
        timeSource = clock
    )

    private suspend fun artist(name: String) = artistRepository.save(ArtistEntity(name = name, slug = name.lowercase().replace(' ', '-')))

    private fun candidate(
        name: String,
        id: String,
        country: String? = null
    ) = MusicBrainzCandidate(id = id, name = name, country = country)

    private suspend fun matchOf(id: Long) = requireNotNull(artistRepository.findById(id)).musicbrainzMatch

    private fun lookups(state: String) =
        metricsRegistry
            .find(EnrichmentMetrics.MUSICBRAINZ_LOOKUPS)
            .tag("state", state)
            .counter()
            ?.count() ?: 0.0

    // Block bodies, not `= runBlocking { … }`: an expression body whose last statement returns
    // non-Unit makes JUnit silently skip the test.
    @Test
    fun `stores the verdict and touches nothing else on the row`() {
        runBlocking {
            val accept = artist("Accept")
            val pici = artist("Pici")
            coEvery { client.search("Accept") } returns listOf(candidate("Accept", "mbid-de", "DE"), candidate("ACCEPT", "mbid-jp", "JP"))
            coEvery { client.search("Pici") } returns listOf(candidate("Pici Mazzei", "mbid-it", "IT"))

            service().sweep(setOfNotNull(accept.id, pici.id)).stored shouldBe 2

            val acceptId = requireNotNull(accept.id)
            val storedAccept = artistRepository.findById(acceptId).shouldNotBeNull()
            storedAccept.musicbrainzMatch shouldBe MusicBrainzMatch.EXACT.name
            storedAccept.musicbrainzId shouldBe "mbid-de"
            storedAccept.name shouldBe "Accept"
            artistRepository.findNeedingMusicBrainzLookup(setOf(acceptId), MusicBrainzProperties().recheckAfter.seconds).toList() shouldBe emptyList()

            val storedPici = artistRepository.findById(requireNotNull(pici.id)).shouldNotBeNull()
            storedPici.musicbrainzMatch shouldBe MusicBrainzMatch.NONE.name
            storedPici.musicbrainzId.shouldBeNull()
            lookups("exact") shouldBe 1.0
            lookups("none") shouldBe 1.0
        }
    }

    @Test
    fun `a row with a current verdict is not looked up again, and the backfill fills the slice`() {
        runBlocking {
            val checked = artist("Checked")
            val checkedId = requireNotNull(checked.id)
            artistRepository.storeMusicBrainzVerdict(checkedId, MusicBrainzMatch.AMBIGUOUS.name, null)
            val touched = artist("Touched")
            val backlogA = artist("Backlog A")
            val backlogB = artist("Backlog B")
            coEvery { client.search(any()) } returns emptyList()

            // Room for two: the touched row first, then the oldest unchecked row — not the second.
            service(maxPerRun = 2).sweep(setOfNotNull(checked.id, touched.id)).stored shouldBe 2

            matchOf(checkedId) shouldBe MusicBrainzMatch.AMBIGUOUS.name
            matchOf(requireNotNull(touched.id)) shouldBe MusicBrainzMatch.NONE.name
            matchOf(requireNotNull(backlogA.id)) shouldBe MusicBrainzMatch.NONE.name
            matchOf(requireNotNull(backlogB.id)) shouldBe MusicBrainzMatch.UNCHECKED.name
            artistRepository.countUncheckedByMusicBrainz() shouldBe 1
        }
    }

    @Test
    fun `a renamed row is looked up again, because its name changed after the verdict`() {
        runBlocking {
            val id = requireNotNull(artist("Old Name").id)
            artistRepository.storeMusicBrainzVerdict(id, MusicBrainzMatch.EXACT.name, "mbid-old")
            artistRepository.save(requireNotNull(artistRepository.findById(id)).copy(name = "New Name"))
            coEvery { client.search("New Name") } returns emptyList()

            service().sweep(setOf(id)).stored shouldBe 1

            val stored = requireNotNull(artistRepository.findById(id))
            stored.musicbrainzMatch shouldBe MusicBrainzMatch.NONE.name
            stored.musicbrainzId.shouldBeNull()
        }
    }

    @Test
    fun `a write that leaves the name alone does not queue the row again`() {
        runBlocking {
            val id = requireNotNull(artist("Kept Name").id)
            artistRepository.storeMusicBrainzVerdict(id, MusicBrainzMatch.NONE.name, null)
            artistRepository.save(requireNotNull(artistRepository.findById(id)).copy(websiteUrl = "https://kept.example"))

            service().sweep(setOf(id)).stored shouldBe 0
        }
    }

    /** Moves the row's verdict and its last rename [days] into the past, as if the sweep had reached it then. */
    private suspend fun ageVerdict(
        id: Long,
        days: Int
    ) = databaseClient
        .sql(
            "UPDATE events.artist SET musicbrainz_checked_at = now() - interval '$days days', " +
                "name_changed_at = now() - interval '${days + 1} days' WHERE id = $id"
        ).await()

    @Test
    fun `a NONE or AMBIGUOUS verdict older than 90 days is looked up again, a younger one and an EXACT one are not (#7400)`() {
        runBlocking {
            val stale = requireNotNull(artist("Stale None").id)
            val staleAmbiguous = requireNotNull(artist("Stale Ambiguous").id)
            val fresh = requireNotNull(artist("Fresh None").id)
            val exact = requireNotNull(artist("Old Exact").id)
            artistRepository.storeMusicBrainzVerdict(stale, MusicBrainzMatch.NONE.name, null)
            artistRepository.storeMusicBrainzVerdict(staleAmbiguous, MusicBrainzMatch.AMBIGUOUS.name, null)
            artistRepository.storeMusicBrainzVerdict(fresh, MusicBrainzMatch.NONE.name, null)
            artistRepository.storeMusicBrainzVerdict(exact, MusicBrainzMatch.EXACT.name, "mbid-old")
            ageVerdict(stale, 91)
            ageVerdict(staleAmbiguous, 91)
            ageVerdict(fresh, 89)
            ageVerdict(exact, 400)
            coEvery { client.search("Stale None") } returns listOf(candidate("Stale None", "mbid-new"))
            coEvery { client.search("Stale Ambiguous") } returns emptyList()

            service().sweep(setOf(stale, staleAmbiguous, fresh, exact)).stored shouldBe 2

            val found = requireNotNull(artistRepository.findById(stale))
            found.musicbrainzMatch shouldBe MusicBrainzMatch.EXACT.name
            found.musicbrainzId shouldBe "mbid-new"
            matchOf(staleAmbiguous) shouldBe MusicBrainzMatch.NONE.name
            matchOf(fresh) shouldBe MusicBrainzMatch.NONE.name
            requireNotNull(artistRepository.findById(exact)).musicbrainzId shouldBe "mbid-old"
            coVerify(exactly = 0) { client.search("Fresh None") }
            coVerify(exactly = 0) { client.search("Old Exact") }
        }
    }

    @Test
    fun `a recheck keeps its verdict when only the country=DE tie-break would match, a first lookup does not (#7400)`() {
        runBlocking {
            val stale = requireNotNull(artist("Mono").id)
            artistRepository.storeMusicBrainzVerdict(stale, MusicBrainzMatch.AMBIGUOUS.name, null)
            ageVerdict(stale, 91)
            val fresh = requireNotNull(artist("Lux").id)
            coEvery { client.search("Mono") } returns listOf(candidate("Mono", "mono-jp", "JP"), candidate("Mono", "mono-de", "DE"))
            coEvery { client.search("Lux") } returns listOf(candidate("Lux", "lux-fr", "FR"), candidate("Lux", "lux-de", "DE"))

            service().sweep(setOf(stale, fresh)).stored shouldBe 2

            val kept = requireNotNull(artistRepository.findById(stale))
            kept.musicbrainzMatch shouldBe MusicBrainzMatch.AMBIGUOUS.name
            kept.musicbrainzId.shouldBeNull()
            artistRepository.findNeedingMusicBrainzLookup(setOf(stale), MusicBrainzProperties().recheckAfter.seconds).toList() shouldBe emptyList()
            requireNotNull(artistRepository.findById(fresh)).musicbrainzId shouldBe "lux-de"
        }
    }

    @Test
    fun `the backfill serves the unchecked rows first, then the stale verdicts oldest first (#7400)`() {
        runBlocking {
            val older = requireNotNull(artist("Older").id)
            val newer = requireNotNull(artist("Newer").id)
            artistRepository.storeMusicBrainzVerdict(older, MusicBrainzMatch.NONE.name, null)
            artistRepository.storeMusicBrainzVerdict(newer, MusicBrainzMatch.NONE.name, null)
            ageVerdict(older, 200)
            ageVerdict(newer, 100)
            val unchecked = requireNotNull(artist("Unchecked").id)
            coEvery { client.search(any()) } returns emptyList()

            // Room for two: the unchecked row, then the older stale one — not the newer.
            service(maxPerRun = 2).sweep(emptySet()).stored shouldBe 2

            matchOf(unchecked) shouldBe MusicBrainzMatch.NONE.name
            coVerify { client.search("Older") }
            coVerify(exactly = 0) { client.search("Newer") }
            artistRepository.findMusicBrainzLookupBackfill(MusicBrainzProperties().recheckAfter.seconds, 10).toList().map { it.id } shouldBe listOf(newer)
        }
    }

    @Test
    fun `a row MusicBrainz will not answer for is counted and skipped, and the rows after it are stored`() {
        runBlocking {
            val first = artist("First")
            val second = artist("Second")
            val third = artist("Third")
            coEvery { client.search("First") } throws MusicBrainzUnavailableException("503 four times")
            coEvery { client.search("Second") } returns emptyList()
            coEvery { client.search("Third") } returns emptyList()

            service().sweep(setOfNotNull(first.id, second.id, third.id)).stored shouldBe 2

            matchOf(requireNotNull(first.id)) shouldBe MusicBrainzMatch.UNCHECKED.name
            matchOf(requireNotNull(second.id)) shouldBe MusicBrainzMatch.NONE.name
            matchOf(requireNotNull(third.id)) shouldBe MusicBrainzMatch.NONE.name
            lookups("error") shouldBe 1.0
        }
    }

    @Test
    fun `three unanswered rows in a row end the run, and the rest wait for the next one`() {
        runBlocking {
            val ids = listOf("A", "B", "C", "D").map { requireNotNull(artist(it).id) }
            coEvery { client.search(any()) } throws MusicBrainzUnavailableException("503 four times")

            service().sweep(ids.toSet()).stored shouldBe 0

            ids.forEach { matchOf(it) shouldBe MusicBrainzMatch.UNCHECKED.name }
            lookups("error") shouldBe 3.0
            coVerify(exactly = 3) { client.search(any()) }
        }
    }

    @Test
    fun `a brownout that answers two rows in three ends the run at its budget, not on failures in a row (#2896)`() {
        runBlocking {
            val ids = ('A'..'I').map { requireNotNull(artist("Act $it").id) }
            val clock = TestTimeSource()
            var calls = 0
            coEvery { client.search(any()) } coAnswers {
                calls++
                if (calls % 3 == 0) {
                    clock += 70.seconds
                    throw MusicBrainzUnavailableException("503 four times")
                }
                clock += 1.seconds
                emptyList()
            }

            val pass = service().sweep(ids.toSet(), clock.markNow() + 2.minutes)

            pass shouldBe LookupPass(owed = 9, stored = 4)
            coVerify(exactly = 6) { client.search(any()) }
            ids.count { matchOf(it) == MusicBrainzMatch.UNCHECKED.name } shouldBe 5
        }
    }

    @Test
    fun `a burst during the head pass costs the head, never the verdict`() {
        runBlocking {
            val id = requireNotNull(artist("Current 93 - Sonic Morgue").id)
            coEvery { client.search("Current 93 - Sonic Morgue") } returns emptyList()
            coEvery { client.search("Current 93") } throws MusicBrainzUnavailableException("503 four times")

            service().sweep(setOf(id)).stored shouldBe 1

            matchOf(id) shouldBe MusicBrainzMatch.NONE.name
            lookups("error") shouldBe 0.0
        }
    }

    @Test
    fun `a rejected MBID is never stored again for that row, and the row stays out of the Discogs queue`() {
        runBlocking {
            val id = requireNotNull(artist("Wilco").id)
            rejectionStore.add(id, BAND)
            coEvery { client.search("Wilco") } returns listOf(candidate("Wilco", BAND, "US"))

            service().sweep(setOf(id)).stored shouldBe 1

            val stored = artistRepository.findById(id).shouldNotBeNull()
            stored.musicbrainzMatch shouldBe MusicBrainzMatch.AMBIGUOUS.name
            stored.musicbrainzId.shouldBeNull()
        }
    }

    @Test
    fun `an MBID another row holds is stored AMBIGUOUS on the newer row, and the holder keeps it (#6549)`() {
        runBlocking {
            val band = requireNotNull(artistRepository.save(ArtistEntity(name = "Boris", slug = "boris-band-6549")).id)
            artistRepository.storeMusicBrainzVerdict(band, MusicBrainzMatch.EXACT.name, SPLIT_BAND)
            val dj = requireNotNull(artistRepository.save(ArtistEntity(name = "Boris", slug = "boris-dj-6549")).id)
            coEvery { client.search("Boris") } returns listOf(candidate("Boris", SPLIT_BAND, "JP"))

            service().sweep(setOf(dj)).stored shouldBe 1

            val storedDj = artistRepository.findById(dj).shouldNotBeNull()
            storedDj.musicbrainzMatch shouldBe MusicBrainzMatch.AMBIGUOUS.name
            storedDj.musicbrainzId.shouldBeNull()
            artistRepository.findById(band).shouldNotBeNull().musicbrainzId shouldBe SPLIT_BAND
        }
    }

    @Test
    fun `a row looked up again keeps the MBID it holds itself (#6549)`() {
        runBlocking {
            val id = requireNotNull(artist("Melvins Band").id)
            artistRepository.storeMusicBrainzVerdict(id, MusicBrainzMatch.EXACT.name, SELF_HELD)
            artistRepository.save(requireNotNull(artistRepository.findById(id)).copy(name = "Melvins"))
            coEvery { client.search("Melvins") } returns listOf(candidate("Melvins", SELF_HELD, "US"))

            service().sweep(setOf(id)).stored shouldBe 1

            val stored = artistRepository.findById(id).shouldNotBeNull()
            stored.musicbrainzMatch shouldBe MusicBrainzMatch.EXACT.name
            stored.musicbrainzId shouldBe SELF_HELD
        }
    }

    @Test
    fun `a status word is stored AMBIGUOUS without a search, so neither the enrichment nor Discogs links it (#5569)`() {
        runBlocking {
            val wird = requireNotNull(artist("WIRD").id)
            val wire = requireNotNull(artist("Wire").id)
            coEvery { client.search("WIRD") } returns listOf(candidate("Wird", BAND, "GB"))
            coEvery { client.search("Wire") } returns listOf(candidate("Wire", "mbid-wire", "GB"))

            service().sweep(setOf(wird, wire)).stored shouldBe 2

            val stored = artistRepository.findById(wird).shouldNotBeNull()
            stored.musicbrainzMatch shouldBe MusicBrainzMatch.AMBIGUOUS.name
            stored.musicbrainzId.shouldBeNull()
            stored.websiteUrl.shouldBeNull()
            stored.bandcampUrl.shouldBeNull()
            coVerify(exactly = 0) { client.search("WIRD") }
            artistRepository.findNeedingMusicBrainzEnrichment(setOf(wird), MusicBrainzProperties().rereadAfter.seconds).toList() shouldBe emptyList()
            discogsRepository.findNeedingDiscogsLookup(setOf(wird)).toList() shouldBe emptyList()
            artistRepository.findById(wire).shouldNotBeNull().musicbrainzId shouldBe "mbid-wire"
        }
    }

    @Test
    fun `a row that times out on every tick waits twice as long after each failure, and a stored verdict ends the wait (#5766)`() {
        runBlocking {
            val id = requireNotNull(artist("Slow Act").id)
            val clock = TestTimeSource()
            val service = service(clock = clock)
            coEvery { client.search(any()) } returns emptyList()
            coEvery { client.search("Slow Act") } throws MusicBrainzUnavailableException("read timeout")
            val tick = 5.5.minutes

            service.sweep(setOf(id))
            clock += tick
            service.sweep(setOf(id))
            clock += tick
            service.sweep(setOf(id))

            coVerify(exactly = 2) { client.search("Slow Act") }
            lookups("error") shouldBe 1.0
            lookups("retry") shouldBe 1.0

            clock += tick
            service.sweep(setOf(id))

            // Three failed tries are one artist's error and two retries, so a quiet day's outage hour cannot fill the share (#7327).
            coVerify(exactly = 3) { client.search("Slow Act") }
            lookups("error") shouldBe 1.0
            lookups("retry") shouldBe 2.0
            matchOf(id) shouldBe MusicBrainzMatch.UNCHECKED.name

            coEvery { client.search("Slow Act") } returns emptyList()
            clock += 19.minutes
            service.sweep(setOf(id))
            coVerify(exactly = 3) { client.search("Slow Act") }

            clock += 1.minutes
            service.sweep(setOf(id))

            coVerify(exactly = 4) { client.search("Slow Act") }
            lookups("error") shouldBe 1.0
            lookups("retry") shouldBe 2.0
            matchOf(id) shouldBe MusicBrainzMatch.NONE.name
        }
    }

    @Test
    fun `disabled means no lookup at all`() {
        runBlocking {
            val id = requireNotNull(artist("Anyone").id)
            val disabled = MusicBrainzLookupService(artistRepository, client, rejectionStore, MusicBrainzProperties(enabled = false), metrics)

            disabled.sweep(setOf(id)) shouldBe LookupPass.OFF

            matchOf(id) shouldBe MusicBrainzMatch.UNCHECKED.name
        }
    }

    private companion object {
        const val BAND = "9e53f84d-ef44-4c16-9677-5fd4d78cbd7d"
        const val SPLIT_BAND = "57652bf8-cfe8-42e7-b9a7-5572a7080d8d"
        const val SELF_HELD = "d4e0f3a1-0000-4000-8000-000000000001"
    }
}
