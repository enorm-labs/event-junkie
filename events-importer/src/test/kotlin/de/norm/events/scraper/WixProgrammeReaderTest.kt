package de.norm.events.scraper

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.shouldBe
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test
import java.time.YearMonth

class WixProgrammeReaderTest {
    private val apiClient: ApiClient = mockk { coEvery { fetchJson(any(), any()) } returns month() }
    private val reader = WixProgrammeReader(apiClient, EventSource.MAXXIM)

    private fun event(
        id: String,
        start: String
    ) = """{"id": "$id", "scheduling": {"config": {"startDate": "$start", "timeZoneId": "Europe/Berlin"}}}"""

    private fun month(vararg events: String) = """{"events": [${events.joinToString()}]}"""

    /** The endpoint's answer for the month that starts at [referenceDate]. */
    private fun serve(
        referenceDate: String,
        body: String,
        token: String = TOKEN
    ) {
        coEvery { apiClient.fetchJson(match { "referenceDate=$referenceDate&" in it }, token) } returns body
    }

    private fun refuse(
        token: String,
        status: Int
    ) {
        coEvery { apiClient.fetchJson(any(), token) } throws HttpFetchException(status, "https://www.example.de/")
    }

    private fun serveTokens(answer: String) {
        coEvery { apiClient.fetchJson(TOKEN_URL, null) } returns answer
    }

    private suspend fun read(
        state: String = """, "component": {"id": "comp-1"}, "instance": {"instance": "$TOKEN"}""",
        first: YearMonth? = YearMonth.of(2026, 10)
    ): ReadEach<String> {
        val widget = """{"events": ${month(event("page", "2026-10-20T18:00:00.000Z"))}$state}"""
        val warmup = """{"appsWarmupData": {"140603ad-af8d-84a5-2c80-a0f60cb47351": {"widget": $widget}}}"""
        val document = Jsoup.parse("""<html><body><script type="application/json" id="wix-warmup-data">$warmup</script></body></html>""")
        val read = reader.read(document, "https://www.example.de/partys") { first }
        return ReadEach(read.items.mapNotNull { it.stringOrNull("id") }, read.complete)
    }

    @Test
    fun `keeps an overlapping event once, walks over one quiet month and stops after two`() =
        runTest {
            serve(OCTOBER, month(event("page", "2026-10-20T18:00:00.000Z"), event("nov", "2026-11-10T18:00:00.000Z")))
            serve(NOVEMBER, month(event("nov", "2026-11-10T18:00:00.000Z")))
            serve(DECEMBER, month(event("dec", "2026-12-28T18:00:00.000Z")))

            val read = read()

            read.items.shouldContainExactly("page", "nov", "dec")
            read.complete shouldBe true
            // October to February: the event in December resets the count, January and February end it.
            coVerify(exactly = 5) { apiClient.fetchJson(any(), any()) }
        }

    @Test
    fun `a month that fails ends the walk, keeps what was read and is not complete`() =
        runTest {
            serve(OCTOBER, month(event("oct", "2026-10-28T18:00:00.000Z")))
            coEvery { apiClient.fetchJson(match { NOVEMBER in it }, any()) } throws HttpFetchException(500, "https://www.example.de/")

            val read = read()

            read.items.shouldContainExactly("page", "oct")
            read.complete shouldBe false
            // No request for a fresh token: a 500 is not a refusal.
            coVerify(exactly = 2) { apiClient.fetchJson(any(), any()) }
        }

    @Test
    fun `a refused token is replaced once, and the walk goes on with the fresh one`() =
        runTest {
            listOf(401, 403).forEach { refusal ->
                refuse(TOKEN, refusal)
                serveTokens("""{"apps": {"140603ad-af8d-84a5-2c80-a0f60cb47351": {"instance": "$FRESH_TOKEN"}}}""")
                serve(OCTOBER, month(event("oct", "2026-10-28T18:00:00.000Z")), FRESH_TOKEN)
                serve(NOVEMBER, month(event("nov", "2026-11-10T18:00:00.000Z")), FRESH_TOKEN)

                val read = read()

                read.items.shouldContainExactly("page", "oct", "nov")
                read.complete shouldBe true
            }
            coVerify(exactly = 2) { apiClient.fetchJson(TOKEN_URL, null) }
            coVerify(exactly = 2) { apiClient.fetchJson(any(), TOKEN) }
        }

    @Test
    fun `a fresh token that is refused too ends the walk`() =
        runTest {
            refuse(TOKEN, 401)
            refuse(FRESH_TOKEN, 401)
            serveTokens("""{"apps": {"140603ad-af8d-84a5-2c80-a0f60cb47351": {"instance": "$FRESH_TOKEN"}}}""")

            val read = read()

            read.items.shouldContainExactly("page")
            read.complete shouldBe false
            coVerify(exactly = 1) { apiClient.fetchJson(TOKEN_URL, null) }
            coVerify(exactly = 1) { apiClient.fetchJson(any(), FRESH_TOKEN) }
        }

    @Test
    fun `a refused token without a replacement ends the walk`() =
        runTest {
            refuse(TOKEN, 401)
            listOf("<html></html>", """{"apps": {}}""").forEach { answer ->
                serveTokens(answer)

                read().complete shouldBe false
            }
            coEvery { apiClient.fetchJson(TOKEN_URL, null) } throws HttpFetchException(500, TOKEN_URL)

            val read = read()

            read.items.shouldContainExactly("page")
            read.complete shouldBe false
        }

    @Test
    fun `an answer that is not the month asked for is not complete`() =
        runTest {
            listOf("<html></html>", "{}", month(event("aug", "2026-08-31T18:00:00.000Z"))).forEach { answer ->
                serve(OCTOBER, answer)

                val read = read()

                read.items.shouldContainExactly("page")
                read.complete shouldBe false
            }
        }

    @Test
    fun `a programme that never goes quiet stops at the cap and is not complete`() =
        runTest {
            var asked = 0
            coEvery { apiClient.fetchJson(any(), any()) } answers { month(event("n${asked++}", "2028-06-01T18:00:00.000Z")) }

            read().complete shouldBe false

            asked shouldBe 12
        }

    @Test
    fun `a page without a token, or without a first month, keeps its own events and asks for nothing`() =
        runTest {
            listOf(read(state = ""), read(first = null)).forEach { read ->
                read.items.shouldContainExactly("page")
                read.complete shouldBe false
            }
            coVerify(exactly = 0) { apiClient.fetchJson(any(), any()) }
        }

    @Test
    fun `a page without the widget reads nothing and is not complete`() =
        runTest {
            val read = reader.read(Jsoup.parse("<html></html>"), "https://www.example.de/") { YearMonth.of(2026, 10) }

            read.items.shouldBeEmpty()
            read.complete shouldBe false
        }

    private companion object {
        const val TOKEN = "visitor-token"
        const val FRESH_TOKEN = "fresh-token"
        const val TOKEN_URL = "https://www.example.de/_api/v1/access-tokens"
        const val OCTOBER = "2026-09-30T22:00:00Z"
        const val NOVEMBER = "2026-10-31T23:00:00Z"
        const val DECEMBER = "2026-11-30T23:00:00Z"
    }
}
