package de.norm.events.importing

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import de.norm.events.BaseControllerTest
import de.norm.events.artist.ArtistEntity
import de.norm.events.artist.ArtistRepository
import de.norm.events.event.EventArtistRepository
import de.norm.events.event.EventEntity
import de.norm.events.event.EventRepository
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Autowired
import java.time.LocalDate

/**
 * Two acts whose names fold to one slug, through the real resolution against PostgreSQL (#2942, #2954).
 *
 * A unit test of `artistSlugFor` proves the map. Only the merge path proves that the lookup, the insert and the
 * association all use it: one of them slugging the plain name would put the second act back on the first act's row.
 */
class AssociationSyncArtistSlugOverrideIntegrationTest : BaseControllerTest() {
    @Autowired
    private lateinit var associationSyncService: AssociationSyncService

    @Autowired
    private lateinit var eventRepository: EventRepository

    @Autowired
    private lateinit var eventArtistRepository: EventArtistRepository

    @Autowired
    private lateinit var artistRepository: ArtistRepository

    // Block bodies, not `= runBlocking { … }`: an expression body whose last statement returns
    // non-Unit makes JUnit silently skip the test.
    @Test
    fun `Göre and Gore end on two rows, each billed by its own venue`() {
        runBlocking {
            val ufo = persistEvent("ufo:2026-10-13-i-prevail")
            associationSyncService.resolveAndSyncAssociations(listOf(ufo), listOf(scraped(ufo, "Gore")))
            val monarch = persistEvent("monarch:2026-10-09-gore")
            associationSyncService.resolveAndSyncAssociations(listOf(monarch), listOf(scraped(monarch, "GÖRE")))

            billedSlugs(ufo) shouldContainExactly listOf("gore")
            billedSlugs(monarch) shouldContainExactly listOf("goere")
            artistRepository.findBySlug("goere")?.name shouldBe "Göre"
            artistRepository.findBySlug("gore")?.name shouldBe "Gore"
        }
    }

    @Test
    fun `Maschinenhaus's moé leaves the DJ moe dot that Gretchen and migas bill`() {
        runBlocking {
            val gretchen = persistEvent("gretchen:3635")
            associationSyncService.resolveAndSyncAssociations(listOf(gretchen), listOf(scraped(gretchen, "moe.")))
            val maschinenhaus = persistEvent("maschinenhaus:-P4skis7gSwqEw2uywwZ")
            associationSyncService.resolveAndSyncAssociations(listOf(maschinenhaus), listOf(scraped(maschinenhaus, "moé")))
            val migas = persistEvent("migas:moe")
            associationSyncService.resolveAndSyncAssociations(listOf(migas), listOf(scraped(migas, "moe")))

            billedSlugs(gretchen) shouldContainExactly listOf("moe")
            billedSlugs(migas) shouldContainExactly listOf("moe")
            billedSlugs(maschinenhaus) shouldContainExactly listOf("moe-2")
            artistRepository.findBySlug("moe-2")?.name shouldBe "moé"
            artistRepository.findBySlug("moe")?.name shouldBe "moe."
        }
    }

    @Test
    fun `two acts with exactly one name end on two rows, by the source that bills each (#2954)`() {
        runBlocking {
            val weisseHase = persistEvent("derweissehase:2026-10-10-maschine")
            associationSyncService.resolveAndSyncAssociations(listOf(weisseHase), listOf(scraped(weisseHase, "Maschine")))
            val admiralspalast = persistEvent("admiralspalast:2026-10-24-maschine")
            associationSyncService.resolveAndSyncAssociations(listOf(admiralspalast), listOf(scraped(admiralspalast, "MASCHINE")))
            // A second import changes nothing: the scoped slug is looked up, not created again.
            associationSyncService.resolveAndSyncAssociations(listOf(admiralspalast), listOf(scraped(admiralspalast, "Maschine")))

            billedSlugs(weisseHase) shouldContainExactly listOf("maschine")
            billedSlugs(admiralspalast) shouldContainExactly listOf("maschine-2")
            artistRepository.findBySlug("maschine-2")?.name shouldBe "Maschine"
        }
    }

    @Test
    fun `Boris at Berghain, Der Weisse Hase and Duncker bills each club's row, and the band keeps boris (#6530)`() {
        runBlocking {
            val sourceIds =
                listOf("binuu:2026-10-30-boris", "berghain:12480", "der_weisse_hase:2026-12-19-damonenball", "duncker:2026-12-15-dark-monday")
            val events = sourceIds.associateWith { persistEvent(it) }
            events.values.forEach { associationSyncService.resolveAndSyncAssociations(listOf(it), listOf(scraped(it, "Boris"))) }

            events.mapValues { (_, event) -> billedSlugs(event) } shouldBe
                mapOf(
                    "binuu:2026-10-30-boris" to listOf("boris"),
                    "berghain:12480" to listOf("boris-berghain"),
                    "der_weisse_hase:2026-12-19-damonenball" to listOf("boris-weisser-hase"),
                    "duncker:2026-12-15-dark-monday" to listOf("boris-duncker")
                )
            listOf("boris-berghain", "boris-weisser-hase", "boris-duncker").forEach { artistRepository.findBySlug(it)?.name shouldBe "Boris" }
        }
    }

    @Test
    fun `Spy at Schokoladen and Neue Zukunft bills a row each, and Duncker's DJ keeps spy (#7275)`() {
        runBlocking {
            val sourceIds = listOf("duncker:1903161600687863", "schokoladen:e20270115", "neue_zukunft:0292de53")
            val events = sourceIds.associateWith { persistEvent(it) }
            events.values.forEach { associationSyncService.resolveAndSyncAssociations(listOf(it), listOf(scraped(it, "Spy"))) }

            events.mapValues { (_, event) -> billedSlugs(event) } shouldBe
                mapOf(
                    "duncker:1903161600687863" to listOf("spy"),
                    "schokoladen:e20270115" to listOf("spy-2"),
                    "neue_zukunft:0292de53" to listOf("spy-3")
                )
        }
    }

    @Test
    fun `a billed name that reaches a row differing only by accents is logged at WARN`() {
        runBlocking {
            artistRepository.save(ArtistEntity(name = "Rosalia", slug = "rosalia"))
            val event = persistEvent("accent:1")

            val warnings =
                warningsDuring {
                    associationSyncService.resolveAndSyncAssociations(listOf(event), listOf(scraped(event, "Rosalía")))
                }

            billedSlugs(event) shouldContainExactly listOf("rosalia")
            warnings shouldContainExactly
                listOf(
                    "Billed 'Rosalía' resolved to artist 'Rosalia' (rosalia): the names differ only by accents. " +
                        "A different act needs an ARTIST_SLUG_OVERRIDES entry"
                )
        }
    }

    @Test
    fun `a name differing only by case is not an accent warning`() {
        runBlocking {
            artistRepository.save(ArtistEntity(name = "Green Lung", slug = "green-lung"))
            val event = persistEvent("case:1")

            warningsDuring {
                associationSyncService.resolveAndSyncAssociations(listOf(event), listOf(scraped(event, "GREEN LUNG")))
            }.shouldBeEmpty()
        }
    }

    @Test
    fun `a composed billing reaches the decomposed stored name without an accent warning (#6175)`() {
        runBlocking {
            val stored = artistRepository.save(ArtistEntity(name = "Núria", slug = "nuria"))
            val event = persistEvent("nfc:1")

            warningsDuring {
                associationSyncService.resolveAndSyncAssociations(listOf(event), listOf(scraped(event, "Núria")))
            }.shouldBeEmpty()

            billedSlugs(event) shouldContainExactly listOf("nuria")
            artistRepository.findBySlug("nuria")?.id shouldBe stored.id
        }
    }

    @Test
    fun `a decomposed billing is stored composed and keeps its slug override (#6175)`() {
        runBlocking {
            val event = persistEvent("monarch:nfd")
            associationSyncService.resolveAndSyncAssociations(listOf(event), listOf(scraped(event, "Göre")))

            billedSlugs(event) shouldContainExactly listOf("goere")
            artistRepository.findBySlug("goere")?.name shouldBe "Göre"
        }
    }

    private suspend fun warningsDuring(block: suspend () -> Unit): List<String> {
        val logger = LoggerFactory.getLogger(ArtistAssociationSync::class.java) as Logger
        val appender = ListAppender<ILoggingEvent>().apply { start() }
        logger.addAppender(appender)
        try {
            block()
        } finally {
            logger.detachAppender(appender)
        }
        return appender.list.filter { it.level == Level.WARN && "differ only by accents" in it.formattedMessage }.map { it.formattedMessage }
    }

    private suspend fun persistEvent(sourceId: String): EventEntity {
        val venueId = seedVenue("Venue $sourceId", "venue-${sourceId.replace(':', '-')}")
        return eventRepository.save(
            EventEntity(
                venueId = venueId,
                title = sourceId,
                slug = sourceId.replace(':', '-'),
                eventDate = LocalDate.of(2026, 10, 9),
                sourceId = sourceId
            )
        )
    }

    private fun scraped(
        event: EventEntity,
        artist: String
    ) = ScrapedEvent(
        title = event.title,
        eventDate = event.eventDate,
        sourceId = event.sourceId,
        sourceUrl = "https://example.com/event",
        eventType = "CONCERT",
        status = "SCHEDULED",
        artists = listOf(ScrapedArtist(name = artist))
    )

    private suspend fun billedSlugs(event: EventEntity): List<String> =
        eventArtistRepository
            .findByEventIdIn(listOf(requireNotNull(event.id)))
            .toList()
            .map { requireNotNull(artistRepository.findById(it.artistId)).slug }
}
