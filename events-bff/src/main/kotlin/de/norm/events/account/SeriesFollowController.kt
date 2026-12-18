package de.norm.events.account

import de.norm.events.event.EventRepository
import de.norm.events.event.SeriesDatesRepository
import de.norm.events.event.SeriesKey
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
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RestController
import java.time.Clock
import java.time.LocalDate
import java.util.UUID

private val logger = KotlinLogging.logger {}

/**
 * Following a recurring night (#6935): the dates at one venue whose title has the same series key, the event page's
 * `moreDates`. A night has no page and no slug, so a route names one of its dates, or the follow's id where the night may
 * have no upcoming date. Every route needs a session.
 */
@RestController
@RequestMapping("/api/me")
@Tag(name = "Account", description = "The signed-in visitor's account")
class SeriesFollowController(
    private val series: SeriesFollowStore,
    private val follows: FollowStore,
    private val events: EventRepository,
    private val seriesDates: SeriesDatesRepository,
    private val metrics: AccountMetrics,
    private val clock: Clock
) {
    @GetMapping("/series")
    @Operation(summary = "The recurring nights the account follows, by name, each with its next date")
    suspend fun listSeries(
        @AuthenticationPrincipal account: Account
    ): List<SeriesFollowResponse> = series.list(account.id, today()).map(SeriesFollowResponse::of)

    @GetMapping("/series/{eventSlug}")
    @Operation(summary = "Whether the account follows the night of this event, and its bell. A 200 either way")
    suspend fun checkSeries(
        @AuthenticationPrincipal account: Account,
        @PathVariable eventSlug: String
    ): FollowState {
        val notify = series.notify(account.id, keyOf(eventSlug))
        return FollowState(following = notify != null, notify = notify)
    }

    @PutMapping("/series/{eventSlug}")
    @Operation(
        summary = "Follows the night of this event, with the bell off. Following twice changes nothing",
        description = "404 when the event is no recurring night: `seriesFollowable` on the event is false."
    )
    suspend fun followSeries(
        @AuthenticationPrincipal account: Account,
        @PathVariable eventSlug: String
    ): ResponseEntity<Unit> {
        val event = events.findBySlug(eventSlug) ?: refuse(HttpStatus.NOT_FOUND, "No such event")
        if (!seriesDates.forEvent(event, today()).followable) refuse(HttpStatus.NOT_FOUND, "This event is no recurring night")
        val key = keyOf(eventSlug)
        if (series.notify(account.id, key) == null) {
            if (follows.count(account.id) >= MAX_FOLLOWS) refuse(HttpStatus.CONFLICT, "You follow $MAX_FOLLOWS things already. Unfollow one first")
            series.follow(account.id, key, event.title.take(MAX_NAME), clock.instant())
            record(SeriesAction.FOLLOW)
        }
        return ResponseEntity.noContent().build()
    }

    @DeleteMapping("/series/{eventSlug}")
    @Operation(summary = "Stops following the night. Unfollowing what the account does not follow changes nothing")
    suspend fun unfollowSeries(
        @AuthenticationPrincipal account: Account,
        @PathVariable eventSlug: String
    ): ResponseEntity<Unit> {
        if (series.unfollow(account.id, keyOf(eventSlug))) record(SeriesAction.UNFOLLOW)
        return ResponseEntity.noContent().build()
    }

    @PutMapping("/series/{eventSlug}/notify")
    @Operation(summary = "Turns the bell of a followed night on (`instant`) or off (`off`)")
    suspend fun notifySeries(
        @AuthenticationPrincipal account: Account,
        @PathVariable eventSlug: String,
        @RequestBody request: NotifyRequest
    ): ResponseEntity<Unit> {
        val action = bellAction(request.notify)
        if (!series.setNotify(account.id, keyOf(eventSlug), request.notify)) refuse(HttpStatus.NOT_FOUND, "You do not follow this night")
        metrics.record(action)
        logger.info { "Push ${action.tag}: series" }
        return ResponseEntity.noContent().build()
    }

    @DeleteMapping("/series-follows/{id}")
    @Operation(summary = "Stops following a night by the id the list gives, so a night with no upcoming date can go too")
    suspend fun unfollowSeriesById(
        @AuthenticationPrincipal account: Account,
        @PathVariable id: UUID
    ): ResponseEntity<Unit> {
        if (series.unfollow(account.id, id)) record(SeriesAction.UNFOLLOW)
        return ResponseEntity.noContent().build()
    }

    @PutMapping("/series-follows/{id}/notify")
    @Operation(summary = "Turns the bell of a followed night on or off by the id the list gives")
    suspend fun notifySeriesById(
        @AuthenticationPrincipal account: Account,
        @PathVariable id: UUID,
        @RequestBody request: NotifyRequest
    ): ResponseEntity<Unit> {
        val action = bellAction(request.notify)
        if (!series.setNotify(account.id, id, request.notify)) refuse(HttpStatus.NOT_FOUND, "You do not follow this night")
        metrics.record(action)
        logger.info { "Push ${action.tag}: series" }
        return ResponseEntity.noContent().build()
    }

    private suspend fun keyOf(eventSlug: String): SeriesKey = series.keyOf(eventSlug) ?: refuse(HttpStatus.NOT_FOUND, "No such event")

    private fun today(): LocalDate = LocalDate.now(clock)

    private fun record(action: SeriesAction) {
        metrics.record(action)
        logger.info { "Series ${action.tag}" }
    }

    private companion object {
        /** As a watch's name: a night's title can run long. */
        const val MAX_NAME = 200
    }
}
