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
 * "Our pick" on the event page (#7025). Only for an account the operator allowed ([Account.canPickFeatured]); every other
 * account gets a 403. Every visitor sees the result: the badge, and the lead card of `/events`. The public read cache
 * keeps the old state for up to `app.api.cache.ttl-seconds`, and a browser's own copy for as long again, so the
 * button reads the stored state from here.
 */
@RestController
@RequestMapping("/api/me/featured-picks")
@Tag(name = "Account", description = "The signed-in visitor's account")
class FeaturedPickController(
    private val picks: FeaturedPickStore,
    private val rsvps: RsvpStore,
    private val clock: Clock
) {
    @GetMapping("/{slug}")
    @Operation(summary = "Whether the event is \"Our pick\" now, read past the public cache. Only for an account the operator allowed")
    suspend fun picked(
        @AuthenticationPrincipal account: Account,
        @PathVariable slug: String
    ): FeaturedPickResponse {
        allowed(account)
        return FeaturedPickResponse(picks.isPicked(eventId(slug), clock.instant()))
    }

    @PutMapping("/{slug}")
    @Operation(summary = "Makes an event \"Our pick\" until the end of its last day, Berlin time. A 409 when the event is over")
    suspend fun pick(
        @AuthenticationPrincipal account: Account,
        @PathVariable slug: String
    ): ResponseEntity<Unit> {
        allowed(account)
        val eventId = eventId(slug)
        val until = picks.pick(eventId, clock.instant()) ?: refuse(HttpStatus.CONFLICT, "The event is over")
        logger.info { "Our pick set: event $eventId until $until" }
        return ResponseEntity.noContent().build()
    }

    @DeleteMapping("/{slug}")
    @Operation(summary = "Takes \"Our pick\" off an event, also one the admin app set. Clearing one that is not picked changes nothing")
    suspend fun clear(
        @AuthenticationPrincipal account: Account,
        @PathVariable slug: String
    ): ResponseEntity<Unit> {
        allowed(account)
        val eventId = eventId(slug)
        if (picks.clear(eventId)) logger.info { "Our pick cleared: event $eventId" }
        return ResponseEntity.noContent().build()
    }

    private suspend fun eventId(slug: String): Long = rsvps.eventId(slug) ?: refuse(HttpStatus.NOT_FOUND, "No such event")

    private fun allowed(account: Account) {
        if (!account.canPickFeatured) refuse(HttpStatus.FORBIDDEN, "This account cannot set our pick")
    }
}

/** The stored state of "Our pick" on one event. */
data class FeaturedPickResponse(
    val featured: Boolean
)
