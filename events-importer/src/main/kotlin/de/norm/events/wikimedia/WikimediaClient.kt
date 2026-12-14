package de.norm.events.wikimedia

import de.norm.events.common.PolitePace
import io.github.oshai.kotlinlogging.KotlinLogging
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.http.HttpStatus
import org.springframework.stereotype.Component
import org.springframework.web.reactive.function.client.WebClient
import org.springframework.web.reactive.function.client.WebClientException
import org.springframework.web.reactive.function.client.awaitBody
import org.springframework.web.reactive.function.client.awaitExchangeOrNull
import org.springframework.web.util.UriComponentsBuilder
import tools.jackson.databind.JsonNode
import java.io.IOException
import java.net.URI
import kotlin.time.Duration.Companion.milliseconds

/** Wikidata or Commons did not answer, or answered an error. A counter and a retry on the next sweep. */
class WikimediaUnavailableException(
    message: String,
    cause: Throwable? = null
) : RuntimeException(message, cause)

/** The item id at the end of a Wikidata link: `https://www.wikidata.org/wiki/Q76152` gives `Q76152`. */
fun wikidataIdOf(url: String): String? = WIKIDATA_ID.find(url)?.groupValues?.get(1)

private val WIKIDATA_ID = Regex("""/(Q\d+)/?$""")

/**
 * The picture behind a Wikidata item: its `P18` claim, then that file's `imageinfo` on Commons. And
 * the item's Wikipedia leads: its `dewiki` / `enwiki` sitelinks, then each article's REST summary.
 * And its `P106` occupations, which decide whether the act is a comedian (ADR-039), and its `P136` genres (ADR-060).
 *
 * Two hosts, one pace: `wbgetclaims` on Wikidata names the file, `imageinfo` on Commons renders a
 * thumbnail at [WikimediaProperties.thumbWidth] and states the licence and the author. Both are
 * MediaWiki API reads with no key. A missing item, a missing claim and a missing file are all
 * "no picture", never an error: most acts have no `P18`, and the row is complete without one.
 */
@Component
@Suppress("TooManyFunctions") // One public read per Wikimedia fact, each over the same paced GET.
class WikimediaClient(
    @Qualifier(WIKIMEDIA_WEB_CLIENT) private val webClient: WebClient,
    private val properties: WikimediaProperties
) {
    private val logger = KotlinLogging.logger {}
    private val pace = PolitePace(properties.politeDelayMillis.milliseconds)

    /** The largest file the image fetcher reads; a caller refuses a larger original before storing it. */
    val maxBytes: Long get() = properties.maxBytes

    /** The `P18` picture of [wikidataId] (`Q3374548`) as Commons states it, or null when there is none or the read is off. */
    suspend fun imageFor(wikidataId: String): CommonsImage? = if (properties.enabled) fileOf(wikidataId)?.let { file -> imageInfo(file) } else null

    /**
     * The lead of each article in [languages] (`de`, `en`) that [wikidataId] links, in that order.
     * Empty when it links none or the read is off; an article that is not a standard page is left out.
     */
    suspend fun extractsFor(
        wikidataId: String,
        languages: List<String>
    ): List<WikipediaExtract> {
        if (!properties.enabled) return emptyList()
        val titles = sitelinksOf(wikidataId, languages)
        return languages.filter { it in titles }.mapNotNull { language -> summaryOf(language, titles.getValue(language)) }
    }

    /**
     * The `P106` occupation items of [wikidataId] (`Q76152` → `Q15214752`, …), empty when it has none
     * or Wikidata does not know the item; null when the read is off, so a caller stores nothing.
     */
    suspend fun occupationsOf(wikidataId: String): Set<String>? =
        if (properties.enabled) {
            claimsOf(wikidataId, P106)
                .mapNotNull { claim ->
                    claim
                        .path("mainsnak")
                        .path("datavalue")
                        .path("value")
                        .path("id")
                        .textOrNull()
                }.toSet()
        } else {
            null
        }

    /**
     * The `P136` genre items of [wikidataId] in statement order (`Q69263` → `Q959583`, `Q9759`), less a deprecated one;
     * empty when it has none or Wikidata does not know the item; null when the read is off, so a caller stores nothing.
     */
    suspend fun genresOf(wikidataId: String): List<String>? =
        if (properties.enabled) {
            claimsOf(wikidataId, P136)
                .filter { it.path("rank").asString("") != "deprecated" }
                .mapNotNull { claim ->
                    claim
                        .path("mainsnak")
                        .path("datavalue")
                        .path("value")
                        .path("id")
                        .textOrNull()
                }.distinct()
        } else {
            null
        }

    /**
     * The people Wikidata finds for [name] who hold one of [occupations] (ADR-063): a full-text search
     * narrowed to `P31` human and those `P106` items, then the labels and claims of each hit, so the
     * caller can check that a label, not an alias, is the name. Empty when nothing is found; null when
     * the read is off. What leaves the stack is the name.
     */
    suspend fun peopleNamed(
        name: String,
        occupations: Set<String>
    ): List<WikidataPerson>? {
        if (!properties.enabled) return null
        val phrase = name.replace("\"", "").trim()
        val filter = occupations.joinToString("|") { "$P106=$it" }
        val search =
            UriComponentsBuilder
                .fromUriString(properties.wikidataBaseUrl)
                .queryParam("action", "query")
                .queryParam("list", "search")
                .queryParam("srsearch", "{query}")
                .queryParam("srnamespace", 0)
                .queryParam("srlimit", SEARCH_LIMIT)
                .queryParam("srprop", "")
                .queryParam("format", "json")
                .encode()
                .buildAndExpand("\"$phrase\" haswbstatement:P31=${WikidataPerson.HUMAN} haswbstatement:$filter")
                .toUri()
        val ids =
            get(search, "Wikidata search for '$phrase'")
                .path("query")
                .path("search")
                .mapNotNull { it.path("title").textOrNull() }
        if (ids.isEmpty()) return emptyList()
        val entities =
            UriComponentsBuilder
                .fromUriString(properties.wikidataBaseUrl)
                .queryParam("action", "wbgetentities")
                .queryParam("ids", "{ids}")
                .queryParam("props", "labels|claims")
                .queryParam("format", "json")
                .encode()
                .buildAndExpand(ids.joinToString("|"))
                .toUri()
        val found = get(entities, "Wikidata ${ids.joinToString(",")}").path("entities")
        return ids.mapNotNull { id -> found.path(id).takeUnless { it.isMissingNode || it.has("missing") }?.let { WikidataPerson.fromEntity(id, it) } }
    }

    private suspend fun sitelinksOf(
        wikidataId: String,
        languages: List<String>
    ): Map<String, String> {
        val uri =
            UriComponentsBuilder
                .fromUriString(properties.wikidataBaseUrl)
                .queryParam("action", "wbgetentities")
                .queryParam("ids", wikidataId)
                .queryParam("props", "sitelinks")
                .queryParam("sitefilter", "{sites}")
                .queryParam("format", "json")
                .encode()
                .buildAndExpand(languages.joinToString("|") { "${it}wiki" })
                .toUri()
        val body = get(uri, "Wikidata $wikidataId")
        if (body.has("error")) {
            logger.info { "Wikidata answered '${body.path("error").path("code").asString("")}' for $wikidataId" }
            return emptyMap()
        }
        val sitelinks = body.path("entities").path(wikidataId).path("sitelinks")
        return languages
            .mapNotNull { language ->
                sitelinks
                    .path("${language}wiki")
                    .path("title")
                    .textOrNull()
                    ?.let { language to it }
            }.toMap()
    }

    private suspend fun summaryOf(
        language: String,
        title: String
    ): WikipediaExtract? {
        val uri =
            UriComponentsBuilder
                .fromUriString(properties.wikipediaBaseUrl.replace("{lang}", language))
                .path("/api/rest_v1/page/summary/{title}")
                .encode()
                .buildAndExpand(title.replace(' ', '_'))
                .toUri()
        val summary = get(uri, "Wikipedia $language:$title", missingIsNull = true)
        val extract = summary?.let { WikipediaExtract.fromSummary(language, it) }
        if (summary != null && extract == null) logger.info { "Wikipedia $language:$title is a '${summary.path("type").asString("")}' page; no extract" }
        return extract
    }

    private suspend fun fileOf(wikidataId: String): String? =
        claimsOf(wikidataId, P18)
            .firstOrNull()
            ?.path("mainsnak")
            ?.path("datavalue")
            ?.path("value")
            ?.asString(null)
            ?.takeIf { it.isNotBlank() }

    /** The [property] claims of [wikidataId]; an empty node when Wikidata does not know the item. */
    private suspend fun claimsOf(
        wikidataId: String,
        property: String
    ): JsonNode {
        val uri =
            UriComponentsBuilder
                .fromUriString(properties.wikidataBaseUrl)
                .queryParam("action", "wbgetclaims")
                .queryParam("entity", wikidataId)
                .queryParam("property", property)
                .queryParam("format", "json")
                .build()
                .toUri()
        val body = get(uri, "Wikidata $wikidataId")
        // MediaWiki answers an unknown entity with 200 and an `error` object rather than a status.
        if (body.has("error")) logger.info { "Wikidata answered '${body.path("error").path("code").asString("")}' for $wikidataId" }
        return body.path("claims").path(property)
    }

    private suspend fun imageInfo(file: String): CommonsImage? {
        val uri =
            UriComponentsBuilder
                .fromUriString(properties.commonsBaseUrl)
                .queryParam("action", "query")
                .queryParam("titles", "{title}")
                .queryParam("prop", "imageinfo")
                .queryParam("iiprop", "url|extmetadata|size|mime")
                .queryParam("iiurlwidth", properties.thumbWidth)
                .queryParam("format", "json")
                .encode()
                .buildAndExpand("File:$file")
                .toUri()
        val page = get(uri, "Commons File:$file").path("query").path("pages").firstOrNull()
        if (page == null || page.has("missing")) {
            logger.info { "Commons has no file '$file'" }
            return null
        }
        val info = page.path("imageinfo").firstOrNull()
        val thumb = info?.path("thumburl")?.asString("")?.takeIf { it.isNotBlank() }
        return if (info != null && thumb != null) commonsImage(info, withoutQuery(thumb)) else null
    }

    private fun commonsImage(
        info: JsonNode,
        thumb: String
    ): CommonsImage {
        val meta = info.path("extmetadata")
        return CommonsImage(
            thumbUrl = thumb,
            licenceShortName = meta.path("LicenseShortName").path("value").textOrNull(),
            artistHtml = meta.path("Artist").path("value").textOrNull(),
            descriptionUrl = info.path("descriptionurl").textOrNull(),
            size = info.path("size").asLong(0),
            mime = info.path("mime").textOrNull(),
            servedOriginal = thumb == withoutQuery(info.path("url").asString(""))
        )
    }

    private suspend fun get(
        uri: URI,
        subject: String
    ): JsonNode = checkNotNull(get(uri, subject, missingIsNull = false))

    /** The body, or null for a 404 when [missingIsNull]: a sitelink can outlive its article by a few minutes. */
    private suspend fun get(
        uri: URI,
        subject: String,
        missingIsNull: Boolean
    ): JsonNode? =
        try {
            pace.next {
                webClient.get().uri(uri).awaitExchangeOrNull { response ->
                    val status = response.statusCode()
                    when {
                        missingIsNull && status.isSameCodeAs(HttpStatus.NOT_FOUND) -> null
                        status.isError -> throw WikimediaUnavailableException("$subject answered ${status.value()}")
                        else -> response.awaitBody<JsonNode>()
                    }
                }
            }
        } catch (e: IOException) {
            throw WikimediaUnavailableException("$subject did not answer", e)
        } catch (e: WebClientException) {
            throw WikimediaUnavailableException("$subject request failed", e)
        }

    private fun JsonNode.textOrNull(): String? = asString(null)?.takeIf { it.isNotBlank() }

    private companion object {
        private const val P18 = "P18"
        private const val P106 = "P106"
        private const val P136 = "P136"

        /** More hits than this for one exact name is a crowd; the decision needs only whether one or several match. */
        private const val SEARCH_LIMIT = 10

        /** Commons appends `utm_` parameters to a thumbnail URL; the column holds the image, not the campaign. */
        fun withoutQuery(url: String): String = url.substringBefore('?')
    }
}
