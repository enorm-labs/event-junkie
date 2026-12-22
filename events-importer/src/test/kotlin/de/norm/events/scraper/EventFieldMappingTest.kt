package de.norm.events.scraper

import de.norm.events.event.EventStatus
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime

// Focused tests for EventFieldMapping — one test per behaviour.
class EventFieldMappingTest {
    // --- cleanEventTitle ---

    @Test
    fun `cleanEventTitle folds a backtick typed as an apostrophe`() {
        cleanEventTitle("MissVergnügen presents Dingo`s Dream - live!").text shouldBe "MissVergnügen presents Dingo's Dream - live!"
    }

    @Test
    fun `cleanEventTitle strips a stray dash but keeps a scheduling note for the status`() {
        cleanEventTitle("Some Show -").text shouldBe "Some Show"
        // The note carries the status; only stripTitleStatusMarker removes it, once it is read (#2008).
        cleanEventTitle("Iggi Kelly Nachholtermin vom 28.04.26-").text shouldBe "Iggi Kelly Nachholtermin vom 28.04.26-"
    }

    @Test
    fun `stripTitleStatusMarker strips a trailing scheduling note and stray dash`() {
        stripTitleStatusMarker("Iggi Kelly Nachholtermin vom 28.04.26-") shouldBe "Iggi Kelly"
        stripTitleStatusMarker("Wird verlegt: Deep Purple") shouldBe "Deep Purple"
        // Event 13899: the postponed show's new date, which keeps its scheduled status.
        stripTitleStatusMarker("Neuer Termin: ELIF") shouldBe "ELIF"
        parseTitleStatus("Neuer Termin: ELIF").shouldBeNull()
        stripTitleStatusMarker("Neuer Termin für die Band") shouldBe "Neuer Termin für die Band"
        stripTitleStatusMarker("The Dear Hunter -Nachholtermin vom 30.09.2025.") shouldBe "The Dear Hunter"
        stripTitleStatusMarker(cleanEventTitle("DIE REIMANNS SABBELSTUNDE MIT MANU & KONNY  WIRD VERSCHOBEN").text) shouldBe
            "DIE REIMANNS SABBELSTUNDE MIT MANU & KONNY"
    }

    @Test
    fun `cleanEventTitle flags the tail marker it strips`() {
        // cleanEventTitle keeps stripping it, because scrapers key sourceId on the cleaned title (#4031).
        cleanEventTitle("Podcast-Tour 2026 AUSVERKAUFT").text shouldBe "Podcast-Tour 2026"
        cleanEventTitle("Podcast-Tour 2026 AUSVERKAUFT").soldOut shouldBe true
        // A CMS writes a non-breaking space before the marker, which `\s` does not match.
        cleanEventTitle("Some Act  AUSVERKAUFT").soldOut shouldBe true
        cleanEventTitle("Haken -ausverkauft-").soldOut shouldBe true
        cleanEventTitle("Singalong (ausverkauft)").soldOut shouldBe true
        cleanEventTitle("Die ausverkauften Jahre").soldOut shouldBe false
        cleanEventTitle("Some Act").soldOut shouldBe false
    }

    @Test
    fun `a tail marker read before cleaning is stored as the flag, with the clean title`() {
        val cleaned = cleanEventTitle("Podcast-Tour 2026 AUSVERKAUFT")
        val row =
            ScrapedEvent(
                title = cleaned.text,
                eventDate = LocalDate.of(2026, 10, 27),
                sourceUrl = "https://example.de/event",
                sourceId = "probe:1",
                soldOut = cleaned.soldOut
            ).toEventEntity(venueId = 1L, venueSlug = "probe", eventSourceId = 1L)
        row.title shouldBe "Podcast-Tour 2026"
        row.soldOut shouldBe true
    }

    @Test
    fun `cleanEventTitle strips a trailing sold-out annotation`() {
        // The status suffix is dropped so "… (ausverkauft)" and its non-sold-out twin
        // collapse to the same title (and the same title-derived headliner artist).
        cleanEventTitle("Singalong -Das große Mitsing-Event (ausverkauft)").text shouldBe "Singalong -Das große Mitsing-Event"
        cleanEventTitle("Singalong -Das große Mitsing-Event").text shouldBe "Singalong -Das große Mitsing-Event"
        cleanEventTitle("Some Show ausverkauft").text shouldBe "Some Show"
        cleanEventTitle("Some Show - AUSVERKAUFT!").text shouldBe "Some Show"
        // Frannz sets the note between two dashes (#1840).
        cleanEventTitle("Haken -ausverkauft-").text shouldBe "Haken"
    }

    @Test
    fun `stripTitleStatusMarker strips a relocation note written destination first`() {
        // Frannz writes both orders: "-verlegt ins Gretchen-" and "-ins Lido verlegt-" (#1840).
        stripTitleStatusMarker("Georgia Cavallo -ins Lido verlegt-") shouldBe "Georgia Cavallo"
        stripTitleStatusMarker("MAD TSAI -verlegt ins Gretchen-") shouldBe "MAD TSAI"
        // Event 17444: a show moved into the house names it after "in den".
        stripTitleStatusMarker("Girl In The Year Above -verlegt in den Frannz-") shouldBe "Girl In The Year Above"
        // Without a leading dash the words are the title, not a note.
        stripTitleStatusMarker("Alles ins Blaue verlegt") shouldBe "Alles ins Blaue verlegt"
        // A marker is a whole word, so a title that starts with the adjective keeps it.
        stripTitleStatusMarker("Abgesagte Lesung") shouldBe "Abgesagte Lesung"
    }

    @Test
    fun `stripTitleStatusMarker strips a Leider verschoben tail whole (event 20489)`() {
        stripTitleStatusMarker("FIL – Lieder of the world - Leider verschoben") shouldBe "FIL – Lieder of the world"
        parseTitleStatus("FIL – Lieder of the world - Leider verschoben") shouldBe "POSTPONED"
    }

    @Test
    fun `stripTitleStatusMarker strips a bracketed verlegt or verschoben tail`() {
        // Badehaus's "Jugo Ürgens (VERLEGT)" (#5870): the bracket is the note, the status is read first.
        stripTitleStatusMarker("Jugo Ürgens (VERLEGT)") shouldBe "Jugo Ürgens"
        parseTitleStatus("Jugo Ürgens (VERLEGT)") shouldBe "RELOCATED"
        stripTitleStatusMarker("Jugo Ürgens (VERSCHOBEN)") shouldBe "Jugo Ürgens"
        stripTitleStatusMarker("Jugo Ürgens [Verlegt!]") shouldBe "Jugo Ürgens"
        stripTitleStatusMarker("A Very Long Band Name & The Orchestra Of Many Words – Tour 2027 ( verlegt )") shouldBe
            "A Very Long Band Name & The Orchestra Of Many Words – Tour 2027"
        headlinersFromTitle("Jugo Ürgens (VERLEGT)").map { it.name } shouldBe listOf("Jugo Ürgens")
        // The word alone is the title, and outside brackets the word stays.
        stripTitleStatusMarker("Verlegt") shouldBe "Verlegt"
        stripTitleStatusMarker("(Verlegt)") shouldBe "(Verlegt)"
        stripTitleStatusMarker("Jugo Ürgens Verlegt") shouldBe "Jugo Ürgens Verlegt"
    }

    @Test
    fun `stripTitleStatusMarker strips a relocation note written with verschoben`() {
        // Frannz's "-in den Festsaal verschoben-" (#4762): the whole note goes, not only " verschoben-".
        stripTitleStatusMarker("Kontrollverlust -in den Festsaal verschoben-") shouldBe "Kontrollverlust"
        stripTitleStatusMarker("X -ins Gretchen verschoben-") shouldBe "X"
        stripTitleStatusMarker("X (ins Gretchen verschoben)") shouldBe "X"
        // Without a leading dash the place is part of the title; only the trailing word is the note.
        stripTitleStatusMarker("Reise in den Süden verschoben") shouldBe "Reise in den Süden"
        // Kulturhaus Peter Edel brackets the word.
        stripTitleStatusMarker("Neu-Zeit: Ein Abend [VERSCHOBEN!]") shouldBe "Neu-Zeit: Ein Abend"
        parseTitleStatus("Neu-Zeit: Ein Abend [VERSCHOBEN!]") shouldBe "POSTPONED"
    }

    @Test
    fun `stripTitleStatusMarker strips a leading verschoben only with a separator after it`() {
        stripTitleStatusMarker("VERSCHOBEN: Omah Lay") shouldBe "Omah Lay"
        stripTitleStatusMarker("Verschoben - Omah Lay") shouldBe "Omah Lay"
        stripTitleStatusMarker("(verschoben) Omah Lay") shouldBe "Omah Lay"
        stripTitleStatusMarker("*VERSCHOBEN!* Omah Lay") shouldBe "Omah Lay"
        // The word opens a sentence too, and an adjective is no marker.
        stripTitleStatusMarker("Verschoben ist nicht aufgehoben") shouldBe "Verschoben ist nicht aufgehoben"
        stripTitleStatusMarker("Verschobene Welten") shouldBe "Verschobene Welten"
        stripTitleStatusMarker("Die verschobene Zeit") shouldBe "Die verschobene Zeit"
        stripTitleStatusMarker("VERSCHOBEN:") shouldBe "VERSCHOBEN:"
    }

    @Test
    fun `stripTitleStatusMarker strips a leading wird verschoben before it can be read as a tail`() {
        // Uber Arena's event 2962 was stored as `Wird` (#5549).
        stripTitleStatusMarker("Wird verschoben: Konstantinos Argiros") shouldBe "Konstantinos Argiros"
        stripTitleStatusMarker("WIRD VERSCHOBEN - Konstantinos Argiros") shouldBe "Konstantinos Argiros"
        stripTitleStatusMarker("(Wird verschoben!) Konstantinos Argiros") shouldBe "Konstantinos Argiros"
        parseTitleStatus("Wird verschoben: Konstantinos Argiros") shouldBe "POSTPONED"
        // The tail forms stay the tail's.
        stripTitleStatusMarker("Konstantinos Argiros - verschoben") shouldBe "Konstantinos Argiros"
        stripTitleStatusMarker("Konstantinos Argiros wird verschoben") shouldBe "Konstantinos Argiros"
        stripTitleStatusMarker("Konstantinos Argiros (verschoben auf 2027)") shouldBe "Konstantinos Argiros"
        // A leading notice and a trailing one both go, and a marker the tail uncovers too.
        stripTitleStatusMarker("Abgesagt: Konstantinos Argiros wird verschoben") shouldBe "Konstantinos Argiros"
        stripTitleStatusMarker("Konstantinos Argiros - abgesagt Nachholtermin vom 28.04.26") shouldBe "Konstantinos Argiros"
        // A long title keeps every word but the notice.
        stripTitleStatusMarker("Wird verschoben: Konstantinos Argiros & The Very Long Orchestra Name Of The Greek Night Live In Berlin 2026") shouldBe
            "Konstantinos Argiros & The Very Long Orchestra Name Of The Greek Night Live In Berlin 2026"
    }

    @Test
    fun `a leading wird verschoben is read as the status before the stored title loses it`() {
        val row =
            ScrapedEvent(
                title = "Wird verschoben: Konstantinos Argiros",
                eventDate = LocalDate.of(2026, 11, 25),
                sourceUrl = "https://example.de/event",
                sourceId = "probe:1"
            ).toEventEntity(venueId = 1L, venueSlug = "probe", eventSourceId = 1L)
        row.title shouldBe "Konstantinos Argiros"
        row.status shouldBe EventStatus.POSTPONED.name
    }

    @Test
    fun `a leading verschoben is read as the status before the stored title loses it`() {
        val row =
            ScrapedEvent(
                title = "VERSCHOBEN: Omah Lay",
                eventDate = LocalDate.of(2026, 11, 8),
                sourceUrl = "https://example.de/event",
                sourceId = "probe:1"
            ).toEventEntity(venueId = 1L, venueSlug = "probe", eventSourceId = 1L)
        row.title shouldBe "Omah Lay"
        row.status shouldBe EventStatus.POSTPONED.name
    }

    @Test
    fun `cleanEventTitle leaves a clean title and mid-title dash untouched`() {
        cleanEventTitle("Freshlyground").text shouldBe "Freshlyground"
        cleanEventTitle("Tannz im Frannz -auf 2 Floors").text shouldBe "Tannz im Frannz -auf 2 Floors"
        // "ausverkauft" only mid-title (never a real case, but proves the end-anchor) is kept.
        cleanEventTitle("Ausverkauft Tour Show").text shouldBe "Ausverkauft Tour Show"
    }

    // Audit T-13: a venue's own markup decides how much space lands between two words — a stray
    // double space in the CMS ("Adventurous Juan  (DJ-Set)") or a line break inside the heading.
    @Test
    fun `cleanEventTitle collapses runs of whitespace`() {
        cleanEventTitle("Adventurous Juan  (DJ-Set)").text shouldBe "Adventurous Juan (DJ-Set)"
        cleanEventTitle("Lucas Lauriente –  Stand Up 2026").text shouldBe "Lucas Lauriente – Stand Up 2026"
        cleanEventTitle("Some\nAct\tName").text shouldBe "Some Act Name"
        // Collapsing runs first keeps the tail patterns keyed on a single space.
        stripTitleStatusMarker(cleanEventTitle("Iggi Kelly  Nachholtermin vom 28.04.26-").text) shouldBe "Iggi Kelly"
    }

    // Java's `\s` matches ASCII whitespace only, so a non-breaking space a CMS editor produced
    // without meaning to (Colosseum's "JOSH. Solo - Wer singt dann Lieder für dich?") would
    // otherwise survive the collapse: the title looks right but stops matching a word search.
    @Test
    fun `cleanEventTitle collapses non-breaking spaces`() {
        cleanEventTitle("Wer singt\u00A0dann Lieder?").text shouldBe "Wer singt dann Lieder?"
        cleanEventTitle("babywho\u00A0CONNECT").text shouldBe "babywho CONNECT"
        // The narrow no-break space too, which a German CMS emits before a unit or an abbreviation.
        cleanEventTitle("Some\u202FAct").text shouldBe "Some Act"
        // A non-breaking space adjacent to an ordinary one collapses to a single space, not two.
        cleanEventTitle("Some \u00A0 Act").text shouldBe "Some Act"
    }

    // A zero-width character is invisible, so it is never part of a name — an editor pasted it in
    // (MAAYA's "HOMECOMING DJ WORKSHOP"). `\s` does not match it, so it survives both the trim and
    // the collapse unless it is removed outright.
    @Test
    fun `cleanEventTitle drops zero-width characters`() {
        cleanEventTitle("HOMECOMING DJ WORKSHOP\u200B").text shouldBe "HOMECOMING DJ WORKSHOP"
        cleanEventTitle("\uFEFFSome Act").text shouldBe "Some Act"
        cleanEventTitle("Some\u200COther\u200DAct").text shouldBe "SomeOtherAct"
        // Removing it before the collapse leaves a single space, not two.
        cleanEventTitle("Some \u200B Act").text shouldBe "Some Act"
    }

    @Test
    fun `cleanEventTitle drops a word joiner and a soft hyphen`() {
        cleanEventTitle("UNPLUGGED - Das Wohnzimmer\u00ADkonzert").text shouldBe "UNPLUGGED - Das Wohnzimmerkonzert"
        cleanEventTitle("Jean-\u00ADLuc Guionne").text shouldBe "Jean-Luc Guionne"
        cleanEventTitle("\u2060Some Act").text shouldBe "Some Act"
    }

    // --- endOn ---

    @Test
    fun `endOn rolls an end at or before the start to the next day`() {
        val night = LocalDate.of(2026, 9, 11)
        // Club OST's "11 p.m. → 8 a.m."
        endOn(night, LocalTime.of(23, 0), LocalTime.of(8, 0)) shouldBe night.plusDays(1)
        endOn(night, LocalTime.of(22, 0), LocalTime.of(22, 0)) shouldBe night.plusDays(1)
    }

    @Test
    fun `endOn keeps an end after the start on the day, and a start-less end too`() {
        val night = LocalDate.of(2026, 9, 11)
        endOn(night, LocalTime.of(20, 0), LocalTime.of(23, 30)) shouldBe night
        // No start to compare against: the venue's own day is the only fact.
        endOn(night, null, LocalTime.of(6, 0)) shouldBe night
    }

    // --- presaleAboveDoor ---

    @Test
    fun `presaleAboveDoor fires only when both prices exist and presale is the dearer`() {
        presaleAboveDoor(BigDecimal("16"), BigDecimal("15")) shouldBe true
        presaleAboveDoor(BigDecimal("15.43"), BigDecimal("15.00")) shouldBe true
        presaleAboveDoor(BigDecimal("15"), BigDecimal("15")) shouldBe false
        presaleAboveDoor(BigDecimal("15"), BigDecimal("16")) shouldBe false
        presaleAboveDoor(BigDecimal("16"), null) shouldBe false
        presaleAboveDoor(null, BigDecimal("15")) shouldBe false
    }

    // --- orderDoorsBeforeStart ---

    @Test
    fun `orderDoorsBeforeStart swaps a transposed doors-after-start pair`() {
        // SO36's "Einlass: 19:30, Beginn: 19:00" — labels swapped at the source.
        orderDoorsBeforeStart(LocalTime.of(19, 30), LocalTime.of(19, 0)) shouldBe
            (LocalTime.of(19, 0) to LocalTime.of(19, 30))
    }

    @Test
    fun `orderDoorsBeforeStart leaves an already-valid pair unchanged`() {
        orderDoorsBeforeStart(LocalTime.of(19, 0), LocalTime.of(20, 0)) shouldBe
            (LocalTime.of(19, 0) to LocalTime.of(20, 0))
    }

    @Test
    fun `orderDoorsBeforeStart leaves equal times unchanged`() {
        orderDoorsBeforeStart(LocalTime.of(20, 0), LocalTime.of(20, 0)) shouldBe
            (LocalTime.of(20, 0) to LocalTime.of(20, 0))
    }

    @Test
    fun `orderDoorsBeforeStart does not reorder when a time is missing`() {
        orderDoorsBeforeStart(null, LocalTime.of(20, 0)) shouldBe (null to LocalTime.of(20, 0))
        orderDoorsBeforeStart(LocalTime.of(19, 0), null) shouldBe (LocalTime.of(19, 0) to null)
        orderDoorsBeforeStart(null, null) shouldBe (null to null)
    }

    // --- parseEventStatus ---

    @Test
    fun `parseEventStatus maps German and English badge text case-insensitively`() {
        parseEventStatus("Abgesagt") shouldBe "CANCELLED"
        parseEventStatus("CANCELLED") shouldBe "CANCELLED"
        parseEventStatus("verschoben") shouldBe "POSTPONED"
        parseEventStatus("Postponed") shouldBe "POSTPONED"
        parseEventStatus("Verlegt") shouldBe "RELOCATED"
        parseEventStatus("RELOCATED") shouldBe "RELOCATED"
    }

    @Test
    fun `parseEventStatus reads every spelling a venue badge used`() {
        // Privatclub's badge said "rescheduled"; its private mapper knew no "cancelled" or "fällt aus".
        parseEventStatus("rescheduled") shouldBe "POSTPONED"
        parseEventStatus("cancelled") shouldBe "CANCELLED"
        parseEventStatus("Absage") shouldBe "CANCELLED"
        parseEventStatus("fällt leider aus") shouldBe "CANCELLED"
    }

    // Sold-out is a separate flag on the event, not a status, so it must leave the status alone.
    @Test
    fun `parseEventStatus leaves a sold-out badge scheduled`() {
        parseEventStatus("Ausverkauft") shouldBe "SCHEDULED"
        parseEventStatus("Sold Out") shouldBe "SCHEDULED"
        parseEventStatus("") shouldBe "SCHEDULED"
    }

    @Test
    fun `parseEventStatus reads the other German cancellation, with or without the umlaut`() {
        parseEventStatus("fällt aus") shouldBe "CANCELLED"
        parseEventStatus("faellt leider aus!") shouldBe "CANCELLED"
        parseEventStatus("Entfällt") shouldBe "CANCELLED"
    }

    // --- parseTitleStatus / stripTitleStatusMarker (#1493) ---

    @Test
    fun `parseEventStatus reads the new-venue badge as a move`() {
        // Lido's label switched from "verlegt" to "new venue" on 2026-09-17; Gretchen prints "neuer Ort".
        parseEventStatus("new venue") shouldBe "RELOCATED"
        parseEventStatus("Neuer Ort") shouldBe "RELOCATED"
    }

    @Test
    fun `parseEventStatus reads a date moved with the relocation verb as postponed`() {
        parseEventStatus("ACHTUNG VERLEGT! Die Show wird auf den 30.05.2027 verlegt.") shouldBe "POSTPONED"
        parseEventStatus("Achtung: Die Show wird vom Huxleys ins Hole44 verlegt!") shouldBe "RELOCATED"
    }

    @Test
    fun `parseTitleStatus reads a status a venue wrote into the title`() {
        parseTitleStatus("Olga Myko - Abgesagt") shouldBe "CANCELLED"
        parseTitleStatus("Da Konzert von Scarfold und Los Mierda faellt leider aus!") shouldBe "CANCELLED"
        parseTitleStatus("CANCELLED: The Act") shouldBe "CANCELLED"
        parseTitleStatus("ABSAGE: MY HERO ACADEMIA - In Concert") shouldBe "CANCELLED"
        parseTitleStatus("The Act (verschoben)") shouldBe "POSTPONED"
        parseTitleStatus("Verlegt ins Bi Nuu – BRKN") shouldBe "RELOCATED"
        parseTitleStatus("POSTPONED: Nina – Hallo hallo hallo Tour") shouldBe "POSTPONED"
        parseTitleStatus("VERSCHOBEN: Omah Lay") shouldBe "POSTPONED"
    }

    @Test
    fun `parseTitleStatus reads nothing into a title that only resembles a notice`() {
        parseTitleStatus("Berliner Weisse").shouldBeNull()
        // Prose, not a badge: the bare "cancel" a badge may carry is not a title marker.
        parseTitleStatus("Cancel Culture – Ein Film").shouldBeNull()
        parseTitleStatus("Ausfall der Sinne").shouldBeNull()
    }

    // --- parseRelocation / resolveRelocation (#1551) ---

    @Test
    fun `parseRelocation reads both houses off the sentence a venue prints on either end of a move`() {
        parseRelocation("Achtung: Die Show wird vom Huxleys ins Hole44 verlegt") shouldBe Relocation(from = "Huxleys", to = "Hole44")
        parseRelocation("Die Show wird aus dem Gretchen in das Frannz VERLEGT") shouldBe Relocation(from = "Gretchen", to = "Frannz")
        parseRelocation("Die Show wird von der Uber Eats Music Hall ins Huxleys verlegt") shouldBe
            Relocation(from = "Uber Eats Music Hall", to = "Huxleys")
        parseRelocation("Hinweis: Das Konzert wurde vom Lido in den Privatclub verlegt! Tickets behalten ihre Gültigkeit") shouldBe
            Relocation(from = "Lido", to = "Privatclub")
        parseRelocation("Das Konzert wurde vom Lido in Cassiopeia verlegt") shouldBe Relocation(from = "Lido", to = "Cassiopeia")
    }

    @Test
    fun `parseRelocation reads a note that names one house, or none`() {
        parseRelocation("Verlegt ins Mikropol") shouldBe Relocation(from = null, to = "Mikropol")
        parseRelocation("Zoh Amba - Verlegt ins Bi Nuu") shouldBe Relocation(from = null, to = "Bi Nuu")
        parseRelocation("Trinity präsentiert: MAD TSAI -verlegt ins Gretchen- **The BITE BACK Tour**") shouldBe Relocation(from = null, to = "Gretchen")
        parseRelocation("HOCHVERLEGT IN DAS COLUMBIA THEATER") shouldBe Relocation(from = null, to = "Columbia Theater")
        parseRelocation("Mad Tsai (US) *live* verlegt vom Frannz *Vorverkauf 29,45 €") shouldBe Relocation(from = "Frannz", to = null)
        parseRelocation("Verlegt / Relocated") shouldBe Relocation(from = null, to = null)
        parseRelocation("GENESIS OWUSU VERLEGT") shouldBe Relocation(from = null, to = null)
    }

    @Test
    fun `parseRelocation prefers the contracted preposition over the bare in of prose, and reads no act as an origin`() {
        // "in Berlin" comes first in the sentence; "ins Mikropol" is the note.
        val forager = parseRelocation("Aus Termingründen wird das Konzert von Forager in Berlin vom Badehaus ins Mikropol verlegt")
        forager shouldBe Relocation(from = "Badehaus", to = "Mikropol")
        parseRelocation("Support: Joy Forever, 20:00 Uhr").shouldBeNull()
    }

    @Test
    fun `parseRelocation ends a name at a verlegt glued to it, spaced or not`() {
        val glued = parseRelocation("Das Mr. P-Square Konzert am 22.09.2026 in Berlin wird vom Festsaal Kreuzberg ins Bi Nuuverlegt.")
        glued shouldBe Relocation(from = "Festsaal Kreuzberg", to = "Bi Nuu")
        resolveRelocation("RELOCATED", glued, "festsaal-kreuzberg") shouldBe ("RELOCATED" to "Bi Nuu")
        parseRelocation("Das Mr. P-Square Konzert am 22.09.2026 in Berlin wird vom Festsaal Kreuzberg ins Bi Nuu verlegt.") shouldBe
            Relocation(from = "Festsaal Kreuzberg", to = "Bi Nuu")
        parseRelocation("Die Show wird vom Bi Nuu in den Festsaal Kreuzberg verlegt") shouldBe Relocation(from = "Bi Nuu", to = "Festsaal Kreuzberg")
        parseRelocation("Die Show wird ins Columbia Theater hochverlegt") shouldBe Relocation(from = null, to = "Columbia Theater")
        parseRelocation("Das Konzert im Bi Nuu wird um eine Stunde vorverlegt").shouldBeNull()
    }

    @Test
    fun `parseRelocation reads no destination inside a quoted tour name`() {
        parseRelocation(
            "„Soul to SØL World Tour 2026\" HOCHVERLEGT IN DAS COLUMBIA THEATER. BEREITS GEKAUFTE TICKETS BEHALTEN IHRE GÜLTIGKEIT!"
        ) shouldBe Relocation(from = null, to = "Columbia Theater")
        parseRelocation("\"Welcome to the Real World\"-Tour HOCHVERLEGT INS COLUMBIA THEATER. BEREITS GEKAUFTE TICKETS BEHALTEN IHRE GÜLTIGKEIT!") shouldBe
            Relocation(from = null, to = "Columbia Theater")
    }

    @Test
    fun `parseRelocation reads the houses only in a sentence that carries the relocation word (#5550)`() {
        // Heimathafen: the notice moves the date, and the bio later in the text names a continent.
        val heimathafen =
            "Das Konzert muss leider auf den 9.2.2027 verlegt werden. Bereits gekaufte Tickets behalten ihre Gültigkeit. " +
                "El concierto del 25 de noviembre se pospone al martes 9 de febrero de 2027.\n" +
                "Die lebende Legende der tropischen Musik kommt nach Europa!"
        parseRelocation(heimathafen) shouldBe Relocation(from = null, to = null)
        // A house before the notice, in prose, is no destination either.
        parseRelocation("Die Band tourt im Frühjahr nach Kopenhagen. Das Konzert wurde verlegt.") shouldBe Relocation(from = null, to = null)
        // The sentence with the word still names both houses, wherever it sits in the text.
        parseRelocation("Die lebende Legende kommt nach Europa! Die Show wird vom Huxleys ins Hole44 verlegt. Tickets bleiben gültig.") shouldBe
            Relocation(from = "Huxleys", to = "Hole44")
        parseRelocation("Die Tour führt in Berlin durch zwei Clubs.\nVerlegt in Cassiopeia") shouldBe Relocation(from = null, to = "Cassiopeia")
    }

    @Test
    fun `parseRelocation reads no town as a destination, and ends a name at a modal verb (#6515)`() {
        // Waschhaus: "in Potsdam" names where the show was.
        val waschhaus =
            "Die für den 17.03.2027 geplante Live-Show von Arnd Zeigler in Potsdam muss leider verlegt werden. " +
                "Der neue Termin ist Mittwoch, der 19.05.2027."
        parseRelocation(waschhaus) shouldBe Relocation(from = null, to = null)
        parseRelocation("Die Lesung in Bernau bei Berlin wird verlegt") shouldBe Relocation(from = null, to = null)
        // A town before the note does not hide the house after it.
        parseRelocation("Das Konzert in Berlin wird vom Lido in Cassiopeia verlegt") shouldBe Relocation(from = "Lido", to = "Cassiopeia")
        parseRelocation("Die Show im Lido muss vom Lido ins Hole 44 verlegt werden") shouldBe Relocation(from = "Lido", to = "Hole 44")
        parseRelocation("Die Show wird verlegt in Frannz") shouldBe Relocation(from = null, to = "Frannz")
    }

    @Test
    fun `parseRelocation de-shouts a destination set in capitals and keeps a styled one`() {
        parseRelocation("VERLEGT INS ASTRA KULTURHAUS") shouldBe Relocation(from = null, to = "Astra Kulturhaus")
        parseRelocation("VERLEGT VOM LIDO INS DJ PALAST") shouldBe Relocation(from = "Lido", to = "DJ Palast")
        parseRelocation("VERLEGT INS SO36") shouldBe Relocation(from = null, to = "SO36")
        parseRelocation("VERLEGT INS BI") shouldBe Relocation(from = null, to = "BI")
        parseRelocation("Verlegt ins RAW Gelände") shouldBe Relocation(from = null, to = "RAW Gelände")
        resolveRelocation("RELOCATED", parseRelocation("HOCHVERLEGT IN DAS COLUMBIA THEATER"), "lido") shouldBe ("RELOCATED" to "Columbia Theater")
    }

    @Test
    fun `parseRelocation reads a move written as the show now taking place elsewhere`() {
        parseRelocation(
            "Das Konzert von Masego, das am 30. September 2026 in der Uber Eats Music Hall stattfinden sollte, " +
                "findet nun am 17. Februar 2027 im Huxleys Neue Welt statt."
        ) shouldBe Relocation(from = null, to = "Huxleys Neue Welt")
        // Without "nun", "jetzt" or "stattdessen" it is prose about the venue.
        parseRelocation("Das Konzert findet im Rahmen des Festivals im Großen Saal statt.").shouldBeNull()
    }

    @Test
    fun `resolveRelocation makes the row at the house the show left the origin, and the other one a plain event`() {
        val move = Relocation(from = "Huxleys", to = "Hole44")
        resolveRelocation("RELOCATED", move, "huxleys-neue-welt") shouldBe ("RELOCATED" to "Hole44")
        resolveRelocation("RELOCATED", move, "hole-44") shouldBe ("SCHEDULED" to null)
        // Only the destination named: the origin is whoever printed it.
        resolveRelocation("RELOCATED", Relocation(null, "Mikropol"), "badehaus") shouldBe ("RELOCATED" to "Mikropol")
        // Only the origin named, and it is another house: the show arrived here.
        resolveRelocation("RELOCATED", Relocation("Frannz", null), "gretchen") shouldBe ("SCHEDULED" to null)
        // "Hole" is how Metropol writes Hole 44.
        resolveRelocation("RELOCATED", Relocation("Hole", "Metropol"), "hole-44") shouldBe ("RELOCATED" to "Metropol")
        resolveRelocation("RELOCATED", Relocation("Hole", "Metropol"), "metropol") shouldBe ("SCHEDULED" to null)
    }

    @Test
    fun `resolveRelocation leaves a nameless note and every other status alone`() {
        resolveRelocation("RELOCATED", Relocation(null, null), "columbia-theater") shouldBe ("RELOCATED" to null)
        resolveRelocation("RELOCATED", null, "columbia-theater") shouldBe ("RELOCATED" to null)
        resolveRelocation("CANCELLED", Relocation("Huxleys", "Hole44"), "huxleys-neue-welt") shouldBe ("CANCELLED" to null)
        resolveRelocation("SCHEDULED", null, "lido") shouldBe ("SCHEDULED" to null)
    }

    @Test
    fun `resolvePostponedMove relocates a postponement into another house, and keeps one in its own house postponed`() {
        val note = "Achtung: Die Show muss vom 06.10.26 im Hole44 auf den 18.03.27 im Säälchen verschoben werden"
        resolvePostponedMove("POSTPONED", listOf(note), "hole-44") shouldBe ("RELOCATED" to "Säälchen")
        resolvePostponedMove("POSTPONED", listOf("Die Show wird auf den 04.11.2026 ins Metropol verschoben"), "lido") shouldBe
            ("RELOCATED" to "Metropol")
        // The row's own house after the new date: a plain postponement.
        resolvePostponedMove("POSTPONED", listOf("Die Show muss auf den 18.03.27 im Hole44 verschoben werden"), "hole-44") shouldBe
            ("POSTPONED" to null)
    }

    @Test
    fun `resolvePostponedMove reads no house that does not follow the new date, and leaves other statuses alone`() {
        resolvePostponedMove("POSTPONED", listOf("Verschoben. Tickets behalten im Vorverkauf ihre Gültigkeit"), "hole-44") shouldBe
            ("POSTPONED" to null)
        resolvePostponedMove("POSTPONED", listOf("Das Konzert im Lido wurde auf den 27.02.2027 verschoben"), "hole-44") shouldBe
            ("POSTPONED" to null)
        resolvePostponedMove("CANCELLED", listOf("auf den 18.03.27 im Säälchen verschoben"), "hole-44") shouldBe ("CANCELLED" to null)
    }

    @Test
    fun `resolvePostponedMove relocates a postponed row whose note moves it to another house with no date`() {
        fun move(
            note: String,
            venueSlug: String
        ) = resolvePostponedMove("POSTPONED", listOf(note), venueSlug)
        move("Die Show wird vom UFO in die Columbiahalle verlegt.", "ufo-im-velodrom") shouldBe ("RELOCATED" to "Columbiahalle")
        move("Aufgrund der großen Nachfrage wurde das Konzert vom Frannz Club in den Festsaal Kreuzberg hochverlegt.", "frannz-club") shouldBe
            ("RELOCATED" to "Festsaal Kreuzberg")
        // Only the origin, and it is this house: the show left, to a house the note does not name.
        move("Achtung, die Show wurde aus der Max-Schmeling-Halle verlegt.", "max-schmeling-halle") shouldBe ("RELOCATED" to null)
        move("Das Konzert wurde vom 29.10.26 auf den 13.03.27 verschoben und aus der Kantine ins Badehaus verlegt!", "kantine-am-berghain") shouldBe
            ("RELOCATED" to "Badehaus")
        // Frannz quotes the whole statement; the sentence carries the move all the same.
        val frannz =
            listOf(
                "Kontrollverlust -in den Festsaal verschoben-",
                "\"Aufgrund der hohen Nachfrage wurde das Konzert vom Frannz Club in den Festsaal Kreuzberg hochverlegt. " +
                    "Die bereits gekauften Tickets behalten ihre Gültigkeit.“\n(Foto-Credit: Enis Gülmen)"
            )
        resolvePostponedMove("POSTPONED", frannz, "frannz-club") shouldBe ("RELOCATED" to "Festsaal Kreuzberg")
    }

    @Test
    fun `resolvePostponedMove reads a findet-nun sentence with no move verb, and relocatedOn its date (#6215)`() {
        val note =
            "Das ursprünglich für den 9.12.2026 im Velodrom geplante Konzert von Phoebe Bridgers findet nun am 10.12.2026 in der Uber Arena statt. " +
                "Die Änderung des Veranstaltungsorts ermöglicht es Phoebe, die Show mit ihrer vollen Produktion auf die Bühne zu bringen."
        val day = LocalDate.of(2026, 12, 9)
        resolvePostponedMove("POSTPONED", listOf(note), "velodrom") shouldBe ("RELOCATED" to "Uber Arena")
        relocatedOn("RELOCATED", listOf(note), day) shouldBe LocalDate.of(2026, 12, 10)
        // The same note at the destination: the show arrives here.
        resolvePostponedMove("POSTPONED", listOf(note), "uber-arena") shouldBe ("POSTPONED" to null)
        relocatedOn("POSTPONED", listOf(note), day) shouldBe LocalDate.of(2026, 12, 10)
        // A house after the new date, or in a move-verb sentence, still wins over the sentence.
        resolvePostponedMove("POSTPONED", listOf("Verschoben auf den 18.03.27 im Säälchen.", note), "velodrom") shouldBe ("RELOCATED" to "Säälchen")
        resolvePostponedMove("POSTPONED", listOf("Die Show wird vom Velodrom ins Tempodrom verlegt.", note), "velodrom") shouldBe
            ("RELOCATED" to "Tempodrom")
        // An "auf <date>" in the notes wins over the sentence's date.
        relocatedOn("RELOCATED", listOf("verlegt auf den 11.12.2026", note), day) shouldBe LocalDate.of(2026, 12, 11)
        // Without "nun", or without "statt", a sentence is prose and names nothing.
        val prose = "Das Konzert findet am 10.12.2026 in der Uber Arena statt."
        resolvePostponedMove("POSTPONED", listOf(prose), "velodrom") shouldBe ("POSTPONED" to null)
        relocatedOn("RELOCATED", listOf(prose), day).shouldBeNull()
        relocatedOn("RELOCATED", listOf("Die Show findet nun am 10.12.2026 mit Gästen."), day).shouldBeNull()
        // The row's own date is no new date, and other statuses read none.
        relocatedOn("RELOCATED", listOf("Die Show findet nun am 09.12.2026 in der Uber Arena statt."), day).shouldBeNull()
        EventStatus.entries.filter { it != EventStatus.POSTPONED }.forEach {
            resolvePostponedMove(it.name, listOf(note), "velodrom") shouldBe (it.name to null)
        }
        relocatedOn("SCHEDULED", listOf(note), day).shouldBeNull()
        relocatedOn("CANCELLED", listOf(note), day).shouldBeNull()
    }

    @Test
    fun `resolvePostponedMove keeps a postponed row postponed when the note moves it here, elsewhere from, or only in time`() {
        fun move(
            note: String,
            venueSlug: String
        ) = resolvePostponedMove("POSTPONED", listOf(note), venueSlug)
        // The destination is this house: the show arrives here.
        move("Die Show wird vom UFO in die Columbiahalle verlegt.", "columbiahalle") shouldBe ("POSTPONED" to null)
        // Only the origin, and it is another house.
        move("Achtung, die Show wurde aus der Max-Schmeling-Halle verlegt.", "uber-eats-music-hall") shouldBe ("POSTPONED" to null)
        // The word moves the date, not the house.
        move("VERLEGT auf 04.-07.11.2027", "die-wuehlmaeuse") shouldBe ("POSTPONED" to null)
        move("Das Konzert wird auf den 13.03.27 verlegt.", "lido") shouldBe ("POSTPONED" to null)
        move("Verlegt / Relocated", "lido") shouldBe ("POSTPONED" to null)
        move("Das Konzert im Bi Nuu wird um eine Stunde vorverlegt", "bi-nuu") shouldBe ("POSTPONED" to null)
        // A house-like phrase in another sentence of the text is not the move's.
        move("Verlegt auf den 02.04.2027. Er spielte in den letzten 12 Monaten über 100 Konzerte.", "ufafabrik") shouldBe ("POSTPONED" to null)
        move("Das Konzert wurde in den März 2027 verschoben. Mehr zur Verlegung unter: example.de/faq", "badehaus") shouldBe ("POSTPONED" to null)
        move("Die Band kehrt nach Deutschland zurück. Das Konzert wurde verlegt.", "lido") shouldBe ("POSTPONED" to null)
        // Only a postponement is read; every other status passes through.
        EventStatus.entries.filter { it != EventStatus.POSTPONED }.forEach {
            resolvePostponedMove(it.name, listOf("vom UFO in die Columbiahalle verlegt"), "ufo-im-velodrom") shouldBe (it.name to null)
        }
    }

    @Test
    fun `parseRelocation keeps a hyphenated house whole and still ends a name at a spaced or trailing dash`() {
        parseRelocation("Achtung, die Show wurde aus der Max-Schmeling-Halle verlegt.") shouldBe Relocation(from = "Max-Schmeling-Halle", to = null)
        parseRelocation("verlegt in die Mercedes-Benz Arena - Tickets behalten ihre Gültigkeit") shouldBe
            Relocation(from = null, to = "Mercedes-Benz Arena")
        parseRelocation("verlegt ins Hole 44 -Tickets bleiben gültig") shouldBe Relocation(from = null, to = "Hole 44")
    }

    @Test
    fun `parseRelocation ends a name at a date phrase and keeps a house that holds am (#5561)`() {
        parseRelocation("Verschoben und verlegt ins Hole44 auf den 17.03.2027") shouldBe Relocation(from = null, to = "Hole44")
        parseRelocation("verlegt ins Hole 44 auf 17.03.27") shouldBe Relocation(from = null, to = "Hole 44")
        parseRelocation("verlegt ins Hole44 am 17. März") shouldBe Relocation(from = null, to = "Hole44")
        parseRelocation("verlegt vom Lido zum 17.03.2027 ins Hole44") shouldBe Relocation(from = "Lido", to = "Hole44")
        parseRelocation("verlegt ins Haus am See") shouldBe Relocation(from = null, to = "Haus am See")
        parseRelocation("verlegt ins Haus am See am 17.03.2027") shouldBe Relocation(from = null, to = "Haus am See")
    }

    @Test
    fun `resolveDatedRelocation postpones a nameless move with a new date, and nothing else`() {
        resolveDatedRelocation("RELOCATED", null, listOf("verlegt auf 17.08.27")) shouldBe "POSTPONED"
        resolveDatedRelocation("RELOCATED", null, listOf("Verlegt / Relocated")) shouldBe "RELOCATED"
        // An impossible date is no date.
        resolveDatedRelocation("RELOCATED", null, listOf("verlegt auf 31.02.27")) shouldBe "RELOCATED"
        resolveDatedRelocation("RELOCATED", "Hole 44", listOf("verlegt auf den 13.04.27 ins Hole 44")) shouldBe "RELOCATED"
        resolveDatedRelocation("CANCELLED", null, listOf("verlegt auf 17.08.27")) shouldBe "CANCELLED"
    }

    @Test
    fun `resolveMovedCancellation postpones a cancelled row that names a later date, and nothing else`() {
        val day = LocalDate.of(2026, 10, 31)
        val note = listOf("Solo-Theater-Comedy mit Nebenwirkungen - VERLEGT auf den 24.04.2027")
        resolveMovedCancellation("CANCELLED", note, day) shouldBe "POSTPONED"
        resolveMovedCancellation("CANCELLED", listOf("Verschoben auf den 31.05.2027 | Rocking & Symphonic"), day) shouldBe "POSTPONED"
        resolveMovedCancellation("CANCELLED", listOf("Die Show muss krankheitsbedingt verlegt werden auf den 24.04.27 um 15:00 Uhr."), day) shouldBe
            "POSTPONED"
        // Wühlmäuse's Hatzius run names each night's new date in the present tense.
        resolveMovedCancellation("CANCELLED", listOf("Der 05.11.2026, 20 Uhr verschiebt sich auf den 04.11.2027 (!), 20 Uhr"), day) shouldBe "POSTPONED"
        // Only a cancellation is read; the new date's own row and every other badge pass through.
        resolveMovedCancellation("SCHEDULED", note, LocalDate.of(2027, 4, 24)) shouldBe "SCHEDULED"
        EventStatus.entries.filter { it != EventStatus.CANCELLED }.forEach { resolveMovedCancellation(it.name, note, day) shouldBe it.name }
        // The same day, or a date before the row's own, is no move ahead.
        resolveMovedCancellation("CANCELLED", note, LocalDate.of(2027, 4, 24)) shouldBe "CANCELLED"
        resolveMovedCancellation("CANCELLED", note, LocalDate.of(2027, 5, 1)) shouldBe "CANCELLED"
        // A merge into a date the show already had, a house move, a bare word: no "auf <date>".
        val merged = "Die Vorstellung wird verschoben und mit dem bereits bestehenden Termin am Mittwoch, den 16.06.2027 zusammengelegt."
        resolveMovedCancellation("CANCELLED", listOf(merged), day) shouldBe "CANCELLED"
        resolveMovedCancellation("CANCELLED", listOf("verlegt ins Huxley's neue Welt"), day) shouldBe "CANCELLED"
        resolveMovedCancellation("CANCELLED", listOf("VERLEGT!"), day) shouldBe "CANCELLED"
        // A date with no move word, or in the next sentence, is not this move's.
        resolveMovedCancellation("CANCELLED", listOf("Tickets gelten auf den 24.04.2027"), day) shouldBe "CANCELLED"
        resolveMovedCancellation("CANCELLED", listOf("Die Show wird verlegt. Der Vorverkauf startet auf den 24.04.2027 hin"), day) shouldBe "CANCELLED"
    }

    @Test
    fun `relocatedOn reads the new date of a relocated row, in either year form`() {
        val day = LocalDate.of(2026, 10, 19)
        relocatedOn("RELOCATED", listOf("VERLEGT AUF DEN 13.04.27 INS HOLE 44"), day) shouldBe LocalDate.of(2027, 4, 13)
        relocatedOn("RELOCATED", listOf("verlegt auf 13.04.2027 ins Hole 44"), day) shouldBe LocalDate.of(2027, 4, 13)
        // The row's own date is no new date; the next one is.
        relocatedOn("RELOCATED", listOf("verlegt auf den 19.10.26 ins Hole 44", "auf den 20.10.26"), day) shouldBe LocalDate.of(2026, 10, 20)
        relocatedOn("RELOCATED", listOf("verlegt ins Hole 44"), day).shouldBeNull()
        relocatedOn("SCHEDULED", listOf("auf den 13.04.27 verschoben"), day).shouldBeNull()
        relocatedOn("CANCELLED", listOf("auf den 13.04.27 verschoben"), day).shouldBeNull()
    }

    @Test
    fun `relocatedOn reads the new date of a postponed row, paired with its own date where the note pairs them (#4334)`() {
        val day = LocalDate.of(2026, 11, 6)
        relocatedOn("POSTPONED", listOf("auf den 13.04.27 verschoben"), day) shouldBe LocalDate.of(2027, 4, 13)
        // A run: the nearest date before "auf" names the night, not the range in front of it.
        val run = "vom 05.-08.11.2026 verschoben. Der 05.11.2026 verschiebt sich auf den 04.11.2027, der 06.11.2026 auf den 05.11.2027."
        relocatedOn("POSTPONED", listOf(run), day) shouldBe LocalDate.of(2027, 11, 5)
        relocatedOn("POSTPONED", listOf(run), LocalDate.of(2026, 11, 8)) shouldBe LocalDate.of(2027, 11, 4)
        // The pair wins over a first date in an earlier note.
        relocatedOn("POSTPONED", listOf("VERLEGT auf den 04.11.2027", run), day) shouldBe LocalDate.of(2027, 11, 5)
        // A date before the row's own is a postponement's new date only when the note pairs it.
        relocatedOn("POSTPONED", listOf("auf den 01.09.2026"), day).shouldBeNull()
        relocatedOn("POSTPONED", listOf("vom 06.11.2026 auf den 01.09.2026 vorverlegt"), day) shouldBe LocalDate.of(2026, 9, 1)
        // An impossible date and a range name nothing.
        relocatedOn("POSTPONED", listOf("auf den 31.02.2027", "VERLEGT auf 04.-07.11.2027"), day).shouldBeNull()
    }

    @Test
    fun `stripTitleStatusMarker removes a cancellation glued to either end of a name`() {
        stripTitleStatusMarker("Olga Myko - Abgesagt") shouldBe "Olga Myko"
        stripTitleStatusMarker("The Act [ABGESAGT!]") shouldBe "The Act"
        stripTitleStatusMarker("(cancelled) The Act") shouldBe "The Act"
        stripTitleStatusMarker("Cancelled: The Act") shouldBe "The Act"
        stripTitleStatusMarker("ABSAGE: MY HERO ACADEMIA - In Concert") shouldBe "MY HERO ACADEMIA - In Concert"
    }

    @Test
    fun `stripTitleStatusMarker removes a postponement and a marker wrapped in stars or dashes`() {
        stripTitleStatusMarker("POSTPONED: Nina – Hallo hallo hallo Tour") shouldBe "Nina – Hallo hallo hallo Tour"
        stripTitleStatusMarker("NEUNUNDNEUNZIG -Abgesagt-") shouldBe "NEUNUNDNEUNZIG"
        stripTitleStatusMarker("MOLIY - *Abgesagt*") shouldBe "MOLIY"
        stripTitleStatusMarker("*Cancelled* The Act") shouldBe "The Act"
    }

    @Test
    fun `stripTitleStatusMarker removes a marker wrapped in a run of dashes, stars or brackets`() {
        // Zig-Zag (#4219): the run defeated the single optional dash, and the marker reached the title and the act.
        stripTitleStatusMarker("----ABGESAGT----- Jeff Lorber Fusion") shouldBe "Jeff Lorber Fusion"
        parseTitleStatus("----ABGESAGT----- Jeff Lorber Fusion") shouldBe "CANCELLED"
        stripTitleStatusMarker("Jeff Lorber Fusion ----ABGESAGT-----") shouldBe "Jeff Lorber Fusion"
        stripTitleStatusMarker("**Abgesagt** The Act") shouldBe "The Act"
        stripTitleStatusMarker("The Act ((cancelled))") shouldBe "The Act"
        stripTitleStatusMarker("[[ABSAGE!]] The Act") shouldBe "The Act"
        stripTitleStatusMarker("--POSTPONED-- Nina") shouldBe "Nina"
        stripTitleStatusMarker("Jazeek ---VENUE ÄNDERUNG---") shouldBe "Jazeek"
        val long = "The Long Night of Jazz Fusion with the Jeff Lorber Fusion and Friends from Los Angeles, Berlin and Elsewhere"
        stripTitleStatusMarker("----ABGESAGT----- $long") shouldBe long
    }

    @Test
    fun `stripTitleStatusMarker leaves a dash-wrapped marker in the middle of a title, and the marker alone, as they are`() {
        stripTitleStatusMarker("Jeff Lorber ----ABGESAGT----- Fusion") shouldBe "Jeff Lorber ----ABGESAGT----- Fusion"
        parseTitleStatus("Jeff Lorber ----ABGESAGT----- Fusion") shouldBe "CANCELLED"
        stripTitleStatusMarker("----ABGESAGT-----") shouldBe "----ABGESAGT-----"
        stripTitleStatusMarker("----Abgesagte----- Lesung") shouldBe "----Abgesagte----- Lesung"
    }

    @Test
    fun `stripTitleStatusMarker leaves a sentence that is the notice, and a marker-free title, alone`() {
        stripTitleStatusMarker("Da Konzert von Scarfold und Los Mierda faellt leider aus!") shouldBe
            "Da Konzert von Scarfold und Los Mierda faellt leider aus!"
        stripTitleStatusMarker("Berliner Weisse") shouldBe "Berliner Weisse"
        stripTitleStatusMarker("Abgesagt") shouldBe "Abgesagt"
        stripTitleStatusMarker("Cancelled") shouldBe "Cancelled"
        stripTitleStatusMarker("Abgesagte Lesung") shouldBe "Abgesagte Lesung"
        stripTitleStatusMarker("*Abgesagte* Lesung") shouldBe "*Abgesagte* Lesung"
    }

    // --- parseSchemaEventStatus ---

    @Test
    fun `parseSchemaEventStatus reads the term after the last slash, on either scheme`() {
        parseSchemaEventStatus("https://schema.org/EventCancelled") shouldBe "CANCELLED"
        parseSchemaEventStatus("http://schema.org/EventRescheduled") shouldBe "POSTPONED"
        parseSchemaEventStatus("https://schema.org/EventPostponed") shouldBe "POSTPONED"
        parseSchemaEventStatus("https://schema.org/EventMovedOnline") shouldBe "RELOCATED"
    }

    @Test
    fun `parseSchemaEventStatus falls back to scheduled for an absent or unknown term`() {
        parseSchemaEventStatus(null) shouldBe "SCHEDULED"
        parseSchemaEventStatus("https://schema.org/EventScheduled") shouldBe "SCHEDULED"
        parseSchemaEventStatus("nonsense") shouldBe "SCHEDULED"
    }

    // --- stripRelocationPrefix ---

    // Mikropol writes "verlegt in den", Metropol "Verlegt ins".
    @Test
    fun `stripRelocationPrefix accepts both contractions and either dash`() {
        stripRelocationPrefix("Verlegt ins Bi Nuu – BRKN") shouldBe "BRKN"
        stripRelocationPrefix("-verlegt in den Frannz Club – CULTURE WARS") shouldBe "CULTURE WARS"
        stripRelocationPrefix("VERLEGT INS Astra - HOUSE OF PROTECTION") shouldBe "HOUSE OF PROTECTION"
    }

    @Test
    fun `stripRelocationPrefix leaves a title with no relocation prefix`() {
        stripRelocationPrefix("The Adicts") shouldBe "The Adicts"
        stripRelocationPrefix("Verlegt") shouldBe "Verlegt"
    }

    @Test
    fun `stripRelocationPrefix returns the input when stripping would leave nothing`() {
        stripRelocationPrefix("Verlegt ins Bi Nuu –") shouldBe "Verlegt ins Bi Nuu –"
    }
}
