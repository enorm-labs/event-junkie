package de.norm.events.scraper

import kotlinx.coroutines.CoroutineDispatcher
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.http.HttpHeaders
import org.springframework.http.client.reactive.ReactorClientHttpConnector
import org.springframework.web.reactive.function.client.ClientRequest
import org.springframework.web.reactive.function.client.ExchangeFilterFunction
import org.springframework.web.reactive.function.client.WebClient
import reactor.netty.http.client.HttpClient
import reactor.netty.http.client.HttpClientRequest
import reactor.netty.resources.ConnectionProvider
import java.time.Duration
import kotlin.time.toKotlinDuration

/** Bean name of the shared scraper [WebClient]; inject with `@Qualifier(SCRAPER_WEB_CLIENT)`. */
const val SCRAPER_WEB_CLIENT = "scraperWebClient"

/**
 * Bean name of the scraper [WebClient] **without** the `robots.txt` check.
 *
 * Everything [SCRAPER_WEB_CLIENT] has except [RobotsTxtFilter], including the *same*
 * [PerHostThrottlingFilter] instance — so a request through it is spaced against the venue's other
 * requests rather than keeping a second, independent timer. It also accepts response headers up to
 * [ROBOTS_MAX_HEADER_SIZE].
 *
 * It exists because [RobotsRulesCache] has to read `robots.txt` somehow, and reading it through a
 * client that checks `robots.txt` first is a recursion. A separate bean rather than a re-entrancy
 * flag on the request: the flag would have to be set correctly at one call site forever, and a bean
 * cannot be forgotten.
 *
 * It follows a `robots.txt` redirect through its own [RedirectFollowingFilter], up to
 * [RedirectFollowingFilter.MAX_HOPS], the five RFC 9309 §2.3.1.2 asks for. The first request and every
 * hop pass the [RedirectTargetGuard] before they are sent, so a `robots.txt` on or redirecting to a private
 * address fails the fetch, and [RobotsRulesCache] reads that as an unreachable host (#5446, #5448).
 */
const val SCRAPER_BASE_WEB_CLIENT = "scraperBaseWebClient"

/**
 * The identifying `User-Agent` every scraper request carries.
 *
 * The `Mozilla/5.0 (compatible; …)` prefix is the convention every well-behaved crawler follows,
 * Googlebot and bingbot included, and it is not a masquerade: the string names the product and
 * carries a contact URL, which is what a venue operator needs (ADR-007 best-practice #3). **Keep
 * the product token and the URL** if it ever changes — and keep the token in step with
 * [RobotsRulesCache.ROBOT_NAMES], which is what matches a `robots.txt` group.
 */
private const val SCRAPER_USER_AGENT = "Mozilla/5.0 (compatible; EventJunkie/1.0; +https://github.com/enorm-labs/event-junkie)"

/**
 * The same product token and contact URL without the `Mozilla/5.0 (compatible; …)` frame, for a venue whose
 * WAF refuses that frame and serves this (Clärchens Ballhaus). A host opts in through
 * [ScraperProperties.plainUserAgentHosts]; every other request keeps [SCRAPER_USER_AGENT].
 */
const val PLAIN_SCRAPER_USER_AGENT = "EventJunkie/1.0 (+https://github.com/enorm-labs/event-junkie)"

/** The size of Reactor Netty's global pool, so moving off it changes eviction and nothing else. */
private const val SCRAPER_POOL_MAX_CONNECTIONS = 500

/**
 * The response header limit of [SCRAPER_BASE_WEB_CLIENT], four times Netty's 8 KiB default.
 * `thumb.wikimedia.org` answered its `robots.txt` with more than 8 KiB of headers, so the read failed and the host
 * went unchecked (#5197).
 */
private const val ROBOTS_MAX_HEADER_SIZE = 32 * 1024

/**
 * Builds the single [WebClient] instance shared by every outbound scraper request —
 * both the HTML fetches of [HtmlFetcher] and the JSON/API fetches of [ApiClient].
 *
 * Sharing one instance is deliberate: the [PerHostThrottlingFilter] holds per-host
 * throttle state, so a single filter instance guarantees that HTML and API requests to
 * the *same* host are politeness-throttled **together** rather than each keeping its own
 * independent timer (ADR-007 §"Per-Host Politeness Throttling").
 *
 * The client asks for and decodes a compressed body (`compress(true)`, #1542, and [ContentDecodingFilter] for Brotli, #5931),
 * sets a response timeout, a transparent identifying `User-Agent` (ADR-007 best-practice #3), and the throttling filter.
 *
 * **Redirects are followed in the filter chain, not by Reactor Netty (#5417).** Some venues expose only
 * redirecting entry or detail URLs: Alte Kantine links each event as a `?p=<id>` permalink that
 * 301-redirects to its canonical `/portfolio/<slug>/` page (ADR-007 best-practice #6). The
 * [RedirectFollowingFilter] is the outermost filter of [SCRAPER_WEB_CLIENT] and sends each hop through
 * the whole chain, so a hop to another host passes that host's `robots.txt` check and throttle. It also refuses a
 * first URL or a hop to a private address before sending it ([RedirectTargetGuard], #5444, #5448).
 * [SCRAPER_BASE_WEB_CLIENT] follows a `robots.txt` redirect through a filter of its own, with the same guard (#5446).
 * Scrapers receive the final document either way. The
 * response body size limit is controlled by the standard `spring.http.codecs.max-in-memory-size`
 * property (defaults to 256KB; set to 8MB in application.yaml for large venue pages, API payloads and images).
 */
@Configuration
class ScraperHttpClientConfig {
    /**
     * One filter instance for both clients, so a `robots.txt` fetch and the page fetch that
     * triggered it are throttled against the *same* per-host timer rather than each keeping its own.
     */
    @Bean
    fun perHostThrottlingFilter(scraperProperties: ScraperProperties): PerHostThrottlingFilter =
        PerHostThrottlingFilter(
            politeDelayMillis = scraperProperties.politeDelayMillis,
            hostDelays = scraperProperties.hostPoliteDelays.mapValues { it.value.toKotlinDuration() },
            throttleGroups =
                scraperProperties.hostThrottleGroups.mapValues { (_, group) ->
                    ThrottleGroup(group.hosts, group.delay.toKotlinDuration())
                }
        )

    /**
     * A pool of its own, because the global one has no idle limit. A connection idle past the
     * server's keep-alive can then be reused after the server closed it (see #2798).
     */
    @Bean(destroyMethod = "dispose")
    fun scraperConnectionProvider(scraperProperties: ScraperProperties): ConnectionProvider =
        ConnectionProvider
            .builder("scraper")
            .maxConnections(SCRAPER_POOL_MAX_CONNECTIONS)
            .maxIdleTime(scraperProperties.connectionMaxIdleTime)
            .evictInBackground(scraperProperties.connectionEvictionInterval)
            .build()

    @Bean(SCRAPER_BASE_WEB_CLIENT)
    @Suppress("LongParameterList") // As on scraperWebClient: one parameter per filter's collaborator.
    fun scraperBaseWebClient(
        webClientBuilder: WebClient.Builder,
        scraperProperties: ScraperProperties,
        connectionProvider: ConnectionProvider,
        throttle: PerHostThrottlingFilter,
        redirectGuard: RedirectTargetGuard,
        @Qualifier("ioDispatcher") ioDispatcher: CoroutineDispatcher
    ): WebClient =
        baseClient(webClientBuilder, scraperProperties, connectionProvider, maxHeaderSize = ROBOTS_MAX_HEADER_SIZE)
            // First of all, so the request and every hop pass the SSRF guard, the host filters and the throttle of their own host.
            // No RobotsTxtFilter: this client is the one that reads robots.txt.
            .filters { it.add(0, RedirectFollowingFilter(redirectGuard, ioDispatcher)) }
            .filter(throttle)
            .build()

    @Bean(SCRAPER_WEB_CLIENT)
    @Suppress("LongParameterList") // One parameter per filter's collaborator; a holder type would only hide the wiring.
    fun scraperWebClient(
        webClientBuilder: WebClient.Builder,
        scraperProperties: ScraperProperties,
        connectionProvider: ConnectionProvider,
        throttle: PerHostThrottlingFilter,
        rulesCache: RobotsRulesCache,
        redirectGuard: RedirectTargetGuard,
        @Qualifier("ioDispatcher") ioDispatcher: CoroutineDispatcher
    ): WebClient =
        baseClient(webClientBuilder, scraperProperties, connectionProvider)
            // First of all, so the request and every hop pass the SSRF guard, the host filters, the robots check and the throttle of their own host.
            .filters { it.add(0, RedirectFollowingFilter(redirectGuard, ioDispatcher)) }
            // Ordered before the throttle so the robots.txt fetch behind this filter is itself
            // throttled — see RobotsTxtFilter's KDoc.
            .filter(RobotsTxtFilter(rulesCache, scraperProperties.robotsEnforced))
            .filter(throttle)
            .build()

    /**
     * Pool, connector, timeouts, `User-Agent` and body decoding — everything both clients share — and a header limit only one
     * of them raises.
     */
    private fun baseClient(
        webClientBuilder: WebClient.Builder,
        scraperProperties: ScraperProperties,
        connectionProvider: ConnectionProvider,
        maxHeaderSize: Int? = null
    ): WebClient.Builder =
        webClientBuilder
            .clientConnector(
                ReactorClientHttpConnector(
                    HttpClient
                        .create(connectionProvider)
                        .let { client -> maxHeaderSize?.let { size -> client.httpResponseDecoder { it.maxHeaderSize(size) } } ?: client }
                        // Each client follows redirects in its RedirectFollowingFilter, where every hop is checked.
                        .followRedirect(false)
                        // Sends `Accept-Encoding: gzip` and decodes gzip and deflate. Reactor Netty does
                        // neither by default, and Uber Arena compresses even a body asked for as `identity`:
                        // Jsoup then parsed the compressed bytes as HTML and found 0 rows, reported as SUCCESS
                        // (#1542). Its `br` answer is ContentDecodingFilter's (#5931).
                        // A body that is not gzip under a gzip header fails to decode; HtmlFetcher retries it with `identity` (#3962).
                        .compress(true)
                        .responseTimeout(scraperProperties.responseTimeout)
                )
            ).defaultHeader("User-Agent", SCRAPER_USER_AGENT)
            .filter(hostResponseTimeoutFilter(scraperProperties.hostResponseTimeouts))
            .filter(hostUserAgentFilter(scraperProperties.plainUserAgentHosts))
            .filter(ContentDecodingFilter())
}

/** Sends [PLAIN_SCRAPER_USER_AGENT] to a host in [hosts]; every other host keeps the default header. */
private fun hostUserAgentFilter(hosts: Set<String>): ExchangeFilterFunction {
    val plainHosts = hosts.map { it.lowercase() }.toSet()
    return ExchangeFilterFunction { request, next ->
        if (request.url().host?.lowercase() in plainHosts) {
            next.exchange(
                ClientRequest
                    .from(request)
                    .headers { it.set(HttpHeaders.USER_AGENT, PLAIN_SCRAPER_USER_AGENT) }
                    .build()
            )
        } else {
            next.exchange(request)
        }
    }
}

/**
 * Overrides the client's response timeout for a request to a host in [timeouts], through Reactor Netty's per-request setting.
 * A host not in the map keeps the client's timeout.
 */
private fun hostResponseTimeoutFilter(timeouts: Map<String, Duration>): ExchangeFilterFunction {
    val byHost = timeouts.mapKeys { (host, _) -> host.lowercase() }
    return ExchangeFilterFunction { request, next ->
        val timeout =
            request
                .url()
                .host
                ?.lowercase()
                ?.let(byHost::get)
        if (timeout == null) {
            next.exchange(request)
        } else {
            next.exchange(
                ClientRequest
                    .from(request)
                    .httpRequest { it.getNativeRequest<HttpClientRequest>().responseTimeout(timeout) }
                    .build()
            )
        }
    }
}
