package de.norm.events.importing

import de.norm.events.artist.ArtistEntity
import de.norm.events.artist.ArtistOccupationRepository
import de.norm.events.enrichment.LookupPass
import de.norm.events.importing.ArtistComedianByNameService.Companion.isComedian
import de.norm.events.wikimedia.WikidataPerson
import de.norm.events.wikimedia.WikimediaClient
import de.norm.events.wikimedia.WikimediaProperties
import de.norm.events.wikimedia.WikimediaUnavailableException
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset

/** ADR-063: the comedian flag by exact name, one human comedian or one German, Austrian or Swiss one. */
class ArtistComedianByNameServiceTest {
    private fun person(
        id: String,
        label: String,
        human: Boolean = true,
        occupation: String = "Q245068",
        citizenship: String = "Q183"
    ) = WikidataPerson(
        id = id,
        labels = setOf(label),
        instanceOf = if (human) setOf(WikidataPerson.HUMAN) else setOf("Q16334295"),
        occupations = setOf(occupation),
        citizenships = setOf(citizenship)
    )

    @Test
    fun `one human comedian whose label is the name is a comedian, folded as ADR-031 folds`() {
        isComedian("Olaf Schubert", listOf(person("Q1", "Olaf Schubert"))) shouldBe true
        isComedian("OLAF SCHUBERT", listOf(person("Q1", "Olaf Schubert"))) shouldBe true
        isComedian("Torsten Strater", listOf(person("Q1", "Torsten Sträter"))) shouldBe true
    }

    @Test
    fun `no hit, a label that only shares a prefix, a group or a musician is no comedian`() {
        isComedian("Olaf Schubert", emptyList()) shouldBe false
        isComedian("Olaf Schubert", listOf(person("Q1", "Olaf Schubert Jr."))) shouldBe false
        isComedian("Olaf Schubert", listOf(person("Q1", "Olaf Schubert", human = false))) shouldBe false
        isComedian("Olaf Schubert", listOf(person("Q1", "Olaf Schubert", occupation = "Q639669"))) shouldBe false
    }

    @Test
    fun `several namesakes are narrowed to one German, Austrian or Swiss citizen`() {
        val us = person("Q1", "Chris Tall", citizenship = "Q30")
        isComedian("Chris Tall", listOf(us, person("Q2", "Chris Tall", citizenship = "Q40"))) shouldBe true
        isComedian("Chris Tall", listOf(us, person("Q2", "Chris Tall", citizenship = "Q145"))) shouldBe false
        isComedian("Chris Tall", listOf(person("Q2", "Chris Tall"), person("Q3", "Chris Tall", citizenship = "Q39"))) shouldBe false
    }

    @Test
    fun `a namesake who is no comedian does not count against the one who is`() {
        isComedian("Kim Müller", listOf(person("Q1", "Kim Müller", occupation = "Q82955"), person("Q2", "Kim Müller"))) shouldBe true
    }

    private val occupations: ArtistOccupationRepository = mockk(relaxed = true)
    private val wikimedia: WikimediaClient = mockk()
    private val now = Instant.parse("2026-12-14T12:00:00Z")

    private fun service(properties: WikimediaProperties = WikimediaProperties()) =
        ArtistComedianByNameService(occupations, wikimedia, properties, Clock.fixed(now, ZoneOffset.UTC))

    @Test
    fun `the sweep stores the verdict with its stamp, and asks for the rows read before the reread interval`() =
        runTest {
            every { occupations.findComedianByNameReads(any(), any()) } returns
                flowOf(ArtistEntity(id = 1, name = "Olaf Schubert", slug = "olaf-schubert"), ArtistEntity(id = 2, name = "Nobody", slug = "nobody"))
            coEvery { wikimedia.peopleNamed("Olaf Schubert", PerformerTyping.COMEDY_OCCUPATIONS) } returns listOf(person("Q1", "Olaf Schubert"))
            coEvery { wikimedia.peopleNamed("Nobody", any()) } returns emptyList()

            service().sweep() shouldBe LookupPass(owed = 2, stored = 2)

            coVerify { occupations.findComedianByNameReads(100, now.minus(Duration.ofDays(90))) }
            coVerify { occupations.storeComedianByName(1, true, now) }
            coVerify { occupations.storeComedianByName(2, false, now) }
        }

    @Test
    fun `a failed search stores nothing, and a switched-off read asks for no rows`() =
        runTest {
            every { occupations.findComedianByNameReads(any(), any()) } returns flowOf(ArtistEntity(id = 1, name = "Olaf Schubert", slug = "olaf-schubert"))
            coEvery { wikimedia.peopleNamed(any(), any()) } throws WikimediaUnavailableException("503")

            service().sweep() shouldBe LookupPass(owed = 1, stored = 0)
            service(WikimediaProperties(enabled = false)).sweep() shouldBe LookupPass.OFF

            coVerify(exactly = 0) { occupations.storeComedianByName(any(), any(), any()) }
            coVerify(exactly = 1) { occupations.findComedianByNameReads(any(), any()) }
        }
}
