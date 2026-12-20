package de.norm.events.scraper

import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class ClosedEventTest {
    @Test
    fun `names the nights the venues close to the public`() {
        listOf(
            "Eintritt nur für geladene Gäste",
            "Nur fuer eingeladene Gaeste",
            "Gönnerparty (geschlossene Gesellschaft)",
            "Geschlossene Gesellschaft",
            "Privatveranstaltung",
            "Private Veranstaltung ab 19 Uhr"
        ).map(::isClosedToPublic).distinct() shouldBe listOf(true)
    }

    @Test
    fun `keeps a public night that only mentions guests or a private label`() {
        listOf(
            null,
            "",
            "Jonathan Blues Band & Gäste",
            "Mit geladenem Live-Sound und Gästen",
            "VVK: 39,90 inkl. Gebühren",
            "Privatclub Records Labelnight"
        ).map(::isClosedToPublic).distinct() shouldBe listOf(false)
    }

    @Test
    fun `names a title that is only a closure notice`() {
        listOf(
            "closed",
            "WE ARE CLOSED",
            "SORRY WE ARE CLOSED",
            "Sorry, we're closed!",
            "Sorry, heute geschlossen",
            "We're closed!",
            "closed for Christmas",
            "Closed for the holidays.",
            "geschlossen",
            "Heute geschlossen!"
        ).map(::isClosureNotice).distinct() shouldBe listOf(true)
    }

    @Test
    fun `keeps a title that only contains the word`() {
        listOf(
            null,
            "",
            "Closed Captions",
            "Sorry",
            "Sorry Closed Captions",
            "Sorry We Are Late",
            "Die Tür bleibt geschlossen – Live",
            "Closed for Christmas – DJ Lobotomy",
            "Geschlossene Gesellschaft",
            "We Are Closed Tour 2027 – Live in Berlin"
        ).map(::isClosureNotice).distinct() shouldBe listOf(false)
    }
}
