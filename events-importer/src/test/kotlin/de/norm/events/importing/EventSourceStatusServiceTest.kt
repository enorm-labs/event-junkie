package de.norm.events.importing

import de.norm.events.scraper.RobotsCheck
import de.norm.events.scraper.RobotsRulesCache
import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.Test
import org.springframework.dao.OptimisticLockingFailureException
import java.time.Instant

/**
 * The edges of the status transitions that the pipeline suites under [EventImportServiceTestBase] do not reach: they
 * cover one retried conflict on `markSuccess` and `markFailed`, these the conflict that comes back and the row that went.
 */
class EventSourceStatusServiceTest {
    private val eventSourceRepository: EventSourceRepository = mockk(relaxed = true)
    private val robotsRulesCache: RobotsRulesCache =
        mockk<RobotsRulesCache>().also {
            coEvery { it.check(any()) } returns
                RobotsCheck(host = "example.com", robotsTxtUrl = null, allowed = true, checkedAt = Instant.EPOCH)
        }
    private val service = EventSourceStatusService(eventSourceRepository, ImporterMetrics(SimpleMeterRegistry()), robotsRulesCache)

    private val source =
        EventSourceEntity(
            id = 1L,
            venueId = 10L,
            name = "Test Source",
            slug = "test-source",
            url = "https://example.com/events",
            sourceType = "CASSIOPEIA",
            version = 3L
        )

    @Test
    fun `a claim another run holds returns null and saves nothing`() =
        runTest {
            coEvery { eventSourceRepository.claimForImport(1L, 3L, any()) } returns 0

            service.claimForImport(source).shouldBeNull()

            coVerify(exactly = 0) { eventSourceRepository.save(any()) }
        }

    @Test
    fun `a second conflict propagates after one re-fetch`() =
        runTest {
            coEvery { eventSourceRepository.save(any()) } throws OptimisticLockingFailureException("Version conflict")
            coEvery { eventSourceRepository.findById(1L) } returns source.copy(version = 5L)

            shouldThrow<OptimisticLockingFailureException> { service.markSuccess(source, eventCount = 2) }

            coVerify(exactly = 1) { eventSourceRepository.findById(1L) }
            coVerify(exactly = 2) { eventSourceRepository.save(any()) }
        }

    @Test
    fun `a row deleted between the conflict and the re-fetch fails the save`() =
        runTest {
            coEvery { eventSourceRepository.save(any()) } throws OptimisticLockingFailureException("Version conflict")
            coEvery { eventSourceRepository.findById(1L) } returns null

            val failure = shouldThrow<IllegalStateException> { service.markMisconfigured(source, "Unknown source type 'X'") }

            failure.message shouldBe "Event source 'test-source' (id=1) disappeared during retry"
        }

    @Test
    fun `misconfiguration keeps the retry budget and caps the stored error`() =
        runTest {
            coEvery { eventSourceRepository.save(any()) } answers { firstArg() }

            val saved = service.markMisconfigured(source.copy(retryCount = 2), "x".repeat(1500))

            saved.status shouldBe ImportStatus.MISCONFIGURED.name
            saved.retryCount shouldBe 2
            saved.lastError?.length shouldBe 1000
        }
}
