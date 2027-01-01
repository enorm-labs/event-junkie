package de.norm.events.enrichment

import de.norm.events.artist.ArtistEntity
import de.norm.events.artist.ArtistType
import de.norm.events.artist.LeadOrigin
import de.norm.events.common.ArtistLinkKind
import de.norm.events.musicbrainz.MusicBrainzArtist
import de.norm.events.musicbrainz.MusicBrainzUrlRelation
import de.norm.events.wikimedia.CommonsCredit
import de.norm.events.wikimedia.CommonsImage
import de.norm.events.wikimedia.CommonsLicences
import de.norm.events.wikimedia.WikipediaExtract
import java.net.URI

/**
 * What an EXACT artist row is filled with from its MusicBrainz entity and its Commons picture
 * (ADR-031, step C), as the columns to write. Pure: the sweep reads, this decides, the store writes.
 *
 * **A column that holds a value is never touched**, #1319's rule for promoter websites: a person's
 * edit and a venue's own link both outrank a database. The name is the one exception, and only its
 * letter case: de-shouting cannot tell `NVST` from a shouted word, and the act's own spelling can
 * (ADR-031, amended by #2317). A name an operator pinned is kept (ADR-042, #2636). The first relationship of each kind wins in
 * MusicBrainz's order, an ended one is skipped, and Resident Advisor has no relationship type of its
 * own, so it is read by host from `other databases` as Facebook and Instagram are from
 * `social network`. `founded` and `foundedIn` are written for an ensemble only; for a person the
 * same MusicBrainz fields are a birth date and a birthplace, and V040's CHECK refuses them. The
 * Wikipedia lead is an ensemble's only, for the same reason, under [WikipediaLead]'s rules.
 */
object ArtistEnrichment {
    /**
     * The columns to write, the fields they fill for the counter, why a picture or a description was
     * not written, and MusicBrainz's spelling of a pinned name that was kept instead.
     */
    data class Filled(
        val columns: Map<String, String>,
        val fields: List<String>,
        val imageRefusal: String?,
        val descriptionRefusals: List<String> = emptyList(),
        val pinnedNameKept: String? = null
    ) {
        val isEmpty: Boolean get() = columns.isEmpty()

        /** This without the links of [kinds], which an operator removed (#5564). */
        fun withoutLinks(kinds: Set<ArtistLinkKind>): Filled =
            copy(columns = columns - kinds.map { it.column }.toSet(), fields = fields - kinds.map { it.key }.toSet())
    }

    /** The Wikidata item behind the entity, `Q3374548`, when it links one; the key the picture is read under. */
    fun wikidataIdOf(entity: MusicBrainzArtist): String? =
        entity.relations
            .firstOrNull { it.isLive && it.type == "wikidata" }
            ?.url
            ?.resource
            ?.substringAfterLast('/')
            ?.takeIf { WIKIDATA_ID.matches(it) }

    /** Whether the row may take a Wikipedia extract: an ensemble with no description whose entity links a Wikidata item. */
    fun wantsDescription(
        artist: ArtistEntity,
        entity: MusicBrainzArtist
    ): Boolean = artist.description == null && typeOf(artist, entity)?.isEnsemble == true && wikidataIdOf(entity) != null

    /**
     * Whether the row may take the other wiki's lead beside its own (#1849): an ensemble whose
     * description is a Wikipedia lead, with no alt yet or only a machine translation (#1861). The
     * other wiki's own article replaces a translation. A venue's or a person's text takes none.
     */
    fun wantsDescriptionAlt(
        artist: ArtistEntity,
        entity: MusicBrainzArtist
    ): Boolean =
        artist.descriptionAttribution != null &&
            artist.descriptionLanguage != null &&
            (artist.descriptionAlt == null || artist.descriptionAltOrigin == LeadOrigin.MACHINE) &&
            typeOf(artist, entity)?.isEnsemble == true &&
            wikidataIdOf(entity) != null

    fun fill(
        artist: ArtistEntity,
        entity: MusicBrainzArtist,
        image: CommonsImage?,
        maxBytes: Long,
        extracts: List<WikipediaExtract> = emptyList()
    ): Filled {
        val columns = linkedMapOf<String, String>()
        val fields = mutableListOf<String>()

        fun fill(
            field: String,
            column: String,
            current: String?,
            value: String?
        ) {
            if (current == null && value != null) {
                columns[column] = value
                fields += field
            }
        }

        // The name always holds a value, so the letter-case rule stands in for the empty-column test, and a pinned name counts as filled.
        val letterCase = letterCaseOf(artist.name, entity.name)
        fill("name", "name", artist.name.takeIf { artist.namePinned }, letterCase)
        val links = linksOf(entity)
        fill("website", "website_url", artist.websiteUrl, links[Link.WEBSITE])
        fill("facebook", "facebook_url", artist.facebookUrl, links[Link.FACEBOOK])
        fill("instagram", "instagram_url", artist.instagramUrl, links[Link.INSTAGRAM])
        fill("youtube", "youtube_url", artist.youtubeUrl, links[Link.YOUTUBE])
        fill("bandcamp", "bandcamp_url", artist.bandcampUrl, links[Link.BANDCAMP])
        fill("soundcloud", "soundcloud_url", artist.soundcloudUrl, links[Link.SOUNDCLOUD])
        fill("discogs", "discogs_url", artist.discogsUrl, links[Link.DISCOGS])
        fill("wikidata", "wikidata_url", artist.wikidataUrl, links[Link.WIKIDATA])
        fill("resident_advisor", "resident_advisor_url", artist.residentAdvisorUrl, links[Link.RESIDENT_ADVISOR])
        fill("spotify", "spotify_url", artist.spotifyUrl, links[Link.SPOTIFY])
        fill("deezer", "deezer_url", artist.deezerUrl, links[Link.DEEZER])

        val type = ArtistType.fromMusicBrainz(entity.type)
        fill("type", "artist_type", artist.artistType, type?.name)
        fill("country", "country", artist.country, entity.country?.takeIf { it.isNotBlank() })
        if (typeOf(artist, entity)?.isEnsemble == true) {
            fill("founded", "founded", artist.founded, entity.lifeSpan?.begin?.takeIf { it.isNotBlank() })
            fill("founded_in", "founded_in", artist.foundedIn, entity.beginArea?.name?.takeIf { it.isNotBlank() })
        }

        var refusal: String? = null
        if (artist.imageUrl == null && image != null) {
            refusal = refuse(image, maxBytes)
            if (refusal == null) {
                columns["image_url"] = image.thumbUrl
                columns["image_attribution"] = "${CommonsCredit.plain(image.artistHtml)}, via Wikimedia Commons"
                columns["image_licence_id"] = checkNotNull(CommonsLicences.spdxOf(image.licenceShortName))
                columns["image_source_url"] = checkNotNull(image.descriptionUrl)
                fields += "image"
            }
        }
        val choice =
            when {
                extracts.isEmpty() -> null
                wantsDescription(artist, entity) -> WikipediaLead.choose(extracts)
                wantsDescriptionAlt(artist, entity) -> WikipediaLead.choose(extracts, artist.descriptionLanguage)
                else -> null
            }
        choice?.primary?.let { lead(columns, fields, "description", it) }
        choice?.alt?.let { lead(columns, fields, "description_alt", it) }
        return Filled(columns, fields, refusal, choice?.refusals.orEmpty(), letterCase.takeIf { artist.namePinned })
    }

    /** A lead and its credit under [prefix], `description` or `description_alt`. */
    private fun lead(
        columns: MutableMap<String, String>,
        fields: MutableList<String>,
        prefix: String,
        extract: WikipediaExtract
    ) {
        columns[prefix] = extract.text
        columns["${prefix}_language"] = extract.language
        columns["${prefix}_attribution"] = WikipediaLead.ATTRIBUTION
        columns["${prefix}_licence_id"] = WikipediaLead.LICENCE_ID
        columns["${prefix}_source_url"] = extract.pageUrl
        if (prefix == "description_alt") columns["description_alt_origin"] = LeadOrigin.WIKIPEDIA
        fields += prefix
    }

    private fun typeOf(
        artist: ArtistEntity,
        entity: MusicBrainzArtist
    ): ArtistType? = artist.artistType?.let { ArtistType.valueOf(it) } ?: ArtistType.fromMusicBrainz(entity.type)

    /**
     * Why a Commons file may not be stored, or null when it may. All four credit columns or none
     * (V020), so a licence the map does not know or an author Commons could not name refuses the
     * whole picture rather than storing one without its credit.
     */
    private fun refuse(
        image: CommonsImage,
        maxBytes: Long
    ): String? =
        when {
            CommonsLicences.spdxOf(image.licenceShortName) == null -> "licence"
            !CommonsCredit.namesAnAuthor(CommonsCredit.plain(image.artistHtml)) -> "author"
            image.descriptionUrl.isNullOrBlank() -> "source"
            image.mime?.startsWith("image/") != true -> "mime"
            image.servedOriginal && image.size > maxBytes -> "size"
            else -> null
        }

    private fun linksOf(entity: MusicBrainzArtist): Map<Link, String> {
        val links = mutableMapOf<Link, String>()
        entity.relations.filter { it.isLive }.forEach { relation ->
            val link = linkOf(relation) ?: return@forEach
            links.putIfAbsent(link, relation.url.resource)
        }
        return links
    }

    /** The column a relationship fills: by its type where the type is the site, by host where the type is a family. */
    private fun linkOf(relation: MusicBrainzUrlRelation): Link? =
        BY_TYPE[relation.type] ?: BY_HOST[relation.type]?.let { hosts ->
            val host = hostOf(relation.url.resource)
            hosts.entries.firstOrNull { (domain, _) -> host.isOn(domain) }?.value
        }

    private fun hostOf(url: String): String =
        runCatching { URI(url).host }
            .getOrNull()
            .orEmpty()
            .lowercase()
            .removePrefix("www.")

    private fun String.isOn(domain: String): Boolean = this == domain || endsWith(".$domain")

    private val MusicBrainzUrlRelation.isLive: Boolean get() = !ended

    private val WIKIDATA_ID = Regex("Q\\d+")

    private val BY_TYPE =
        mapOf(
            "official homepage" to Link.WEBSITE,
            "youtube" to Link.YOUTUBE,
            "bandcamp" to Link.BANDCAMP,
            "soundcloud" to Link.SOUNDCLOUD,
            "discogs" to Link.DISCOGS,
            "wikidata" to Link.WIKIDATA
        )

    private val BY_HOST =
        mapOf(
            "social network" to mapOf("facebook.com" to Link.FACEBOOK, "instagram.com" to Link.INSTAGRAM),
            "other databases" to mapOf("ra.co" to Link.RESIDENT_ADVISOR, "residentadvisor.net" to Link.RESIDENT_ADVISOR),
            "free streaming" to mapOf("open.spotify.com" to Link.SPOTIFY, "deezer.com" to Link.DEEZER)
        )

    private enum class Link { WEBSITE, FACEBOOK, INSTAGRAM, YOUTUBE, BANDCAMP, SOUNDCLOUD, DISCOGS, WIKIDATA, RESIDENT_ADVISOR, SPOTIFY, DEEZER }
}

/**
 * MusicBrainz's spelling of [stored] when the two differ in letter case only (#2317): `Nvst` takes
 * `NVST`. Null when they are equal or differ in anything else, a diacritic or a space included.
 */
private fun letterCaseOf(
    stored: String,
    musicBrainz: String
): String? = musicBrainz.takeIf { it != stored && it.equals(stored, ignoreCase = true) }
