package de.norm.events.artist

/**
 * Thrown when attempting to create or update an artist with a name that generates
 * a slug already used by another artist, [holder], or kept as its former slug ([isFormerSlug], #3289).
 * Slugs are derived deterministically from names via [de.norm.events.slug.SlugGenerator], so different
 * names can collide (e.g. "Motörhead" and "Motorhead" both produce "motorhead").
 * The message names `homonym=true`, the way out for a second act of the same name (#8000).
 */
class DuplicateArtistSlugException(
    name: String,
    slug: String,
    holder: ArtistEntity,
    isFormerSlug: Boolean
) : RuntimeException(
        if (isFormerSlug) {
            "Slug '$slug' (generated from name '$name') is the former slug of artist ${holder.id} '${holder.name}', which the import still bills under it. "
        } else {
            "An artist with slug '$slug' already exists (generated from name '$name'): artist ${holder.id} '${holder.name}'. "
        } + "If this is another act, send homonym=true to give it a slug of its own."
    )
