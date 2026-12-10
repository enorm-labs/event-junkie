package de.norm.events.importing

import de.norm.events.BaseControllerTest
import de.norm.events.artist.ArtistEnrichmentStore
import de.norm.events.artist.ArtistEntity
import de.norm.events.artist.ArtistLeadRepository
import de.norm.events.artist.ArtistRepository
import de.norm.events.enrichment.LookupPass
import de.norm.events.event.DescriptionLanguage
import de.norm.events.translation.TranslationEngine
import de.norm.events.translation.TranslationProperties
import de.norm.events.translation.TranslationRequest
import de.norm.events.translation.TranslationResult
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired

/**
 * The lead translation against a real PostgreSQL, with a scripted engine (#1861). What V344's columns and CHECKs
 * accept, which rows are candidates, and that nothing overwrites an alt are the point.
 */
class ArtistLeadTranslationServiceIntegrationTest : BaseControllerTest() {
    @Autowired
    private lateinit var artistRepository: ArtistRepository

    @Autowired
    private lateinit var store: ArtistEnrichmentStore

    @Autowired
    private lateinit var leads: ArtistLeadRepository

    private val registry = SimpleMeterRegistry()

    /** Answers each request by [answer], and records what it was asked. */
    private class ScriptedEngine(
        override val enabled: Boolean = true,
        private val answer: (TranslationRequest) -> TranslationResult = { TranslationResult.Translated("[${it.to.code}] ${it.text}") }
    ) : TranslationEngine {
        override val id = "scripted"
        val requests = mutableListOf<TranslationRequest>()

        override suspend fun translate(request: TranslationRequest): TranslationResult {
            requests += request
            return answer(request)
        }
    }

    private fun service(engine: TranslationEngine) =
        ArtistLeadTranslationService(leads, engine, TranslationProperties(maxPerRun = 10), ImporterMetrics(registry))

    /** An ensemble the enrichment read and gave a Wikipedia lead in [language]. */
    private suspend fun withLead(
        name: String,
        language: String = "de",
        alt: Map<String, String> = emptyMap()
    ): Long {
        val id = requireNotNull(artistRepository.save(ArtistEntity(name = name, slug = name.lowercase().replace(' ', '-'))).id)
        store.store(
            id,
            mapOf(
                "description" to "$name ist eine Band aus Berlin.",
                "description_language" to language,
                "description_attribution" to "Wikipedia",
                "description_licence_id" to "CC-BY-SA-4.0",
                "description_source_url" to "https://$language.wikipedia.org/wiki/$name"
            ) + alt
        )
        return id
    }

    private suspend fun row(id: Long) = requireNotNull(artistRepository.findById(id))

    @Test
    fun `a one-language lead gets a machine alt in the other language, with the lead's own credit`() {
        runBlocking {
            val id = withLead("Mobius")
            val engine = ScriptedEngine()

            service(engine).sweep() shouldBe LookupPass(owed = 1, stored = 1)

            val artist = row(id)
            artist.descriptionAlt shouldBe "[en] Mobius ist eine Band aus Berlin."
            artist.descriptionAltLanguage shouldBe "en"
            artist.descriptionAltOrigin shouldBe "MACHINE"
            artist.descriptionAltAttribution shouldBe "Wikipedia"
            artist.descriptionAltLicenceId shouldBe "CC-BY-SA-4.0"
            artist.descriptionAltSourceUrl shouldBe "https://de.wikipedia.org/wiki/Mobius"
            engine.requests.single().protectedTerms shouldBe listOf("Mobius")
            engine.requests.single().from shouldBe DescriptionLanguage.GERMAN
            registry.counter("importer.translations", "outcome", "written").count() shouldBe 1.0
        }
    }

    @Test
    fun `an alt from the other wiki is never sent nor overwritten`() {
        runBlocking {
            val id =
                withLead(
                    "Twowiki",
                    alt =
                        mapOf(
                            "description_alt" to "Twowiki is a band from Berlin.",
                            "description_alt_language" to "en",
                            "description_alt_origin" to "WIKIPEDIA",
                            "description_alt_attribution" to "Wikipedia",
                            "description_alt_licence_id" to "CC-BY-SA-4.0",
                            "description_alt_source_url" to "https://en.wikipedia.org/wiki/Twowiki"
                        )
                )
            val engine = ScriptedEngine()

            service(engine).sweep() shouldBe LookupPass(owed = 0, stored = 0)

            engine.requests shouldBe emptyList()
            row(id).descriptionAlt shouldBe "Twowiki is a band from Berlin."
            row(id).descriptionAltOrigin shouldBe "WIKIPEDIA"
        }
    }

    @Test
    fun `a text a person wrote, and a row the enrichment has not read, are not candidates`() {
        runBlocking {
            val own = artistRepository.save(ArtistEntity(name = "Own", slug = "own", description = "Unser eigener Text.", descriptionLanguage = "de"))
            artistRepository.save(
                ArtistEntity(
                    name = "Unread",
                    slug = "unread",
                    description = "Unread ist eine Band.",
                    descriptionLanguage = "de",
                    descriptionAttribution = "Wikipedia",
                    descriptionLicenceId = "CC-BY-SA-4.0",
                    descriptionSourceUrl = "https://de.wikipedia.org/wiki/Unread"
                )
            )
            val engine = ScriptedEngine()

            service(engine).sweep() shouldBe LookupPass(owed = 0, stored = 0)

            engine.requests shouldBe emptyList()
            row(requireNotNull(own.id)).descriptionAlt.shouldBeNull()
        }
    }

    @Test
    fun `a refused lead is marked and not sent again, and a failed call is tried again`() {
        runBlocking {
            val refused = withLead("Refused")
            val failed = withLead("Failed", language = "en")
            val engine =
                ScriptedEngine { request ->
                    if (request.protectedTerms == listOf("Refused")) TranslationResult.Rejected else TranslationResult.Failed
                }

            service(engine).sweep() shouldBe LookupPass(owed = 2, stored = 1)
            row(refused).descriptionAltRefusedHash shouldBe DescriptionLanguage.hash("Refused ist eine Band aus Berlin.")
            row(refused).descriptionAlt.shouldBeNull()
            row(failed).descriptionAltRefusedHash.shouldBeNull()

            engine.requests.clear()
            service(engine).sweep() shouldBe LookupPass(owed = 1, stored = 0)
            engine.requests.map { it.protectedTerms } shouldBe listOf(listOf("Failed"))
        }
    }

    @Test
    fun `a switched-off engine is never asked`() {
        runBlocking {
            withLead("Quiet")
            val engine = ScriptedEngine(enabled = false)

            service(engine).sweep() shouldBe LookupPass.OFF

            engine.requests shouldBe emptyList()
        }
    }
}
