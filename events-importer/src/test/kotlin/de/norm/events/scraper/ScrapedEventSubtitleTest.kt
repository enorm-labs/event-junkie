package de.norm.events.scraper

import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.LocalDate

/** The subtitle [ScrapedEvent.toEventEntity] stores. Wühlmäuse and PUNCH L!NE repeat the title as the subtitle. */
class ScrapedEventSubtitleTest {
    private fun storedSubtitle(
        title: String,
        subtitle: String?,
        status: String = "SCHEDULED",
        soldOut: Boolean = false
    ) = ScrapedEvent(
        title = title,
        subtitle = subtitle,
        status = status,
        soldOut = soldOut,
        eventDate = LocalDate.of(2027, 12, 22),
        sourceId = "wuehlmaeuse:1",
        sourceUrl = "https://www.wuehlmaeuse.de/programm/1"
    ).toEventEntity(venueId = 1L, venueSlug = "wuehlmaeuse", eventSourceId = 1L).subtitle

    @Test
    fun `a subtitle that repeats the title is not stored, whatever its case and spacing`() {
        storedSubtitle("Pater  Brown", " pater brown ").shouldBeNull()
    }

    @Test
    fun `a subtitle that repeats the title less its sold-out marker is not stored`() {
        storedSubtitle("Neschastny Sluchai - ausverkauft", "Neschastny Sluchai").shouldBeNull()
    }

    @Test
    fun `a subtitle that only starts with the title is stored as read`() {
        storedSubtitle("Pater Brown", "Pater Brown – Das Musical") shouldBe "Pater Brown – Das Musical"
        storedSubtitle("Pater Brown", null).shouldBeNull()
    }

    @Test
    fun `a subtitle that only repeats the cancelled status is not stored`() {
        listOf("ABGESAGT", "ABGESAGT!", "- Cancelled -", "entfällt", "Fällt aus!").forEach { word ->
            storedSubtitle("Culcha Candela", word, status = "CANCELLED").shouldBeNull()
        }
    }

    @Test
    fun `a subtitle that only repeats a move of the date or the house is not stored`() {
        storedSubtitle("Culcha Candela", "VERSCHOBEN!", status = "POSTPONED").shouldBeNull()
        storedSubtitle("Culcha Candela", "VERLEGT", status = "RELOCATED").shouldBeNull()
        storedSubtitle("Culcha Candela", "Postponed", status = "POSTPONED").shouldBeNull()
    }

    @Test
    fun `a subtitle that only repeats the sold-out flag is not stored`() {
        storedSubtitle("Culcha Candela", "AUSVERKAUFT!", soldOut = true).shouldBeNull()
        storedSubtitle("Culcha Candela", "Sold out", soldOut = true).shouldBeNull()
    }

    @Test
    fun `a status word the stored status contradicts stays`() {
        storedSubtitle("Culcha Candela", "VERSCHOBEN!", status = "CANCELLED") shouldBe "VERSCHOBEN!"
        storedSubtitle("Culcha Candela", "ABGESAGT", status = "POSTPONED") shouldBe "ABGESAGT"
    }

    @Test
    fun `a subtitle with more than the status word stays`() {
        storedSubtitle("Culcha Candela", "ABGESAGT – neuer Termin folgt", status = "CANCELLED") shouldBe "ABGESAGT – neuer Termin folgt"
        storedSubtitle("Culcha Candela", "Abgesagte Liebe", status = "CANCELLED") shouldBe "Abgesagte Liebe"
    }
}
