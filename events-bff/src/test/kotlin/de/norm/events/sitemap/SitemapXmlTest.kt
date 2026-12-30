package de.norm.events.sitemap

import de.norm.events.common.XmlWriter
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.w3c.dom.Element
import java.time.Instant
import javax.xml.parsers.DocumentBuilderFactory

class SitemapXmlTest {
    private fun render(
        kind: SitemapKind,
        entries: List<SitemapEntry>
    ): String = SitemapXml.chunks(kind, entries).joinToString("") { it.decodeToString() }

    private fun parse(xml: String): Element =
        DocumentBuilderFactory
            .newInstance()
            .apply { isNamespaceAware = true }
            .newDocumentBuilder()
            .parse(xml.byteInputStream())
            .documentElement

    @Test
    fun `writes the document the single-string rendering wrote`() {
        val xml = render(SitemapKind.EVENTS, listOf(SitemapEntry("lido-night", Instant.parse("2026-10-06T20:31:40.123456Z"))))

        val link = { locale: String, hreflang: String ->
            """<xhtml:link href="https://event-junkie.de/$locale/events/lido-night" hreflang="$hreflang" rel="alternate"/>"""
        }
        val url = { locale: String ->
            "<url><loc>https://event-junkie.de/$locale/events/lido-night</loc><lastmod>2026-10-06T20:31:40Z</lastmod>" +
                link("en", "en") + link("de", "de") + link("en", "x-default") + "</url>"
        }
        assertThat(xml).isEqualTo(
            """<?xml version="1.0" encoding="UTF-8"?>""" +
                """<urlset xmlns="http://www.sitemaps.org/schemas/sitemap/0.9" xmlns:xhtml="http://www.w3.org/1999/xhtml">""" +
                url("en") + url("de") + "</urlset>"
        )
    }

    @Test
    fun `an empty list is a well-formed empty urlset`() {
        val root = parse(render(SitemapKind.ARTISTS, emptyList()))

        assertThat(root.localName).isEqualTo("urlset")
        assertThat(root.childNodes.length).isZero()
    }

    @Test
    fun `escapes a slug that holds XML's special characters`() {
        val root = parse(render(SitemapKind.VENUES, listOf(SitemapEntry("""a&b<c>"d'"""))))

        val locs = root.getElementsByTagNameNS("*", "loc")
        assertThat(locs.length).isEqualTo(2)
        assertThat(locs.item(1).textContent).isEqualTo("""https://event-junkie.de/de/venues/a&b<c>"d'""")
        val links = root.getElementsByTagNameNS("http://www.w3.org/1999/xhtml", "link")
        assertThat((links.item(0) as Element).getAttribute("href")).isEqualTo("""https://event-junkie.de/en/venues/a&b<c>"d'""")
    }

    @Test
    fun `writes a long sitemap in small chunks`() {
        val entries = List(LARGE) { SitemapEntry("night-$it", Instant.parse("2026-10-06T20:31:40Z")) }

        val chunks = SitemapXml.chunks(SitemapKind.EVENTS, entries).toList()

        assertThat(chunks).hasSizeGreaterThan(100).allSatisfy { assertThat(it.size).isLessThan(MAX_CHUNK_BYTES) }
        val xml = chunks.joinToString("") { it.decodeToString() }
        assertThat(parse(xml).getElementsByTagNameNS("*", "url").length).isEqualTo(2 * LARGE)
    }

    @Test
    fun `writes a chunk only when it is asked for`() {
        var read = 0
        val items = generateSequence(0) { it + 1 }.take(LARGE).onEach { read++ }.asIterable()

        val first = XmlWriter.chunks("list", items) { element("item", "item number $it") }.first()

        assertThat(first.decodeToString()).startsWith("<?xml")
        assertThat(read).isLessThan(LARGE / 10)
    }

    private companion object {
        const val LARGE = 50_000

        /** 64 KiB, plus one entry's two URLs that pushed the chunk past it. */
        const val MAX_CHUNK_BYTES = 66 * 1024
    }
}
