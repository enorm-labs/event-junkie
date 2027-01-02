package de.norm.events.scraper

import de.norm.events.event.SpokenLanguage
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

private val COMMITTED_TABLE = File("../docs/data-quality/ACCEPTED_LIMITATIONS.md")
private val REGENERATED_TABLE = File("build/accepted-limitations.md")

class AcceptedLimitationsTest {
    @Test
    fun `every event source is declared exactly once`() {
        val declared = AcceptedLimitations.declarations.flatMap { it.sources }
        declared
            .groupBy { it }
            .filterValues { it.size > 1 }
            .keys
            .shouldBeEmpty()
        (EventSource.entries - declared.toSet()).shouldBeEmpty()
    }

    @Test
    fun `a limitation only names a source its own declaration serves`() {
        AcceptedLimitations.declarations
            .filter { it.limitations.isNotEmpty() && it.sources.isEmpty() }
            .shouldBeEmpty()
    }

    @Test
    fun `a house genre is given only to a music event that names no genre`() {
        AcceptedLimitations.houseGenre(EventSource.TRESOR, "PARTY") shouldBe "Techno"
        AcceptedLimitations.houseGenre(EventSource.KATER, "SCREENING").shouldBeNull()
        AcceptedLimitations.houseGenre(EventSource.TRESOR, "COMEDY").shouldBeNull()
        AcceptedLimitations.houseGenre(EventSource.TRESOR, null).shouldBeNull()
        AcceptedLimitations.houseGenre(EventSource.CASSIOPEIA, "PARTY").shouldBeNull()
    }

    @Test
    fun `a house genre limited to club nights skips a concert, as Humboldthain's event 14743`() {
        AcceptedLimitations.houseGenre(EventSource.HUMBOLDTHAIN, "PARTY") shouldBe "Techno, House"
        AcceptedLimitations.houseGenre(EventSource.HUMBOLDTHAIN, "CONCERT").shouldBeNull()
        AcceptedLimitations.houseGenre(EventSource.HUMBOLDTHAIN, "QUIZ").shouldBeNull()
        AcceptedLimitations.houseGenre(EventSource.TRESOR, "CONCERT") shouldBe "Techno"
        AcceptedLimitations.houseGenre(EventSource.YAAM, "PARTY") shouldBe "Reggae, Dancehall"
        // Klappnacht #11, event 16940.
        AcceptedLimitations.houseGenre(EventSource.ZUR_KLAPPE, "PARTY") shouldBe "Techno, House"
        AcceptedLimitations.houseGenre(EventSource.ZUR_KLAPPE, "CONCERT").shouldBeNull()
        AcceptedLimitations.houseGenre(EventSource.YAAM, "CONCERT").shouldBeNull()
        AcceptedLimitations.houseGenre(EventSource.JONNY_KNUPPEL, "PARTY") shouldBe "Techno, House"
        // A talk on air at the blues pub, event 17005.
        AcceptedLimitations.houseGenre(EventSource.SPEICHES, "CONCERT") shouldBe "Blues"
        AcceptedLimitations.houseGenre(EventSource.SPEICHES, "OTHER").shouldBeNull()
    }

    @Test
    fun `a house language reaches every event of its source and no other`() {
        val show = ScrapedEvent(title = "Show", eventDate = LocalDate.of(2026, 10, 4), sourceUrl = "https://example.org", sourceId = "x:1")
        AcceptedLimitations.withHouseDefaults(EventSource.MEHRINGHOF, listOf(show)).single().houseLanguage shouldBe SpokenLanguage.GERMAN
        AcceptedLimitations
            .withHouseDefaults(EventSource.COSMIC_COMEDY, listOf(show))
            .single()
            .houseLanguage
            .shouldBeNull()
    }

    @Test
    fun `no house default reaches a night another organiser puts on`() {
        val night =
            ScrapedEvent(
                title = "Night",
                eventType = "PARTY",
                eventDate = LocalDate.of(2027, 1, 31),
                sourceUrl = "https://example.org",
                sourceId = "x:1",
                houseDefaultsApply = false
            )
        AcceptedLimitations.withHouseDefaults(EventSource.MEHRINGHOF, listOf(night)).single() shouldBe night
        AcceptedLimitations.withHouseDefaults(EventSource.MAXXIM, listOf(night)).single() shouldBe night
    }

    @Test
    fun `the English and mixed comedy clubs have no house language`() {
        val mixed = listOf(EventSource.THE_WALL, EventSource.DOWNSTAIRS, EventSource.COSMIC_COMEDY, EventSource.COMEDY_CAFE, EventSource.PUNCHLINE)
        mixed.filter { AcceptedLimitations.houseLanguage(it) != null }.shouldBeEmpty()
    }

    @Test
    fun `a house genre maps to its genre families, once each, keyed by source type`() {
        AcceptedLimitations.houseFamilies["GARTN"] shouldBe listOf("electronic")
        AcceptedLimitations.houseFamilies["RENATE"] shouldBe listOf("electronic")
        AcceptedLimitations.houseFamilies["CLASH"] shouldBe listOf("punk")
        AcceptedLimitations.houseFamilies["CASSIOPEIA"].shouldBeNull()
    }

    @Test
    fun `declared aspects are looked up by the stored source type, and an unknown type declares nothing`() {
        AcceptedLimitations.declaredAspects("PANDA_PLATFORMA") shouldBe
            setOf(LimitedAspect.DOORS_TIME, LimitedAspect.TICKET_URL, LimitedAspect.PRICE, LimitedAspect.GENRE)
        AcceptedLimitations.declaredAspects("NO_SUCH_SOURCE").shouldBeEmpty()
    }

    @Test
    fun `no source declares the same aspect twice`() {
        val duplicates =
            EventSource.entries.flatMap { source ->
                AcceptedLimitations
                    .forSource(source)
                    .groupBy { it.aspect }
                    .filterValues { it.size > 1 }
                    .keys
                    .map { "$source/$it" }
            }
        duplicates.shouldBeEmpty()
    }

    // The reason completes "the field is absent because …", so a capital or a full stop means someone
    // wrote a sentence about the parser instead of a fact about the source.
    @Test
    fun `every reason reads as a property of the source`() {
        val malformed =
            AcceptedLimitations.declarations
                .flatMap { it.limitations }
                .filter { it.reason.isBlank() || it.reason.first().isUpperCase() || it.reason.endsWith(".") }
                .map { it.reason }
        malformed.shouldBeEmpty()
    }

    @Test
    fun `no limitation is verified on a day still to come`() {
        val today = LocalDate.now(ZoneId.of("Europe/Berlin"))
        AcceptedLimitations.declarations
            .flatMap { it.limitations }
            .filter { it.verifiedOn.isAfter(today) }
            .map { "${it.aspect}: ${it.verified}" }
            .shouldBeEmpty()
    }

    /**
     * A coverage series with no aspect is a series the audit cannot explain: it would read 0% for a
     * venue forever with nothing anywhere saying why that is fine.
     */
    @Test
    fun `every tracked field can be declared`() {
        val reachable = LimitedAspect.entries.mapNotNull { it.trackedField }.toSet()
        (TrackedField.entries - reachable).shouldBeEmpty()
    }

    /**
     * The audit reads the rendered table, not the Kotlin, so the two have to agree. A doc nothing
     * checks drifts, and this is the check.
     *
     * Compared after [normalize], because `scripts/format-markdown.sh` pads the table's columns to
     * align them and the renderer does not. Padding is the formatter's business; content is this
     * test's.
     */
    @Test
    fun `the committed table matches the declarations`() {
        val rendered = renderMarkdown()
        if (normalize(COMMITTED_TABLE.readText()) != normalize(rendered)) {
            REGENERATED_TABLE.parentFile.mkdirs()
            REGENERATED_TABLE.writeText(rendered)
            error(
                "${COMMITTED_TABLE.path} is stale. Regenerate it:\n" +
                    "  cp events-importer/${REGENERATED_TABLE.path} ${COMMITTED_TABLE.path.removePrefix("../")}\n" +
                    "  scripts/format-markdown.sh"
            )
        }
        normalize(COMMITTED_TABLE.readText()) shouldBe normalize(rendered)
    }
}

/** Table content without the column padding `scripts/format-markdown.sh` adds. */
private fun normalize(markdown: String): String =
    markdown
        .lines()
        .joinToString("\n") { line ->
            if (!line.startsWith("|")) line else line.split("|").joinToString("|") { it.trim().replace(Regex("^-{3,}$"), "---") }
        }.trim()

private fun renderMarkdown(): String {
    val rows =
        EventSource.entries
            .flatMap { source -> AcceptedLimitations.forSource(source).map { source to it } }
            .map { (source, limitation) ->
                val issue = limitation.issue?.let { "#$it" } ?: "—"
                "| `$source` | `${limitation.aspect}` | ${limitation.reason} | ${limitation.verified} | $issue |"
            }
    val silent = EventSource.entries.filter { AcceptedLimitations.forSource(it).isEmpty() }
    val header =
        listOf(
            "# Accepted limitations",
            "",
            "<!-- Generated from AcceptedLimitations.kt by AcceptedLimitationsTest. Do not edit by hand. -->",
            "",
            "What each venue's source does not publish, declared next to its parser (#715). A data-quality finding matching a row here is",
            "**known and accepted**, not a defect — see [`/data-quality-audit`](../../.agents/skills/data-quality-audit/SKILL.md).",
            "",
            "A declaration says the source is silent, not that the column is always null: where the parser derives a value anyway, the reason",
            "says so.",
            "",
            "_Verified_ is the last day someone saw the source still silent (#4828). `/plausibility-check` re-checks the oldest rows first.",
            "",
            "| Source | Aspect | Why the source is silent | Verified | Issue |",
            "| --- | --- | --- | --- | --- |"
        )
    val footer =
        listOf(
            "",
            "## Sources with nothing declared",
            "",
            "These publish everything the model stores, as of the last review:",
            "",
            silent.joinToString(", ") { "`$it`" }
        )
    return (header + rows + footer).joinToString("\n") + "\n"
}
