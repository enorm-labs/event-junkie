package de.norm.events.scraper

import io.kotest.assertions.throwables.shouldThrow
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import io.kotest.matchers.types.shouldBeInstanceOf
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.test.runTest
import org.jsoup.Jsoup
import org.jsoup.nodes.Document
import org.junit.jupiter.api.DynamicTest
import org.junit.jupiter.api.DynamicTest.dynamicTest
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.TestFactory
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider
import org.springframework.core.annotation.AnnotatedElementUtils
import org.springframework.core.type.filter.AssignableTypeFilter
import org.springframework.stereotype.Component
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import kotlin.reflect.KClass
import kotlin.reflect.full.primaryConstructor

/**
 * What every venue importer owes the import service, checked over all of them at once: its two
 * listing flags, an empty page and a 304. A venue's own test keeps what its parser does.
 */
class ImporterContractTest {
    /** `EventImporterRegistryTest` proves one importer per source, so this proves the scan misses none. */
    @Test
    fun `the scan builds one importer for every event source`() {
        importerClasses().map { build(it).source }.toSortedSet() shouldBe EventSource.entries.toSortedSet()
    }

    /** The flags decide whether an import may delete a venue's stored events, so a change to one is a change here too. */
    @Test
    fun `each importer's listing flags are the ones these tables name`() {
        val importers = importerClasses().map { build(it).importer }
        importers.filter { it.listsWholeProgramme }.map { it.eventSource }.toSortedSet() shouldBe LISTS_WHOLE_PROGRAMME.toSortedSet()
        importers.filter { it.fetchesBeyondEntryPage }.map { it.eventSource }.toSortedSet() shouldBe FETCHES_BEYOND_ENTRY_PAGE.toSortedSet()
    }

    @TestFactory
    fun `an empty page is an empty success, unless the importer refuses it as a changed layout`(): List<DynamicTest> =
        htmlImporters().map { built ->
            dynamicTest(built.source.name) {
                runTest {
                    built.servesEmptyPages()
                    if (built.source in REFUSES_AN_EMPTY_PAGE) {
                        shouldThrow<IllegalStateException> { built.importer.importEvents(URL) }
                    } else {
                        val result = built.importer.importEvents(URL)
                        result.shouldBeInstanceOf<ImportResult.Success>()
                        result.events.shouldBeEmpty()
                    }
                }
            }
        }

    @TestFactory
    fun `a 304 on the entry page is NotModified and fetches nothing else, and an importer that reads every page plainly never asks`(): List<DynamicTest> =
        htmlImporters().map { built ->
            dynamicTest(built.source.name) {
                runTest {
                    built.servesEmptyPages()
                    coEvery { built.htmlFetcher.fetch(any(), any(), any(), any()) } returns FetchResult.NotModified
                    val result = runCatching { built.importer.importEvents(URL, ETAG, LAST_MODIFIED) }
                    if (built.source in READS_EVERY_PAGE_UNCONDITIONALLY) {
                        coVerify(exactly = 0) { built.htmlFetcher.fetch(any(), any(), any(), any()) }
                    } else {
                        result.getOrThrow() shouldBe ImportResult.NotModified
                        coVerify(exactly = 0) { built.htmlFetcher.fetchDocument(any()) }
                        coVerify(exactly = 0) { built.htmlFetcher.fetchHtml(any()) }
                        coVerify(exactly = 0) { built.htmlFetcher.fetchTurboFrame(any(), any()) }
                        coVerify(exactly = 0) { built.htmlFetcher.fetchFrame(any()) }
                        coVerify(exactly = 0) { built.htmlFetcher.postForm(any(), any()) }
                    }
                }
            }
        }

    private class Built(
        val importer: EventImporter,
        val htmlFetcher: HtmlFetcher,
        val readsJson: Boolean
    ) {
        val source: EventSource get() = importer.eventSource

        fun servesEmptyPages() {
            coEvery { htmlFetcher.fetch(any(), any(), any(), any()) } answers {
                FetchResult.Success(emptyPage(firstArg()), etag = null, lastModified = null)
            }
            coEvery { htmlFetcher.fetchDocument(any()) } answers { emptyPage(firstArg()) }
            coEvery { htmlFetcher.fetchHtml(any()) } returns EMPTY_HTML
            coEvery { htmlFetcher.fetchTurboFrame(any(), any()) } answers { emptyPage(firstArg()) }
            coEvery { htmlFetcher.fetchFrame(any()) } answers { emptyPage(firstArg()) }
            coEvery { htmlFetcher.postForm(any(), any()) } returns EMPTY_HTML
        }
    }

    private fun importerClasses(): List<KClass<*>> =
        ClassPathScanningCandidateComponentProvider(false)
            .apply { addIncludeFilter(AssignableTypeFilter(EventImporter::class.java)) }
            .findCandidateComponents("de.norm.events")
            .map { Class.forName(it.beanClassName) }
            .filter { AnnotatedElementUtils.hasAnnotation(it, Component::class.java) }
            .map { it.kotlin }

    /** An `ApiClient` importer reads JSON, and an empty payload has a shape per API, so only the HTML importers run here. */
    private fun htmlImporters(): List<Built> = importerClasses().map(::build).filterNot { it.readsJson }

    private fun build(type: KClass<*>): Built {
        val htmlFetcher: HtmlFetcher = mockk()
        val apiClient: ApiClient = mockk()
        val constructor = checkNotNull(type.primaryConstructor) { "${type.simpleName} has no primary constructor" }
        val arguments =
            constructor.parameters.filterNot { it.isOptional }.associateWith {
                when (it.type.classifier) {
                    HtmlFetcher::class -> htmlFetcher
                    ApiClient::class -> apiClient
                    Clock::class -> CLOCK
                    else -> error("${type.simpleName} takes a ${it.type}, which this test cannot build")
                }
            }
        val readsJson = constructor.parameters.any { it.type.classifier == ApiClient::class }
        return Built(constructor.callBy(arguments) as EventImporter, htmlFetcher, readsJson)
    }

    private companion object {
        const val URL = "https://example.com/"
        const val ETAG = "\"stored\""
        const val LAST_MODIFIED = "Mon, 01 Jun 2026 00:00:00 GMT"
        const val EMPTY_HTML = "<html><head></head><body></body></html>"
        val CLOCK: Clock = Clock.fixed(Instant.parse("2026-06-15T10:00:00Z"), ZoneId.of("Europe/Berlin"))

        fun emptyPage(url: String): Document = Jsoup.parse(EMPTY_HTML, url)
    }
}

/** The importers whose listing is the venue's whole programme, so a run may delete what it no longer lists. */
private val LISTS_WHOLE_PROGRAMME: Set<EventSource> =
    setOf(
        EventSource.ABSTAND,
        EventSource.ADMIRALSPALAST,
        EventSource.AEDEN,
        EventSource.ALTE_KANTINE,
        EventSource.ALTE_MUENZE,
        EventSource.ARCANOA,
        EventSource.ARCHENHOLD_STERNWARTE,
        EventSource.ASTRA,
        EventSource.AUSLAND,
        EventSource.B_FLAT,
        EventSource.BACKSTEINBOOT,
        EventSource.BADEHAUS,
        EventSource.BAIZ,
        EventSource.BALLHAUS_BERLIN,
        EventSource.BALLHAUS_OST,
        EventSource.BALLHAUS_WEDDING,
        EventSource.BAR_JEDER_VERNUNFT,
        EventSource.BEATE_UWE,
        EventSource.BERGHAIN,
        EventSource.BERLINER_ENSEMBLE,
        EventSource.BERLINER_FESTSPIELE,
        EventSource.BERLINER_KRIMINAL_THEATER,
        EventSource.BINUU,
        EventSource.BLUEMAX_THEATER,
        EventSource.BRICKS,
        EventSource.BROTFABRIK,
        EventSource.BUERGERHAUS_NEUENHAGEN,
        EventSource.CAPITOL_KOENIGS_WUSTERHAUSEN,
        EventSource.CHAMAELEON,
        EventSource.CLAERCHENS_BALLHAUS,
        EventSource.CLASH,
        EventSource.CLUB_DER_VISIONAERE,
        EventSource.CLUB_119,
        EventSource.CLUB_OST,
        EventSource.COLUMBIAHALLE,
        EventSource.COLUMBIA_THEATER,
        EventSource.COMEDY_CAFE,
        EventSource.COSMIC_COMEDY,
        EventSource.CRACK_BELLMER,
        EventSource.DARK_MATTER,
        EventSource.DER_WEISSE_HASE,
        EventSource.DEUTSCHES_THEATER,
        EventSource.DONAU115,
        EventSource.DRUGSTORE,
        EventSource.DSTRKT,
        EventSource.DUNCKER,
        EventSource.ERREICHBAR,
        EventSource.ESCHSCHLORAQUE,
        EventSource.FABRIK_POTSDAM,
        EventSource.FLUGHAFEN_TEMPELHOF,
        EventSource.FRACHTKANTE,
        EventSource.FRANNZ,
        EventSource.FREIHEIT_FUENFZEHN,
        EventSource.FREILAND,
        EventSource.GALILAEAKIRCHE,
        EventSource.GARTN,
        EventSource.GRETCHEN,
        EventSource.GUTENBERG100,
        EventSource.HAFENBAR,
        EventSource.HAUS_DER_SINNE,
        EventSource.HELLEUM_II,
        EventSource.HOLE44,
        EventSource.HOUSE_OF_MUSIC,
        EventSource.HUXLEYS,
        EventSource.INCOGNITO,
        EventSource.INSEL,
        EventSource.JONNY_KNUPPEL,
        EventSource.JUNCTION_BAR,
        EventSource.KAOS_BERLIN,
        EventSource.KARAKAS,
        EventSource.KATER,
        EventSource.KESSELHAUS,
        EventSource.KLUBHAUS_LUDWIGSFELDE,
        EventSource.KOEPI,
        EventSource.KOMOEDIE_AM_KURFUERSTENDAMM,
        EventSource.KOMOEDIE_ERNST_REUTER_SAAL,
        EventSource.KONRAD_TOENZ,
        EventSource.KREUZWERK,
        EventSource.KUEHLSPOT,
        EventSource.KUGELBAR,
        EventSource.KULTURGIESSEREI,
        EventSource.KULTURHAUS_ALTE_SCHULE,
        EventSource.KULTURHAUS_BABELSBERG,
        EventSource.LABSAAL,
        EventSource.LEOPOLD_BLOOM,
        EventSource.LIDO,
        EventSource.LINDENPARK,
        EventSource.LIQUIDROM,
        EventSource.LUX,
        EventSource.MAAYA,
        EventSource.MAD_MONKEY_ROOM,
        EventSource.MASCHINENHAUS,
        EventSource.MATRIX,
        EventSource.MAX_SCHMELING_HALLE,
        EventSource.MAXIM_GORKI_THEATER,
        EventSource.MAXXIM,
        EventSource.METROPOL,
        EventSource.MIKROPOL,
        EventSource.MINIMAL_BAR,
        EventSource.MODUS,
        EventSource.MONARCH,
        EventSource.MORPHINE,
        EventSource.MS_HOPPETOSSE,
        EventSource.M_BIA,
        EventSource.NACHTKLUB_808,
        EventSource.NEUE_KAMMERSPIELE,
        EventSource.NEUE_ZUKUNFT,
        EventSource.NEUKOELLNER_OPER,
        EventSource.OFENHAUS_AM_GASWERK,
        EventSource.OHM,
        EventSource.ORANGERIE_NEUKOELLN,
        EventSource.ORANGERIE_ORANIENBURG,
        EventSource.PALOMA,
        EventSource.PANDA_PLATFORMA,
        EventSource.PANKE,
        EventSource.PARKDECK,
        EventSource.PAS,
        EventSource.PASSIONSKIRCHE,
        EventSource.PETER_EDEL,
        EventSource.PIRATES,
        EventSource.PIRSCHHEIDE,
        EventSource.PKH_WAREHOUSE,
        EventSource.PLANETARIUM_AM_INSULANER,
        EventSource.PRIVATCLUB,
        EventSource.QUASIMODO,
        EventSource.RAMBAZAMBA,
        EventSource.RATIBORTHEATER,
        EventSource.RENATE,
        EventSource.RICHTEN25,
        EventSource.RITTER_BUTZKE,
        EventSource.ROADRUNNER,
        EventSource.ROSA,
        EventSource.SAALCHEN,
        EventSource.SCALA,
        EventSource.SHOWFENSTER,
        EventSource.SLAUGHTERHOUSE,
        EventSource.SO36,
        EventSource.SODA,
        EventSource.SONNENRAUM,
        EventSource.SOPHIENSAELE,
        EventSource.SOULCAT,
        EventSource.SPEAKEAZY,
        EventSource.SPEICHES,
        EventSource.SPINDLER_KLATT,
        EventSource.STADTHALLE_AM_STEINTOR,
        EventSource.STADTHALLE_FALKENSEE,
        EventSource.STADTKLUBHAUS_HENNIGSDORF,
        EventSource.STUDIO_IIII,
        EventSource.S_ARENA_BERNAU,
        EventSource.TAUSEND,
        EventSource.TD_BERLIN,
        EventSource.TEMPODROM,
        EventSource.THEATERSCHIFF_POTSDAM,
        EventSource.THEATER_DER_KLEINEN_FORM,
        EventSource.THEATER_IM_DELPHI,
        EventSource.THEATER_JARO,
        EventSource.THE_CLOUD,
        EventSource.TIFFANY_CLUB,
        EventSource.TIPI_AM_KANZLERAMT,
        EventSource.TRESOR,
        EventSource.T_WERK,
        EventSource.UBER_ARENA,
        EventSource.UBER_EATS_MUSIC_HALL,
        EventSource.UFO_IM_VELODROM,
        EventSource.URANIA,
        EventSource.VELODROM,
        EventSource.VOID_CLUB,
        EventSource.WALDBUEHNE,
        EventSource.WASCHHAUS,
        EventSource.WEEKEND,
        EventSource.WELTWIRTSCHAFT,
        EventSource.WIENER_BLUT,
        EventSource.WILD_AT_HEART,
        EventSource.WILHELM_FOERSTER_STERNWARTE,
        EventSource.WINTERGARTEN,
        EventSource.WUHLHEIDE,
        EventSource.YAAM,
        EventSource.YORCKSCHLOESSCHEN,
        EventSource.ZEBRANO_THEATER,
        EventSource.ZEISS_GROSSPLANETARIUM,
        EventSource.ZENNER,
        EventSource.ZIRKUS_MOND,
        EventSource.ZITADELLE,
        EventSource.ZITA_CLUB,
        EventSource.ZOSCH,
        EventSource.Z_BAR
    )

/** The importers that read pages past the entry page, so the import service sends them no validators. */
private val FETCHES_BEYOND_ENTRY_PAGE: Set<EventSource> =
    setOf(
        EventSource.ACUD_MACHT_NEU,
        EventSource.ADMIRALSPALAST,
        EventSource.AEDEN,
        EventSource.ALTE_KANTINE,
        EventSource.AMT,
        EventSource.APOSTEL_PAULUS_KIRCHE,
        EventSource.ARCHENHOLD_STERNWARTE,
        EventSource.ART_STALKER,
        EventSource.ASTRA,
        EventSource.AUSLAND,
        EventSource.BLO_KANTINE,
        EventSource.B_FLAT,
        EventSource.BADEHAUS,
        EventSource.BALLHAUS_OST,
        EventSource.BALLHAUS_SPANDAU,
        EventSource.BALLHAUS_WEDDING,
        EventSource.BAR_JEDER_VERNUNFT,
        EventSource.BERGHAIN,
        EventSource.BERGWERK,
        EventSource.BERLINER_ENSEMBLE,
        EventSource.BERLINER_FESTSPIELE,
        EventSource.BERLINER_KRIMINAL_THEATER,
        EventSource.BINUU,
        EventSource.BKA_THEATER,
        EventSource.BUERGERHAUS_NEUENHAGEN,
        EventSource.CASSIOPEIA,
        EventSource.CHAMAELEON,
        EventSource.CLUB_DER_VISIONAERE,
        EventSource.COLOSSEUM,
        EventSource.COLUMBIAHALLE,
        EventSource.COLUMBIA_THEATER,
        EventSource.CRACK_BELLMER,
        EventSource.DARK_MATTER,
        EventSource.DEUTSCHES_THEATER,
        EventSource.DISTEL,
        EventSource.DOWNSTAIRS,
        EventSource.EIGHT_MM,
        EventSource.FABRIK_POTSDAM,
        EventSource.FEZ,
        EventSource.FLUGHAFEN_TEMPELHOF,
        EventSource.FREIHEIT_FUENFZEHN,
        EventSource.FREILAND,
        EventSource.FRIEDRICHSTADTPALAST,
        EventSource.GALILAEAKIRCHE,
        EventSource.GEDAECHTNISKIRCHE,
        EventSource.GIRI,
        EventSource.GRETCHEN,
        EventSource.HAFENBAR,
        EventSource.HANS_OTTO_THEATER,
        EventSource.HAU1,
        EventSource.HAU2,
        EventSource.HAU3,
        EventSource.HAUS_DER_STATISTIK,
        EventSource.HAVANNA,
        EventSource.HEIDEGLUEHEN,
        EventSource.HELLEUM_II,
        EventSource.HOLE44,
        EventSource.HUXLEYS,
        EventSource.INSEL,
        EventSource.KABARETT_OBELISK,
        EventSource.KALLASCH,
        EventSource.KARAKAS,
        EventSource.KESSELHAUS,
        EventSource.KLUNKERKRANICH,
        EventSource.KOMOEDIE_AM_KURFUERSTENDAMM,
        EventSource.KOMOEDIE_ERNST_REUTER_SAAL,
        EventSource.KREUZWERK,
        EventSource.KULTURGIESSEREI,
        EventSource.KW_INSTITUTE,
        EventSource.KULTURHAUS_BABELSBERG,
        EventSource.LABSAAL,
        EventSource.LIDO,
        EventSource.LINDENPARK,
        EventSource.LOGE,
        EventSource.MARMORBAR,
        EventSource.MASCHINENHAUS,
        EventSource.MATRIX,
        EventSource.MAX_SCHMELING_HALLE,
        EventSource.MAXIM_GORKI_THEATER,
        EventSource.MAXXIM,
        EventSource.MEHRINGHOF,
        EventSource.METROPOL,
        EventSource.MIKROPOL,
        EventSource.MODUS,
        EventSource.MONARCH,
        EventSource.MONSTER_RONSONS,
        EventSource.MORPHINE,
        EventSource.MS_HOPPETOSSE,
        EventSource.NEUKOELLNER_OPER,
        EventSource.OFENHAUS_AM_GASWERK,
        EventSource.OLYMPIASTADION,
        EventSource.ORANGERIE_ORANIENBURG,
        EventSource.ORANIA,
        EventSource.PARKAUE,
        EventSource.PASSIONSKIRCHE,
        EventSource.PASTICHE,
        EventSource.PETER_EDEL,
        EventSource.PFEFFERBERG_HAUS_13,
        EventSource.PFEFFERBERG_THEATER,
        EventSource.PLANETARIUM_AM_INSULANER,
        EventSource.QUASIMODO,
        EventSource.QUATSCH,
        EventSource.RADIALSYSTEM,
        EventSource.RAMBAZAMBA,
        EventSource.RATIBORTHEATER,
        EventSource.RENAISSANCE_THEATER,
        EventSource.RITTER_BUTZKE,
        EventSource.SCHAUBUEHNE,
        EventSource.SCHEINBAR,
        EventSource.SCHLOSSPARK_THEATER,
        EventSource.SCHOKOLADEN,
        EventSource.SHOWFENSTER,
        EventSource.SLAPD,
        EventSource.SO36,
        EventSource.SODA,
        EventSource.SONNENRAUM,
        EventSource.SOPHIENSAELE,
        EventSource.SPEAKEAZY,
        EventSource.SPEICHES,
        EventSource.SPINDLER_KLATT,
        EventSource.STACHELSCHWEINE,
        EventSource.STADTHALLE_AM_STEINTOR,
        EventSource.STADTKLUBHAUS_HENNIGSDORF,
        EventSource.S_ARENA_BERNAU,
        EventSource.TAUSEND,
        EventSource.TD_BERLIN,
        EventSource.TEMPODROM,
        EventSource.THEATERSCHIFF_POTSDAM,
        EventSource.THEATER_DER_KLEINEN_FORM,
        EventSource.THEATER_IM_DELPHI,
        EventSource.THEATER_JARO,
        EventSource.THE_WALL,
        EventSource.TIFFANY_CLUB,
        EventSource.TIPI_AM_KANZLERAMT,
        EventSource.TRESOR,
        EventSource.T_WERK,
        EventSource.UBER_ARENA,
        EventSource.UBER_EATS_MUSIC_HALL,
        EventSource.UFA_FABRIK,
        EventSource.UFO_IM_VELODROM,
        EventSource.URANIA,
        EventSource.VELODROM,
        EventSource.VOLKSBUEHNE,
        EventSource.VOLKSBUEHNE_PRATER,
        EventSource.WABE,
        EventSource.WALDBUEHNE,
        EventSource.WASCHHAUS,
        EventSource.WILHELM_FOERSTER_STERNWARTE,
        EventSource.WINTERGARTEN,
        EventSource.WUEHLMAEUSE,
        EventSource.WUHLHEIDE,
        EventSource.ZEBRANO_THEATER,
        EventSource.ZEISS_GROSSPLANETARIUM,
        EventSource.ZIG_ZAG_HALL,
        EventSource.ZIG_ZAG_JAZZ_CLUB,
        EventSource.ZIMMER_16,
        EventSource.ZIRKUS_MOND,
        EventSource.ZITADELLE,
        EventSource.ZITA_CLUB,
        EventSource.ZKU,
        EventSource.ZUR_KLAPPE
    )

/** The importers that fail a page without their programme's marker rather than report an empty programme. */
private val REFUSES_AN_EMPTY_PAGE: Set<EventSource> =
    setOf(
        EventSource.LEOPOLD_BLOOM,
        EventSource.PASTICHE,
        EventSource.QUATSCH,
        EventSource.SLAPD,
        EventSource.ZOSCH
    )

/** The HTML importers that read their entry page with no validators, so a 304 cannot reach them. */
private val READS_EVERY_PAGE_UNCONDITIONALLY: Set<EventSource> =
    setOf(
        EventSource.AEDEN,
        EventSource.AMT,
        EventSource.BALLHAUS_SPANDAU,
        EventSource.BALLHAUS_WEDDING,
        EventSource.BERGWERK,
        EventSource.BERLINER_FESTSPIELE,
        EventSource.DOWNSTAIRS,
        EventSource.GAERTEN_DER_WELT,
        EventSource.HAFENBAR,
        EventSource.HAUS_DER_STATISTIK,
        EventSource.HAVANNA,
        EventSource.JUNCTION_BAR,
        EventSource.KARAKAS,
        EventSource.MATRIX,
        EventSource.MEIN_FREUND_HARVEY,
        EventSource.MIGAS,
        EventSource.NEUKOELLNER_OPER,
        EventSource.ORANGERIE_ORANIENBURG,
        EventSource.PARKAUE,
        EventSource.PASTICHE,
        EventSource.PIRATES,
        EventSource.QUATSCH,
        EventSource.SCHAUBUEHNE,
        EventSource.SCHLOSSPARK_THEATER,
        EventSource.SILENT_GREEN,
        EventSource.SLAPD,
        EventSource.THE_PLAYCE,
        EventSource.URBAN_SPREE,
        EventSource.WABE
    )
