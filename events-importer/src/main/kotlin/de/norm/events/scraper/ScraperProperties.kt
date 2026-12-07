package de.norm.events.scraper

import org.springframework.boot.context.properties.ConfigurationProperties
import java.time.Duration

/**
 * Configuration properties for the HTML scraping infrastructure.
 *
 * Bound to the `app.scraper` prefix in `application.yaml`. Controls timeouts
 * and rate limiting for outbound HTTP requests made by [HtmlFetcher].
 *
 * The response body size limit is configured separately via the standard
 * Spring Boot property `spring.http.codecs.max-in-memory-size` (applies globally
 * to all WebClient codecs).
 */
@ConfigurationProperties(prefix = "app.scraper")
data class ScraperProperties(
    /** Maximum time to wait for a server response before aborting the fetch. */
    val responseTimeout: Duration = Duration.ofSeconds(DEFAULT_RESPONSE_TIMEOUT_SECONDS),
    /**
     * Overrides [responseTimeout] for the hosts it names.
     *
     * Per host, because a global raise holds a `max-concurrency` slot longer at every hanging host. `radar.squat.net` gets 60 s:
     * a cold group search can take over 30 s (see #2840).
     */
    val hostResponseTimeouts: Map<String, Duration> = emptyMap(),
    /**
     * The hosts sent [PLAIN_SCRAPER_USER_AGENT] in place of the shared `User-Agent`: their WAF refuses the
     * `(compatible; …)` frame. Per host, not per importer, so the page, its images and its `robots.txt` all pass (#3825).
     */
    val plainUserAgentHosts: Set<String> = emptySet(),
    /** Politeness delay between consecutive detail page fetches to avoid overwhelming target servers. */
    val politeDelayMillis: Long = DEFAULT_POLITE_DELAY_MILLIS,
    /**
     * Overrides [politeDelayMillis] for the hosts it names, where the gap is longer.
     *
     * Per host, because a host's own policy can ask for more than `robots.txt` says. Wikimedia's media
     * hosts cap a client at 25 Mbps, and an 8 MB original 200 ms after the last one is far above it (#3755).
     */
    val hostPoliteDelays: Map<String, Duration> = emptyMap(),
    /**
     * Hosts that share one server, by group name, each group with one gap for all its hosts.
     *
     * [hostPoliteDelays] spaces requests per host name, so three importers reading three sibling hosts at once
     * send three times the rate to one address. The Velomax halls drew HTTP 429 that way (#5873).
     */
    val hostThrottleGroups: Map<String, HostThrottleGroup> = emptyMap(),
    /**
     * Whether a `robots.txt` disallow **blocks** the request, or only records it.
     *
     * `true`, so that honouring a venue's rules is the fail-safe: a deployment that configures
     * nothing still obeys them, and ignoring them takes an explicit decision somebody wrote down.
     *
     * **It costs nothing today and buys the day a venue changes its mind.** A full import of every
     * source found no disallowed URL, at a listing or at any detail page (#795). Enforcement is what
     * turns a venue adding a rule into a loud `robots_disallowed` failure, rather than into us
     * continuing to fetch what they now forbid.
     */
    val robotsEnforced: Boolean = true,
    /**
     * How long a parsed `robots.txt` is reused before it is read again.
     *
     * A day, to match the default `import_interval_minutes`: any shorter and a single import run
     * re-reads the file it just read, any longer and a venue's edit takes more than one cycle to
     * reach us.
     */
    val robotsCacheTtl: Duration = Duration.ofHours(DEFAULT_ROBOTS_CACHE_TTL_HOURS),
    /**
     * How long a 5xx answer for `robots.txt` is reused, in place of [robotsCacheTtl].
     *
     * A 5xx reads as a complete disallow, so a day of it fails every retry of that day even when the
     * venue recovered minutes later (#3754). An hour is under the six-hour retry interval, so the next
     * retry reads the file again, and still keeps one run's detail pages from re-reading it.
     */
    val robotsUnreadableCacheTtl: Duration = Duration.ofHours(DEFAULT_ROBOTS_UNREADABLE_CACHE_TTL_HOURS),
    /**
     * The longest `Crawl-delay` we wait between two requests to one host. A host that asks for more is
     * read as disallowing everything, because waiting less than it asks is not honouring it. Five
     * minutes is the `crawler-commons` default. A list-and-detail source at that pace outlasts the
     * staleness timeout after six pages, which is why the WARN names the host.
     */
    val maxCrawlDelay: Duration = Duration.ofSeconds(DEFAULT_MAX_CRAWL_DELAY_SECONDS),
    /**
     * How long a pooled connection may sit idle before it is closed on our side. Under the 30–60 s
     * keep-alive of nginx and Cloudflare, so we drop a connection before the server does rather than
     * reuse one it already closed (#2798).
     */
    val connectionMaxIdleTime: Duration = Duration.ofSeconds(DEFAULT_CONNECTION_MAX_IDLE_SECONDS),
    /** How often the pool closes idle connections in the background, not only when one is acquired. */
    val connectionEvictionInterval: Duration = Duration.ofSeconds(DEFAULT_CONNECTION_EVICTION_SECONDS)
) {
    /** One entry of [hostThrottleGroups]. */
    data class HostThrottleGroup(
        val hosts: Set<String> = emptySet(),
        val delay: Duration = Duration.ZERO
    )

    companion object {
        private const val DEFAULT_RESPONSE_TIMEOUT_SECONDS = 30L
        private const val DEFAULT_POLITE_DELAY_MILLIS = 200L
        private const val DEFAULT_ROBOTS_CACHE_TTL_HOURS = 24L
        private const val DEFAULT_ROBOTS_UNREADABLE_CACHE_TTL_HOURS = 1L
        private const val DEFAULT_MAX_CRAWL_DELAY_SECONDS = 300L
        private const val DEFAULT_CONNECTION_MAX_IDLE_SECONDS = 20L
        private const val DEFAULT_CONNECTION_EVICTION_SECONDS = 30L
    }
}
