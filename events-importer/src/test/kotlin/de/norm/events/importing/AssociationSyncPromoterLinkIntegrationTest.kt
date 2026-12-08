package de.norm.events.importing

import de.norm.events.BaseControllerTest
import de.norm.events.event.EventEntity
import de.norm.events.event.EventPromoterRepository
import de.norm.events.event.EventRepository
import de.norm.events.promoter.PromoterEntity
import de.norm.events.promoter.PromoterRepository
import de.norm.events.scraper.ScrapedEvent
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import java.time.LocalDate

/** A promoter a venue gives only as a link, credited by the stored promoter with that site. */
class AssociationSyncPromoterLinkIntegrationTest : BaseControllerTest() {
    @Autowired
    private lateinit var associationSyncService: AssociationSyncService

    @Autowired
    private lateinit var eventRepository: EventRepository

    @Autowired
    private lateinit var eventPromoterRepository: EventPromoterRepository

    @Autowired
    private lateinit var promoterRepository: PromoterRepository

    // Block bodies: an expression body that returns non-Unit makes JUnit skip the test.
    @Test
    fun `a link to a stored promoter's site credits that promoter`() {
        runBlocking {
            promoterRepository.save(PromoterEntity(name = "Linkwerk", slug = "linkwerk", websiteUrl = "https://www.linked-konzerte.example/"))
            val event = persistEvent("linked:1")

            sync(event, "https://linked-konzerte.example/konzerte/show-26")

            credits(event) shouldContainExactly listOf("linkwerk")
        }
    }

    @Test
    fun `a link no stored promoter has credits nobody and creates no row`() {
        runBlocking {
            val before = promoterRepository.count()
            val event = persistEvent("linked:2")

            sync(event, "https://unknown-promoter.example/show")

            credits(event).shouldBeEmpty()
            promoterRepository.count() shouldBe before
        }
    }

    @Test
    fun `a profile on a shared host or a host two promoters share credits nobody`() {
        runBlocking {
            promoterRepository.save(PromoterEntity(name = "Profile Crew", slug = "profile-crew", websiteUrl = "https://social.example/profile-crew/"))
            promoterRepository.save(PromoterEntity(name = "Twin One", slug = "twin-one", websiteUrl = "https://twins.example"))
            promoterRepository.save(PromoterEntity(name = "Twin Two", slug = "twin-two", websiteUrl = "https://twins.example/"))
            val event = persistEvent("linked:3")

            sync(event, "https://social.example/profile-crew/", "https://twins.example/show")

            credits(event).shouldBeEmpty()
        }
    }

    @Test
    fun `a link credits its promoter beside the presenters the page names`() {
        runBlocking {
            promoterRepository.save(PromoterEntity(name = "Besidewerk", slug = "besidewerk", websiteUrl = "https://beside.example"))
            val event = persistEvent("linked:4")

            sync(event, "https://beside.example/tour", presenters = listOf("Media Partner"))

            credits(event).sorted() shouldContainExactly listOf("besidewerk", "media-partner")
        }
    }

    private suspend fun sync(
        event: EventEntity,
        vararg links: String,
        presenters: List<String> = emptyList()
    ) {
        associationSyncService.resolveAndSyncAssociations(
            listOf(event),
            listOf(
                ScrapedEvent(
                    title = "Test Event",
                    eventDate = LocalDate.of(2026, 12, 31),
                    sourceId = event.sourceId,
                    sourceUrl = "https://venue.example/event",
                    eventType = "CONCERT",
                    status = "SCHEDULED",
                    promoters = presenters,
                    promoterLinks = links.toList()
                )
            )
        )
    }

    private suspend fun credits(event: EventEntity): List<String> {
        val ids = eventPromoterRepository.findByEventIdIn(listOf(requireNotNull(event.id))).toList().map { it.promoterId }
        return promoterRepository.findAllById(ids).toList().map { it.slug }
    }

    private suspend fun persistEvent(sourceId: String): EventEntity {
        val venueId = seedVenue("Test Venue", "test-venue-${sourceId.replace(':', '-')}")
        return eventRepository.save(
            EventEntity(
                venueId = venueId,
                title = "Test Event",
                slug = "test-event-${sourceId.replace(':', '-')}",
                eventDate = LocalDate.of(2026, 12, 31),
                sourceId = sourceId
            )
        )
    }
}
