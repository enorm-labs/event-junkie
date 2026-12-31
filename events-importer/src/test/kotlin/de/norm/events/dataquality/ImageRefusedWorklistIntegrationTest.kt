package de.norm.events.dataquality

import de.norm.events.BaseControllerTest
import io.kotest.matchers.shouldBe
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.r2dbc.core.await
import org.springframework.r2dbc.core.awaitSingle

/** The `imageRefused` check: the upcoming events that show no image because the fetch refused it. */
class ImageRefusedWorklistIntegrationTest : BaseControllerTest() {
    @Autowired
    private lateinit var service: DataQualityService

    private var venueId = 0L

    @BeforeEach
    fun seed(): Unit =
        runBlocking {
            venueId =
                databaseClient
                    .sql(
                        "INSERT INTO events.venue (name, slug, address, city, postal_code) " +
                            "VALUES ('Test Venue', 'test-venue', 'Somewhere 1', 'Berlin', '10999') RETURNING id"
                    ).map { row, _ -> row.get("id", Number::class.java)!!.toLong() }
                    .awaitSingle()
            listOf("alpha", "beta").forEach {
                execute(
                    "INSERT INTO events.event_source (venue_id, name, slug, url, source_type) " +
                        "VALUES ($venueId, '$it', '$it', 'https://$it.example', 'CASSIOPEIA')"
                )
            }

            insertImage("gone", "failed_at, failure_reason, failure_kind", "now(), 'HTTP 404', 'HTTP_ERROR'")
            insertImage("huge", "failed_at, failure_reason, failure_kind", "now(), 'declared larger than 16777216 bytes', 'TOO_LARGE'")
            insertImage("kept", "failed_at, failure_reason, failure_kind, content_hash", "now(), 'HTTP 404', 'HTTP_ERROR', 'aaa'")
            insertImage("removed", "failed_at, failure_reason, failure_kind, deleted_at", "now(), 'HTTP 404', 'HTTP_ERROR', now()")
            insertImage("blank", "failure_reason, content_hash", "'blank derivative: luminance spread 0.00', 'bbb'")

            // Two nights of one series share a dead image, and both show none.
            insertEvent("series-1", "alpha", image = "gone")
            insertEvent("series-2", "alpha", image = "gone")
            insertEvent("poster", "beta", image = "huge")

            insertEvent("past", "alpha", image = "gone", daysAhead = -1)
            insertEvent("still-served", "alpha", image = "kept")
            insertEvent("taken-down", "alpha", image = "removed")
            insertEvent("blank-flyer", "alpha", image = "blank")
            insertEvent("not-fetched-yet", "alpha", image = "fresh")
            insertEvent("no-image", "alpha", image = null)
        }

    @Test
    fun `lists the upcoming events of a refused image, each with its cause`(): Unit =
        runBlocking {
            entries(source = null).associate { it.slug to it.flags.single() } shouldBe
                mapOf(
                    "series-1" to WorklistFlagResponse("IMAGE_HTTP_ERROR", "HTTP 404"),
                    "series-2" to WorklistFlagResponse("IMAGE_HTTP_ERROR", "HTTP 404"),
                    "poster" to WorklistFlagResponse("IMAGE_TOO_LARGE", "declared larger than 16777216 bytes")
                )
            entries(source = "beta").map { it.slug } shouldBe listOf("poster")
        }

    @Test
    fun `the report counts the same events per source`(): Unit =
        runBlocking {
            val report = service.report()

            report.perSource.associate { it.source to it.imageRefused } shouldBe mapOf("alpha" to 2L, "beta" to 1L)
            report.overall.imageRefused shouldBe 3L
        }

    @Test
    fun `another check's entry does not carry the cause`(): Unit =
        runBlocking {
            service
                .worklist(QualityIssue.MISSING_GENRE, source = "beta", limit = 50, offset = 0)
                .entries
                .single()
                .flags shouldBe emptyList()
        }

    @Test
    fun `the fingerprint changes with the cause, so a dismissal ends there`(): Unit =
        runBlocking {
            val before = entries(source = "beta").single().fingerprint

            execute("UPDATE events.cached_image SET failure_reason = 'larger than 1 bytes' WHERE source_url LIKE '%huge.jpg'")
            entries(source = "beta").single().fingerprint shouldBe before

            execute("UPDATE events.cached_image SET failure_kind = 'ROBOTS' WHERE source_url LIKE '%huge.jpg'")
            (entries(source = "beta").single().fingerprint == before) shouldBe false
        }

    private suspend fun entries(source: String?) = service.worklist(QualityIssue.IMAGE_REFUSED, source, limit = 50, offset = 0).entries

    private suspend fun execute(sql: String) = databaseClient.sql(sql).await()

    private suspend fun insertImage(
        name: String,
        columns: String,
        values: String
    ) = execute("INSERT INTO events.cached_image (source_url, $columns) VALUES ('https://venue.test/$name.jpg', $values)")

    private suspend fun insertEvent(
        slug: String,
        source: String,
        image: String?,
        daysAhead: Int = 7
    ) = execute(
        "INSERT INTO events.event (venue_id, event_source_id, title, event_type, slug, event_date, source_id, image_url) " +
            "SELECT $venueId, s.id, '$slug', 'PARTY', '$slug', CURRENT_DATE + ($daysAhead), '$slug', " +
            "${image?.let { "'https://venue.test/$it.jpg'" } ?: "NULL"} FROM events.event_source s WHERE s.slug = '$source'"
    )
}
