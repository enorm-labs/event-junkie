package de.norm.events.musicbrainz

import de.norm.events.artist.MusicBrainzMatch
import de.norm.events.common.withoutMarks
import java.text.Normalizer

/**
 * The verdict the match rule reaches for one stored name: the state, the MBID when it is EXACT, and
 * whether only the `country = DE` tie-break of rule 2 made it EXACT.
 */
data class MusicBrainzVerdict(
    val match: MusicBrainzMatch,
    val musicbrainzId: String? = null,
    val byTieBreak: Boolean = false
) {
    companion object {
        val NONE = MusicBrainzVerdict(MusicBrainzMatch.NONE)
        val AMBIGUOUS = MusicBrainzVerdict(MusicBrainzMatch.AMBIGUOUS)
    }
}

/** How a candidate's names compare with a stored name, after [MusicBrainzMatcher.fold]. */
enum class CandidateNameMatch {
    /** The primary name is equal: the candidate counts for an EXACT verdict. */
    NAME,

    /** Only the sort name or an alias is equal, which alone is AMBIGUOUS. */
    OTHER_NAME,

    /** No name is equal. The search returned it for a similar name. */
    NONE
}

/**
 * The match rule of ADR-031, exactly as `scripts/musicbrainz-match.py` measured it — pure, so
 * every case the spike found is a unit test with the candidates it saw.
 *
 * 1. A candidate counts only when its folded primary [MusicBrainzCandidate.name] equals the folded
 *    query. Alias or sort-name equality alone is AMBIGUOUS. The search score is never read.
 * 2. One counting candidate is EXACT. Several narrow to `country = DE`; exactly one left is EXACT.
 *    Anything else is AMBIGUOUS.
 * 3. No candidate at all is NONE — which is what a title stored as an act looks like.
 * 4. A candidate a person rejected for this row (V271) never counts. A name only rejected candidates
 *    carry is AMBIGUOUS, not NONE, so the Discogs sweep does not match the same namesake there.
 */
object MusicBrainzMatcher {
    private const val GERMANY = "DE"

    // Runs on collapsed, trimmed text, so a name's last word is never a conjunction however it is padded.
    // The lookahead leaves the space after a conjunction for the next one: "a und and b" is "a & & b".
    private val CONJUNCTIONS = Regex(" (?:and|und|&)(?= )")
    private val WHITESPACE = Regex("\\s+")
    private val DASHES = Regex("[\u2010-\u2014\u2212]")
    private val APOSTROPHES = Regex("[\u2018\u2019\u02BC]")
    private val HEAD_SEPARATOR = Regex("\\s+[-–—]\\s+|:\\s+")
    private val DIGITS_ONLY = Regex("\\d+")

    /**
     * The comparison form of a name: NFKD without accents, lowercased with `ß` as `ss` and a final
     * `ς` as `σ` (as the script's `casefold` reads them), `&`/`and`/`und` as one word, whitespace
     * collapsed, and trailing punctuation dropped. `Motörhead` and `Motorhead` fold alike; `Weißglut` and `WEISSGLUT` do, and so do
     * `Simon & Garfunkel` and `Simon and Garfunkel`. The typographic dashes and apostrophes MusicBrainz writes read as `-` and `'`,
     * which NFKD leaves alone: `blink-182` is `blink‐182` (#7419).
     */
    fun fold(name: String): String =
        name
            .replace(DASHES, "-")
            .replace(APOSTROPHES, "'")
            .withoutMarks(Normalizer.Form.NFKD)
            .lowercase()
            .replace("ß", "ss")
            .replace('ς', 'σ')
            .replace(WHITESPACE, " ")
            .trim(' ')
            .replace(CONJUNCTIONS, " &")
            .trim(' ', '.', ',', '!')

    fun decide(
        name: String,
        candidates: List<MusicBrainzCandidate>,
        rejected: Set<String> = emptySet()
    ): MusicBrainzVerdict {
        val wanted = fold(name)
        val (rejectedByName, byName) = candidates.filter { fold(it.name) == wanted }.partition { it.id in rejected }
        if (byName.isEmpty()) {
            if (rejectedByName.isNotEmpty()) return MusicBrainzVerdict.AMBIGUOUS
            val byOtherName = candidates.any { candidate -> candidate.otherNames().any { fold(it) == wanted } }
            return if (byOtherName) MusicBrainzVerdict.AMBIGUOUS else MusicBrainzVerdict.NONE
        }
        val only = byName.singleOrNull()
        val german = byName.singleOrNull { it.country == GERMANY }
        return when {
            only != null -> MusicBrainzVerdict(MusicBrainzMatch.EXACT, only.id)
            german != null -> MusicBrainzVerdict(MusicBrainzMatch.EXACT, german.id, byTieBreak = true)
            else -> MusicBrainzVerdict.AMBIGUOUS
        }
    }

    /**
     * The verdict for the one artist a link led to, not the name search (#7420). EXACT when one of its names, primary,
     * sort name or alias, folds to [name]: the link and the name agree. AMBIGUOUS when none does, so a person decides,
     * because the link may come from a wrong Discogs match (#2054).
     */
    fun decideByLink(
        name: String,
        candidate: MusicBrainzCandidate
    ): MusicBrainzVerdict =
        if (nameMatch(name, candidate) == CandidateNameMatch.NONE) {
            MusicBrainzVerdict.AMBIGUOUS
        } else {
            MusicBrainzVerdict(MusicBrainzMatch.EXACT, candidate.id)
        }

    /** Which of [candidate]'s names folds to the same form as [name]: what makes it count for rule 1, or only for AMBIGUOUS. */
    fun nameMatch(
        name: String,
        candidate: MusicBrainzCandidate
    ): CandidateNameMatch {
        val wanted = fold(name)
        return when {
            fold(candidate.name) == wanted -> CandidateNameMatch.NAME
            candidate.otherNames().any { fold(it) == wanted } -> CandidateNameMatch.OTHER_NAME
            else -> CandidateNameMatch.NONE
        }
    }

    /**
     * The part before the first ` - ` or `: `, when a name looks like `Act - Tour name` or
     * `Festival: Line-up`. Null when there is no such split, or when the head is digits only —
     * `2 - Set` names no act. Reported by the sweep, never stored (#1145 owns the queue).
     */
    fun headOf(name: String): String? {
        val parts = name.split(HEAD_SEPARATOR, limit = 2)
        if (parts.size != 2) return null
        val head = parts[0].trim()
        return head.takeIf { it.isNotEmpty() && parts[1].isNotBlank() && !DIGITS_ONLY.matches(it) }
    }

    private fun MusicBrainzCandidate.otherNames(): Sequence<String> =
        sequence {
            sortName?.let { yield(it) }
            aliases.forEach { yield(it.name) }
        }
}
