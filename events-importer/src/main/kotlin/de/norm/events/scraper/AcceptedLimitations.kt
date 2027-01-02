package de.norm.events.scraper

import de.norm.events.event.EventType
import de.norm.events.event.SpokenLanguage
import de.norm.events.genretag.genreFamily
import de.norm.events.genretag.normalizeGenre
import de.norm.events.scraper.abstand.ABSTAND_LIMITATIONS
import de.norm.events.scraper.acudmachtneu.ACUD_MACHT_NEU_LIMITATIONS
import de.norm.events.scraper.admiralspalast.ADMIRALSPALAST_LIMITATIONS
import de.norm.events.scraper.aeden.AEDEN_LIMITATIONS
import de.norm.events.scraper.aeg.UBER_ARENA_LIMITATIONS
import de.norm.events.scraper.aeg.UBER_EATS_MUSIC_HALL_LIMITATIONS
import de.norm.events.scraper.altekantine.ALTE_KANTINE_LIMITATIONS
import de.norm.events.scraper.altemuenze.ALTE_MUENZE_LIMITATIONS
import de.norm.events.scraper.alteschule.KULTURHAUS_ALTE_SCHULE_LIMITATIONS
import de.norm.events.scraper.amt.AMT_LIMITATIONS
import de.norm.events.scraper.apostelpaulus.APOSTEL_PAULUS_KIRCHE_LIMITATIONS
import de.norm.events.scraper.arcanoa.ARCANOA_LIMITATIONS
import de.norm.events.scraper.artstalker.ART_STALKER_LIMITATIONS
import de.norm.events.scraper.astra.ASTRA_LIMITATIONS
import de.norm.events.scraper.atrane.A_TRANE_LIMITATIONS
import de.norm.events.scraper.ausland.AUSLAND_LIMITATIONS
import de.norm.events.scraper.backsteinboot.BACKSTEINBOOT_LIMITATIONS
import de.norm.events.scraper.badehaus.BADEHAUS_LIMITATIONS
import de.norm.events.scraper.baiz.BAIZ_LIMITATIONS
import de.norm.events.scraper.ballhausberlin.BALLHAUS_BERLIN_LIMITATIONS
import de.norm.events.scraper.ballhausost.BALLHAUS_OST_LIMITATIONS
import de.norm.events.scraper.ballhausspandau.BALLHAUS_SPANDAU_LIMITATIONS
import de.norm.events.scraper.ballhauswedding.BALLHAUS_WEDDING_LIMITATIONS
import de.norm.events.scraper.barjedervernunft.BAR_JEDER_VERNUNFT_LIMITATIONS
import de.norm.events.scraper.beateuwe.BEATE_UWE_LIMITATIONS
import de.norm.events.scraper.berghain.BERGHAIN_LIMITATIONS
import de.norm.events.scraper.bergwerk.BERGWERK_LIMITATIONS
import de.norm.events.scraper.berlinerensemble.BERLINER_ENSEMBLE_LIMITATIONS
import de.norm.events.scraper.berlinerfestspiele.BERLINER_FESTSPIELE_LIMITATIONS
import de.norm.events.scraper.berlinerkriminaltheater.BERLINER_KRIMINAL_THEATER_LIMITATIONS
import de.norm.events.scraper.bflat.B_FLAT_LIMITATIONS
import de.norm.events.scraper.bigfeeling.BIGFEELING_LIMITATIONS
import de.norm.events.scraper.binuu.BINUU_LIMITATIONS
import de.norm.events.scraper.bkatheater.BKA_THEATER_LIMITATIONS
import de.norm.events.scraper.blokantine.BLO_KANTINE_LIMITATIONS
import de.norm.events.scraper.bluemaxtheater.BLUEMAX_THEATER_LIMITATIONS
import de.norm.events.scraper.bogen47.FITZROY_LIMITATIONS
import de.norm.events.scraper.bogen47.LARK_LIMITATIONS
import de.norm.events.scraper.bricks.BRICKS_LIMITATIONS
import de.norm.events.scraper.brotfabrik.BROTFABRIK_LIMITATIONS
import de.norm.events.scraper.buergerhausneuenhagen.BUERGERHAUS_NEUENHAGEN_LIMITATIONS
import de.norm.events.scraper.cafekoepenick.CAFE_KOEPENICK_LIMITATIONS
import de.norm.events.scraper.capitolkw.CAPITOL_KOENIGS_WUSTERHAUSEN_LIMITATIONS
import de.norm.events.scraper.cassiopeia.CASSIOPEIA_LIMITATIONS
import de.norm.events.scraper.chamaeleon.CHAMAELEON_LIMITATIONS
import de.norm.events.scraper.claerchensballhaus.CLAERCHENS_BALLHAUS_LIMITATIONS
import de.norm.events.scraper.clash.CLASH_LIMITATIONS
import de.norm.events.scraper.club119.CLUB_119_LIMITATIONS
import de.norm.events.scraper.clubdervisionaere.CLUB_DER_VISIONAERE_LIMITATIONS
import de.norm.events.scraper.clubost.CLUB_OST_LIMITATIONS
import de.norm.events.scraper.colosseum.COLOSSEUM_LIMITATIONS
import de.norm.events.scraper.columbiahalle.COLUMBIAHALLE_LIMITATIONS
import de.norm.events.scraper.columbiatheater.COLUMBIA_THEATER_LIMITATIONS
import de.norm.events.scraper.comedycafe.COMEDY_CAFE_LIMITATIONS
import de.norm.events.scraper.cosmiccomedy.COSMIC_COMEDY_LIMITATIONS
import de.norm.events.scraper.crackbellmer.CRACK_BELLMER_LIMITATIONS
import de.norm.events.scraper.darkmatter.DARK_MATTER_LIMITATIONS
import de.norm.events.scraper.delphi.THEATER_IM_DELPHI_LIMITATIONS
import de.norm.events.scraper.derweissehase.DER_WEISSE_HASE_LIMITATIONS
import de.norm.events.scraper.deutscheoper.DEUTSCHE_OPER_BERLIN_LIMITATIONS
import de.norm.events.scraper.deutschestheater.DEUTSCHES_THEATER_LIMITATIONS
import de.norm.events.scraper.distel.DISTEL_LIMITATIONS
import de.norm.events.scraper.donau115.DONAU115_LIMITATIONS
import de.norm.events.scraper.downstairs.DOWNSTAIRS_LIMITATIONS
import de.norm.events.scraper.drugstore.DRUGSTORE_LIMITATIONS
import de.norm.events.scraper.dstrkt.DSTRKT_LIMITATIONS
import de.norm.events.scraper.duncker.DUNCKER_LIMITATIONS
import de.norm.events.scraper.eighthundreda.EIGHT_HUNDRED_A_LIMITATIONS
import de.norm.events.scraper.eightmm.EIGHT_MM_LIMITATIONS
import de.norm.events.scraper.erreichbar.ERREICHBAR_LIMITATIONS
import de.norm.events.scraper.eschschloraque.ESCHSCHLORAQUE_LIMITATIONS
import de.norm.events.scraper.fabrikpotsdam.FABRIK_POTSDAM_LIMITATIONS
import de.norm.events.scraper.festsaal.FESTSAAL_LIMITATIONS
import de.norm.events.scraper.fez.FEZ_LIMITATIONS
import de.norm.events.scraper.flughafentempelhof.FLUGHAFEN_TEMPELHOF_LIMITATIONS
import de.norm.events.scraper.frachtkante.FRACHTKANTE_LIMITATIONS
import de.norm.events.scraper.frannz.FRANNZ_LIMITATIONS
import de.norm.events.scraper.freiheitfuenfzehn.FREIHEIT_FUENFZEHN_LIMITATIONS
import de.norm.events.scraper.freiland.FREILAND_LIMITATIONS
import de.norm.events.scraper.friedrichstadtpalast.FRIEDRICHSTADTPALAST_LIMITATIONS
import de.norm.events.scraper.gaertenderwelt.GAERTEN_DER_WELT_LIMITATIONS
import de.norm.events.scraper.galilaeakirche.GALILAEAKIRCHE_LIMITATIONS
import de.norm.events.scraper.gartn.GARTN_LIMITATIONS
import de.norm.events.scraper.gedaechtniskirche.GEDAECHTNISKIRCHE_LIMITATIONS
import de.norm.events.scraper.giri.GIRI_LIMITATIONS
import de.norm.events.scraper.goldengate.GOLDEN_GATE_LIMITATIONS
import de.norm.events.scraper.gorki.MAXIM_GORKI_THEATER_LIMITATIONS
import de.norm.events.scraper.gretchen.GRETCHEN_LIMITATIONS
import de.norm.events.scraper.gutenberg100.GUTENBERG100_LIMITATIONS
import de.norm.events.scraper.hafenbar.HAFENBAR_LIMITATIONS
import de.norm.events.scraper.hansottotheater.HANS_OTTO_THEATER_LIMITATIONS
import de.norm.events.scraper.hau.HAU_LIMITATIONS
import de.norm.events.scraper.hausdersinne.HAUS_DER_SINNE_LIMITATIONS
import de.norm.events.scraper.hausderstatistik.HAUS_DER_STATISTIK_LIMITATIONS
import de.norm.events.scraper.havanna.HAVANNA_LIMITATIONS
import de.norm.events.scraper.heidegluehen.HEIDEGLUEHEN_LIMITATIONS
import de.norm.events.scraper.heimathafen.HEIMATHAFEN_LIMITATIONS
import de.norm.events.scraper.hole44.HOLE44_LIMITATIONS
import de.norm.events.scraper.houseofmusic.HOUSE_OF_MUSIC_LIMITATIONS
import de.norm.events.scraper.humboldtforum.HUMBOLDT_FORUM_LIMITATIONS
import de.norm.events.scraper.humboldthain.HUMBOLDTHAIN_LIMITATIONS
import de.norm.events.scraper.huxleys.HUXLEYS_LIMITATIONS
import de.norm.events.scraper.incognito.INCOGNITO_LIMITATIONS
import de.norm.events.scraper.insel.INSEL_LIMITATIONS
import de.norm.events.scraper.interkosmos.INTERKOSMOS_LIMITATIONS
import de.norm.events.scraper.jonnyknuppel.JONNY_KNUPPEL_LIMITATIONS
import de.norm.events.scraper.junctionbar.JUNCTION_BAR_LIMITATIONS
import de.norm.events.scraper.kabarettobelisk.KABARETT_OBELISK_LIMITATIONS
import de.norm.events.scraper.kallasch.KALLASCH_LIMITATIONS
import de.norm.events.scraper.kaosberlin.KAOS_BERLIN_LIMITATIONS
import de.norm.events.scraper.karakas.KARAKAS_LIMITATIONS
import de.norm.events.scraper.kater.KATER_LIMITATIONS
import de.norm.events.scraper.kesselhaus.KESSELHAUS_LIMITATIONS
import de.norm.events.scraper.kitkatclub.KITKATCLUB_LIMITATIONS
import de.norm.events.scraper.klubhausludwigsfelde.KLUBHAUS_LUDWIGSFELDE_LIMITATIONS
import de.norm.events.scraper.klunkerkranich.KLUNKERKRANICH_LIMITATIONS
import de.norm.events.scraper.koepi.KOEPI_LIMITATIONS
import de.norm.events.scraper.komoedie.KOMOEDIE_AM_KURFUERSTENDAMM_LIMITATIONS
import de.norm.events.scraper.komoedie.KOMOEDIE_ERNST_REUTER_SAAL_LIMITATIONS
import de.norm.events.scraper.konradtoenz.KONRAD_TOENZ_LIMITATIONS
import de.norm.events.scraper.kreuzwerk.KREUZWERK_LIMITATIONS
import de.norm.events.scraper.kuehlspot.KUEHLSPOT_LIMITATIONS
import de.norm.events.scraper.kugelbar.KUGELBAR_LIMITATIONS
import de.norm.events.scraper.kulturgiesserei.KULTURGIESSEREI_LIMITATIONS
import de.norm.events.scraper.kulturhausbabelsberg.KULTURHAUS_BABELSBERG_LIMITATIONS
import de.norm.events.scraper.kulturhausspandau.KULTURHAUS_SPANDAU_LIMITATIONS
import de.norm.events.scraper.kwinstitute.KW_INSTITUTE_LIMITATIONS
import de.norm.events.scraper.labsaal.LABSAAL_LIMITATIONS
import de.norm.events.scraper.leopoldbloom.LEOPOLD_BLOOM_LIMITATIONS
import de.norm.events.scraper.lido.LIDO_LIMITATIONS
import de.norm.events.scraper.lindenpark.LINDENPARK_LIMITATIONS
import de.norm.events.scraper.liquidrom.LIQUIDROM_LIMITATIONS
import de.norm.events.scraper.loge.LOGE_LIMITATIONS
import de.norm.events.scraper.lux.LUX_LIMITATIONS
import de.norm.events.scraper.maaya.MAAYA_LIMITATIONS
import de.norm.events.scraper.madameclaude.MADAME_CLAUDE_LIMITATIONS
import de.norm.events.scraper.madmonkeyroom.MAD_MONKEY_ROOM_LIMITATIONS
import de.norm.events.scraper.marmorbar.MARMORBAR_LIMITATIONS
import de.norm.events.scraper.matrix.MATRIX_LIMITATIONS
import de.norm.events.scraper.maxxim.MAXXIM_LIMITATIONS
import de.norm.events.scraper.mbia.M_BIA_LIMITATIONS
import de.norm.events.scraper.mehringhof.MEHRINGHOF_LIMITATIONS
import de.norm.events.scraper.meinfreundharvey.MEIN_FREUND_HARVEY_LIMITATIONS
import de.norm.events.scraper.metropol.METROPOL_LIMITATIONS
import de.norm.events.scraper.migas.MIGAS_LIMITATIONS
import de.norm.events.scraper.mikropol.MIKROPOL_LIMITATIONS
import de.norm.events.scraper.minimalbar.MINIMAL_BAR_LIMITATIONS
import de.norm.events.scraper.modus.MODUS_LIMITATIONS
import de.norm.events.scraper.monarch.MONARCH_LIMITATIONS
import de.norm.events.scraper.monsterronsons.MONSTER_RONSONS_LIMITATIONS
import de.norm.events.scraper.morphine.MORPHINE_LIMITATIONS
import de.norm.events.scraper.nachtklub808.NACHTKLUB_808_LIMITATIONS
import de.norm.events.scraper.neuekammerspiele.NEUE_KAMMERSPIELE_LIMITATIONS
import de.norm.events.scraper.neuezukunft.NEUE_ZUKUNFT_LIMITATIONS
import de.norm.events.scraper.neukoellneroper.NEUKOELLNER_OPER_LIMITATIONS
import de.norm.events.scraper.ohm.OHM_LIMITATIONS
import de.norm.events.scraper.olympiastadion.OLYMPIASTADION_LIMITATIONS
import de.norm.events.scraper.orangerie.ORANGERIE_LIMITATIONS
import de.norm.events.scraper.orangerieoranienburg.ORANGERIE_ORANIENBURG_LIMITATIONS
import de.norm.events.scraper.orania.ORANIA_LIMITATIONS
import de.norm.events.scraper.orwohaus.ORWOHAUS_LIMITATIONS
import de.norm.events.scraper.paloma.PALOMA_LIMITATIONS
import de.norm.events.scraper.pandaplatforma.PANDA_PLATFORMA_LIMITATIONS
import de.norm.events.scraper.panke.PANKE_LIMITATIONS
import de.norm.events.scraper.parkaue.PARKAUE_LIMITATIONS
import de.norm.events.scraper.parkdeck.PARKDECK_LIMITATIONS
import de.norm.events.scraper.pas.PAS_LIMITATIONS
import de.norm.events.scraper.passionskirche.PASSIONSKIRCHE_LIMITATIONS
import de.norm.events.scraper.pastiche.PASTICHE_LIMITATIONS
import de.norm.events.scraper.peteredel.PETER_EDEL_LIMITATIONS
import de.norm.events.scraper.pfefferberghaus13.PFEFFERBERG_HAUS_13_LIMITATIONS
import de.norm.events.scraper.pfefferbergtheater.PFEFFERBERG_THEATER_LIMITATIONS
import de.norm.events.scraper.pirates.PIRATES_LIMITATIONS
import de.norm.events.scraper.pirschheide.PIRSCHHEIDE_LIMITATIONS
import de.norm.events.scraper.pkhwarehouse.PKH_WAREHOUSE_LIMITATIONS
import de.norm.events.scraper.planetarium.PLANETARIUM_LIMITATIONS
import de.norm.events.scraper.privatclub.PRIVATCLUB_LIMITATIONS
import de.norm.events.scraper.punchline.PUNCHLINE_LIMITATIONS
import de.norm.events.scraper.quasimodo.QUASIMODO_LIMITATIONS
import de.norm.events.scraper.quatsch.QUATSCH_LIMITATIONS
import de.norm.events.scraper.radialsystem.RADIALSYSTEM_LIMITATIONS
import de.norm.events.scraper.rambazamba.RAMBAZAMBA_LIMITATIONS
import de.norm.events.scraper.ratibortheater.RATIBORTHEATER_LIMITATIONS
import de.norm.events.scraper.renaissancetheater.RENAISSANCE_THEATER_LIMITATIONS
import de.norm.events.scraper.renate.RENATE_LIMITATIONS
import de.norm.events.scraper.richten25.RICHTEN25_LIMITATIONS
import de.norm.events.scraper.ritterbutzke.RITTER_BUTZKE_LIMITATIONS
import de.norm.events.scraper.roadrunner.ROADRUNNER_LIMITATIONS
import de.norm.events.scraper.rosa.ROSA_LIMITATIONS
import de.norm.events.scraper.saalchen.SAALCHEN_LIMITATIONS
import de.norm.events.scraper.scala.SCALA_LIMITATIONS
import de.norm.events.scraper.schaubuehne.SCHAUBUEHNE_LIMITATIONS
import de.norm.events.scraper.scheinbar.SCHEINBAR_LIMITATIONS
import de.norm.events.scraper.schlossparktheater.SCHLOSSPARK_THEATER_LIMITATIONS
import de.norm.events.scraper.schokoladen.SCHOKOLADEN_LIMITATIONS
import de.norm.events.scraper.showfenster.SHOWFENSTER_LIMITATIONS
import de.norm.events.scraper.silentgreen.SILENT_GREEN_LIMITATIONS
import de.norm.events.scraper.sisyphos.SISYPHOS_LIMITATIONS
import de.norm.events.scraper.slapd.SLAPD_LIMITATIONS
import de.norm.events.scraper.slaughterhouse.SLAUGHTERHOUSE_LIMITATIONS
import de.norm.events.scraper.so36.SO36_LIMITATIONS
import de.norm.events.scraper.soda.SODA_LIMITATIONS
import de.norm.events.scraper.sophiensaele.SOPHIENSAELE_LIMITATIONS
import de.norm.events.scraper.soulcat.SOULCAT_LIMITATIONS
import de.norm.events.scraper.speakeazy.SPEAKEAZY_LIMITATIONS
import de.norm.events.scraper.speiches.SPEICHES_LIMITATIONS
import de.norm.events.scraper.spindlerklatt.SPINDLER_KLATT_LIMITATIONS
import de.norm.events.scraper.stachelschweine.STACHELSCHWEINE_LIMITATIONS
import de.norm.events.scraper.stadthallefalkensee.STADTHALLE_FALKENSEE_LIMITATIONS
import de.norm.events.scraper.stadtklubhaushennigsdorf.STADTKLUBHAUS_HENNIGSDORF_LIMITATIONS
import de.norm.events.scraper.studioiiii.STUDIO_IIII_LIMITATIONS
import de.norm.events.scraper.supamolly.SUPAMOLLY_LIMITATIONS
import de.norm.events.scraper.surprise.SURPRISE_LIMITATIONS
import de.norm.events.scraper.tausend.TAUSEND_LIMITATIONS
import de.norm.events.scraper.tdberlin.TD_BERLIN_LIMITATIONS
import de.norm.events.scraper.tempodrom.TEMPODROM_LIMITATIONS
import de.norm.events.scraper.theaterderkleinenform.THEATER_DER_KLEINEN_FORM_LIMITATIONS
import de.norm.events.scraper.theaterjaro.THEATER_JARO_LIMITATIONS
import de.norm.events.scraper.theaterschiffpotsdam.THEATERSCHIFF_POTSDAM_LIMITATIONS
import de.norm.events.scraper.thecloud.THE_CLOUD_LIMITATIONS
import de.norm.events.scraper.thedoor.THE_DOOR_LIMITATIONS
import de.norm.events.scraper.theplayce.THE_PLAYCE_LIMITATIONS
import de.norm.events.scraper.thewall.THE_WALL_LIMITATIONS
import de.norm.events.scraper.tiffanyclub.TIFFANY_CLUB_LIMITATIONS
import de.norm.events.scraper.tipiamkanzleramt.TIPI_AM_KANZLERAMT_LIMITATIONS
import de.norm.events.scraper.torhausberlin.TORHAUS_BERLIN_LIMITATIONS
import de.norm.events.scraper.tresor.TRESOR_LIMITATIONS
import de.norm.events.scraper.twerk.T_WERK_LIMITATIONS
import de.norm.events.scraper.ufafabrik.UFA_FABRIK_LIMITATIONS
import de.norm.events.scraper.urania.URANIA_LIMITATIONS
import de.norm.events.scraper.urbanspree.URBAN_SPREE_LIMITATIONS
import de.norm.events.scraper.velomax.VELOMAX_LIMITATIONS
import de.norm.events.scraper.voidclub.VOID_CLUB_LIMITATIONS
import de.norm.events.scraper.volksbuehne.VOLKSBUEHNE_LIMITATIONS
import de.norm.events.scraper.wabe.WABE_LIMITATIONS
import de.norm.events.scraper.waldbuehne.WALDBUEHNE_LIMITATIONS
import de.norm.events.scraper.waschhaus.WASCHHAUS_LIMITATIONS
import de.norm.events.scraper.weekend.WEEKEND_LIMITATIONS
import de.norm.events.scraper.weltwirtschaft.WELTWIRTSCHAFT_LIMITATIONS
import de.norm.events.scraper.wienerblut.WIENER_BLUT_LIMITATIONS
import de.norm.events.scraper.wildatheart.WILD_AT_HEART_LIMITATIONS
import de.norm.events.scraper.wintergarten.WINTERGARTEN_LIMITATIONS
import de.norm.events.scraper.wuehlmaeuse.WUEHLMAEUSE_LIMITATIONS
import de.norm.events.scraper.wuhlheide.WUHLHEIDE_LIMITATIONS
import de.norm.events.scraper.yaam.YAAM_LIMITATIONS
import de.norm.events.scraper.yorckschloesschen.YORCKSCHLOESSCHEN_LIMITATIONS
import de.norm.events.scraper.zbar.Z_BAR_LIMITATIONS
import de.norm.events.scraper.zebranotheater.ZEBRANO_THEATER_LIMITATIONS
import de.norm.events.scraper.zenner.ZENNER_LIMITATIONS
import de.norm.events.scraper.zigzag.ZIG_ZAG_HALL_LIMITATIONS
import de.norm.events.scraper.zigzag.ZIG_ZAG_JAZZ_CLUB_LIMITATIONS
import de.norm.events.scraper.zimmer16.ZIMMER_16_LIMITATIONS
import de.norm.events.scraper.zirkusmond.ZIRKUS_MOND_LIMITATIONS
import de.norm.events.scraper.zitaclub.ZITA_CLUB_LIMITATIONS
import de.norm.events.scraper.zitadelle.ZITADELLE_LIMITATIONS
import de.norm.events.scraper.zku.ZKU_LIMITATIONS
import de.norm.events.scraper.zosch.ZOSCH_LIMITATIONS
import de.norm.events.scraper.zurklappe.ZUR_KLAPPE_LIMITATIONS
import de.norm.events.slug.SlugGenerator

/**
 * Every venue's [VenueLimitations] in one place, and the lookups the data-quality audit runs (#715).
 *
 * The list is assembled by hand, and that is the point: a venue missing from it is a venue the audit
 * has never heard of, so `AcceptedLimitationsTest` asserts that every [EventSource] appears exactly
 * once. Add the import and the entry, or the build names the source you skipped.
 */
object AcceptedLimitations {
    val declarations: List<VenueLimitations> =
        listOf(
            A_TRANE_LIMITATIONS,
            ABSTAND_LIMITATIONS,
            ACUD_MACHT_NEU_LIMITATIONS,
            ADMIRALSPALAST_LIMITATIONS,
            AEDEN_LIMITATIONS,
            ALTE_KANTINE_LIMITATIONS,
            ALTE_MUENZE_LIMITATIONS,
            AMT_LIMITATIONS,
            APOSTEL_PAULUS_KIRCHE_LIMITATIONS,
            ARCANOA_LIMITATIONS,
            ART_STALKER_LIMITATIONS,
            ASTRA_LIMITATIONS,
            AUSLAND_LIMITATIONS,
            BACKSTEINBOOT_LIMITATIONS,
            B_FLAT_LIMITATIONS,
            BADEHAUS_LIMITATIONS,
            BAIZ_LIMITATIONS,
            BALLHAUS_BERLIN_LIMITATIONS,
            BALLHAUS_OST_LIMITATIONS,
            BALLHAUS_SPANDAU_LIMITATIONS,
            BALLHAUS_WEDDING_LIMITATIONS,
            BAR_JEDER_VERNUNFT_LIMITATIONS,
            BEATE_UWE_LIMITATIONS,
            BERGHAIN_LIMITATIONS,
            BERGWERK_LIMITATIONS,
            BERLINER_ENSEMBLE_LIMITATIONS,
            BERLINER_FESTSPIELE_LIMITATIONS,
            BERLINER_KRIMINAL_THEATER_LIMITATIONS,
            BIGFEELING_LIMITATIONS,
            BKA_THEATER_LIMITATIONS,
            BLO_KANTINE_LIMITATIONS,
            BLUEMAX_THEATER_LIMITATIONS,
            CAFE_KOEPENICK_LIMITATIONS,
            CAPITOL_KOENIGS_WUSTERHAUSEN_LIMITATIONS,
            BINUU_LIMITATIONS,
            BRICKS_LIMITATIONS,
            BROTFABRIK_LIMITATIONS,
            BUERGERHAUS_NEUENHAGEN_LIMITATIONS,
            CASSIOPEIA_LIMITATIONS,
            CHAMAELEON_LIMITATIONS,
            CLAERCHENS_BALLHAUS_LIMITATIONS,
            CLASH_LIMITATIONS,
            CLUB_DER_VISIONAERE_LIMITATIONS,
            CLUB_119_LIMITATIONS,
            CLUB_OST_LIMITATIONS,
            COLOSSEUM_LIMITATIONS,
            COLUMBIAHALLE_LIMITATIONS,
            COLUMBIA_THEATER_LIMITATIONS,
            COMEDY_CAFE_LIMITATIONS,
            COSMIC_COMEDY_LIMITATIONS,
            CRACK_BELLMER_LIMITATIONS,
            DARK_MATTER_LIMITATIONS,
            DER_WEISSE_HASE_LIMITATIONS,
            DEUTSCHE_OPER_BERLIN_LIMITATIONS,
            DEUTSCHES_THEATER_LIMITATIONS,
            DISTEL_LIMITATIONS,
            DONAU115_LIMITATIONS,
            DOWNSTAIRS_LIMITATIONS,
            DRUGSTORE_LIMITATIONS,
            DSTRKT_LIMITATIONS,
            DUNCKER_LIMITATIONS,
            EIGHT_HUNDRED_A_LIMITATIONS,
            EIGHT_MM_LIMITATIONS,
            ERREICHBAR_LIMITATIONS,
            ESCHSCHLORAQUE_LIMITATIONS,
            FABRIK_POTSDAM_LIMITATIONS,
            FESTSAAL_LIMITATIONS,
            FEZ_LIMITATIONS,
            FITZROY_LIMITATIONS,
            FLUGHAFEN_TEMPELHOF_LIMITATIONS,
            FRACHTKANTE_LIMITATIONS,
            FRANNZ_LIMITATIONS,
            FREIHEIT_FUENFZEHN_LIMITATIONS,
            FREILAND_LIMITATIONS,
            FRIEDRICHSTADTPALAST_LIMITATIONS,
            GAERTEN_DER_WELT_LIMITATIONS,
            GALILAEAKIRCHE_LIMITATIONS,
            GARTN_LIMITATIONS,
            GEDAECHTNISKIRCHE_LIMITATIONS,
            GIRI_LIMITATIONS,
            GOLDEN_GATE_LIMITATIONS,
            GRETCHEN_LIMITATIONS,
            GUTENBERG100_LIMITATIONS,
            HAU_LIMITATIONS,
            HAUS_DER_STATISTIK_LIMITATIONS,
            HAUS_DER_SINNE_LIMITATIONS,
            HAFENBAR_LIMITATIONS,
            HANS_OTTO_THEATER_LIMITATIONS,
            HAVANNA_LIMITATIONS,
            HEIDEGLUEHEN_LIMITATIONS,
            HEIMATHAFEN_LIMITATIONS,
            HOLE44_LIMITATIONS,
            HOUSE_OF_MUSIC_LIMITATIONS,
            HUMBOLDT_FORUM_LIMITATIONS,
            HUMBOLDTHAIN_LIMITATIONS,
            HUXLEYS_LIMITATIONS,
            INCOGNITO_LIMITATIONS,
            INSEL_LIMITATIONS,
            INTERKOSMOS_LIMITATIONS,
            JONNY_KNUPPEL_LIMITATIONS,
            JUNCTION_BAR_LIMITATIONS,
            KABARETT_OBELISK_LIMITATIONS,
            KALLASCH_LIMITATIONS,
            KAOS_BERLIN_LIMITATIONS,
            KARAKAS_LIMITATIONS,
            KATER_LIMITATIONS,
            KESSELHAUS_LIMITATIONS,
            KITKATCLUB_LIMITATIONS,
            KLUBHAUS_LUDWIGSFELDE_LIMITATIONS,
            KLUNKERKRANICH_LIMITATIONS,
            KOEPI_LIMITATIONS,
            KOMOEDIE_AM_KURFUERSTENDAMM_LIMITATIONS,
            KOMOEDIE_ERNST_REUTER_SAAL_LIMITATIONS,
            KREUZWERK_LIMITATIONS,
            KONRAD_TOENZ_LIMITATIONS,
            KUEHLSPOT_LIMITATIONS,
            KUGELBAR_LIMITATIONS,
            KW_INSTITUTE_LIMITATIONS,
            KULTURGIESSEREI_LIMITATIONS,
            KULTURHAUS_ALTE_SCHULE_LIMITATIONS,
            KULTURHAUS_BABELSBERG_LIMITATIONS,
            KULTURHAUS_SPANDAU_LIMITATIONS,
            LARK_LIMITATIONS,
            LABSAAL_LIMITATIONS,
            LEOPOLD_BLOOM_LIMITATIONS,
            LIDO_LIMITATIONS,
            LINDENPARK_LIMITATIONS,
            LIQUIDROM_LIMITATIONS,
            LOGE_LIMITATIONS,
            LUX_LIMITATIONS,
            MAAYA_LIMITATIONS,
            MADAME_CLAUDE_LIMITATIONS,
            MAD_MONKEY_ROOM_LIMITATIONS,
            MARMORBAR_LIMITATIONS,
            MATRIX_LIMITATIONS,
            MAXIM_GORKI_THEATER_LIMITATIONS,
            MAXXIM_LIMITATIONS,
            M_BIA_LIMITATIONS,
            MEHRINGHOF_LIMITATIONS,
            MEIN_FREUND_HARVEY_LIMITATIONS,
            METROPOL_LIMITATIONS,
            MIGAS_LIMITATIONS,
            MIKROPOL_LIMITATIONS,
            MINIMAL_BAR_LIMITATIONS,
            MODUS_LIMITATIONS,
            MONARCH_LIMITATIONS,
            MONSTER_RONSONS_LIMITATIONS,
            MORPHINE_LIMITATIONS,
            NACHTKLUB_808_LIMITATIONS,
            NEUE_KAMMERSPIELE_LIMITATIONS,
            NEUE_ZUKUNFT_LIMITATIONS,
            NEUKOELLNER_OPER_LIMITATIONS,
            OHM_LIMITATIONS,
            OLYMPIASTADION_LIMITATIONS,
            ORANGERIE_LIMITATIONS,
            ORANGERIE_ORANIENBURG_LIMITATIONS,
            ORANIA_LIMITATIONS,
            ORWOHAUS_LIMITATIONS,
            PALOMA_LIMITATIONS,
            PANDA_PLATFORMA_LIMITATIONS,
            PANKE_LIMITATIONS,
            PARKAUE_LIMITATIONS,
            PARKDECK_LIMITATIONS,
            PAS_LIMITATIONS,
            PASSIONSKIRCHE_LIMITATIONS,
            PASTICHE_LIMITATIONS,
            PETER_EDEL_LIMITATIONS,
            PFEFFERBERG_HAUS_13_LIMITATIONS,
            PFEFFERBERG_THEATER_LIMITATIONS,
            PIRATES_LIMITATIONS,
            PIRSCHHEIDE_LIMITATIONS,
            PLANETARIUM_LIMITATIONS,
            PKH_WAREHOUSE_LIMITATIONS,
            PRIVATCLUB_LIMITATIONS,
            PUNCHLINE_LIMITATIONS,
            QUASIMODO_LIMITATIONS,
            QUATSCH_LIMITATIONS,
            RADIALSYSTEM_LIMITATIONS,
            RAMBAZAMBA_LIMITATIONS,
            RATIBORTHEATER_LIMITATIONS,
            RENAISSANCE_THEATER_LIMITATIONS,
            RENATE_LIMITATIONS,
            RICHTEN25_LIMITATIONS,
            RITTER_BUTZKE_LIMITATIONS,
            ROADRUNNER_LIMITATIONS,
            ROSA_LIMITATIONS,
            SAALCHEN_LIMITATIONS,
            SCALA_LIMITATIONS,
            SCHAUBUEHNE_LIMITATIONS,
            SCHEINBAR_LIMITATIONS,
            SCHLOSSPARK_THEATER_LIMITATIONS,
            SCHOKOLADEN_LIMITATIONS,
            SHOWFENSTER_LIMITATIONS,
            SILENT_GREEN_LIMITATIONS,
            SISYPHOS_LIMITATIONS,
            SLAPD_LIMITATIONS,
            SLAUGHTERHOUSE_LIMITATIONS,
            SO36_LIMITATIONS,
            SODA_LIMITATIONS,
            SOPHIENSAELE_LIMITATIONS,
            SOULCAT_LIMITATIONS,
            SPEAKEAZY_LIMITATIONS,
            SPEICHES_LIMITATIONS,
            SPINDLER_KLATT_LIMITATIONS,
            STACHELSCHWEINE_LIMITATIONS,
            STADTHALLE_FALKENSEE_LIMITATIONS,
            STADTKLUBHAUS_HENNIGSDORF_LIMITATIONS,
            STUDIO_IIII_LIMITATIONS,
            SUPAMOLLY_LIMITATIONS,
            SURPRISE_LIMITATIONS,
            TAUSEND_LIMITATIONS,
            TD_BERLIN_LIMITATIONS,
            TEMPODROM_LIMITATIONS,
            THEATERSCHIFF_POTSDAM_LIMITATIONS,
            THEATER_DER_KLEINEN_FORM_LIMITATIONS,
            THEATER_IM_DELPHI_LIMITATIONS,
            THEATER_JARO_LIMITATIONS,
            THE_CLOUD_LIMITATIONS,
            THE_DOOR_LIMITATIONS,
            THE_PLAYCE_LIMITATIONS,
            THE_WALL_LIMITATIONS,
            TIFFANY_CLUB_LIMITATIONS,
            TIPI_AM_KANZLERAMT_LIMITATIONS,
            TORHAUS_BERLIN_LIMITATIONS,
            TRESOR_LIMITATIONS,
            T_WERK_LIMITATIONS,
            UBER_ARENA_LIMITATIONS,
            UBER_EATS_MUSIC_HALL_LIMITATIONS,
            UFA_FABRIK_LIMITATIONS,
            URANIA_LIMITATIONS,
            URBAN_SPREE_LIMITATIONS,
            VELOMAX_LIMITATIONS,
            VOID_CLUB_LIMITATIONS,
            VOLKSBUEHNE_LIMITATIONS,
            WABE_LIMITATIONS,
            WALDBUEHNE_LIMITATIONS,
            WASCHHAUS_LIMITATIONS,
            WEEKEND_LIMITATIONS,
            WELTWIRTSCHAFT_LIMITATIONS,
            WIENER_BLUT_LIMITATIONS,
            WILD_AT_HEART_LIMITATIONS,
            WINTERGARTEN_LIMITATIONS,
            WUEHLMAEUSE_LIMITATIONS,
            WUHLHEIDE_LIMITATIONS,
            YAAM_LIMITATIONS,
            YORCKSCHLOESSCHEN_LIMITATIONS,
            Z_BAR_LIMITATIONS,
            ZEBRANO_THEATER_LIMITATIONS,
            ZENNER_LIMITATIONS,
            ZIG_ZAG_HALL_LIMITATIONS,
            ZIG_ZAG_JAZZ_CLUB_LIMITATIONS,
            ZIMMER_16_LIMITATIONS,
            ZIRKUS_MOND_LIMITATIONS,
            ZITA_CLUB_LIMITATIONS,
            ZITADELLE_LIMITATIONS,
            ZKU_LIMITATIONS,
            ZOSCH_LIMITATIONS,
            ZUR_KLAPPE_LIMITATIONS
        )

    /** What [source] does not publish. Empty for a source with nothing to declare. */
    fun forSource(source: EventSource): List<AcceptedLimitation> = declarations.filter { source in it.sources }.flatMap { it.limitations }

    /**
     * [source]'s [VenueLimitations.houseGenre] for an event of [eventType], or null. A screening,
     * an exhibition, a reading, a quiz or a comedy night at a techno club is not a techno night, so it gets none.
     * A declaration with [VenueLimitations.houseGenreTypes] gives it to those types only.
     */
    fun houseGenre(
        source: EventSource,
        eventType: String?
    ): String? =
        declarations
            .firstOrNull { source in it.sources }
            ?.takeIf { declaration ->
                eventType != null &&
                    eventType !in NON_MUSIC_TYPES &&
                    declaration.houseGenreTypes?.let { types -> types.any { it.name == eventType } } != false
            }?.houseGenre

    /** [events] with [source]'s house genre filled in where an event names no genre of its own. */
    fun withHouseGenre(
        source: EventSource,
        events: List<ScrapedEvent>
    ): List<ScrapedEvent> =
        events.map { event ->
            if (event.genre != null || !event.houseDefaultsApply) event else houseGenre(source, event.eventType)?.let { event.copy(genre = it) } ?: event
        }

    /** [source]'s [VenueLimitations.houseLanguage], or null for a venue that states none. */
    fun houseLanguage(source: EventSource): SpokenLanguage? = declarations.firstOrNull { source in it.sources }?.houseLanguage

    /**
     * [events] carrying [source]'s house language. Only a fallback: `detectSpokenLanguages` uses it
     * last, for a language type, where the event's own text names no language.
     */
    fun withHouseLanguage(
        source: EventSource,
        events: List<ScrapedEvent>
    ): List<ScrapedEvent> =
        houseLanguage(source)?.let { language -> events.map { if (it.houseDefaultsApply) it.copy(houseLanguage = language) else it } } ?: events

    /** [events] with [source]'s house genre and house language, as the import stores them. */
    fun withHouseDefaults(
        source: EventSource,
        events: List<ScrapedEvent>
    ): List<ScrapedEvent> = withHouseLanguage(source, withHouseGenre(source, events))

    /** The house genre of each source that declares one, keyed by [EventSource] name (`event_source.source_type`). */
    val houseGenres: Map<String, String> by lazy {
        declarations.flatMap { declaration -> declaration.houseGenre?.let { genre -> declaration.sources.map { it.name to genre } }.orEmpty() }.toMap()
    }

    /**
     * The genre families each source's house genre maps to, keyed by [EventSource] name (`event_source.source_type`).
     * `VenueProgrammeStore` keeps these families without the event thresholds: the house genre is already a
     * judgement about the whole programme, and a short season can leave too few tagged events to show it (#2389).
     */
    val houseFamilies: Map<String, List<String>> by lazy {
        declarations
            .flatMap { declaration ->
                val families = normalizeGenre(declaration.houseGenre, logUnknown = false).mapNotNull { genreFamily(SlugGenerator.slugify(it))?.slug }.distinct()
                if (families.isEmpty()) emptyList() else declaration.sources.map { it.name to families }
            }.toMap()
    }

    private val NON_MUSIC_TYPES = setOf(EventType.SCREENING, EventType.EXHIBITION, EventType.READING, EventType.QUIZ, EventType.COMEDY).map { it.name }

    /**
     * The aspects a stored source declares, by its `event_source.source_type`. Empty for a type no
     * [EventSource] names. The data-quality gate (#3195) and the field-coverage check (#4797) skip these.
     */
    fun declaredAspects(sourceType: String): Set<LimitedAspect> =
        EventSource.entries
            .firstOrNull { it.name == sourceType }
            ?.let { source -> forSource(source).map { it.aspect }.toSet() }
            .orEmpty()
}
