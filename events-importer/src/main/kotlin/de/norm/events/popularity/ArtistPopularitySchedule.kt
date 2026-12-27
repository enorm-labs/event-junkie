package de.norm.events.popularity

import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.stereotype.Component

/** Starts [ArtistPopularityService] once a week. Off in tests (`app.scheduling.enabled: false`), which call the service directly. */
@Component
@ConditionalOnProperty(name = ["app.scheduling.enabled"], havingValue = "true", matchIfMissing = true)
class ArtistPopularitySchedule(
    private val service: ArtistPopularityService
) {
    /** 05:15 Berlin on Mondays, after the night's imports. The service logs and swallows a failed pass. */
    @Scheduled(cron = $$"${app.popularity.cron:0 15 5 * * MON}", zone = "Europe/Berlin")
    suspend fun weekly() {
        service.runOnce()
    }
}
