package de.norm.events.importing

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import de.norm.events.BaseControllerTest
import de.norm.events.common.BERLIN
import de.norm.events.event.ArtistRole
import de.norm.events.event.EventArtistRequest
import de.norm.events.event.EventRepository
import de.norm.events.event.EventResponse
import de.norm.events.event.EventType
import de.norm.events.event.getAdminEvent
import de.norm.events.event.putAdminEvent
import de.norm.events.event.toRequest
import de.norm.events.festival.FestivalRequest
import de.norm.events.festival.FestivalResponse
import de.norm.events.scraper.LogFields
import de.norm.events.scraper.ScrapedArtist
import de.norm.events.scraper.ScrapedEvent
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.web.reactive.server.expectBody
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.util.Optional

/**
 * ADR-042 through the admin API and the importer merge against a real PostgreSQL: a hand edit pins
 * what it changes, the import keeps a pinned column and join table and updates the rest, and a
 * removed pin takes the source's value at the next import.
 */
class PinnedFieldImportIntegrationTest : BaseControllerTest() {
    @Autowired
    private lateinit var eventUpsertService: EventUpsertService

    @Autowired
    private lateinit var eventRepository: EventRepository

    private var venueId: Long = 0
    private var eventSourceId: Long = 0
    private val venueSlug = "astra-kulturhaus"
    private val date: LocalDate = LocalDate.now(BERLIN).plusDays(7)

    @BeforeEach
    fun setUpFixtures() {
        runBlocking {
            val seeded =
                seedSource(
                    name = "Astra",
                    slug = venueSlug,
                    sourceType = "ASTRA",
                    url = "https://www.astra-berlin.de/",
                    venueId = seedVenue("Astra Kulturhaus", venueSlug)
                )
            venueId = seeded.venueId
            eventSourceId = seeded.sourceId
        }
    }

    /** The show as the venue publishes it. */
    private fun published(
        priceNote: String = "Presale only",
        genre: String? = "Punk"
    ) = ScrapedEvent(
        title = "The Adicts",
        eventType = "CONCERT",
        eventDate = date,
        startTime = LocalTime.of(20, 0),
        sourceId = "astra:the-adicts",
        sourceUrl = "https://www.astra-berlin.de/events/the-adicts",
        genre = genre,
        priceNote = priceNote,
        artists = listOf(ScrapedArtist("The Adicts", ArtistRole.HEADLINER), ScrapedArtist("Maid of Ace", ArtistRole.SUPPORT)),
        promoters = listOf("Loft Concerts")
    )

    private suspend fun import(event: ScrapedEvent) = eventUpsertService.upsertAndCleanup(listOf(event), venueId, venueSlug, eventSourceId)

    private suspend fun storedId(): Long =
        requireNotNull(
            eventRepository
                .findBySourceIdIn(listOf("astra:the-adicts"))
                .toList()
                .single()
                .id
        )

    @Test
    fun `an edit pins what it changes, the import keeps the pins and updates the rest, and an unpinned field follows the source again`(): Unit =
        runBlocking {
            import(published())
            val id = storedId()
            val before = webTestClient.getAdminEvent(id)
            val headliner = before.artists.single { it.billingOrder == 0 }

            val edited =
                webTestClient.putAdminEvent(
                    id,
                    before.toFullRequest().copy(
                        title = "The Adicts (live)",
                        genre = "Ska",
                        artists = listOf(EventArtistRequest(headliner.artistId, headliner.role, 0, headliner.stage))
                    )
                )
            edited.pinnedFields shouldContainExactlyInAnyOrder listOf("title", "genre", "lineup", "genres")

            val (outcome, lines) = capturingLogs { import(published(priceNote = "Box office only")) }

            outcome.pinsKept shouldBe 4
            val kept = lines.filter { it.level == Level.DEBUG && it.formattedMessage.startsWith("Kept the pinned") }
            kept.map { it.formattedMessage.substringAfter("pinned ").substringBefore(" of") } shouldContainExactlyInAnyOrder
                listOf("title", "genre", "lineup", "genres")
            kept.forEach { line -> line.keyValuePairs.single { it.key == LogFields.EVENT_ID }.value shouldBe id }
            lines.count { it.level == Level.INFO && it.formattedMessage.startsWith("Kept 4 pinned field(s)") } shouldBe 1
            val stored = webTestClient.getAdminEvent(id)
            stored.title shouldBe "The Adicts (live)"
            stored.slug shouldBe edited.slug
            stored.genre shouldBe "Ska"
            stored.genreTags shouldBe listOf("Ska")
            stored.artists.map { it.artistId } shouldBe listOf(headliner.artistId)
            stored.priceNote shouldBe "Box office only"
            stored.promoterIds shouldBe before.promoterIds
            stored.pinnedFields shouldContainExactlyInAnyOrder listOf("title", "genre", "lineup", "genres")

            unpin(id, "title")
            unpin(id, "lineup")
            webTestClient.getAdminEvent(id).pinnedFields shouldContainExactlyInAnyOrder listOf("genre", "genres")

            import(published(priceNote = "Box office only")).pinsKept shouldBe 2
            val released = webTestClient.getAdminEvent(id)
            released.title shouldBe "The Adicts"
            released.artists.size shouldBe 2
            released.genre shouldBe "Ska"
        }

    @Test
    fun `an edit that changes nothing pins nothing, an unknown pin is refused, and a missing pin is no error`(): Unit =
        runBlocking {
            import(published())
            val id = storedId()

            webTestClient.putAdminEvent(id, webTestClient.getAdminEvent(id).toFullRequest()).pinnedFields shouldBe emptyList()

            webTestClient
                .delete()
                .uri("/api/admin/events/$id/pins/sourceId")
                .exchange()
                .expectStatus()
                .isBadRequest
            unpin(id, "title")
        }

    @Test
    fun `an edit of the lineup keeps a derived genre tag and pins no genres`(): Unit =
        runBlocking {
            // A second show of the headliner carries the source tag the first one derives.
            val tagged = published(genre = "Punk").copy(title = "The Adicts II", sourceId = "astra:the-adicts-2", eventDate = date.plusDays(1))
            eventUpsertService.upsertAndCleanup(listOf(published(genre = null), tagged), venueId, venueSlug, eventSourceId)
            val id = storedId()
            val before = webTestClient.getAdminEvent(id)
            before.genreTags shouldBe listOf("Punk")
            val headliner = before.artists.single { it.billingOrder == 0 }

            val edited =
                webTestClient.putAdminEvent(
                    id,
                    before.toFullRequest().copy(artists = listOf(EventArtistRequest(headliner.artistId, headliner.role, 0, headliner.stage)))
                )

            edited.pinnedFields shouldBe listOf("lineup")
            edited.genreTags shouldBe listOf("Punk")
            webTestClient.getAdminEvent(id).genreTags shouldBe listOf("Punk")
        }

    // #6707 — a concert names no language, so only the pin keeps the hand-set one.
    @Test
    fun `hand-set spoken languages pin, a PUT that leaves them out keeps them, the import keeps them, and an unknown code is refused`(): Unit =
        runBlocking {
            import(published())
            val id = storedId()
            val before = webTestClient.getAdminEvent(id)
            before.spokenLanguages shouldBe emptyList()

            val edited = webTestClient.putAdminEvent(id, before.toFullRequest().copy(spokenLanguages = listOf("ru")))
            edited.spokenLanguages shouldBe listOf("ru")
            edited.pinnedFields shouldBe listOf("spokenLanguages")
            eventRepository.findById(id)!!.spokenLanguages shouldBe listOf("ru")

            webTestClient.putAdminEvent(id, edited.toFullRequest().copy(spokenLanguages = null)).spokenLanguages shouldBe listOf("ru")

            import(published(priceNote = "Box office only")).pinsKept shouldBe 1
            webTestClient.getAdminEvent(id).also {
                it.priceNote shouldBe "Box office only"
                it.spokenLanguages shouldBe listOf("ru")
            }

            webTestClient
                .put()
                .uri("/api/admin/events/$id")
                .bodyValue(edited.toFullRequest().copy(spokenLanguages = listOf("ru", "xx")))
                .exchange()
                .expectStatus()
                .isBadRequest
            webTestClient.getAdminEvent(id).spokenLanguages shouldBe listOf("ru")
        }

    // #6753 — this source sets no extra type, so the import keeps it whether pinned or not.
    @Test
    fun `hand-set extra types are stored once each in type order without the primary, pin, and survive a PUT that leaves them out and the import`(): Unit =
        runBlocking {
            import(published())
            val id = storedId()
            val before = webTestClient.getAdminEvent(id)
            before.extraEventTypes shouldBe emptyList()

            val edited =
                webTestClient.putAdminEvent(
                    id,
                    before.toFullRequest().copy(extraEventTypes = listOf(EventType.COMEDY, EventType.CONCERT, EventType.SHOW, EventType.COMEDY))
                )
            edited.extraEventTypes shouldBe listOf(EventType.SHOW, EventType.COMEDY)
            edited.pinnedFields shouldBe listOf("extraEventTypes")
            eventRepository.findById(id)!!.extraEventTypes shouldBe listOf("SHOW", "COMEDY")

            webTestClient.putAdminEvent(id, edited.toFullRequest().copy(extraEventTypes = null)).extraEventTypes shouldBe
                listOf(EventType.SHOW, EventType.COMEDY)

            import(published(priceNote = "Box office only"))
            webTestClient.getAdminEvent(id).also {
                it.priceNote shouldBe "Box office only"
                it.eventType shouldBe EventType.CONCERT
                it.extraEventTypes shouldBe listOf(EventType.SHOW, EventType.COMEDY)
            }

            // A new primary type that was an extra leaves the extras, also when the body leaves them out.
            webTestClient.putAdminEvent(id, edited.toFullRequest().copy(eventType = EventType.COMEDY, extraEventTypes = null)).extraEventTypes shouldBe
                listOf(EventType.SHOW)
            webTestClient.putAdminEvent(id, webTestClient.getAdminEvent(id).toFullRequest().copy(extraEventTypes = emptyList())).extraEventTypes shouldBe
                emptyList()
        }

    // #6982
    @Test
    fun `a source's extra type joins the stored ones, a second import changes nothing, and an import without it removes nothing`(): Unit =
        runBlocking {
            import(published())
            val id = storedId()
            eventRepository.save(eventRepository.findById(id)!!.copy(extraEventTypes = listOf("COMEDY")))
            val goesOn = published().copy(extraEventTypes = setOf(EventType.PARTY))

            import(goesOn).updated shouldBe 1
            val joined = eventRepository.findById(id)!!
            joined.extraEventTypes shouldContainExactlyInAnyOrder listOf("COMEDY", "PARTY")
            joined.pinnedFields shouldBe emptyList()

            import(goesOn).also {
                it.updated shouldBe 0
                it.skipped shouldBe 1
            }
            import(published()).skipped shouldBe 1
            eventRepository.findById(id)!!.extraEventTypes shouldBe joined.extraEventTypes
        }

    // #6982
    @Test
    fun `pinned extra types win over the source's, and the list never holds the event's own type when one of the two is pinned`(): Unit =
        runBlocking {
            val goesOn = published().copy(extraEventTypes = setOf(EventType.PARTY))
            import(goesOn)
            val id = storedId()

            // The operator takes PARTY off; the import does not put it back.
            webTestClient.putAdminEvent(id, webTestClient.getAdminEvent(id).toFullRequest().copy(extraEventTypes = emptyList())).pinnedFields shouldBe
                listOf("extraEventTypes")
            import(goesOn).also {
                it.pinsKept shouldBe 1
                it.skipped shouldBe 1
            }
            webTestClient.getAdminEvent(id).extraEventTypes shouldBe emptyList()

            // Pinned extras, and the source's type becomes one of them.
            webTestClient.putAdminEvent(id, webTestClient.getAdminEvent(id).toFullRequest().copy(extraEventTypes = listOf(EventType.PARTY)))
            import(published().copy(eventType = "PARTY"))
            webTestClient.getAdminEvent(id).also {
                it.eventType shouldBe EventType.PARTY
                it.extraEventTypes shouldBe emptyList()
            }

            // A pinned type, and the source still adds it as an extra.
            unpin(id, "extraEventTypes")
            import(published())
            webTestClient.putAdminEvent(id, webTestClient.getAdminEvent(id).toFullRequest().copy(eventType = EventType.PARTY)).pinnedFields shouldBe
                listOf("eventType")
            import(goesOn).skipped shouldBe 1
            webTestClient.getAdminEvent(id).also {
                it.eventType shouldBe EventType.PARTY
                it.extraEventTypes shouldBe emptyList()
            }
        }

    @Test
    fun `an operator's pick pins nothing, and the next import keeps it, since no source knows of it`(): Unit =
        runBlocking {
            import(published())
            val id = storedId()
            val until = Instant.parse("2099-12-31T22:00:00Z")

            webTestClient.putAdminEvent(id, webTestClient.getAdminEvent(id).toFullRequest().copy(featuredUntil = Optional.of(until))).pinnedFields shouldBe
                emptyList()
            import(published(priceNote = "Box office only"))

            val stored = webTestClient.getAdminEvent(id)
            stored.priceNote shouldBe "Box office only"
            stored.featuredUntil shouldBe until
        }

    @Test
    fun `a festival link pins nothing, and the next import keeps it`(): Unit =
        runBlocking {
            import(published())
            val id = storedId()
            val festivalId = createFestival()

            webTestClient.putAdminEvent(id, webTestClient.getAdminEvent(id).toFullRequest().copy(festivalId = Optional.of(festivalId))).pinnedFields shouldBe
                emptyList()
            import(published(priceNote = "Box office only"))

            val stored = webTestClient.getAdminEvent(id)
            stored.priceNote shouldBe "Box office only"
            stored.festivalId shouldBe festivalId
        }

    // #8012 — a hand-set end time has a pin of its own, so the import still moves the night.
    @Test
    fun `an import writes its own end time, and keeps a hand-set one while it moves the date`(): Unit =
        runBlocking {
            val nextDay = date.plusDays(1)
            import(published().copy(endDate = nextDay, endTime = LocalTime.of(2, 0)))
            val id = storedId()
            webTestClient.getAdminEvent(id).endTime shouldBe LocalTime.of(2, 0)

            import(published().copy(endDate = nextDay, endTime = LocalTime.of(3, 0)))
            webTestClient.getAdminEvent(id).endTime shouldBe LocalTime.of(3, 0)

            webTestClient
                .patch()
                .uri("/api/admin/events/$id")
                .bodyValue("""{"endTime":"01:00"}""")
                .header("Content-Type", "application/json")
                .exchange()
                .expectStatus()
                .isOk
            import(published().copy(endDate = nextDay, endTime = LocalTime.of(4, 0)))

            val stored = webTestClient.getAdminEvent(id)
            stored.endDate shouldBe nextDay
            stored.endTime shouldBe LocalTime.of(1, 0)
            stored.pinnedFields shouldBe listOf("endTime")

            import(published().copy(eventDate = date.plusDays(7), startTime = LocalTime.of(23, 0), endDate = null, endTime = null))

            val rescheduled = webTestClient.getAdminEvent(id)
            rescheduled.eventDate shouldBe date.plusDays(7)
            rescheduled.endDate shouldBe date.plusDays(8)
            rescheduled.endTime shouldBe LocalTime.of(1, 0)
        }

    private fun createFestival(): Long =
        webTestClient
            .post()
            .uri("/api/admin/festivals")
            .bodyValue(
                FestivalRequest(
                    name = "Import Festival",
                    url = "https://festival.example/",
                    firstDay = date,
                    lastDay = date,
                    noticeDe = "Auf Deutsch.",
                    noticeEn = "In English."
                )
            ).exchange()
            .expectStatus()
            .isCreated
            .expectBody<FestivalResponse>()
            .returnResult()
            .responseBody!!
            .id

    /** Runs [block] with both import loggers captured at DEBUG. */
    private suspend fun <T> capturingLogs(block: suspend () -> T): Pair<T, List<ILoggingEvent>> {
        val loggers = listOf(EventUpsertService::class, AssociationSyncService::class).map { LoggerFactory.getLogger(it.java) as Logger }
        val appender = ListAppender<ILoggingEvent>().apply { start() }
        val levels = loggers.map { it.level }
        loggers.forEach {
            it.level = Level.DEBUG
            it.addAppender(appender)
        }
        try {
            return block() to appender.list.toList()
        } finally {
            loggers.zip(levels).forEach { (logger, level) ->
                logger.detachAppender(appender)
                logger.level = level
            }
        }
    }

    private fun unpin(
        id: Long,
        field: String
    ) {
        webTestClient
            .delete()
            .uri("/api/admin/events/$id/pins/$field")
            .exchange()
            .expectStatus()
            .isNoContent
    }

    /** [toRequest] with the featured date and the festival, so the PUT sends both back as they are. */
    private fun EventResponse.toFullRequest() =
        toRequest().copy(featuredUntil = Optional.ofNullable(featuredUntil), festivalId = Optional.ofNullable(festivalId))
}
