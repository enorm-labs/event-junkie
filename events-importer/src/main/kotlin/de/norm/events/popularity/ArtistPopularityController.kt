package de.norm.events.popularity

import de.norm.events.common.BERLIN
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.tags.Tag
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.springframework.beans.factory.DisposableBean
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.format.annotation.DateTimeFormat
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.server.ResponseStatusException
import java.time.LocalDate

/** The popularity hint's admin routes (#7491), under `/api/admin`, so no Ingress path reaches them and no visitor sees a count. */
@RestController
@RequestMapping("/api/admin/artist-popularity")
@Tag(name = "Admin: Artist popularity", description = "ListenBrainz listeners of billed acts, a hint for the picks")
class ArtistPopularityController(
    private val service: ArtistPopularityService,
    private val store: ArtistPopularityStore,
    @Qualifier("ioDispatcher") ioDispatcher: CoroutineDispatcher
) : DisposableBean {
    /** Outlives the request, so a pass is not cancelled when the caller's port-forward times out. */
    private val scope = CoroutineScope(SupervisorJob() + ioDispatcher)

    /** Starts one pass now instead of next Monday. Returns at once; the pass logs its result. */
    @PostMapping("/refresh")
    @ResponseStatus(HttpStatus.ACCEPTED)
    @Operation(summary = "Read the counts of the acts billed in the next 30 days once, in the background")
    fun refresh() {
        scope.launch { service.runOnce() }
    }

    /** Per event from [from] to [to], the best-known act and its listener count. Events with no count are left out. */
    @GetMapping("/events")
    @Operation(summary = "The best-known act per event in a date range, by ListenBrainz listeners")
    suspend fun events(
        @Parameter(description = "First day, ISO date; today in Berlin when left out")
        @RequestParam(required = false)
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
        from: LocalDate?,
        @Parameter(description = "Last day, ISO date, at most 120 days after the first; 30 days after it when left out")
        @RequestParam(required = false)
        @DateTimeFormat(iso = DateTimeFormat.ISO.DATE)
        to: LocalDate?
    ): List<EventTopAct> {
        val start = from ?: LocalDate.now(BERLIN)
        val end = to ?: start.plusDays(DEFAULT_DAYS)
        if (end.isBefore(start) || end.isAfter(start.plusDays(MAX_DAYS))) {
            throw ResponseStatusException(HttpStatus.BAD_REQUEST, "to must be on or after from, and at most $MAX_DAYS days later")
        }
        return store.topActs(start, end)
    }

    override fun destroy() = scope.cancel()

    companion object {
        private const val DEFAULT_DAYS = 30L
        private const val MAX_DAYS = 120L
    }
}
