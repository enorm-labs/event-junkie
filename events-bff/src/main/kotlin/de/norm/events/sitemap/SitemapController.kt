package de.norm.events.sitemap

import io.github.oshai.kotlinlogging.KotlinLogging
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.media.Content
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.responses.ApiResponse
import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.core.io.buffer.DataBuffer
import org.springframework.core.io.buffer.DefaultDataBufferFactory
import org.springframework.http.CacheControl
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import reactor.core.publisher.Flux
import java.time.Duration

private val logger = KotlinLogging.logger {}

/**
 * The detail-page sitemaps (#367). A crawler never calls this path: a sitemap only vouches for URLs
 * under its own directory, so the frontend serves each one at the site root, as
 * `/sitemap-<kind>.xml`, through the meta-injection sidecar, and `/sitemap.xml` indexes them.
 *
 * The body is streamed in small buffers, written as Netty asks for them: the events sitemap as one
 * `String` outgrew the BFF's direct memory (#7693).
 */
@RestController
@RequestMapping("/api/sitemaps")
@Tag(name = "Sitemaps", description = "Detail-page sitemaps, served at the site root by the frontend")
class SitemapController(
    private val repository: SitemapRepository
) {
    @GetMapping("/{kind:events|venues|artists|promoters}.xml", produces = [MediaType.APPLICATION_XML_VALUE])
    @Operation(summary = "List the detail pages of one kind worth crawling, in both locales, as a sitemap")
    // The document, not the buffers it is sent in.
    @ApiResponse(
        responseCode = "200",
        description = "OK",
        content = [Content(mediaType = MediaType.APPLICATION_XML_VALUE, schema = Schema(type = "string"))]
    )
    suspend fun sitemap(
        @PathVariable kind: String
    ): ResponseEntity<Flux<DataBuffer>> {
        val sitemapKind = requireNotNull(SitemapKind.fromPath(kind)) { "The path pattern admits $kind" }
        val body =
            Flux
                .fromIterable(SitemapXml.chunks(sitemapKind, repository.entries(sitemapKind)).asIterable())
                .map<DataBuffer>(DefaultDataBufferFactory.sharedInstance::wrap)
                // The status is sent by now, so the client sees only a cut-off file.
                .doOnError { logger.error(it) { "The $kind sitemap failed after its status was sent" } }
        return ResponseEntity
            .ok()
            // An hour, as the static sitemap has: a crawler reads it a few times a day at most.
            .cacheControl(CacheControl.maxAge(Duration.ofHours(1)).cachePublic())
            .contentType(MediaType.APPLICATION_XML)
            .body(body)
    }
}
