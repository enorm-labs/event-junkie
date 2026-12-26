package de.norm.events.musicbrainz

import de.norm.events.artist.MusicBrainzMatch
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.shouldNotBe
import org.junit.jupiter.api.Nested
import org.junit.jupiter.api.Test

/**
 * The match rule, on the candidate lists `scripts/musicbrainz-match.py` recorded for the names
 * ADR-031 was decided on. Nothing here reaches MusicBrainz.
 */
class MusicBrainzMatcherTest {
    private fun candidate(
        name: String,
        id: String = "id-$name",
        country: String? = null,
        sortName: String? = null,
        aliases: List<String> = emptyList()
    ) = MusicBrainzCandidate(id = id, name = name, sortName = sortName, country = country, aliases = aliases.map(::MusicBrainzAlias))

    // #2946: the admin's review says which name of each candidate made it count.
    @Test
    fun `nameMatch tells a primary name from a sort name or alias and from neither, folding case and accents`() {
        MusicBrainzMatcher.nameMatch("Motorhead", candidate("Motörhead")) shouldBe CandidateNameMatch.NAME
        MusicBrainzMatcher.nameMatch("Andy", candidate("Horace Andy", aliases = listOf("Andy"))) shouldBe CandidateNameMatch.OTHER_NAME
        MusicBrainzMatcher.nameMatch("Beatles, The", candidate("The Beatles", sortName = "Beatles, The")) shouldBe CandidateNameMatch.OTHER_NAME
        MusicBrainzMatcher.nameMatch("Pici", candidate("Pici Mazzei")) shouldBe CandidateNameMatch.NONE
    }

    @Test
    fun `fold reads ß as ss and a final sigma as sigma, as the script's casefold does, so a shouted billing still matches`() {
        MusicBrainzMatcher.fold("WEISSGLUT") shouldBe MusicBrainzMatcher.fold("Weißglut")
        MusicBrainzMatcher.nameMatch("Weissglut", candidate("Weißglut")) shouldBe CandidateNameMatch.NAME
        MusicBrainzMatcher.fold("ΧΆΡΗΣ ΑΛΕΞΊΟΥ") shouldBe MusicBrainzMatcher.fold("Χάρης Αλεξίου")
    }

    @Test
    fun `a candidate a link found is EXACT when any of its names is the stored one, and AMBIGUOUS when none is`() {
        val aki = MusicBrainzCandidate(id = "mbid-aki", name = "高瀬アキ", aliases = listOf(MusicBrainzAlias("Aki Takase")))
        MusicBrainzMatcher.decideByLink("Aki Takase", aki) shouldBe MusicBrainzVerdict(MusicBrainzMatch.EXACT, "mbid-aki")
        MusicBrainzMatcher.decideByLink("Arno Zillmer", candidate("Arno")) shouldBe MusicBrainzVerdict.AMBIGUOUS
    }

    @Test
    fun `fold reads MusicBrainz's typographic dashes and apostrophes as the plain ones a venue writes`() {
        MusicBrainzMatcher.fold("blink-182") shouldBe MusicBrainzMatcher.fold("blink\u2010182")
        MusicBrainzMatcher.fold("Stephen O'Malley") shouldBe MusicBrainzMatcher.fold("Stephen O\u2019Malley")
        MusicBrainzMatcher.fold("Jean-Michel Jarre") shouldBe MusicBrainzMatcher.fold("Jean\u2011Michel Jarre")
        MusicBrainzMatcher.nameMatch("Static-X", candidate("Static\u2010X")) shouldBe CandidateNameMatch.NAME
        MusicBrainzMatcher.fold("blink-182") shouldNotBe MusicBrainzMatcher.fold("blink 182")
    }

    @Test
    fun `fold reads two conjunctions in a row as two`() {
        MusicBrainzMatcher.fold("Me und and You") shouldBe "me & & you"
        MusicBrainzMatcher.fold("Me und and You") shouldBe MusicBrainzMatcher.fold("Me & & You")
    }

    @Nested
    inner class Verdicts {
        @Test
        fun `Pici is NONE, whatever the score of Pici Mazzei`() {
            MusicBrainzMatcher.decide("Pici", listOf(candidate("Pici Mazzei", country = "IT"))) shouldBe MusicBrainzVerdict.NONE
        }

        // V271: `wilco` is a Frannz Club DJ, and the one MusicBrainz Wilco is the Chicago band.
        @Test
        fun `a rejected candidate never counts, and a name only it carries is AMBIGUOUS, not NONE`() {
            val band = candidate("Wilco", id = "band", country = "US")

            MusicBrainzMatcher.decide("Wilco", listOf(band)) shouldBe MusicBrainzVerdict(MusicBrainzMatch.EXACT, "band")
            MusicBrainzMatcher.decide("Wilco", listOf(band), rejected = setOf("band")) shouldBe MusicBrainzVerdict.AMBIGUOUS
        }

        @Test
        fun `with one of two namesakes rejected, the other is EXACT`() {
            val candidates = listOf(candidate("Gomez", id = "band", country = "GB"), candidate("Gomez", id = "dj", country = "DE"))

            MusicBrainzMatcher.decide("Gomez", candidates, rejected = setOf("dj")) shouldBe MusicBrainzVerdict(MusicBrainzMatch.EXACT, "band")
        }

        @Test
        fun `Andy is AMBIGUOUS, because only an alias of Horace Andy carries the name`() {
            val candidates =
                listOf(
                    candidate("Andy Williams", country = "US"),
                    candidate("Horace Andy", country = "JM", aliases = listOf("Andy")),
                    candidate("Andy Summers", country = "GB")
                )
            MusicBrainzMatcher.decide("Andy", candidates) shouldBe MusicBrainzVerdict.AMBIGUOUS
        }

        @Test
        fun `Accept is EXACT by country=DE among two groups of that name`() {
            val candidates =
                listOf(
                    candidate("Accept", id = "41f4d85a-0bd7-4602-a3e3-8c47f36efb0a", country = "DE"),
                    candidate("ACCEPT", id = "jp", country = "JP"),
                    candidate("Accept Death", country = "US")
                )
            MusicBrainzMatcher.decide("Accept", candidates) shouldBe
                MusicBrainzVerdict(MusicBrainzMatch.EXACT, "41f4d85a-0bd7-4602-a3e3-8c47f36efb0a", byTieBreak = true)
        }

        @Test
        fun `Kein Bock auf Nazis is NONE`() {
            MusicBrainzMatcher.decide("Kein Bock auf Nazis", emptyList()) shouldBe MusicBrainzVerdict.NONE
        }

        @Test
        fun `one candidate with the name is EXACT without a tie-break`() {
            MusicBrainzMatcher.decide("Andy Kolwes", listOf(candidate("Andy Kolwes", id = "53e9e980"))) shouldBe
                MusicBrainzVerdict(MusicBrainzMatch.EXACT, "53e9e980")
        }

        @Test
        fun `several with the name and none or several from Germany is AMBIGUOUS`() {
            val abroad = listOf(candidate("Andy Martin", id = "mx", country = "MX"), candidate("Andy Martin", id = "us", country = "US"))
            MusicBrainzMatcher.decide("Andy Martin", abroad) shouldBe MusicBrainzVerdict.AMBIGUOUS

            val twoGerman = listOf(candidate("Echo", id = "de1", country = "DE"), candidate("Echo", id = "de2", country = "DE"))
            MusicBrainzMatcher.decide("Echo", twoGerman) shouldBe MusicBrainzVerdict.AMBIGUOUS
        }

        @Test
        fun `sort-name equality alone is AMBIGUOUS`() {
            val candidates = listOf(candidate("The Beatles", sortName = "Beatles, The"))
            MusicBrainzMatcher.decide("Beatles, The", candidates) shouldBe MusicBrainzVerdict.AMBIGUOUS
        }

        @Test
        fun `a name that differs only in case or accents is EXACT`() {
            MusicBrainzMatcher.decide("motörhead", listOf(candidate("Motörhead", id = "mh"))) shouldBe
                MusicBrainzVerdict(MusicBrainzMatch.EXACT, "mh")
            MusicBrainzMatcher.decide("Motorhead", listOf(candidate("Motörhead", id = "mh"))) shouldBe
                MusicBrainzVerdict(MusicBrainzMatch.EXACT, "mh")
        }
    }

    @Nested
    inner class Fold {
        @Test
        fun `reads and, und and the ampersand as one word`() {
            MusicBrainzMatcher.fold("Simon and Garfunkel") shouldBe "simon & garfunkel"
            MusicBrainzMatcher.fold("Simon & Garfunkel") shouldBe "simon & garfunkel"
            MusicBrainzMatcher.fold("Simon und Garfunkel") shouldBe "simon & garfunkel"
        }

        @Test
        fun `collapses whitespace and drops trailing punctuation`() {
            MusicBrainzMatcher.fold("  Die  Ärzte! ") shouldBe "die arzte"
            MusicBrainzMatcher.fold("Panic! At the Disco") shouldBe "panic! at the disco"
        }

        @Test
        fun `keeps a trailing conjunction a word, however the name is padded`() {
            MusicBrainzMatcher.fold("Ich und") shouldBe "ich und"
            MusicBrainzMatcher.fold("  Ich und \t ") shouldBe "ich und"
        }
    }

    @Nested
    inner class Head {
        @Test
        fun `the part before a spaced dash or a colon is the head`() {
            MusicBrainzMatcher.headOf("Andy Strauß - Dosenpfandbetrug") shouldBe "Andy Strauß"
            MusicBrainzMatcher.headOf("Blvsh – Live") shouldBe "Blvsh"
            MusicBrainzMatcher.headOf("Dionys: Hardtechno x Trance") shouldBe "Dionys"
        }

        @Test
        fun `no separator, an empty side, or a digits-only head is no head`() {
            MusicBrainzMatcher.headOf("Kein Bock auf Nazis").shouldBeNull()
            MusicBrainzMatcher.headOf("Cut:na").shouldBeNull()
            MusicBrainzMatcher.headOf("2 - Set").shouldBeNull()
            MusicBrainzMatcher.headOf("- Set").shouldBeNull()
        }
    }
}
