package de.norm.events.account

import io.github.oshai.kotlinlogging.KotlinLogging
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.http.HttpStatus
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PutMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.time.Clock

private val logger = KotlinLogging.logger {}

/**
 * The events picked for the Instagram posts, on the event page. Only for an account the operator allowed
 * ([Account.canPickPosts]); every other account gets a 403, for the list too. `scripts/post-picks.py` reads the picks
 * through the importer's admin API.
 */
@RestController
@RequestMapping("/api/me/post-picks")
@Tag(name = "Account", description = "The signed-in visitor's account")
class PostPickController(
    private val picks: PostPickStore,
    private val rsvps: RsvpStore,
    private val clock: Clock
) {
    @GetMapping
    @Operation(summary = "The slugs of the events picked for the Instagram posts. Only for an account the operator allowed")
    suspend fun list(
        @AuthenticationPrincipal account: Account
    ): List<String> {
        allowed(account)
        return picks.slugs()
    }

    @PutMapping("/{slug}")
    @Operation(summary = "Picks an event for the Instagram posts. Picking it again changes nothing")
    suspend fun add(
        @AuthenticationPrincipal account: Account,
        @PathVariable slug: String
    ): ResponseEntity<Unit> {
        allowed(account)
        val eventId = eventId(slug)
        if (picks.add(eventId, clock.instant())) logger.info { "Post pick added: event $eventId" }
        return ResponseEntity.noContent().build()
    }

    @DeleteMapping("/{slug}")
    @Operation(summary = "Takes an event off the picks. Removing one that is not picked changes nothing")
    suspend fun remove(
        @AuthenticationPrincipal account: Account,
        @PathVariable slug: String
    ): ResponseEntity<Unit> {
        allowed(account)
        val eventId = eventId(slug)
        if (picks.remove(eventId)) logger.info { "Post pick removed: event $eventId" }
        return ResponseEntity.noContent().build()
    }

    private suspend fun eventId(slug: String): Long = rsvps.eventId(slug) ?: refuse(HttpStatus.NOT_FOUND, "No such event")

    private fun allowed(account: Account) {
        if (!account.canPickPosts) refuse(HttpStatus.FORBIDDEN, "This account cannot pick events for posts")
    }
}
