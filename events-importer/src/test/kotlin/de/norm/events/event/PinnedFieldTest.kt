package de.norm.events.event

import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeSameInstanceAs
import org.junit.jupiter.api.Test
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalTime
import kotlin.reflect.full.primaryConstructor

/** Unit tests for [PinnedField.keepPinned], the merge that keeps a hand edit through an import (ADR-042). */
class PinnedFieldTest {
    private val stored =
        EventEntity(
            id = 7,
            venueId = 1,
            title = "Fixed title",
            description = "Fixed blurb",
            descriptionLanguage = "en",
            descriptionAlt = "Fester Text",
            descriptionAltLanguage = "de",
            descriptionAltOrigin = "MACHINE",
            slug = "2026-10-10-venue-fixed-title",
            eventDate = LocalDate.of(2026, 10, 10),
            endDate = LocalDate.of(2026, 10, 11),
            endTime = LocalTime.of(6, 0),
            startTime = LocalTime.of(22, 0),
            sourceId = "test:1",
            pricePresale = BigDecimal("12.00")
        )

    /** The row the source would write: another title, blurb, date and price. */
    private val fromSource =
        stored.copy(
            title = "Source title",
            description = "Source blurb",
            descriptionLanguage = null,
            descriptionAlt = null,
            descriptionAltLanguage = null,
            descriptionAltOrigin = null,
            slug = "2026-10-12-venue-source-title",
            eventDate = LocalDate.of(2026, 10, 12),
            endDate = null,
            endTime = null,
            startTime = LocalTime.of(23, 0),
            pricePresale = BigDecimal("15.00")
        )

    @Test
    fun `a row without pins is the source's row`() {
        PinnedField.keepPinned(fromSource, stored) shouldBeSameInstanceAs fromSource
        PinnedField.keepPinned(fromSource, null) shouldBeSameInstanceAs fromSource
    }

    @Test
    fun `a pinned column keeps the stored value, and every other column takes the source's`() {
        val merged = PinnedField.keepPinned(fromSource, stored.copy(pinnedFields = listOf("pricePresale")))

        merged.pricePresale shouldBe BigDecimal("12.00")
        merged.startTime shouldBe LocalTime.of(23, 0)
        merged.title shouldBe "Source title"
        merged.slug shouldBe fromSource.slug
        merged.pinnedFields shouldBe listOf("pricePresale")
    }

    @Test
    fun `a pinned title or date keeps the slug, and a pinned date keeps its end`() {
        val merged = PinnedField.keepPinned(fromSource, stored.copy(pinnedFields = listOf("eventDate")))

        merged.eventDate shouldBe stored.eventDate
        merged.endDate shouldBe stored.endDate
        merged.endTime shouldBe stored.endTime
        merged.slug shouldBe stored.slug
        PinnedField.keepPinned(fromSource, stored.copy(pinnedFields = listOf("title"))).slug shouldBe stored.slug
    }

    /** A 22:00–06:00 night whose end time a person set, met by [source]: its date, last day and end time. */
    private fun endUnderPin(
        source: EventEntity,
        row: EventEntity = stored
    ) = PinnedField.keepPinned(source, row.copy(pinnedFields = listOf("endTime"))).let { Triple(it.eventDate, it.endDate, it.endTime) }

    private val moved = LocalDate.of(2026, 10, 12)

    @Test
    fun `a pinned end time follows the source's date, and ends the morning after it`() {
        val six = LocalTime.of(6, 0)

        endUnderPin(fromSource) shouldBe Triple(moved, moved.plusDays(1), six)
        endUnderPin(fromSource.copy(endDate = moved, endTime = null)) shouldBe Triple(moved, moved.plusDays(1), six)
        endUnderPin(fromSource.copy(endDate = moved.plusDays(1), endTime = LocalTime.of(4, 0))) shouldBe Triple(moved, moved.plusDays(1), six)
        endUnderPin(fromSource.copy(startTime = LocalTime.of(5, 0))) shouldBe Triple(moved, moved, six)
    }

    @Test
    fun `a pinned end time reads the doors when the source has no start, and the stored night when it has neither`() {
        val doorsOnly = fromSource.copy(startTime = null, doorsTime = LocalTime.of(23, 59))

        endUnderPin(doorsOnly).second shouldBe moved.plusDays(1)
        endUnderPin(doorsOnly.copy(doorsTime = null)).second shouldBe moved.plusDays(1)
    }

    @Test
    fun `a pinned end time leaves the last day of a run, and not a last day carried from the old date`() {
        val run = fromSource.copy(startTime = LocalTime.of(14, 0), endDate = moved.plusDays(1), endTime = LocalTime.of(22, 0))
        endUnderPin(run).second shouldBe moved.plusDays(1)
        endUnderPin(run.copy(endDate = moved.plusDays(5))).second shouldBe moved.plusDays(5)

        endUnderPin(fromSource.copy(eventDate = LocalDate.of(2026, 10, 3), endDate = stored.endDate, endTime = stored.endTime)).second shouldBe
            LocalDate.of(2026, 10, 4)
    }

    @Test
    fun `an end time cleared by hand stays empty, and the source keeps its last day`() {
        endUnderPin(fromSource.copy(endDate = moved.plusDays(1), endTime = LocalTime.of(4, 0)), stored.copy(endTime = null)) shouldBe
            Triple(moved, moved.plusDays(1), null)
    }

    @Test
    fun `a pinned date takes the source's end time only for the same days`() {
        val pinned = stored.copy(pinnedFields = listOf("eventDate"))
        val four = LocalTime.of(4, 0)

        PinnedField.keepPinned(fromSource.copy(endDate = moved.plusDays(1), endTime = four), pinned).endTime shouldBe stored.endTime
        PinnedField.keepPinned(fromSource.copy(eventDate = stored.eventDate, endDate = stored.endDate, endTime = four), pinned).endTime shouldBe four
    }

    @Test
    fun `a pinned description keeps its language and translation`() {
        val merged = PinnedField.keepPinned(fromSource, stored.copy(pinnedFields = listOf("description")))

        merged.description shouldBe "Fixed blurb"
        merged.descriptionLanguage shouldBe "en"
        merged.descriptionAlt shouldBe "Fester Text"
        merged.descriptionAltOrigin shouldBe "MACHINE"
    }

    @Test
    fun `a pin no field has is carried and changes nothing`() {
        val merged = PinnedField.keepPinned(fromSource, stored.copy(pinnedFields = listOf("retired")))

        merged shouldBe fromSource.copy(pinnedFields = listOf("retired"))
    }

    @Test
    fun `differs reads a column, and never a join table`() {
        PinnedField.TITLE.differs(fromSource, stored) shouldBe true
        PinnedField.SOLD_OUT.differs(fromSource, stored) shouldBe false
        PinnedField.LINEUP.differs(fromSource, stored) shouldBe false
    }

    @Test
    fun `every editable request property is a pinnable column`() {
        // No import writes the pick (#1262) or the festival (#3273), so there is nothing to keep them from.
        // The destination and new date pin as `status` (#3994), the last day as `eventDate` (#4972).
        val notPinnable =
            setOf("sourceId", "artists", "promoterIds", "featuredUntil", "festivalId", "relocatedTo", "relocatedOn", "endDate")
        val editable =
            EventRequest::class
                .primaryConstructor!!
                .parameters
                .map { it.name!! }
                .toSet() - notPinnable

        PinnedField.entries
            .filter { it.isColumn }
            .map { it.key }
            .toSet() shouldBe editable
        PinnedField.fromKey("lineup") shouldBe PinnedField.LINEUP
        PinnedField.fromKey("sourceId") shouldBe null
    }
}
