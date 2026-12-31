package de.norm.events.image

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import de.norm.events.BaseControllerTest
import de.norm.events.scraper.ScraperHttpClientConfig
import de.norm.events.scraper.ScraperProperties
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactlyInAnyOrder
import io.kotest.matchers.collections.shouldNotContain
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.nulls.shouldNotBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldNotContain
import io.kotest.matchers.string.shouldStartWith
import io.micrometer.core.instrument.simple.SimpleMeterRegistry
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.future.await
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.RecordedRequest
import okio.Buffer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.r2dbc.core.await
import org.springframework.r2dbc.core.awaitSingle
import org.testcontainers.containers.MinIOContainer
import software.amazon.awssdk.services.s3.model.CreateBucketRequest
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.security.MessageDigest
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.HexFormat
import javax.imageio.ImageIO

/**
 * [ImageCacheService] and its raw SQL, against a real database.
 *
 * The URL query is `@Query` SQL in an annotation, so a unit test can only assert what a mock was
 * told to return. What matters is which rows PostgreSQL hands back — in particular that one poster
 * on two events is one fetch, not two.
 */
class ImageCacheServiceIntegrationTest : BaseControllerTest() {
    @Autowired
    private lateinit var repository: CachedImageRepository

    @Autowired
    private lateinit var variantRepository: CachedImageVariantRepository

    private val servers = mutableListOf<MockWebServer>()
    private val minio = MinIOContainer(MINIO_TEST_IMAGE)
    private var minioStarted = false

    @AfterEach
    fun closeServers() {
        servers.forEach { it.close() }
        servers.clear()
        if (minioStarted) minio.stop()
        minioStarted = false
    }

    /** A real S3 API, started only for the tests that store — the others need no container. */
    private fun minioStorage(): ImageStorage =
        runBlocking {
            if (!minioStarted) {
                minio.start()
                minioStarted = true
            }
            val properties =
                ImageStorageProperties(bucket = "images", prefix = "staging", endpoint = minio.s3URL, accessKey = minio.userName, secretKey = minio.password)
            val client = ImageStorageConfig().s3AsyncClient(properties)!!
            val _ = runCatching { client.createBucket(CreateBucketRequest.builder().bucket("images").build()).await() }
            ImageStorage(client, properties)
        }

    private suspend fun objectExists(key: String): Boolean {
        val properties =
            ImageStorageProperties(bucket = "images", prefix = "staging", endpoint = minio.s3URL, accessKey = minio.userName, secretKey = minio.password)
        val client = ImageStorageConfig().s3AsyncClient(properties)!!
        return runCatching {
            client
                .headObject(
                    software.amazon.awssdk.services.s3.model.HeadObjectRequest
                        .builder()
                        .bucket("images")
                        .key(key)
                        .build()
                ).await()
        }.isSuccess
    }

    private var venueId: Long = 0
    private var sourceId: Long = 0

    @BeforeEach
    fun seed(): Unit =
        runBlocking {
            venueId = insertVenue()
            sourceId = insertSource()
            insertEvent("a", "https://venue.test/poster-one.jpg")
            // The same poster on a second event. One row, one fetch.
            insertEvent("b", "https://venue.test/poster-one.jpg")
            insertEvent("c", "https://venue.test/poster-two.jpg")
            insertEvent("d", null)
        }

    @Test
    fun `finds each distinct image URL once and ignores events with none`(): Unit =
        runBlocking {
            repository.findUncachedImageUrls(100).toList() shouldContainExactlyInAnyOrder
                listOf("https://venue.test/poster-one.jpg", "https://venue.test/poster-two.jpg")
        }

    @Test
    fun `offers the venue, artist and promoter images too, not only the events'`(): Unit =
        runBlocking {
            // These three columns are written by the admin API and no scraper touches them, so no
            // `event_source` licence applies (#833). Missing them left four render sites hotlinking
            // after the event path had stopped.
            databaseClient.sql("UPDATE events.venue SET image_url = 'https://venue.test/logo.jpg', $IMAGE_CREDIT_SET").await()
            insertArtist("https://artist.test/photo.jpg")
            insertPromoter("https://promoter.test/logo.jpg")

            repository.findUncachedImageUrls(100).toList() shouldContainExactlyInAnyOrder
                listOf(
                    "https://venue.test/poster-one.jpg",
                    "https://venue.test/poster-two.jpg",
                    "https://venue.test/logo.jpg",
                    "https://artist.test/photo.jpg",
                    "https://promoter.test/logo.jpg"
                )
        }

    @Test
    fun `one URL on an event and on its venue is a single fetch`(): Unit =
        runBlocking {
            // `UNION` rather than `UNION ALL`, so the same file under two columns is one object.
            databaseClient.sql("UPDATE events.venue SET image_url = 'https://venue.test/poster-one.jpg', $IMAGE_CREDIT_SET").await()

            repository.findUncachedImageUrls(100).toList() shouldContainExactlyInAnyOrder
                listOf("https://venue.test/poster-one.jpg", "https://venue.test/poster-two.jpg")
        }

    @Test
    fun `a URL already cached is not offered again`(): Unit =
        runBlocking {
            repository.save(CachedImageEntity(sourceUrl = "https://venue.test/poster-one.jpg"))

            repository.findUncachedImageUrls(100).toList() shouldBe listOf("https://venue.test/poster-two.jpg")
        }

    @Test
    fun `the disabled flag fetches nothing`(): Unit =
        runBlocking {
            // The default. Off means no request leaves the process, so CI and a laptop without
            // Docker are unaffected by this module existing (ADR-019 §2.10).
            val service = service(ImageProperties(fetchEnabled = false))

            service.refreshBatch().total shouldBe 0
            repository.count() shouldBe 0
        }

    @Test
    fun `a refusal is written as a negative cache row rather than dropped`(): Unit =
        runBlocking {
            // Every URL here is unroutable, so the real validator refuses both. That is the point:
            // a URL that cannot produce an image must still leave a row, or it is retried nightly
            // forever (ADR-019 §3.6).
            val outcome = service(ImageProperties(fetchEnabled = true)).refreshBatch()

            outcome.failed shouldBe 2
            outcome.fetched shouldBe 0
            val rows = repository.findAll().toList()
            rows.size shouldBe 2
            rows.forEach {
                it.failedAt.shouldNotBeNull()
                // The reason is stored so a blank card can be explained without re-running anything.
                it.failureReason.shouldNotBeNull()
                it.failureKind.shouldNotBeNull()
                it.contentHash shouldBe null
            }
        }

    private fun service(properties: ImageProperties) =
        ImageCacheService(
            repository = repository,
            fetcher =
                ImageFetcher(
                    webClient =
                        org.springframework.web.reactive.function.client.WebClient
                            .builder()
                            .build(),
                    ioDispatcher = kotlinx.coroutines.Dispatchers.IO,
                    validator = ImageUrlValidator(),
                    properties = properties
                ),
            // No client, so `isEnabled()` is false: the service records rows and stores nothing,
            // which is the state a local run without bucket credentials is in.
            storage = ImageStorage(client = null, properties = ImageStorageProperties()),
            properties = properties,
            metrics = ImageCacheMetrics(SimpleMeterRegistry()),
            clock = Clock.systemUTC()
        )

    // the success path, which needs a server to fetch from and a bucket to store in

    @Test
    fun `fetches, stores and records an image in one pass`(): Unit =
        runBlocking {
            // The path every other test here avoids, and the one that matters: a real HTTP response,
            // a real S3 put, and the row that says both happened. It is why MinIO is a container
            // rather than a mock (ADR-019 §2.9).
            val png = pngBytes()
            val server = MockWebServer().also { it.start() }
            servers += server
            server.enqueue(
                MockResponse
                    .Builder()
                    .code(200)
                    .setHeader("Content-Type", "image/png")
                    .setHeader("ETag", "\"v1\"")
                    .body(Buffer().write(png))
                    .build()
            )
            insertEvent("e", server.url("/poster.png").toString())

            val outcome = storingService().refreshBatch()

            outcome.fetched shouldBe 1
            val row = repository.findAll().toList().single { it.contentHash != null }
            row.contentType shouldBe "image/png"
            row.byteSize shouldBe png.size.toLong()
            row.intrinsicWidth shouldBe 12
            row.etag shouldBe "\"v1\""
            row.failedAt.shouldBeNull()
            // And the object is actually in the bucket, not merely claimed by the row.
            objectExists("staging/originals/${row.contentHash}") shouldBe true
        }

    @Test
    fun `a 304 keeps the bytes, counts as unchanged and is not due again`(): Unit =
        runBlocking {
            val server = MockWebServer().also { it.start() }
            servers += server
            server.enqueue(MockResponse.Builder().code(304).build())
            val url = server.url("/poster.png").toString()
            // Truncated to what PostgreSQL stores, so the round trip compares equal.
            val fetchedAt = Instant.now().minus(Duration.ofDays(400)).truncatedTo(ChronoUnit.MICROS)
            repository.save(
                CachedImageEntity(
                    sourceUrl = url,
                    contentHash = "kept",
                    contentType = "image/png",
                    etag = "\"v1\"",
                    fetchedAt = fetchedAt,
                    lastSeenAt = fetchedAt
                )
            )

            val outcome = storingService().refreshBatch()

            outcome.unchanged shouldBe 1
            // The hash must survive a 304, or an unchanged image would lose the object it points at.
            val row = rowOf(url)
            row.contentHash shouldBe "kept"
            row.fetchedAt shouldBe fetchedAt
            // A 304 moves the refresh clock, so the next pass asks about other images (#2785).
            dueNow().map { it.sourceUrl } shouldNotContain url
        }

    @Test
    fun `changed bytes drop the variants rendered from the old ones`(): Unit =
        runBlocking {
            // The variant keys carry the old hash. Kept, they served the old poster under the new
            // hash until the sweep deleted the old objects, and then every size 404ed.
            val url = refetchedImage(previousHash = "old")

            val outcome = storingService().refreshBatch()

            outcome.fetched shouldBe 1
            val row = rowOf(url)
            row.contentHash shouldBe sha256Hex(pngBytes())
            variantRepository.findByCachedImageId(row.id!!).toList() shouldBe emptyList()
        }

    @Test
    fun `identical bytes keep the variants`(): Unit =
        runBlocking {
            val url = refetchedImage(previousHash = sha256Hex(pngBytes()))

            storingService().refreshBatch()

            val row = rowOf(url)
            variantRepository.findByCachedImageId(row.id!!).toList().map { it.storageKey } shouldBe listOf("staging/derived/kept/512.jpg")
        }

    @Test
    fun `an original missing from the bucket is fetched again and then rendered`(): Unit =
        runBlocking {
            // #5707: the row claimed a hash whose object was gone, and every pass asked imgproxy
            // for it and got 404. Now the derivative pass hands it back to the cache pass.
            val png = pngBytes()
            val hash = sha256Hex(png)
            val venue = MockWebServer().also { it.start() }
            servers += venue
            venue.enqueue(
                MockResponse
                    .Builder()
                    .code(200)
                    .setHeader("Content-Type", "image/png")
                    .setHeader("ETag", "\"v2\"")
                    .body(Buffer().write(png))
                    .build()
            )
            val url = venue.url("/poster.png").toString()
            val recently = Instant.now().minus(Duration.ofHours(1))
            repository.save(
                CachedImageEntity(
                    sourceUrl = url,
                    contentHash = hash,
                    contentType = "image/png",
                    etag = "\"v1\"",
                    lastModified = "Sat, 28 Nov 2026 18:00:00 GMT",
                    fetchedAt = recently,
                    lastSeenAt = recently
                )
            )
            val storage = minioStorage()
            val derivatives = derivativeService(storage)

            derivatives.generateBatch() shouldBe DerivativeOutcome(images = 1, missing = 1)

            rowOf(url).let {
                it.contentHash.shouldBeNull()
                it.etag.shouldBeNull()
                it.lastModified.shouldBeNull()
                it.failedAt.shouldBeNull()
            }
            dueNow().map { it.sourceUrl } shouldContain url

            storingService().refreshBatch().fetched shouldBe 1

            // No validators, so the venue was asked for the bytes rather than for a 304.
            venue.takeRequest().headers["If-None-Match"].shouldBeNull()
            rowOf(url).contentHash shouldBe hash
            objectExists("staging/originals/$hash") shouldBe true

            derivatives.generateBatch() shouldBe DerivativeOutcome(images = 1, variants = 1)

            variantRepository.findByCachedImageId(rowOf(url).id!!).toList().map { it.storageKey } shouldBe
                listOf("staging/derived/$hash/192.webp")
        }

    /** A derivative pass whose imgproxy answers as the real one does: 404 while the original is absent. */
    private fun derivativeService(storage: ImageStorage): ImageDerivativeService {
        val imgproxy = MockWebServer().also { it.start() }
        servers += imgproxy
        imgproxy.dispatcher =
            object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    val hash = hashOf(request)
                    val present = hash != null && runBlocking { storage.originalExists(hash) } == true
                    return if (present) {
                        MockResponse
                            .Builder()
                            .code(200)
                            .body(Buffer().write(byteArrayOf(1, 2, 3)))
                            .build()
                    } else {
                        MockResponse
                            .Builder()
                            .code(404)
                            .body("NoSuchKey")
                            .build()
                    }
                }
            }
        val properties = ImgproxyProperties(enabled = true, baseUrl = imgproxy.url("/").toString().trimEnd('/'), widths = listOf(192), formats = listOf("webp"))
        val storageProperties = ImageStorageProperties(bucket = "images", prefix = "staging")
        return ImageDerivativeService(
            repository = repository,
            variantRepository = variantRepository,
            client =
                ImgproxyClient(
                    properties,
                    storageProperties,
                    org.springframework.web.reactive.function.client.WebClient
                        .builder()
                ),
            storage = storage,
            properties = properties,
            imageProperties = ImageProperties(fetchEnabled = true),
            metrics = ImageCacheMetrics(SimpleMeterRegistry())
        )
    }

    /** The hash an imgproxy path asks for: the Base64 source between the options and the extension. */
    private fun hashOf(request: RecordedRequest): String? {
        val encoded = request.target.substringAfterLast('/').substringBeforeLast('.')
        val source =
            runCatching {
                String(
                    java.util.Base64
                        .getUrlDecoder()
                        .decode(encoded)
                )
            }.getOrNull() ?: return null
        return source.substringAfterLast("/originals/", missingDelimiterValue = "").ifBlank { null }
    }

    /** A row due for refresh with one variant, behind a server that answers 200 with [pngBytes]. */
    private suspend fun refetchedImage(previousHash: String): String {
        val server = MockWebServer().also { it.start() }
        servers += server
        server.enqueue(
            MockResponse
                .Builder()
                .code(200)
                .setHeader("Content-Type", "image/png")
                .body(Buffer().write(pngBytes()))
                .build()
        )
        val url = server.url("/poster.png").toString()
        val longAgo = Instant.now().minus(Duration.ofDays(400))
        val row = repository.save(CachedImageEntity(sourceUrl = url, contentHash = previousHash, fetchedAt = longAgo, lastSeenAt = longAgo))
        variantRepository.save(
            CachedImageVariantEntity(cachedImageId = row.id!!, width = 512, format = "jpg", storageKey = "staging/derived/kept/512.jpg", byteSize = 1)
        )
        return url
    }

    private fun sha256Hex(bytes: ByteArray): String = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))

    @Test
    fun `a success not asked about for the refresh window is due, oldest question first`(): Unit =
        runBlocking {
            val now = Instant.now()
            val older = saveFetched("https://venue.test/older.jpg", lastSeenAt = now.minus(Duration.ofDays(40)))
            val old = saveFetched("https://venue.test/old.jpg", lastSeenAt = now.minus(Duration.ofDays(31)))
            // Downloaded long ago, but asked yesterday and answered 304. Not due.
            saveFetched("https://venue.test/asked.jpg", lastSeenAt = now.minus(Duration.ofDays(1)))

            dueNow().map { it.sourceUrl } shouldBe listOf(older.sourceUrl, old.sourceUrl)
        }

    @Test
    fun `a 304 on a retried failure makes the row a success again`(): Unit =
        runBlocking {
            // The retry branch selects by `failed_at`, so a 304 that left it set made the row due on
            // every pass after its cooldown, five minutes apart (#2962).
            val server = MockWebServer().also { it.start() }
            servers += server
            server.enqueue(MockResponse.Builder().code(304).build())
            val url = server.url("/back.png").toString()
            val failedAt = Instant.now().minus(Duration.ofDays(8))
            repository.save(
                CachedImageEntity(
                    sourceUrl = url,
                    contentHash = "kept",
                    contentType = "image/png",
                    etag = "\"v1\"",
                    fetchedAt = failedAt.minus(Duration.ofDays(30)),
                    lastSeenAt = failedAt,
                    failedAt = failedAt,
                    failureReason = "HTTP 503",
                    failureKind = ImageFailureKind.HTTP_ERROR
                )
            )
            dueNow().map { it.sourceUrl } shouldContain url

            storingService().refreshBatch().unchanged shouldBe 1

            val row = rowOf(url)
            row.failedAt.shouldBeNull()
            row.failureReason.shouldBeNull()
            row.failureKind.shouldBeNull()
            row.contentHash shouldBe "kept"
            dueNow().map { it.sourceUrl } shouldNotContain url
        }

    @Test
    fun `a refused image that once downloaded waits out the retry cooldown`(): Unit =
        runBlocking {
            // Its old `fetched_at` used to make it due again on the very next pass, so one dead
            // image was asked for every five minutes.
            val now = Instant.now()
            saveFetched("https://venue.test/gone.jpg", lastSeenAt = now.minus(Duration.ofDays(1)), failedAt = now.minus(Duration.ofDays(1)))
            val cooled =
                saveFetched("https://venue.test/back.jpg", lastSeenAt = now.minus(Duration.ofDays(8)), failedAt = now.minus(Duration.ofDays(8)))

            dueNow().map { it.sourceUrl } shouldBe listOf(cooled.sourceUrl)
        }

    @Test
    fun `each refusal is logged at WARN with the host and the reason`(): Unit =
        runBlocking {
            val logger = LoggerFactory.getLogger(ImageCacheService::class.java) as Logger
            val appender = ListAppender<ILoggingEvent>().apply { start() }
            logger.addAppender(appender)
            try {
                service(ImageProperties(fetchEnabled = true)).refreshBatch()
            } finally {
                logger.detachAppender(appender)
            }

            val warnings = appender.list.filter { it.level == Level.WARN }.map { it.formattedMessage }
            warnings.size shouldBe 2
            warnings.forEach {
                it shouldStartWith "Image refused by venue.test: "
                // The path is not needed to act on it, and the row holds the full URL.
                it shouldNotContain "poster"
            }
        }

    @Test
    fun `a 429 skips the rest of that host's images in the pass, and no other host's`(): Unit =
        runBlocking {
            val server = MockWebServer()
            server.dispatcher =
                object : Dispatcher() {
                    override fun dispatch(request: RecordedRequest): MockResponse =
                        if (request.target.startsWith("/throttled")) {
                            MockResponse.Builder().code(429).build()
                        } else {
                            MockResponse
                                .Builder()
                                .code(200)
                                .setHeader("Content-Type", "image/png")
                                .body(Buffer().write(pngBytes()))
                                .build()
                        }
                }
            server.start()
            servers += server
            // One server, two hosts: `localhost` refuses, `127.0.0.1` answers.
            val throttledUrls = listOf("/throttled-1.png", "/throttled-2.png").map { server.url(it).toString() }
            val otherUrl = server.url("/poster.png").toString().replace("localhost", "127.0.0.1")
            throttledUrls.forEachIndexed { i, url -> insertEvent("t$i", url) }
            insertEvent("o", otherUrl)

            val outcome = withWarnings { storingService().refreshBatch() }

            // `failed` also counts the setup's unroutable `venue.test` images, so it is not asserted.
            outcome.first.fetched shouldBe 1
            outcome.first.skipped shouldBe 1
            server.requestCount shouldBe 2
            val rows = repository.findAll().toList().filter { it.sourceUrl in throttledUrls + otherUrl }
            // The skipped URL has no row, so the next pass offers it again.
            rows.map { it.sourceUrl } shouldContainExactlyInAnyOrder listOf(rows.single { it.failureReason == THROTTLED_REASON }.sourceUrl, otherUrl)
            outcome.second shouldContain "Image host localhost answered 429; skipped 1 more of its images this pass"
        }

    @Test
    fun `a 429 is due again after an hour, while another refusal waits the full cooldown`(): Unit =
        runBlocking {
            val twoHoursAgo = Instant.now().minus(Duration.ofHours(2))
            val throttled = saveFetched("https://host.test/busy.jpg", lastSeenAt = twoHoursAgo, failedAt = twoHoursAgo, failureReason = THROTTLED_REASON)
            saveFetched("https://host.test/gone.jpg", lastSeenAt = twoHoursAgo, failedAt = twoHoursAgo)

            dueNow().map { it.sourceUrl } shouldBe listOf(throttled.sourceUrl)
        }

    /** What [block] returned, and every WARN line [ImageCacheService] wrote while it ran. */
    private suspend fun <T> withWarnings(block: suspend () -> T): Pair<T, List<String>> {
        val logger = LoggerFactory.getLogger(ImageCacheService::class.java) as Logger
        val appender = ListAppender<ILoggingEvent>().apply { start() }
        logger.addAppender(appender)
        val result =
            try {
                block()
            } finally {
                logger.detachAppender(appender)
            }
        return result to appender.list.filter { it.level == Level.WARN }.map { it.formattedMessage }
    }

    private suspend fun rowOf(url: String): CachedImageEntity = repository.findAll().toList().single { it.sourceUrl == url }

    private suspend fun dueNow(): List<CachedImageEntity> {
        val properties = ImageProperties()
        val now = Instant.now()
        return repository
            .findDueForRefresh(
                refreshBefore = now.minus(properties.refreshAfter),
                retryBefore = now.minus(properties.retryFailedAfter),
                throttledBefore = now.minus(properties.retryThrottledAfter),
                limit = 100
            ).toList()
    }

    private suspend fun saveFetched(
        url: String,
        lastSeenAt: Instant,
        failedAt: Instant? = null,
        failureReason: String = "HTTP 404"
    ) = repository.save(
        CachedImageEntity(
            sourceUrl = url,
            contentHash = "hash-$url",
            fetchedAt = lastSeenAt.minus(Duration.ofDays(400)),
            lastSeenAt = lastSeenAt,
            failedAt = failedAt,
            failureReason = failedAt?.let { failureReason }
        )
    )

    private fun storingService(): ImageCacheService {
        val properties = ImageProperties(fetchEnabled = true)
        val scraper = ScraperProperties(politeDelayMillis = 0)
        val config = ScraperHttpClientConfig()
        return ImageCacheService(
            repository = repository,
            fetcher =
                ImageFetcher(
                    webClient =
                        config.scraperBaseWebClient(
                            webClientBuilder =
                                org.springframework.web.reactive.function.client.WebClient
                                    .builder(),
                            scraperProperties = scraper,
                            connectionProvider = config.scraperConnectionProvider(scraper),
                            throttle = config.perHostThrottlingFilter(scraper),
                            redirectGuard = { null },
                            ioDispatcher = kotlinx.coroutines.Dispatchers.IO
                        ),
                    ioDispatcher = kotlinx.coroutines.Dispatchers.IO,
                    // MockWebServer listens on loopback, which the real guard refuses by design.
                    validator =
                        object : ImageUrlValidator() {
                            override fun reject(url: String): String? = null
                        },
                    properties = properties
                ),
            storage = minioStorage(),
            properties = properties,
            metrics = ImageCacheMetrics(SimpleMeterRegistry()),
            clock = Clock.systemUTC()
        )
    }

    private fun pngBytes(): ByteArray =
        ByteArrayOutputStream()
            .also { ImageIO.write(BufferedImage(12, 8, BufferedImage.TYPE_INT_RGB), "png", it) }
            .toByteArray()

    // seeding

    private suspend fun insertVenue(): Long =
        databaseClient
            .sql(
                "INSERT INTO events.venue (name, slug, address, city, postal_code) " +
                    "VALUES ('Test Venue', 'test-venue', 'Somewhere 1', 'Berlin', '10999') RETURNING id"
            ).map { row, _ -> row.get("id", Number::class.java)!!.toLong() }
            .awaitSingle()

    private suspend fun insertSource(): Long =
        databaseClient
            .sql(
                """
                INSERT INTO events.event_source (venue_id, name, slug, url, source_type)
                VALUES ($venueId, 'test', 'test', 'https://venue.test/events', 'CASSIOPEIA') RETURNING id
                """.trimIndent()
            ).map { row, _ -> row.get("id", Number::class.java)!!.toLong() }
            .awaitSingle()

    private suspend fun insertArtist(imageUrl: String) =
        databaseClient
            .sql(
                "INSERT INTO events.artist (name, slug, image_url, $IMAGE_CREDIT_COLUMNS) " +
                    "VALUES ('Act', 'act', '$imageUrl', $IMAGE_CREDIT_VALUES)"
            ).await()

    private suspend fun insertPromoter(imageUrl: String) =
        databaseClient
            .sql(
                "INSERT INTO events.promoter (name, slug, image_url, $IMAGE_CREDIT_COLUMNS) " +
                    "VALUES ('Promo', 'promo', '$imageUrl', $IMAGE_CREDIT_VALUES)"
            ).await()

    private suspend fun insertEvent(
        key: String,
        imageUrl: String?
    ) = databaseClient
        .sql(
            """
            INSERT INTO events.event
                (venue_id, event_source_id, source_id, title, slug, event_date, image_url, event_type, status)
            VALUES ($venueId, $sourceId, 'test:$key', 'Show $key', 'show-$key', CURRENT_DATE + 10,
                    ${imageUrl?.let { "'$it'" } ?: "NULL"}, 'CONCERT', 'SCHEDULED')
            """.trimIndent()
        ).await()
}
