package de.norm.events.importing

import de.norm.events.BaseControllerTest
import de.norm.events.scraper.EventImporter
import de.norm.events.scraper.EventSource
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.maps.shouldBeEmpty
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired

/**
 * Every [EventSource] has exactly one importer bean. [EventImportService] indexes the importers with
 * `associateBy { it.eventSource }`, so a second importer claiming a source silently replaces the first, and
 * that venue stops importing with no error. One check over the context replaces a per-venue test restating
 * each importer's own constant.
 */
class EventImporterRegistryTest : BaseControllerTest() {
    @Autowired
    private lateinit var importers: List<EventImporter>

    @Test
    fun `no two importers claim the same event source`() {
        importers
            .groupBy { it.eventSource }
            .filterValues { it.size > 1 }
            .mapValues { (_, claimants) -> claimants.map { it::class.simpleName } }
            .shouldBeEmpty()
    }

    @Test
    fun `every event source has an importer`() {
        (EventSource.entries - importers.map { it.eventSource }.toSet()).shouldBeEmpty()
    }
}
