package de.norm.events.importing

import de.norm.events.BaseControllerTest
import de.norm.events.common.BERLIN
import de.norm.events.event.EventRepository
import de.norm.events.event.SpokenLanguage
import de.norm.events.scraper.ScrapedEvent
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import java.time.LocalDate

/**
 * The spoken language through the upsert into a real PostgreSQL (#2523): the `text[]` column, its
 * checks, and change detection over a list.
 */
class SpokenLanguageIntegrationTest : BaseControllerTest() {
    @Autowired
    private lateinit var eventUpsertService: EventUpsertService

    @Autowired
    private lateinit var eventRepository: EventRepository

    private var venueId: Long = 0
    private var eventSourceId: Long = 0
    private val venueSlug = "the-wall-comedy-club"
    private val date: LocalDate = LocalDate.now(BERLIN).plusDays(7)

    @BeforeEach
    fun setUpFixtures() {
        runBlocking {
            val seeded = seedSource(name = "The Wall", slug = venueSlug, sourceType = "THE_WALL", url = "https://thewallcomedy.de/")
            venueId = seeded.venueId
            eventSourceId = seeded.sourceId
        }
    }

    private fun comedy(
        slug: String,
        title: String,
        type: String = "COMEDY"
    ) = ScrapedEvent(
        title = title,
        eventDate = date,
        sourceId = "the_wall:$slug",
        sourceUrl = "https://thewallcomedy.de/$slug",
        eventType = type
    )

    private suspend fun upsert(vararg events: ScrapedEvent) = eventUpsertService.upsertAndCleanup(events.toList(), venueId, venueSlug, eventSourceId)

    @Test
    fun `stores the languages as an array, and a re-import of the same show changes nothing`() {
        runBlocking {
            val shows =
                arrayOf(
                    comedy("after-party", "After Party Comedy: Stand-Up in English Sundays 6pm at The Wall"),
                    comedy("appartheit", "IT’S CALLED APPARTHEIT – German & English Stand-up Comedy"),
                    comedy("film", "Paris, Texas (OmU)", type = "SCREENING"),
                    comedy("unsaid", "Mixed Show")
                )
            upsert(*shows).inserted shouldBe 4

            val stored = eventRepository.findAll().toList().associateBy { it.sourceId }
            stored.getValue("the_wall:after-party").spokenLanguages shouldBe listOf("en")
            stored.getValue("the_wall:appartheit").spokenLanguages shouldBe listOf("de", "en")
            stored.getValue("the_wall:film").subtitleLanguage shouldBe "de"
            stored.getValue("the_wall:unsaid").spokenLanguages shouldBe null

            val again = upsert(*shows)
            again.updated shouldBe 0
            again.skipped shouldBe 4
        }
    }

    @Test
    fun `the house language reaches the row only where the show names none`() {
        runBlocking {
            val shows =
                listOf(
                    comedy("unsaid", "Mixed Show"),
                    comedy("german", "Laughing Matter – auf Deutsch"),
                    comedy("gig", "Songs for a Sunday", type = "CONCERT")
                ).map { it.copy(houseLanguage = SpokenLanguage.ENGLISH) }
            upsert(*shows.toTypedArray()).inserted shouldBe 3

            val stored = eventRepository.findAll().toList().associateBy { it.sourceId }
            stored.getValue("the_wall:unsaid").spokenLanguages shouldBe listOf("en")
            stored.getValue("the_wall:german").spokenLanguages shouldBe listOf("de")
            stored.getValue("the_wall:gig").spokenLanguages shouldBe null
        }
    }
}
