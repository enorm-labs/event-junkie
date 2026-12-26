package de.norm.events.scraper.berlinerfestspiele

import org.jsoup.nodes.Entities

/** One event page from a section's sitemap, with the section that types its events by default. */
data class BerlinerFestspieleEventPage(
    val url: String,
    val section: String
)

/**
 * Reads the Berliner Festspiele sitemaps: the index names one child per section
 * (`?type=pages&nodePath=<section>`), and a section's child lists every page it ever had, back to 2002.
 * Only the German event pages of [BerlinerFestspieleSitemap.eventPages]' first year and later are kept.
 */
object BerlinerFestspieleSitemap {
    /**
     * The sections in scope. Musikfest Berlin is orchestras (#335) and Gropius Bau shows exhibitions in
     * another house, so neither is read.
     */
    val SECTIONS: List<String> =
        listOf("maerzmusik", "jazzfest-berlin", "theatertreffen", "treffen-junge-szene", "performing-arts-season", "reflexe-und-reflexionen")

    private val LOC = Regex("""<loc>([^<]+)</loc>""")
    private val SECTION_SITEMAP = Regex("""[?&]type=pages&nodePath=([a-z-]+)$""")

    /** `/<section>/programm/<year>/<list>/<slug>`: one segment below the list page, so the list itself is not an event. */
    private val EVENT_PAGE =
        Regex("""^https://www\.berlinerfestspiele\.de/([a-z-]+)/programm/(\d{4})/(?:kalender|spielplan|10-inszenierungen)/([a-z0-9-]+)$""")

    /** Pages under a list that describe the programme rather than one event. */
    private val NOT_EVENT_SLUGS = setOf("inhaltshinweise", "audiodeskription", "kuenstlerinnen")

    /** The section sitemaps of [SECTIONS] that [indexXml] names, in the index's order. */
    fun sectionSitemaps(indexXml: String): List<Pair<String, String>> =
        locs(indexXml)
            .mapNotNull { url ->
                SECTION_SITEMAP
                    .find(url)
                    ?.groupValues
                    ?.get(1)
                    ?.takeIf { it in SECTIONS }
                    ?.let { it to url }
            }.distinctBy { it.first }

    /** The event pages of [section] in [sectionXml] from [firstYear] on, each once. */
    fun eventPages(
        sectionXml: String,
        section: String,
        firstYear: Int
    ): List<BerlinerFestspieleEventPage> =
        locs(sectionXml)
            .mapNotNull { EVENT_PAGE.matchEntire(it) }
            .filter { match ->
                val (pageSection, year, slug) = match.destructured
                pageSection == section && year.toInt() >= firstYear && slug !in NOT_EVENT_SLUGS
            }.map { BerlinerFestspieleEventPage(it.value, section) }
            .distinct()

    private fun locs(xml: String): List<String> = LOC.findAll(xml).map { Entities.unescape(it.groupValues[1].trim()) }.toList()
}
