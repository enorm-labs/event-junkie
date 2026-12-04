package de.norm.events.importing

import de.norm.events.event.EventEntity
import de.norm.events.event.endsBeforeStartSameDay
import de.norm.events.scraper.LogFields
import io.github.oshai.kotlinlogging.KotlinLogging
import io.github.oshai.kotlinlogging.Level

private val logger = KotlinLogging.logger {}

/**
 * This row with an end before its start on the start day moved to the next morning. Kater printed
 * `Fr. 04.12 22:00 — Fr. 04.12 08:00`, and the site showed the night as over before it opened. Applied
 * after the pins, so a hand-set start meets the fresh end, and a refused row would roll back the whole source.
 */
internal fun EventEntity.endingAfterStart(): EventEntity {
    if (!endsBeforeStartSameDay(eventDate, startTime, endDate, endTime)) return this
    logger.at(Level.WARN) {
        message = "End $endDate $endTime before start $startTime on '$title'; stored on the next day"
        payload = mapOf(LogFields.EVENT_SOURCE_ID to sourceId)
    }
    return copy(endDate = endDate?.plusDays(1))
}
