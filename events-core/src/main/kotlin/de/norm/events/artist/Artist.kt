package de.norm.events.artist

import java.time.Instant

/**
 * Represents a musical artist or band that performs at events.
 *
 * Artists are normalized separately so they can be linked to multiple events
 * and enriched with metadata (bio, social links, images) over time.
 */
data class Artist(
    /** Database primary key, `null` before persistence. */
    val id: Long? = null,
    /** Stage name or band name. */
    val name: String,
    /** URL-friendly identifier, derived from the name. Example: `"the-adicts"` */
    val slug: String,
    /** Biography or description text, often imported from venue pages. */
    val description: String? = null,
    /** Language of [description]: `de` or `en`, or null when unknown. */
    val descriptionLanguage: String? = null,
    /** Who to credit for [description] when it is licensed text, as `Wikipedia`. Null for a text a venue or a person wrote. */
    val descriptionAttribution: String? = null,
    /** SPDX identifier of the licence [description] is published under. Set exactly when [descriptionAttribution] is. */
    val descriptionLicenceId: String? = null,
    /** The page [description] was taken from, which the rendered credit links to. Set exactly when [descriptionAttribution] is. */
    val descriptionSourceUrl: String? = null,
    /**
     * The lead in the other language beside a Wikipedia [description]: the other wiki's own article, or a machine
     * translation of [description] where there is none (#1861). [descriptionAltOrigin] says which. Null beside any other text.
     */
    val descriptionAlt: String? = null,
    /** Language of [descriptionAlt]: `de` or `en`. Null exactly when [descriptionAlt] is. */
    val descriptionAltLanguage: String? = null,
    /** Who to credit for [descriptionAlt], as `Wikipedia`. Set exactly when [descriptionAlt] is. */
    val descriptionAltAttribution: String? = null,
    /** SPDX identifier of the licence [descriptionAlt] is published under. Set exactly when [descriptionAlt] is. */
    val descriptionAltLicenceId: String? = null,
    /** The article [descriptionAlt] was taken from, or translated from. Set exactly when [descriptionAlt] is. */
    val descriptionAltSourceUrl: String? = null,
    /** `WIKIPEDIA` for the other wiki's own article, `MACHINE` for a translation (#1861). Set exactly when [descriptionAlt] is. */
    val descriptionAltOrigin: String? = null,
    /** URL of the artist's photo or band logo. */
    val imageUrl: String? = null,
    /** Who to credit for [imageUrl], worded as the archive publishes it. Null exactly when [imageUrl] is. */
    val imageAttribution: String? = null,
    /** SPDX identifier of the licence [imageUrl] is published under. Example: `"CC-BY-SA-4.0"` */
    val imageLicenceId: String? = null,
    /** The image's description page, which the rendered credit links to. */
    val imageSourceUrl: String? = null,
    val websiteUrl: String? = null,
    val facebookUrl: String? = null,
    val instagramUrl: String? = null,
    val youtubeUrl: String? = null,
    /** URL of the artist's Bandcamp page. Filled from MusicBrainz on an [MusicBrainzMatch.EXACT] match (ADR-031, step C). */
    val bandcampUrl: String? = null,
    /** URL of the artist's SoundCloud profile. Filled as [bandcampUrl] is. */
    val soundcloudUrl: String? = null,
    /** URL of the artist's Discogs page. Filled as [bandcampUrl] is. */
    val discogsUrl: String? = null,
    /** URL of the artist's Wikidata item, the key the picture is found under. Filled as [bandcampUrl] is. */
    val wikidataUrl: String? = null,
    /** URL of the artist's Resident Advisor page. Filled as [bandcampUrl] is. */
    val residentAdvisorUrl: String? = null,
    /** URL of the artist's Spotify page. Filled as [bandcampUrl] is. */
    val spotifyUrl: String? = null,
    /** What kind of act this is, as MusicBrainz types it. Null until an EXACT match is read. */
    val artistType: ArtistType? = null,
    /** When the act formed, MusicBrainz's partial date (`1986`, `1986-09`, `1986-09-06`). Ensembles only, never a person's birth date. */
    val founded: String? = null,
    /** Where the act formed. Ensembles only, never a person's birthplace. */
    val foundedIn: String? = null,
    /** ISO 3166-1 code of the country the act is from. */
    val country: String? = null,
    /** The MusicBrainz artist id (MBID) this row resolved to. Set exactly when [musicbrainzMatch] is [MusicBrainzMatch.EXACT]. */
    val musicbrainzId: String? = null,
    /** What the MusicBrainz lookup decided about [name] (ADR-031). */
    val musicbrainzMatch: MusicBrainzMatch = MusicBrainzMatch.UNCHECKED,
    /** When [musicbrainzMatch] was reached. A row modified after this is looked up again. */
    val musicbrainzCheckedAt: Instant? = null,
    /** When the enrichment last read the MusicBrainz entity. A row matched again after this is read again. */
    val musicbrainzEnrichedAt: Instant? = null,
    /** The Discogs artist id this row resolved to. Set exactly when [discogsMatch] is [DiscogsMatch.EXACT]. */
    val discogsId: Long? = null,
    /** What the Discogs lookup decided about [name]. Asked only of a row MusicBrainz marks [MusicBrainzMatch.NONE] (#2026). */
    val discogsMatch: DiscogsMatch = DiscogsMatch.UNCHECKED,
    /** When [discogsMatch] was reached. A row modified after this is looked up again. */
    val discogsCheckedAt: Instant? = null,
    /** Whether an operator fixed [name] by hand. The MusicBrainz enrichment keeps a pinned name (ADR-042). */
    val namePinned: Boolean = false,
    /** Timestamp when this record was first created. Set by the database. */
    val createdAt: Instant? = null,
    /** Timestamp when this record was last modified. Set by the database. */
    val updatedAt: Instant? = null
) {
    fun requiredId(): Long = requireNotNull(id) { "Persisted artist must have an ID" }
}

/**
 * The verdict of a MusicBrainz lookup on an artist's stored name (ADR-031).
 *
 * The rule that produces it: a candidate counts only when its primary name equals the stored name
 * after folding; one such candidate is [EXACT], several narrow to `country = DE` and exactly one left
 * is [EXACT] too; anything else with a candidate is [AMBIGUOUS]. The search score is never read, and
 * the stored name is never rewritten from a verdict.
 */
enum class MusicBrainzMatch {
    /** One MusicBrainz artist carries this name; its MBID is stored. */
    EXACT,

    /** Several artists carry the name, or only an alias or sort name does. A queue for review, not a match. */
    AMBIGUOUS,

    /** No MusicBrainz artist carries the name. Often a title stored as an act. */
    NONE,

    /** The sweep has not looked yet, or the name changed since it did. */
    UNCHECKED
}

/**
 * The verdict of a Discogs lookup on the stored name of an artist MusicBrainz does not know (#2026).
 *
 * The rule is [MusicBrainzMatch]'s first one on what Discogs' search returns: a candidate counts only
 * when its folded title equals the folded name. Discogs' search carries no country and no aliases, so
 * there is no tie-break; a homonym suffix (`Hanzel (2)`) is stripped first so that every homonym counts,
 * and a suffixed candidate is never EXACT, because the suffix proves that others share the name.
 */
enum class DiscogsMatch {
    /** One Discogs artist carries this name; its id is stored and its page fills an empty `discogsUrl`. */
    EXACT,

    /** Several Discogs artists carry the name. Nothing is filled. */
    AMBIGUOUS,

    /** No Discogs artist carries the name. */
    NONE,

    /** Not looked up: MusicBrainz knows the name, the lookup has not run, or the name changed since it did. */
    UNCHECKED
}

/**
 * What kind of act an artist row is, as MusicBrainz types it (ADR-031, step C).
 *
 * [PERSON] is the one that matters legally: for a person MusicBrainz's `life-span.begin` and
 * `begin-area` are a birth date and a birthplace, which the privacy notice promises not to hold, so
 * [Artist.founded] and [Artist.foundedIn] are filled for the ensembles only. #335 needs the type to
 * model an orchestral house.
 */
enum class ArtistType {
    PERSON,
    GROUP,
    ORCHESTRA,
    CHOIR,
    OTHER;

    /** Whether [Artist.founded] and [Artist.foundedIn] may be stored for this type. */
    val isEnsemble: Boolean get() = this == GROUP || this == ORCHESTRA || this == CHOIR

    companion object {
        /** MusicBrainz's `type` string (`Person`, `Group`, `Orchestra`, `Choir`, `Character`, `Other`), or null when it has none. */
        fun fromMusicBrainz(type: String?): ArtistType? =
            when (type?.lowercase()) {
                null -> null
                "person" -> PERSON
                "group" -> GROUP
                "orchestra" -> ORCHESTRA
                "choir" -> CHOIR
                else -> OTHER
            }
    }
}
