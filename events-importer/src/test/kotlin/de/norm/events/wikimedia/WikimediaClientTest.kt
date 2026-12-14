package de.norm.events.wikimedia

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContain
import io.kotest.matchers.collections.shouldContainExactly
import io.kotest.matchers.nulls.shouldBeNull
import io.kotest.matchers.shouldBe
import io.kotest.matchers.string.shouldContain
import io.kotest.matchers.string.shouldStartWith
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.support.DefaultListableBeanFactory
import org.springframework.boot.info.BuildProperties
import org.springframework.web.reactive.function.client.WebClient

/** The MediaWiki and Wikipedia REST reads against a local server, on captured responses. */
class WikimediaClientTest {
    private lateinit var server: MockWebServer

    @BeforeEach
    fun startServer() {
        server = MockWebServer()
        server.start()
    }

    @AfterEach
    fun stopServer() {
        server.close()
    }

    private fun client(): WikimediaClient {
        val properties =
            WikimediaProperties(
                wikidataBaseUrl = server.url("/wikidata/api.php").toString(),
                commonsBaseUrl = server.url("/commons/api.php").toString(),
                wikipediaBaseUrl = server.url("/").toString() + "{lang}wiki",
                politeDelayMillis = 0
            )
        val webClient =
            WikimediaHttpClientConfig().wikimediaWebClient(
                webClientBuilder = WebClient.builder(),
                properties = properties,
                buildProperties = DefaultListableBeanFactory().getBeanProvider(BuildProperties::class.java)
            )
        return WikimediaClient(webClient, properties)
    }

    private fun fixture(name: String) =
        javaClass.classLoader
            .getResourceAsStream("wikimedia/$name.json")!!
            .bufferedReader()
            .readText()

    private fun json(body: String) =
        MockResponse
            .Builder()
            .code(200)
            .addHeader("Content-Type", "application/json")
            .body(body)
            .build()

    @Test
    fun `asks Wikidata for the P18 claim, then Commons for that file, and reads what the credit needs`() =
        runTest {
            server.enqueue(json(fixture("wbgetclaims-Q3374548")))
            server.enqueue(json(fixture("imageinfo-hausswolff")))

            val image = client().imageFor("Q3374548")

            val wikidata = server.takeRequest()
            wikidata.target shouldBe "/wikidata/api.php?action=wbgetclaims&entity=Q3374548&property=P18&format=json"
            wikidata.headers["User-Agent"]!! shouldStartWith "event-junkie/dev"
            server.takeRequest().target shouldBe
                "/commons/api.php?action=query&titles=File%3AAnna%20von%20Hausswolff%2C%202022.jpg&prop=imageinfo" +
                "&iiprop=url%7Cextmetadata%7Csize%7Cmime&iiurlwidth=1600&format=json"

            image shouldBe
                CommonsImage(
                    // The `utm_` campaign Commons appends is dropped; the column holds the image.
                    thumbUrl = "https://upload.wikimedia.org/wikipedia/commons/d/de/Anna_von_Hausswolff%2C_2022.jpg",
                    licenceShortName = "CC BY 2.0",
                    artistHtml =
                        "<a rel=\"nofollow\" class=\"external text\" href=\"https://www.flickr.com/people/64654599@N00\">Paul Hudson</a>" +
                            " from United Kingdom",
                    descriptionUrl = "https://commons.wikimedia.org/wiki/File:Anna_von_Hausswolff,_2022.jpg",
                    size = 142_401,
                    mime = "image/jpeg",
                    // Commons served the original: the file is narrower than the width asked.
                    servedOriginal = true
                )
        }

    @Test
    fun `an item without a P18 is no picture, and Commons is not asked`() =
        runTest {
            server.enqueue(json(fixture("wbgetclaims-Q816535")))

            client().imageFor("Q816535").shouldBeNull()
            server.requestCount shouldBe 1
        }

    @Test
    fun `an unknown item answers 200 with an error object, which is no picture too`() =
        runTest {
            server.enqueue(json("""{"error":{"code":"no-such-entity","info":"Could not find an entity with the ID \"Q0\"."}}"""))

            client().imageFor("Q0").shouldBeNull()
            server.requestCount shouldBe 1
        }

    @Test
    fun `a file Commons no longer has is no picture`() =
        runTest {
            server.enqueue(json(fixture("wbgetclaims-Q3374548")))
            server.enqueue(json("""{"query":{"pages":{"-1":{"title":"File:Anna von Hausswolff, 2022.jpg","missing":""}}}}"""))

            client().imageFor("Q3374548").shouldBeNull()
        }

    @Test
    fun `an error status is unavailable, never a parsed body`() =
        runTest {
            server.enqueue(MockResponse.Builder().code(503).build())

            shouldThrow<WikimediaUnavailableException> { client().imageFor("Q3374548") }.message shouldContain "503"
        }

    @Test
    fun `reads the item's sitelinks, then each wiki's summary in order, and keeps the article URL for the credit`() =
        runTest {
            server.enqueue(json(fixture("wbgetentities-Q27897897")))
            server.enqueue(json(fixture("summary-de-giant-rooks")))
            server.enqueue(json(fixture("summary-en-giant-rooks")))

            val extracts = client().extractsFor("Q27897897", listOf("de", "en"))

            server.takeRequest().target shouldBe
                "/wikidata/api.php?action=wbgetentities&ids=Q27897897&props=sitelinks&sitefilter=dewiki%7Cenwiki&format=json"
            server.takeRequest().target shouldBe "/dewiki/api/rest_v1/page/summary/Giant_Rooks"
            server.takeRequest().target shouldBe "/enwiki/api/rest_v1/page/summary/Giant_Rooks"
            extracts shouldContainExactly
                listOf(
                    WikipediaExtract(
                        language = "de",
                        text = "Giant Rooks ist eine deutsche Indie-Pop-Band aus Hamm, die 2014 gegründet wurde.",
                        pageUrl = "https://de.wikipedia.org/wiki/Giant_Rooks"
                    ),
                    WikipediaExtract(
                        language = "en",
                        text = "Giant Rooks are a German indie rock band from Hamm, Germany founded in 2014.",
                        pageUrl = "https://en.wikipedia.org/wiki/Giant_Rooks"
                    )
                )
        }

    @Test
    fun `reads only the wiki that has an article, and encodes the title as one segment`() =
        runTest {
            server.enqueue(json(fixture("wbgetentities-Q66734658")))
            server.enqueue(json(fixture("summary-en-war-on-women")))

            val extracts = client().extractsFor("Q66734658", listOf("de", "en"))

            server.takeRequest()
            server.takeRequest().target shouldBe "/enwiki/api/rest_v1/page/summary/War_on_Women_%28band%29"
            server.requestCount shouldBe 2
            extracts.map { it.language } shouldContainExactly listOf("en")
            extracts.single().pageUrl shouldBe "https://en.wikipedia.org/wiki/War_on_Women_(band)"
        }

    @Test
    fun `an unknown item is no extract, and a disambiguation page or a vanished article leaves only the other wiki`() =
        runTest {
            server.enqueue(json(fixture("wbgetentities-missing")))
            client().extractsFor("Q999999999999", listOf("de", "en")).shouldBeEmpty()

            server.enqueue(json(fixture("wbgetentities-Q27897897")))
            server.enqueue(json(fixture("summary-en-disambiguation")))
            server.enqueue(json(fixture("summary-de-giant-rooks")))
            client().extractsFor("Q27897897", listOf("en", "de")).map { it.language } shouldContainExactly listOf("de")

            server.enqueue(json(fixture("wbgetentities-Q27897897")))
            server.enqueue(MockResponse.Builder().code(404).build())
            server.enqueue(json(fixture("summary-en-giant-rooks")))
            client().extractsFor("Q27897897", listOf("de", "en")).map { it.language } shouldContainExactly listOf("en")

            server.requestCount shouldBe 7
        }

    @Test
    fun `asks only for the wikis it is given`() =
        runTest {
            server.enqueue(json(fixture("wbgetentities-Q27897897")))
            server.enqueue(json(fixture("summary-en-giant-rooks")))

            client().extractsFor("Q27897897", listOf("en")).map { it.language } shouldContainExactly listOf("en")

            server.takeRequest().target shouldContain "sitefilter=enwiki&"
            server.requestCount shouldBe 2
        }

    @Test
    fun `a server error on a summary is unavailable, so the row is retried`() =
        runTest {
            server.enqueue(json(fixture("wbgetentities-Q27897897")))
            server.enqueue(MockResponse.Builder().code(503).build())

            shouldThrow<WikimediaUnavailableException> { client().extractsFor("Q27897897", listOf("de", "en")) }.message shouldContain "503"
        }

    @Test
    fun `reads every P106 occupation of an item, a cabaret performer who is also a musician`() =
        runTest {
            server.enqueue(json(fixture("wbgetclaims-P106-Q76152")))

            client().occupationsOf("Q76152") shouldBe setOf("Q483501", "Q33231", "Q947873", "Q36180", "Q15214752", "Q28692502", "Q639669")

            server.takeRequest().target shouldBe "/wikidata/api.php?action=wbgetclaims&entity=Q76152&property=P106&format=json"
        }

    @Test
    fun `an item with no occupation, or none at all, holds no occupation`() =
        runTest {
            server.enqueue(json("""{"claims":{}}"""))
            server.enqueue(json("""{"error":{"code":"no-such-entity","info":"Could not find an entity with the ID \"Q0\"."}}"""))

            client().occupationsOf("Q816535").shouldBeEmpty()
            client().occupationsOf("Q0").shouldBeEmpty()
        }

    @Test
    fun `the genres of an item come in statement order`() =
        runTest {
            server.enqueue(json(fixture("wbgetclaims-P136-Q69263")))

            client().genresOf("Q69263") shouldBe listOf("Q959583", "Q9759")

            server.takeRequest().target shouldBe "/wikidata/api.php?action=wbgetclaims&entity=Q69263&property=P136&format=json"
        }

    @Test
    fun `a deprecated genre is left out, and an unknown item holds no genre`() =
        runTest {
            server.enqueue(
                json(
                    """{"claims":{"P136":[
                    {"rank":"deprecated","mainsnak":{"datavalue":{"value":{"id":"Q9759"}}}},
                    {"rank":"normal","mainsnak":{"datavalue":{"value":{"id":"Q959583"}}}}]}}"""
                )
            )
            server.enqueue(json("""{"error":{"code":"no-such-entity","info":"Could not find an entity with the ID \"Q0\"."}}"""))

            client().genresOf("Q69263") shouldBe listOf("Q959583")
            client().genresOf("Q0").shouldBeEmpty()
        }

    @Test
    fun `searches a name among human comedians, then reads each hit's labels and claims (ADR-063)`() =
        runTest {
            server.enqueue(json(fixture("search-olaf-schubert")))
            server.enqueue(json(fixture("wbgetentities-Q2018087-people")))

            val people = client().peopleNamed("Olaf \"Schubert\"", setOf("Q245068", "Q15214752")).orEmpty()

            people.map { it.id } shouldBe listOf("Q2018087")
            people.single().labels shouldContain "Olaf Schubert"
            people.single().instanceOf shouldBe setOf("Q5")
            people.single().occupations shouldContain "Q245068"
            people.single().citizenships shouldContain "Q183"
            server.takeRequest().target shouldBe
                "/wikidata/api.php?action=query&list=search" +
                "&srsearch=%22Olaf%20Schubert%22%20haswbstatement%3AP31%3DQ5%20haswbstatement%3AP106%3DQ245068%7CP106%3DQ15214752" +
                "&srnamespace=0&srlimit=10&srprop=&format=json"
            server.takeRequest().target shouldBe "/wikidata/api.php?action=wbgetentities&ids=Q2018087&props=labels%7Cclaims&format=json"
        }

    @Test
    fun `a name nobody holds asks once and finds nobody`() =
        runTest {
            server.enqueue(json("""{"batchcomplete":"","query":{"searchinfo":{"totalhits":0},"search":[]}}"""))

            client().peopleNamed("James Malikey", setOf("Q245068")).orEmpty().shouldBeEmpty()
            server.requestCount shouldBe 1
        }

    @Test
    fun `a switched-off read asks nothing and answers null, so nothing is stored`() =
        runTest {
            val properties = WikimediaProperties(enabled = false, wikidataBaseUrl = server.url("/wikidata/api.php").toString())
            WikimediaClient(WebClient.create(), properties).occupationsOf("Q76152").shouldBeNull()
            WikimediaClient(WebClient.create(), properties).genresOf("Q69263").shouldBeNull()
            WikimediaClient(WebClient.create(), properties).peopleNamed("Olaf Schubert", setOf("Q245068")).shouldBeNull()
            server.requestCount shouldBe 0
        }
}
