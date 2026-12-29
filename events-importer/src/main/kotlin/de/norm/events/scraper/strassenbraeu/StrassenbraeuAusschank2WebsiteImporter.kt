package de.norm.events.scraper.strassenbraeu

import de.norm.events.common.BERLIN
import de.norm.events.scraper.ApiClient
import de.norm.events.scraper.EventSource
import org.springframework.stereotype.Component
import java.time.Clock

/** The brewery's second bar, in Kreuzberg by the Görlitzer Park, which hosts the jazz jam. */
@Component
class StrassenbraeuAusschank2WebsiteImporter(
    apiClient: ApiClient,
    clock: Clock = Clock.system(BERLIN)
) : StrassenbraeuBarImporter(apiClient, "Straßenbräu Ausschank 2", StrassenbraeuBar.AUSSCHANK_2, clock)

val STRASSENBRAEU_AUSSCHANK_2_LIMITATIONS = strassenbraeuLimitations(EventSource.STRASSENBRAEU_AUSSCHANK_2)
