package de.norm.events.festival

import de.norm.events.common.URL_MAX_LENGTH
import io.swagger.v3.oas.annotations.media.Schema
import jakarta.validation.constraints.NotBlank
import jakarta.validation.constraints.NotNull
import jakarta.validation.constraints.Pattern
import jakarta.validation.constraints.Size
import java.time.LocalDate

/**
 * Request body for creating or replacing a festival. The slug is derived from [name] on the
 * server, so it is not part of the request.
 */
@Schema(description = "Request body for creating or replacing a festival")
data class FestivalRequest(
    @field:NotBlank(message = "Festival name must not be blank")
    @field:Size(max = 255, message = "Festival name must not exceed 255 characters")
    @Schema(description = "Display name of the festival", example = "Fête de la Musique", requiredMode = Schema.RequiredMode.REQUIRED)
    val name: String,
    @field:NotBlank(message = "URL must not be blank")
    @field:Size(max = URL_MAX_LENGTH, message = "URL must not exceed 2048 characters")
    @field:Pattern(regexp = "https?://\\S+", message = "URL must be an http:// or https:// address")
    @Schema(
        description = "The festival's own programme page",
        example = "https://www.fetedelamusique.de/",
        requiredMode = Schema.RequiredMode.REQUIRED
    )
    val url: String,
    @field:NotNull(message = "First day must be set")
    @Schema(description = "First day of the festival, Berlin date", example = "2027-06-21", requiredMode = Schema.RequiredMode.REQUIRED)
    val firstDay: LocalDate?,
    @field:NotNull(message = "Last day must be set")
    @Schema(
        description = "Last day of the festival, Berlin date. Equal to `firstDay` for a one-day festival.",
        example = "2027-06-21",
        requiredMode = Schema.RequiredMode.REQUIRED
    )
    val lastDay: LocalDate?,
    @field:NotBlank(message = "German notice must not be blank")
    @field:Size(max = 500, message = "German notice must not exceed 500 characters")
    @Schema(
        description = "One or two sentences for the home page, in German",
        example = "Am längsten Tag des Jahres spielt Musik an hunderten Orten der Stadt, draußen und kostenlos.",
        requiredMode = Schema.RequiredMode.REQUIRED
    )
    val noticeDe: String,
    @field:NotBlank(message = "English notice must not be blank")
    @field:Size(max = 500, message = "English notice must not exceed 500 characters")
    @Schema(
        description = "One or two sentences for the home page, in English",
        example = "On the longest day of the year, music plays at hundreds of places across the city, outdoors and free.",
        requiredMode = Schema.RequiredMode.REQUIRED
    )
    val noticeEn: String,
    @Schema(
        description =
            "Whole words of an event title that link the event to this festival when its days meet the festival's, " +
                "case ignored. Letters, digits, spaces, `&`, `'` and `-`. Absent or empty links nothing.",
        example = "[\"CTM\"]"
    )
    val matchTerms: List<String>? = null
) {
    /** Copies every field onto [base] under [slug]: the one mapping `create` and `update` share. */
    fun applyTo(
        base: FestivalEntity?,
        slug: String
    ): FestivalEntity {
        val first = requireNotNull(firstDay) { "firstDay is validated as set" }
        val last = requireNotNull(lastDay) { "lastDay is validated as set" }
        if (last < first) throw InvalidFestivalDaysException(first, last)
        val terms = validMatchTerms()
        return FestivalEntity(
            id = base?.id,
            slug = slug,
            name = name.trim(),
            url = url.trim(),
            firstDay = first,
            lastDay = last,
            noticeDe = noticeDe.trim(),
            noticeEn = noticeEn.trim(),
            matchTerms = terms,
            createdAt = base?.createdAt,
            updatedAt = base?.updatedAt
        )
    }

    /** The terms trimmed, without blanks or a repeat in another case, or a 400 for one the linker cannot use. */
    private fun validMatchTerms(): List<String> {
        val terms =
            matchTerms
                .orEmpty()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinctBy { it.lowercase() }
        if (terms.size > MAX_MATCH_TERMS) throw InvalidFestivalMatchTermException("At most $MAX_MATCH_TERMS match terms, not ${terms.size}")
        val bad = terms.firstOrNull { !MATCH_TERM.matches(it) }
        if (bad != null) {
            throw InvalidFestivalMatchTermException(
                "Match term '$bad' may hold only letters, digits, spaces, &, ' and -, at most $MAX_MATCH_TERM_LENGTH characters"
            )
        }
        return terms
    }

    private companion object {
        const val MAX_MATCH_TERMS = 10
        const val MAX_MATCH_TERM_LENGTH = 50

        // No character a Postgres regex treats as special: FestivalLinker puts a term into its pattern unescaped.
        val MATCH_TERM = Regex("""[\p{L}\p{N}][\p{L}\p{N} &'-]{0,${MAX_MATCH_TERM_LENGTH - 1}}""")
    }
}
