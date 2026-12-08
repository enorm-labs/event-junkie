package de.norm.events.counter

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import de.norm.events.BaseControllerTest
import de.norm.events.common.BERLIN
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.collections.shouldHaveSize
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.r2dbc.core.await
import org.springframework.r2dbc.core.flow
import java.time.Clock
import java.time.LocalDate

/** The aggregate counters (#482): what counts, what does not, and that no visitor reaches a row or a log line. */
class CountersTest : BaseControllerTest() {
    @Autowired
    private lateinit var counters: Counters

    @Autowired
    private lateinit var store: CounterStore

    private val today: LocalDate = LocalDate.now(BERLIN)
    private val slug = "$today-lido-tonight"

    @BeforeEach
    fun clearCounters() =
        runBlocking {
            counters.flush()
            databaseClient.sql("TRUNCATE TABLE counters.event_daily, counters.daily, counters.shop_monthly").await()
        }

    @Test
    fun `a browser's view counts once per read, a crawler's not at all`(): Unit =
        runBlocking {
            val event = event()

            repeat(2) { getDetail(BROWSER) }
            getDetail(CRAWLER)
            counters.flush()

            eventRows() shouldContainExactly listOf(Row(event, today, "VIEW", "", 2))
        }

    @Test
    fun `a ticket click counts under the host of the stored link, without www, and adds to the month`(): Unit =
        runBlocking {
            val event = event(ticketUrl = "https://www.Eventim.de/event/tonight-123/")

            repeat(3) { outbound("TICKET").expectStatus().isNoContent }
            counters.flush()
            outbound("TICKET").expectStatus().isNoContent
            counters.flush()

            eventRows() shouldContainExactly listOf(Row(event, today, "TICKET_CLICK", "eventim.de", 4))
            shopRows() shouldContainExactly listOf(today.withDayOfMonth(1) to "eventim.de" to 4L)
        }

    @Test
    fun `a source click counts as a source click`(): Unit =
        runBlocking {
            val event = event()

            outbound("SOURCE").expectStatus().isNoContent
            counters.flush()

            eventRows() shouldContainExactly listOf(Row(event, today, "SOURCE_CLICK", "lido-berlin.de", 1))
        }

    @Test
    fun `the request cannot name the host, and a link the event lacks counts nothing`(): Unit =
        runBlocking {
            event(ticketUrl = null)

            webTestClient
                .post()
                .uri("/events/$slug/outbound?link=TICKET&host=evil.example")
                .header("User-Agent", BROWSER)
                .exchange()
                .expectStatus()
                .isBadRequest
            outbound("TICKET").expectStatus().isNoContent
            counters.flush()

            eventRows().shouldBeEmpty()
        }

    @Test
    fun `an unknown event answers 404, and an unknown link 400`(): Unit =
        runBlocking {
            event()

            webTestClient
                .post()
                .uri("/events/$today-lido-nobody/outbound?link=TICKET")
                .exchange()
                .expectStatus()
                .isNotFound
            outbound("FLYER").expectStatus().isBadRequest
        }

    @Test
    fun `a submitted search that finds nothing counts, type-ahead and a crawler do not`(): Unit =
        runBlocking {
            search("zzqqx&past=true", BROWSER)
            search("zzqqx", BROWSER)
            search("zzqqx&past=true", CRAWLER)
            counters.flush()

            dailyRows() shouldContainExactly listOf(Triple(today, "SEARCH_NO_RESULT", 1L))
        }

    @Test
    fun `a feature beacon counts once per use, a crawler's not at all`(): Unit =
        runBlocking {
            repeat(2) { feature("SHARE", BROWSER).expectStatus().isNoContent }
            feature("LISTEN_LINK", BROWSER).expectStatus().isNoContent
            feature("SHARE", CRAWLER).expectStatus().isNoContent
            counters.flush()

            dailyRows() shouldContainExactlyInAnyOrder listOf(Triple(today, "SHARE", 2L), Triple(today, "LISTEN_LINK", 1L))
        }

    @Test
    fun `the beacon takes only the four features, so it cannot fake an empty search`(): Unit =
        runBlocking {
            feature("SEARCH_NO_RESULT", BROWSER).expectStatus().isBadRequest
            feature("MAP", BROWSER).expectStatus().isBadRequest
            webTestClient
                .post()
                .uri("/counters/features?feature=SHARE&q=term")
                .header("User-Agent", BROWSER)
                .exchange()
                .expectStatus()
                .isBadRequest
            counters.flush()

            dailyRows().shouldBeEmpty()
        }

    @Test
    fun `retention deletes the daily rows older than 90 days and keeps the monthly shop totals`(): Unit =
        runBlocking {
            val event = event()
            val old = today.minusDays(CounterRetention.KEPT_DAYS + 1)
            val kept = today.minusDays(CounterRetention.KEPT_DAYS)
            store.add(
                mapOf(
                    Counters.EventKey(event, old, EventCount.TICKET_CLICK, "eventim.de") to 1L,
                    Counters.EventKey(event, kept, EventCount.VIEW, "") to 1L
                ),
                mapOf(Counters.SiteKey(old, SiteCount.SEARCH_NO_RESULT) to 1L)
            )

            CounterRetention(store, Clock.system(BERLIN)).run()

            eventRows() shouldContainExactly listOf(Row(event, kept, "VIEW", "", 1))
            databaseClient
                .sql("SELECT count(*) AS n FROM counters.daily")
                .map { row, _ -> row.get("n", Long::class.javaObjectType)!! }
                .flow()
                .toList() shouldBe
                listOf(0L)
            shopRows() shouldHaveSize 1
        }

    @Test
    fun `no column of the counters schema can hold a visitor`(): Unit =
        runBlocking {
            databaseClient
                .sql("SELECT table_name || '.' || column_name AS c FROM information_schema.columns WHERE table_schema = 'counters'")
                .map { row, _ -> row.get("c", String::class.java)!! }
                .flow()
                .toList() shouldContainExactlyInAnyOrder
                listOf(
                    "event_daily.event_id",
                    "event_daily.day",
                    "event_daily.kind",
                    "event_daily.shop_host",
                    "event_daily.n",
                    "daily.day",
                    "daily.kind",
                    "daily.n",
                    "shop_monthly.month",
                    "shop_monthly.shop_host",
                    "shop_monthly.n"
                )
        }

    @Test
    fun `the flush line carries counts, not the visitor`(): Unit =
        runBlocking {
            event()
            val logger = LoggerFactory.getLogger(Counters::class.java.name) as Logger
            val appender = ListAppender<ILoggingEvent>().apply { start() }
            val level = logger.level
            logger.level = Level.DEBUG
            logger.addAppender(appender)
            try {
                getDetail(BROWSER)
                outbound("SOURCE")
                counters.flush()
            } finally {
                logger.detachAppender(appender)
                logger.level = level
            }

            appender.list shouldHaveSize 1
            appender.list.single().formattedMessage.let {
                it shouldNotContain "Mozilla"
                it shouldNotContain slug
            }
            appender.list
                .single()
                .keyValuePairs
                .orEmpty()
                .shouldBeEmpty()
        }

    private data class Row(
        val eventId: Long,
        val day: LocalDate,
        val kind: String,
        val shopHost: String,
        val n: Long
    )

    private suspend fun event(ticketUrl: String? = "https://www.eventim.de/event/tonight-123/"): Long {
        val event = insertEvent(insertVenue("Lido", "lido"), "Tonight", slug, today)
        databaseClient
            .sql("UPDATE events.event SET ticket_url = :ticket, source_url = 'https://www.lido-berlin.de/events/tonight' WHERE id = :id")
            .bind("id", event)
            .let { if (ticketUrl == null) it.bindNull("ticket", String::class.java) else it.bind("ticket", ticketUrl) }
            .await()
        return event
    }

    private fun getDetail(userAgent: String) =
        webTestClient
            .get()
            .uri("/events/$slug")
            .header("User-Agent", userAgent)
            .exchange()
            .expectStatus()
            .isOk

    private fun outbound(link: String) =
        webTestClient
            .post()
            .uri("/events/$slug/outbound?link=$link")
            .header("User-Agent", BROWSER)
            .exchange()

    private fun search(
        query: String,
        userAgent: String
    ) = webTestClient
        .get()
        .uri("/search?q=$query")
        .header("User-Agent", userAgent)
        .exchange()
        .expectStatus()
        .isOk

    private fun feature(
        name: String,
        userAgent: String
    ) = webTestClient
        .post()
        .uri("/counters/features?feature=$name")
        .header("User-Agent", userAgent)
        .exchange()

    private suspend fun dailyRows() =
        databaseClient
            .sql("SELECT day, kind, n FROM counters.daily")
            .map {
                row,
                _
                ->
                Triple(row.get("day", LocalDate::class.java)!!, row.get("kind", String::class.java)!!, row.get("n", Long::class.javaObjectType)!!)
            }.flow()
            .toList()

    private suspend fun eventRows(): List<Row> =
        databaseClient
            .sql("SELECT event_id, day, kind, shop_host, n FROM counters.event_daily ORDER BY day, kind")
            .map { row, _ ->
                Row(
                    row.get("event_id", Long::class.javaObjectType)!!,
                    row.get("day", LocalDate::class.java)!!,
                    row.get("kind", String::class.java)!!,
                    row.get("shop_host", String::class.java)!!,
                    row.get("n", Long::class.javaObjectType)!!
                )
            }.flow()
            .toList()

    private suspend fun shopRows() =
        databaseClient
            .sql("SELECT month, shop_host, n FROM counters.shop_monthly")
            .map { row, _ ->
                row.get("month", LocalDate::class.java)!! to row.get("shop_host", String::class.java)!! to
                    row.get("n", Long::class.javaObjectType)!!
            }.flow()
            .toList()

    private companion object {
        const val BROWSER = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/140.0 Safari/537.36"
        const val CRAWLER = "Mozilla/5.0 (compatible; Googlebot/2.1; +http://www.google.com/bot.html)"
    }
}
