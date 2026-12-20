package de.norm.events.importing

import de.norm.events.BaseControllerTest
import de.norm.events.common.BERLIN
import de.norm.events.event.EventEntity
import de.norm.events.event.EventRepository
import de.norm.events.event.getAdminEvent
import de.norm.events.event.putAdminEvent
import de.norm.events.event.toRequest
import de.norm.events.scraper.ScrapedEvent
import io.kotest.matchers.maps.shouldBeEmpty
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.reactive.awaitFirstOrNull
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import java.time.LocalDate

/**
 * `event_slug_alias` against a real PostgreSQL (#5560): a retitle by an import or an admin edit keeps
 * the old slug for the same event, and a live slug always wins over an alias.
 */
class EventSlugAliasIntegrationTest : BaseControllerTest() {
    @Autowired
    private lateinit var eventUpsertService: EventUpsertService

    @Autowired
    private lateinit var eventRepository: EventRepository

    private var venueId: Long = 0
    private var eventSourceId: Long = 0
    private val venueSlug = "uber-arena"
    private val date: LocalDate = LocalDate.now(BERLIN).plusDays(7)

    @BeforeEach
    fun setUpFixtures() {
        runBlocking {
            val seeded = seedSource(name = "Uber Arena", slug = venueSlug, sourceType = "UBER_ARENA", url = "https://www.uber-arena.de/")
            venueId = seeded.venueId
            eventSourceId = seeded.sourceId
        }
    }

    private fun scraped(
        title: String,
        sourceId: String = "uber:2962"
    ) = ScrapedEvent(
        title = title,
        eventType = "CONCERT",
        eventDate = date,
        sourceId = sourceId,
        sourceUrl = "https://www.uber-arena.de/events/$sourceId"
    )

    private suspend fun importAll(vararg events: ScrapedEvent) = eventUpsertService.upsertAndCleanup(events.toList(), venueId, venueSlug, eventSourceId)

    private suspend fun stored(sourceId: String = "uber:2962"): EventEntity = eventRepository.findBySourceIdIn(listOf(sourceId)).toList().single()

    private suspend fun aliases(): Map<String, Long> =
        databaseClient
            .sql("SELECT slug, event_id FROM events.event_slug_alias")
            .map { row -> requireNotNull(row.get("slug", String::class.java)) to requireNotNull(row.get("event_id", Long::class.javaObjectType)) }
            .all()
            .collectList()
            .awaitFirstOrNull()
            .orEmpty()
            .toMap()

    @Test
    fun `an import that retitles an event keeps each former slug for the same id`(): Unit =
        runBlocking {
            importAll(scraped("Wird"))
            val first = stored()
            importAll(scraped("Konstantinos Argiros"))
            val second = stored()
            importAll(scraped("Konstantinos Argiros Live"))

            second.id shouldBe first.id
            stored().id shouldBe first.id
            aliases() shouldBe mapOf(first.slug to first.id, second.slug to first.id)
        }

    @Test
    fun `a cancellation written into the title keeps the row and its slug, also where the title keys the source id`(): Unit =
        runBlocking {
            importAll(scraped("Jane Mumford"))
            val announced = stored()

            importAll(scraped("Jane Mumford - Fällt aus!"))
            val cancelled = stored()
            importAll(scraped("Jane Mumford - Fällt aus!", sourceId = "uber:jane-mumford-faellt-aus"))
            val rekeyed = stored("uber:jane-mumford-faellt-aus")

            cancelled.status shouldBe "CANCELLED"
            listOf(cancelled, rekeyed).map { it.id to it.slug } shouldBe List(2) { announced.id to announced.slug }
            aliases().shouldBeEmpty()
        }

    @Test
    fun `an unchanged import keeps no alias`(): Unit =
        runBlocking {
            importAll(scraped("Wird"))
            importAll(scraped("Wird"))

            aliases().shouldBeEmpty()
        }

    @Test
    fun `an event that takes a former slug as its live slug removes the alias`(): Unit =
        runBlocking {
            importAll(scraped("Wird"))
            val oldSlug = stored().slug
            importAll(scraped("Konstantinos Argiros"))
            aliases().keys shouldBe setOf(oldSlug)

            importAll(scraped("Konstantinos Argiros"), scraped("Wird", sourceId = "uber:3001"))

            stored("uber:3001").slug shouldBe oldSlug
            aliases().shouldBeEmpty()
        }

    @Test
    fun `a retitle back to a former slug takes it back and keeps the one it left`(): Unit =
        runBlocking {
            importAll(scraped("Wird"))
            val first = stored()
            importAll(scraped("Konstantinos Argiros"))
            val second = stored()
            importAll(scraped("Wird"))

            stored().slug shouldBe first.slug
            aliases() shouldBe mapOf(second.slug to first.id)
        }

    @Test
    fun `a deleted event takes its aliases with it`(): Unit =
        runBlocking {
            importAll(scraped("Wird"))
            importAll(scraped("Konstantinos Argiros"))
            eventRepository.deleteById(requireNotNull(stored().id))

            aliases().shouldBeEmpty()
        }

    @Test
    fun `an admin edit that changes the title keeps the old slug`(): Unit =
        runBlocking {
            importAll(scraped("Wird"))
            val before = stored()
            val id = requireNotNull(before.id)
            val edited = webTestClient.putAdminEvent(id, webTestClient.getAdminEvent(id).toRequest().copy(title = "Konstantinos Argiros"))

            edited.slug shouldBe "$date-$venueSlug-konstantinos-argiros"
            aliases() shouldBe mapOf(before.slug to id)
        }

    @Test
    fun `an admin edit back to a former slug takes it back`(): Unit =
        runBlocking {
            importAll(scraped("Wird"))
            val before = stored()
            val id = requireNotNull(before.id)
            webTestClient.putAdminEvent(id, webTestClient.getAdminEvent(id).toRequest().copy(title = "Konstantinos Argiros"))
            val back = webTestClient.putAdminEvent(id, webTestClient.getAdminEvent(id).toRequest().copy(title = "Wird"))

            back.slug shouldBe before.slug
            aliases() shouldBe mapOf("$date-$venueSlug-konstantinos-argiros" to id)
        }
}
