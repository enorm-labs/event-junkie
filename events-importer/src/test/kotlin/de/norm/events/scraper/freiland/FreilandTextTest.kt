package de.norm.events.scraper.freiland

import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import tools.jackson.databind.node.JsonNodeFactory

/** Unit tests for [FreilandText]'s ticket link. */
class FreilandTextTest {
    @Test
    fun `a Tickets paragraph's own link is the ticket URL`() {
        ticketUrl("""<p>Tickets: <a href="https://tixforgigs.shop/de/events/1">here</a></p><p><a href="https://example.de/other">x</a></p>""") shouldBe
            "https://tixforgigs.shop/de/events/1"
    }

    @Test
    fun `a Ticketvorverkauf label takes the next paragraph's link`() {
        ticketUrl("""<p><br><b>Ticketvorverkauf:</b></p><p><a href="https://www.eventim-light.com/de/a/1/e/2">shop</a><br></p><p>Eintritt: 18 €</p>""") shouldBe
            "https://www.eventim-light.com/de/a/1/e/2"
    }

    @Test
    fun `a label with no next paragraph has no ticket URL`() {
        ticketUrl("""<p>Intro</p><p><b>Ticketvorverkauf:</b></p>""").shouldBeNull()
    }

    @Test
    fun `a label whose next paragraph has no link has no ticket URL`() {
        ticketUrl("""<p><b>Ticketvorverkauf:</b></p><p>Eintritt: 18 €</p><p><a href="https://example.de/later">later</a></p>""").shouldBeNull()
    }

    @Test
    fun `the venue's general tickets page is no ticket URL`() {
        ticketUrl("""<p>Tickets im VVK + Abendkasse</p><p><a href="https://freiland-potsdam.de/de/seiten/tickets">tickets</a></p>""").shouldBeNull()
        ticketUrl("""<p>Tickets: <a href="https://www.freiland-potsdam.de/de/seiten/tickets/">tickets</a></p>""").shouldBeNull()
        ticketUrl("""<p>Tickets im VVK + Abendkasse</p><p>https://freiland-potsdam.de/de/seiten/tickets</p>""").shouldBeNull()
    }

    private fun ticketUrl(content: String): String? {
        val blocks =
            JsonNodeFactory.instance.arrayNode().add(
                JsonNodeFactory.instance
                    .objectNode()
                    .put("type", "writer")
                    .put("content", content)
            )
        return FreilandText.of(blocks, "https://www.freiland-potsdam.de/de/events").ticketUrl
    }
}
