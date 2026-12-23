package de.norm.events

import de.norm.events.artist.ArtistRequest
import de.norm.events.artist.ArtistRequestFixtures
import de.norm.events.artist.ArtistResponse
import de.norm.events.event.EventRequest
import de.norm.events.event.EventResponse
import de.norm.events.importing.EventSourceEntity
import de.norm.events.importing.EventSourceRepository
import de.norm.events.importing.SourceRole
import de.norm.events.venue.VenueEntity
import de.norm.events.venue.VenueRepository
import de.norm.events.venue.VenueRequest
import de.norm.events.venue.VenueRequestFixtures
import de.norm.events.venue.VenueResponse
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.BeforeEach
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.micrometer.metrics.test.autoconfigure.AutoConfigureMetrics
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment
import org.springframework.boot.test.web.server.LocalServerPort
import org.springframework.context.annotation.Import
import org.springframework.r2dbc.core.DatabaseClient
import org.springframework.r2dbc.core.await
import org.springframework.test.web.reactive.server.WebTestClient
import org.springframework.test.web.reactive.server.expectBody
import java.time.Duration

/**
 * Base class for importer controller integration tests.
 *
 * Provides a running server with a Testcontainers-backed PostgreSQL database,
 * a pre-configured [WebTestClient], and a [BeforeEach] hook that truncates all
 * tables so every test starts with a clean database.
 *
 * **`@AutoConfigureMetrics` is here rather than on the tests that need it (#965).** Spring Boot
 * disables metrics *export* in tests by default — `management.defaults.metrics.export.enabled` is
 * forced false by the test context customiser, so `PrometheusMetricsExportAutoConfiguration` never
 * applies and no amount of exposure configuration produces the endpoint. A test carrying the
 * annotation itself forks a second cached context, with its own container and its own pool, for one
 * property. On the base it costs nothing measurable: the importer suite got ~6s *faster* when the
 * fork went away. It affects tests only; production is unaffected.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@AutoConfigureMetrics
@Import(PostgresTestcontainersConfiguration::class, PermissiveRequestGuardTestConfiguration::class)
@Suppress("AbstractClassCanBeConcreteClass") // The shared setup for the suites below it; an instance of it alone tests nothing.
abstract class BaseControllerTest {
    @LocalServerPort
    protected var port: Int = 0

    @Autowired
    protected lateinit var databaseClient: DatabaseClient

    @Autowired
    private lateinit var fixtureVenues: VenueRepository

    @Autowired
    private lateinit var fixtureSources: EventSourceRepository

    /** The ids of a venue and the source that imports it. */
    protected data class SeededSource(
        val venueId: Long,
        val sourceId: Long
    )

    /** Saves a venue and returns its id. */
    protected suspend fun seedVenue(
        name: String,
        slug: String
    ): Long = requireNotNull(fixtureVenues.save(VenueEntity(name = name, slug = slug)).id)

    /** Saves an enabled source, and a venue of the same name and slug unless [venueId] names one. */
    protected suspend fun seedSource(
        name: String,
        slug: String,
        sourceType: String,
        url: String = "https://$slug.example/",
        venueId: Long? = null,
        role: SourceRole = SourceRole.MAIN
    ): SeededSource {
        val venue = venueId ?: seedVenue(name, slug)
        val source =
            fixtureSources.save(
                EventSourceEntity(venueId = venue, name = name, slug = slug, url = url, sourceType = sourceType, role = role.name)
            )
        return SeededSource(venue, requireNotNull(source.id))
    }

    /** Creates a venue through the admin API, as an editor would. */
    protected fun createVenue(request: VenueRequest = VenueRequestFixtures.astra()): VenueResponse =
        webTestClient
            .post()
            .uri("/api/admin/venues")
            .bodyValue(request)
            .exchange()
            .expectStatus()
            .isCreated
            .expectBody<VenueResponse>()
            .returnResult()
            .responseBody!!

    protected fun createVenue(name: String): VenueResponse = createVenue(VenueRequestFixtures.create(name = name))

    /** Creates an artist through the admin API, as an editor would. */
    protected fun createArtist(request: ArtistRequest = ArtistRequestFixtures.adicts()): ArtistResponse =
        webTestClient
            .post()
            .uri("/api/admin/artists")
            .bodyValue(request)
            .exchange()
            .expectStatus()
            .isCreated
            .expectBody<ArtistResponse>()
            .returnResult()
            .responseBody!!

    protected fun createArtist(name: String): ArtistResponse = createArtist(ArtistRequestFixtures.create(name = name))

    /** Creates an event through the admin API, as an editor would. */
    protected fun createEvent(request: EventRequest): EventResponse =
        webTestClient
            .post()
            .uri("/api/admin/events")
            .bodyValue(request)
            .exchange()
            .expectStatus()
            .isCreated
            .expectBody<EventResponse>()
            .returnResult()
            .responseBody!!

    /**
     * The client every controller test issues requests through.
     *
     * **`responseTimeout` is set deliberately, and 30 seconds is a crash guard rather than a
     * performance assertion (#504.)** Left unset, `WebTestClient` uses Spring's documented default
     * of **5 seconds**, and nothing in this repository had chosen that number. It is the only bound
     * on a hung request — there is no JUnit platform timeout and no timeout on the Gradle `Test`
     * task — so removing it entirely would turn a deadlock into a stalled build.
     *
     * Five seconds is too tight for what it guards. These endpoints answer in about 50 ms once warm,
     * but the **first** request in a `@SpringBootTest` class pays for a freshly started context and a
     * Testcontainers PostgreSQL: measured at 1.3 s on an idle laptop, and a loaded CI runner
     * multiplies that. `ArtistControllerTest` timed out on exactly that path — its own duplicate-name
     * test runs in 48 ms, one of the fastest in the class, so nothing was slow except the runner.
     *
     * Thirty seconds is roughly 600× the steady-state cost and 20× the cold start. Exceeding it means
     * something is genuinely broken, which is the only thing a test-suite timeout should ever claim.
     *
     * **MIRRORED IN THE OTHER MODULE'S `BaseControllerTest` — change both or neither.** The two files
     * are deliberate twins, like the per-cluster cert-manager manifests: a value that differs between
     * them would produce a suite that is flaky in one module and not the other, for a reason nobody
     * would think to compare.
     */
    protected val webTestClient: WebTestClient by lazy {
        WebTestClient
            .bindToServer()
            .baseUrl("http://localhost:$port")
            .responseTimeout(RESPONSE_TIMEOUT)
            .build()
    }

    private companion object {
        val RESPONSE_TIMEOUT: Duration = Duration.ofSeconds(30)
    }

    /** Truncates all domain tables before each test to ensure a clean state. */
    @BeforeEach
    fun cleanUp() =
        runBlocking {
            databaseClient
                .sql(
                    // cached_image, event_classification_usage and transit_stop have no foreign key to any of the others, so
                    // CASCADE does not reach them and they have to be named. A table missing from this list leaks
                    // rows between tests, which shows up as a neighbouring test failing.
                    "TRUNCATE TABLE events.data_quality_snapshot, events.event_source, events.event_genre_tag, " +
                        "events.event_promoter, events.event_artist, events.event, events.genre_tag, events.promoter, " +
                        "events.artist, events.venue, events.cached_image_variant, events.cached_image, " +
                        "events.event_classification_usage, events.festival, events.transit_stop CASCADE"
                ).await()
        }
}
