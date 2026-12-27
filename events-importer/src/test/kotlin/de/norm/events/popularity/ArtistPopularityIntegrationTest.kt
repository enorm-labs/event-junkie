package de.norm.events.popularity

import de.norm.events.BaseControllerTest
import de.norm.events.common.BERLIN
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.ObjectProvider
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.info.BuildProperties
import org.springframework.r2dbc.core.await
import org.springframework.r2dbc.core.awaitSingle
import org.springframework.r2dbc.core.flow
import org.springframework.web.reactive.function.client.WebClient
import java.time.LocalDate

/**
 * [ArtistPopularityService] against a real database and a local server standing in for ListenBrainz (#7491): which
 * artists it reads, what it stores, that a failed batch keeps the stored counts, and what the admin route returns per
 * event.
 */
class ArtistPopularityIntegrationTest : BaseControllerTest() {
    @Autowired
    private lateinit var store: ArtistPopularityStore

    @Autowired
    private lateinit var buildProperties: ObjectProvider<BuildProperties>

    private lateinit var server: MockWebServer
    private var listenBrainzStatus = 200
    private val today = LocalDate.now(BERLIN)

    @BeforeEach
    fun setUp() {
        server = MockWebServer()
        server.dispatcher =
            object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse =
                    if (request.target == "/1/popularity/artist") {
                        json(
                            """[{"artist_mbid":"mbid-headliner","total_user_count":5000},{"artist_mbid":"mbid-support","total_user_count":40}]""",
                            listenBrainzStatus
                        )
                    } else {
                        json("{}", 404)
                    }
            }
        server.start()
    }

    @AfterEach
    fun tearDown() {
        server.close()
    }

    @Test
    fun `reads the acts billed in the window, stores each count, and names each event's best-known act`(): Unit =
        runBlocking {
            val ids = seed()

            service().runOnce().shouldNotBeNull() shouldBe PopularitySummary(3, 3, 0)

            counts(ids.headliner) shouldBe Counts(5000, true)
            counts(ids.support) shouldBe Counts(40, true)
            counts(ids.unknown) shouldBe Counts(null, true)
            counts(ids.ambiguous) shouldBe Counts(null, false)
            counts(ids.later) shouldBe Counts(null, false)

            webTestClient
                .get()
                .uri("/api/admin/artist-popularity/events?from=$today&to=${today.plusDays(30)}")
                .exchange()
                .expectStatus()
                .isOk
                .expectBodyList(EventTopAct::class.java)
                .returnResult()
                .responseBody!!
                .map { it.eventSlug to it.artistName } shouldContainExactly listOf("night" to "Headliner", "solo" to "Support")
        }

    @Test
    fun `a failed batch is counted and keeps the stored count`(): Unit =
        runBlocking {
            val ids = seed()
            databaseClient.sql("UPDATE events.artist SET listenbrainz_listeners = 7 WHERE id = ${ids.headliner}").await()
            listenBrainzStatus = 503

            service().runOnce().shouldNotBeNull() shouldBe PopularitySummary(3, 0, 3)

            counts(ids.headliner) shouldBe Counts(7, false)
        }

    @Test
    fun `an off switch reads nothing`(): Unit =
        runBlocking {
            seed()

            service(enabled = false).runOnce().shouldBeNull()
            server.requestCount shouldBe 0
        }

    @Test
    fun `the admin route refuses a range that runs backwards`() {
        webTestClient
            .get()
            .uri("/api/admin/artist-popularity/events?from=$today&to=${today.minusDays(1)}")
            .exchange()
            .expectStatus()
            .isBadRequest
    }

    private data class Seeded(
        val headliner: Long,
        val support: Long,
        val unknown: Long,
        val ambiguous: Long,
        val later: Long
    )

    private data class Counts(
        val listeners: Int?,
        val read: Boolean
    )

    private suspend fun seed(): Seeded {
        val source = seedSource("Popularity Hall", "popularity-hall", "CASSIOPEIA")
        val night = event(source, "night", today.plusDays(3))
        val solo = event(source, "solo", today.plusDays(10))
        val far = event(source, "far", today.plusDays(60))
        val headliner = artist("Headliner", "mbid-headliner", "EXACT")
        val support = artist("Support", "mbid-support", "EXACT")
        val unknown = artist("Unknown", "mbid-unknown", "EXACT")
        val ambiguous = artist("Ambiguous", null, "AMBIGUOUS")
        val later = artist("Later", "mbid-later", "EXACT")
        bill(night, headliner)
        bill(night, support)
        bill(night, ambiguous)
        bill(solo, support)
        bill(solo, unknown)
        bill(far, later)
        return Seeded(headliner, support, unknown, ambiguous, later)
    }

    private suspend fun event(
        source: SeededSource,
        slug: String,
        date: LocalDate
    ): Long =
        id(
            "INSERT INTO events.event (venue_id, event_source_id, title, slug, event_date, source_id) " +
                "VALUES (${source.venueId}, ${source.sourceId}, '$slug', '$slug', DATE '$date', 'pop:$slug') RETURNING id"
        )

    private suspend fun artist(
        name: String,
        mbid: String?,
        match: String
    ): Long =
        id(
            "INSERT INTO events.artist (name, slug, musicbrainz_id, musicbrainz_match) VALUES " +
                "('$name', '${name.lowercase()}', ${mbid?.let { "'$it'" } ?: "NULL"}, '$match') RETURNING id"
        )

    private suspend fun bill(
        event: Long,
        artist: Long
    ) {
        databaseClient.sql("INSERT INTO events.event_artist (event_id, artist_id) VALUES ($event, $artist)").await()
    }

    private suspend fun counts(artist: Long): Counts =
        databaseClient
            .sql("SELECT listenbrainz_listeners, listenbrainz_read_at FROM events.artist WHERE id = $artist")
            .map { row, _ ->
                Counts(row.get("listenbrainz_listeners", Number::class.java)?.toInt(), row.get("listenbrainz_read_at") != null)
            }.flow()
            .toList()
            .single()

    private suspend fun id(statement: String): Long =
        databaseClient
            .sql(statement)
            .map { row, _ -> row.get("id", Number::class.java)!!.toLong() }
            .awaitSingle()

    private fun service(enabled: Boolean = true): ArtistPopularityService {
        val properties =
            PopularityProperties(
                enabled = enabled,
                listenBrainzBaseUrl = server.url("/1/").toString(),
                listenBrainzDelayMillis = 0
            )
        return ArtistPopularityService(
            store = store,
            listenBrainz =
                ListenBrainzClient(
                    PopularityHttpClientConfig().listenBrainzWebClient(WebClient.builder(), properties, buildProperties),
                    properties
                ),
            properties = properties,
            metrics = ArtistPopularityMetrics(SimpleMeterRegistry())
        )
    }

    private fun json(
        body: String,
        code: Int = 200
    ) = MockResponse
        .Builder()
        .code(code)
        .addHeader("Content-Type", "application/json")
        .body(body)
        .build()
}
