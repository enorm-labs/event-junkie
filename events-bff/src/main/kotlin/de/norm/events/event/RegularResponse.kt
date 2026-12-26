package de.norm.events.event

import io.swagger.v3.oas.annotations.media.Schema

/**
 * One act a promoter keeps booking, or one promoter an act keeps playing for (#7373). A name and a link only: the
 * page lists them as text, so it carries no image.
 */
@Schema(description = "An act or promoter that shares nights with the one asked about")
data class RegularResponse(
    @Schema(description = "Slug of the act or promoter, for its page", example = "sam-prekop")
    val slug: String,
    @Schema(description = "Display name of the act or promoter", example = "Sam Prekop")
    val name: String,
    @Schema(
        description = "Calendar months in which the two shared a night, past and upcoming, cancelled nights left out. At least 2.",
        example = "4"
    )
    val monthCount: Int
)
