package de.norm.events.scraper

import de.norm.events.event.EventStatus
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.time.LocalDate

/** A house move written with "verschoben": the status, the two houses, and the row at each end (#6091). */
class HouseMoveTest {
    private val xwave = "Achtung! Die Show wird aus dem Huxleys ins Hole44 verschoben. Bereits gekaufte Tickets behalten ihre Gültigkeit."

    @Test
    fun `parseEventStatus reads verschoben into another house as a move`() {
        parseEventStatus(xwave) shouldBe "RELOCATED"
        // Huxleys's card puts its CSS class in front of the note.
        parseEventStatus("verschoben  $xwave") shouldBe "RELOCATED"
        parseEventStatus("DIE SHOW WIRD AUS DEM HUXLEYS INS HOLE44 VERSCHOBEN!") shouldBe "RELOCATED"
        parseEventStatus("Das Konzert wird in den Festsaal Kreuzberg verschoben") shouldBe "RELOCATED"
        parseEventStatus("Die Show wird in die Uber Eats Music Hall verschoben") shouldBe "RELOCATED"
        parseEventStatus("Verschoben ins Gretchen") shouldBe "RELOCATED"
        // A cancellation still wins.
        parseEventStatus("Abgesagt. Die Show wurde zuvor ins Hole44 verschoben.") shouldBe "CANCELLED"
    }

    @Test
    fun `parseEventStatus keeps verschoben a postponement for a new date, a time, or no house`() {
        // The date and the house: resolvePostponedMove reads the house.
        parseEventStatus("Achtung: Die Show muss vom 06.10.26 im Hole44 auf den 18.03.27 im Säälchen verschoben werden") shouldBe "POSTPONED"
        parseEventStatus("Die Show wird auf den 04.11.2026 ins Metropol verschoben") shouldBe "POSTPONED"
        parseEventStatus("VERSCHOBEN UND VERLEGT AUF DEN 13.04.27 INS HOLE 44.") shouldBe "POSTPONED"
        // A time, not a house.
        parseEventStatus("Debüttour wird in den März 2027 verschoben") shouldBe "POSTPONED"
        parseEventStatus("Das Konzert wird ins Frühjahr verschoben") shouldBe "POSTPONED"
        parseEventStatus("Die Tour wird in den Herbst 2027 verschoben") shouldBe "POSTPONED"
        parseEventStatus("Die Show wird in die Zukunft verschoben") shouldBe "POSTPONED"
        parseEventStatus("Das Konzert wird ins nächste Jahr verschoben") shouldBe "POSTPONED"
        // "nach" names no house: "nach Rücksprache".
        parseEventStatus("Das Konzert wurde nach Rücksprache mit dem Künstler verschoben") shouldBe "POSTPONED"
        // The house in another clause or sentence is not the move's.
        parseEventStatus("Die Show wird verschoben. Infos gibt es ins Postfach.") shouldBe "POSTPONED"
        parseEventStatus("verschoben") shouldBe "POSTPONED"
        // English stays as it was: "postponed" is a new date, whatever follows it.
        parseEventStatus("Postponed to 12.03.2027") shouldBe "POSTPONED"
        parseEventStatus("The show has been postponed") shouldBe "POSTPONED"
    }

    @Test
    fun `a verschoben move resolves to the origin at the house it left and to a plain event at the other`() {
        val move = parseRelocation(xwave)
        move shouldBe Relocation(from = "Huxleys", to = "Hole44")
        resolveRelocation("RELOCATED", move, "huxleys-neue-welt") shouldBe ("RELOCATED" to "Hole44")
        resolveRelocation("RELOCATED", move, "hole-44") shouldBe ("SCHEDULED" to null)
        // A long house name is read whole.
        parseRelocation("Die Show wird vom Bi Nuu in den Festsaal Kreuzberg verschoben") shouldBe
            Relocation(from = "Bi Nuu", to = "Festsaal Kreuzberg")
        // A plain postponement names no move.
        parseRelocation("Das Konzert wird in den März 2027 verschoben").shouldBeNull()
        EventStatus.entries.filter { it != EventStatus.RELOCATED }.forEach {
            resolveRelocation(it.name, move, "huxleys-neue-welt") shouldBe (it.name to null)
        }
    }

    @Test
    fun `toEventEntity stores the XWAVE move at Huxleys and the show at Hole 44`() {
        fun row(venueSlug: String) =
            ScrapedEvent(
                title = "XWAVE",
                eventDate = LocalDate.of(2026, 12, 7),
                sourceUrl = "https://example.de/event",
                sourceId = "probe:1",
                status = parseEventStatus(xwave),
                statusNote = xwave
            ).toEventEntity(venueId = 1L, venueSlug = venueSlug, eventSourceId = 1L)
        val huxleys = row("huxleys-neue-welt")
        huxleys.status shouldBe EventStatus.RELOCATED.name
        huxleys.relocatedTo shouldBe "Hole44"
        val hole44 = row("hole-44")
        hole44.status shouldBe EventStatus.SCHEDULED.name
        hole44.relocatedTo.shouldBeNull()
    }
}
