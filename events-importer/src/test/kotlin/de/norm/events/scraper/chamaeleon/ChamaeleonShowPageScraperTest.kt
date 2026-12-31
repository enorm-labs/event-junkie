package de.norm.events.scraper.chamaeleon

import io.kotest.matchers.nulls.shouldBeNull
import org.jsoup.Jsoup
import org.junit.jupiter.api.Test

class ChamaeleonShowPageScraperTest {
    @Test
    fun `reads no image from an empty og image`() {
        val html = """<html><head><meta property="og:image" content=""/></head><body></body></html>"""

        ChamaeleonShowPageScraper().scrape(Jsoup.parse(html, "https://chamaeleonberlin.com/de/shows/x/")).imageUrl.shouldBeNull()
    }
}
