package de.norm.events.account

import io.github.oshai.kotlinlogging.KotlinLogging
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.DeleteMapping
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.time.Clock
import java.time.Instant

private val logger = KotlinLogging.logger {}

/**
 * The secret link of the account's private calendar feed (#4023). The token is answered once, at
 * its making; the database keeps only its hash, so a lost link is replaced, never shown again.
 */
@RestController
@RequestMapping("/api/me/calendar-token")
@Tag(name = "Account", description = "The signed-in visitor's account")
class CalendarTokenController(
    private val tokens: CalendarTokenStore,
    private val clock: Clock
) {
    @GetMapping
    @Operation(summary = "Whether the account has a calendar link, and when it was made. Never the token")
    suspend fun status(
        @AuthenticationPrincipal account: Account
    ): CalendarTokenStatus = CalendarTokenStatus(tokens.createdAt(account.id))

    @PostMapping
    @Operation(summary = "Makes a new calendar link and answers its token, once. The old link stops working")
    suspend fun create(
        @AuthenticationPrincipal account: Account
    ): CalendarTokenResponse {
        val token = SecretTokens.next()
        tokens.replace(account.id, SecretTokens.hash(token), clock.instant())
        logger.info { "Calendar link made" }
        return CalendarTokenResponse(token)
    }

    @DeleteMapping
    @Operation(summary = "Turns the calendar link off. Turning off one that does not exist changes nothing")
    suspend fun revoke(
        @AuthenticationPrincipal account: Account
    ): ResponseEntity<Unit> {
        tokens.revoke(account.id)
        logger.info { "Calendar link revoked" }
        return ResponseEntity.noContent().build()
    }
}

data class CalendarTokenStatus(
    /** When the current link was made, or null when there is none. */
    val createdAt: Instant?
)

data class CalendarTokenResponse(
    /** The secret for `/api/calendar/rsvps.ics?token=`. Shown once. */
    val token: String
)
