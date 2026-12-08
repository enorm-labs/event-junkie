package de.norm.events.counter

import de.norm.events.common.QueryParameters
import io.swagger.v3.oas.annotations.Operation
import io.swagger.v3.oas.annotations.Parameter
import io.swagger.v3.oas.annotations.tags.Tag
import org.springframework.http.HttpHeaders
import org.springframework.http.HttpStatus
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestHeader
import org.springframework.web.bind.annotation.RequestMapping
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.ResponseStatus
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.server.ServerWebExchange

/** The beacon of a feature in use (#6196). It adds one to a daily count, and nothing about the visitor is kept. */
@RestController
@RequestMapping("/api/counters")
@Tag(name = "Counters", description = "Aggregate counts with no visitor in them")
class FeatureCountController(
    private val counters: Counters
) {
    @PostMapping("/features")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @Operation(
        summary = "Count one use of a feature",
        description =
            "The site sends it as a beacon when a visitor shares a page, adds an event to a calendar, subscribes to the " +
                "calendar feed or follows a listen link. Adds one to a count per day and feature, and stores nothing about the visitor."
    )
    fun feature(
        @Parameter(description = "The feature used.", required = true)
        @RequestParam feature: Feature,
        @Parameter(hidden = true)
        @RequestHeader(HttpHeaders.USER_AGENT, required = false)
        userAgent: String?,
        exchange: ServerWebExchange
    ) {
        PARAMS.rejectUnknownIn(exchange)
        counters.feature(feature, userAgent)
    }

    private companion object {
        val PARAMS = QueryParameters.accepting(QueryParameters.named("feature"))
    }
}
