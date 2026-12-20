package de.norm.events.account

import de.norm.events.common.BERLIN
import io.github.oshai.kotlinlogging.KotlinLogging
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.media.Schema
import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.format.annotation.DateTimeFormat
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.server.ResponseStatusException
import java.time.Instant
import java.time.LocalDate

private val logger = KotlinLogging.logger {}

@Schema(description = "One event picked for the Instagram posts")
data class PostPickResponse(
    val slug: String,
    val title: String,
    val eventDate: LocalDate,
    val venue: String,
    val pickedAt: Instant
)

data class CanPickPostsRequest(
    @Schema(description = "The account's address, as it signs in.", example = "operator@example.de")
    val email: String,
    @Schema(description = "True shows the account the pick button on every event page; false, the default, hides it. The picks stay.", example = "true")
    val enabled: Boolean
)

data class CanPickFeaturedRequest(
    @Schema(description = "The account's address, as it signs in.", example = "operator@example.de")
    val email: String,
    @Schema(description = "True shows the account the \"Our pick\" button on every event page; false, the default, hides it. The picks stay.", example = "true")
    val enabled: Boolean
)

/**
 * The events picked for the Instagram posts, and which account may pick them or set "Our pick" (#7025) on the event page.
 * `scripts/post-picks.py` reads the list.
 */
@RestController
@RequestMapping("/api/admin")
@Tag(name = "Admin: Post picks", description = "Events picked for the Instagram posts, and who may pick them or set \"Our pick\"")
class PostPickAdminController(
    private val store: PostPickAdminStore
) {
    @GetMapping("/post-picks")
    @Operation(summary = "The picked events, by date")
    suspend fun list(
        @Parameter(description = "Earliest event date (inclusive), ISO-8601. Defaults to today in Berlin.")
        @RequestParam(required = false)
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
        from: LocalDate?
    ): List<PostPickResponse> = store.list(from ?: LocalDate.now(BERLIN)).map { PostPickResponse(it.slug, it.title, it.eventDate, it.venue, it.pickedAt) }

    @PutMapping("/accounts/can-pick-posts")
    @Operation(summary = "Lets an account pick events for the Instagram posts, or withdraws it")
    suspend fun canPickPosts(
        @RequestBody request: CanPickPostsRequest
    ): ResponseEntity<Unit> {
        val id = store.setCanPick(request.email, request.enabled) ?: throw ResponseStatusException(HttpStatus.NOT_FOUND, "No account with that address")
        // The id, never the address: the log leaves the cluster.
        logger.info { "Account $id ${if (request.enabled) "may" else "may no longer"} pick events for posts" }
        return ResponseEntity.noContent().build()
    }

    @PutMapping("/accounts/can-pick-featured")
    @Operation(summary = "Lets an account set \"Our pick\" on the event page, or withdraws it")
    suspend fun canPickFeatured(
        @RequestBody request: CanPickFeaturedRequest
    ): ResponseEntity<Unit> {
        val id =
            store.setCanPickFeatured(request.email, request.enabled)
                ?: throw ResponseStatusException(HttpStatus.NOT_FOUND, "No account with that address")
        // The id, never the address: the log leaves the cluster.
        logger.info { "Account $id ${if (request.enabled) "may" else "may no longer"} set our pick" }
        return ResponseEntity.noContent().build()
    }
}
