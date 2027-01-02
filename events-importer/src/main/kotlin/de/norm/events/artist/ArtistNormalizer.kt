package de.norm.events.artist

import de.norm.events.common.deshoutWord
import de.norm.events.common.foldTypedApostrophes
import de.norm.events.common.isCapitals
import de.norm.events.common.isMixedCase
import de.norm.events.common.isStyledInitialism
import de.norm.events.common.toNfc
import de.norm.events.common.withoutInvisibleFormatChars
import de.norm.events.slug.SlugGenerator

// Artist-name canonicalization for the scraper pipeline.
//
// The same act is written many ways across venue websites ("GREEN LUNG", "Green Lung"). Slugs are
// case-insensitive, so these already resolve to one artist row — but whichever import creates the
// row first also fixes its *display name*, so an act can be stored SHOUTING forever.
// [canonicalArtistName] de-shouts the name to a stable display form before it is persisted.
//
// Unlike promoters, the transform is casing-only, beside one apostrophe fold
// ([foldTypedApostrophes]) and the NFC composition (#6175): no word is ever stripped, because every word in a
// band name can be load-bearing ("The The", "Wolf Alice", "Arcade Fire Concerts"). Each shouted
// ALL-CAPS word is title-cased by [deshoutWord], which `common` shares with the promoter
// normalizer and which documents the tokens it leaves alone. Two rules read the whole name rather
// than one token:
//   - a name that is a *single* short all-caps token ("JJ", "MØ"), or one of up to five capitals
//     without a vowel ("CCTV", "TZK"), is an initialism far more often than a shouted word, and
//     [isStyledInitialism] keeps it verbatim, reading its letters alone (`D@W`). A short word inside a longer
//     shouted name still de-shouts ("WARS OF ATTRITION" -> "Wars of Attrition");
//   - a name with a mixed-case word ([isMixedCase]) is not shouted, so a lone all-caps word in it
//     is an initialism and stays as written ("HB&P Soundsystem", "ABF & Friends", #3507). Two
//     all-caps words side by side are still a shouted name: "Kai & Funky von TON STEINE SCHERBEN"
//     stores "Ton Steine Scherben". A token without letters ("&") does not separate them. A mixed-case
//     token keeps its styling beside any neighbour: "MC FLOW-matic" stays as written (#6506).

/**
 * Returns the de-shouted display form of an artist [raw] name (see file header), composed to NFC
 * so `Núria` with a combining accent is stored as the one written with `ú` (#6175),
 * then applies any curated [NAME_CORRECTIONS] entry. Algorithmically casing-only:
 * no words are added or removed except by an explicit correction. Falls back to the
 * trimmed input when normalization would leave nothing.
 */
fun canonicalArtistName(raw: String): String {
    val trimmed =
        raw
            .toNfc()
            .withoutInvisibleFormatChars()
            .trim()
            .foldTypedApostrophes()
    val tokens = trimmed.split(WHITESPACE_REGEX).filter { it.isNotBlank() }
    val canonical =
        if (tokens.size == 1 && tokens[0].isStyledInitialism()) {
            tokens[0]
        } else {
            tokens.deshoutBilling().joinToString(" ").ifBlank { trimmed }
        }
    return NAME_CORRECTIONS[canonical.normalizedKey()] ?: canonical
}

/** The tokens of a billing, de-shouted except for a lone all-caps word or a mixed-case word in a mixed-case billing (file header). */
private fun List<String>.deshoutBilling(): List<String> {
    if (none { it.isMixedCase() }) return map { it.deshoutWord() }
    val worded = indices.filter { index -> this[index].any(Char::isLetter) }
    return mapIndexed { index, token ->
        val position = worded.indexOf(index)
        val neighbours = listOfNotNull(worded.getOrNull(position - 1), worded.getOrNull(position + 1))
        val shoutedRun = position >= 0 && !token.isMixedCase() && neighbours.any { this[it].isCapitals() }
        if (shoutedRun) token.deshoutWord() else token
    }
}

/**
 * The slug an artist [name] resolves to: a [SOURCE_ARTIST_SLUG_OVERRIDES] entry for the event's [sourceId], an
 * [ARTIST_SLUG_OVERRIDES] entry, or the slug of its canonical name. Every place that turns an artist name into a
 * slug goes through here, or the import and the admin API disagree. The admin API passes no [sourceId].
 */
fun artistSlugFor(
    name: String,
    sourceId: String? = null
): String {
    val canonical = canonicalArtistName(name)
    val key = canonical.lowercase()
    val scoped = sourceId?.let { SOURCE_ARTIST_SLUG_OVERRIDES[it.substringBefore(':') + ':']?.get(key) }
    return scoped ?: ARTIST_SLUG_OVERRIDES[key] ?: SlugGenerator.slugify(canonical)
}

/** The `sourceId` prefixes that [SOURCE_ARTIST_SLUG_OVERRIDES] scopes an entry to, for the test that pins each to a source. */
internal val sourceScopedArtistSlugPrefixes: Set<String> get() = SOURCE_ARTIST_SLUG_OVERRIDES.keys

/** Whether an override entry maps a name to [slug]. The entry reserves the slug before the import makes its row. */
internal fun isReservedArtistSlug(slug: String): Boolean = slug in ARTIST_SLUG_OVERRIDES.values || SOURCE_ARTIST_SLUG_OVERRIDES.values.any { slug in it.values }

/** Whether [name] keys onto a [NAME_CORRECTIONS] entry, which changes its letters by design; the property test skips it. */
internal fun hasArtistNameCorrection(name: String): Boolean = name.normalizedKey() in NAME_CORRECTIONS

/**
 * A second act whose name folds to a slug another act holds, mapped to a slug of its own (#2942).
 *
 * The key is the canonical name in lower case, accents kept. That is what separates `Göre` from `Gore`, which
 * [SlugGenerator] folds to one slug. Names that are exactly identical go to [SOURCE_ARTIST_SLUG_OVERRIDES].
 *
 * The act already stored keeps the plain slug, so no published URL moves. An entry names both acts' sources in its
 * comment. It ships with a data migration when a past event links the wrong act: the next import relinks every upcoming
 * event, but never a past one. Artists only: no promoter clash is known.
 */
private val ARTIST_SLUG_OVERRIDES: Map<String, String> =
    mapOf(
        // The German band Göre, billed by Monarch (kottimonarch.de). The US band Gore, billed by UFO im Velodrom
        // beside I Prevail, keeps `gore`.
        "göre" to "goere",
        // The Hamburg act moé, billed in concert by Maschinenhaus (V272). The DJ `moe.`, billed by Gretchen, migas and
        // Renate, keeps `moe`.
        "moé" to "moe-2"
    )

/**
 * A second act with exactly the same name as another, sent to a row of its own by the source that bills it (#2954).
 *
 * The outer key is the `sourceId` prefix of the billing source (`admiralspalast:`), the inner one the canonical name in
 * lower case. A scoped entry wins over an [ARTIST_SLUG_OVERRIDES] entry. The same rules apply as there: the act stored
 * first keeps the plain slug, the other takes a `-2` suffix (the venue's name when several do), the comment names
 * both acts' sources, and a past event that links the wrong act needs a data migration. A source that bills both acts
 * cannot be told apart here.
 *
 * An entry can also go the other way: it sends a source's short billing to the row of the act it means, where a
 * [NAME_CORRECTIONS] entry would catch every act of that name at every venue.
 */
private val SOURCE_ARTIST_SLUG_OVERRIDES: Map<String, Map<String, String>> =
    mapOf(
        // Dieter "Maschine" Birr, the former Puhdys singer, at Admiralspalast. The resident DJ Maschine at Der Weiße
        // Hase keeps `maschine` (#3856).
        "admiralspalast:" to mapOf("maschine" to "maschine-2"),
        // The opera act `V.` in OHM's LA CASITA line-up (V229). The dark-wave act `V` at Schokoladen and Lido keeps `v`,
        // and the dot folds away in the slug.
        "ohm:" to mapOf("v." to "v-2"),
        // The hard-techno DJ `Vero_` at VOID Club (V255). The Berlin rapper Vero, billed at ÆDEN and Ritter Butzke, keeps
        // `vero`. The club also bills DJ Dreadnought without `DJ `, a bare name any other act can take (V392, #7954).
        "void_club:" to mapOf("vero_" to "vero-2", "dreadnought" to "dj-dreadnought"),
        // Alte Kantine bills DJ Toxic both ways on its Meagapearls night, and `toxic` is as bare a name (V392, #7954).
        "alte_kantine:" to mapOf("toxic" to "dj-toxic"),
        // The Chicago band Wilco at Huxleys (V280), whose concert moved to the Tempodrom (V322). The DJ Wilco, billed by
        // Frannz Club and Der Weiße Hase, keeps `wilco`.
        "huxleys:" to mapOf("wilco" to "wilco-2"),
        "tempodrom:" to mapOf("wilco" to "wilco-2"),
        // Crack Bellmer bills the DJ `The Kiss` of Der Weiße Hase as `Kiss`, beside the same two acts (V322). The band
        // Kiss at any other venue keeps `kiss`.
        "crack_bellmer:" to mapOf("kiss" to "the-kiss"),
        // Frannz Club bills DJ Bensh also as `BENSH`, the name of a Berlin singer, and Ritter Butzke bills DJ Zugzwang as
        // `ZUGZWANG`, the name of a Florence neofolk group (V415). Each at any other venue keeps the bare slug.
        "frannz:" to mapOf("bensh" to "dj-bensh"),
        "ritter_butzke:" to mapOf("zugzwang" to "dj-zugzwang"),
        // Four DJs billed as `Boris`, a row per club until one proves to be another (V351, V365, #6530). The Japanese
        // band Boris, billed by Bi Nuu, keeps `boris` and its links.
        // DJ Storm of Metalheadz, whom Gretchen bills too (V417, #7977). The party DJ of Matrix and MAXXIM keeps `dj-storm`.
        "berghain:" to mapOf("boris" to "boris-berghain", "dj storm" to "dj-storm-2"),
        "gretchen:" to mapOf("dj storm" to "dj-storm-2"),
        "der_weisse_hase:" to mapOf("boris" to "boris-weisser-hase"),
        "duncker:" to mapOf("boris" to "boris-duncker"),
        "golden_gate:" to mapOf("boris" to "boris-golden-gate"),
        // The New York rapper MIKE at Bi Nuu (event 20480). The rapper `MIKE.` that Hole 44 billed first keeps `mike`.
        "binuu:" to mapOf("mike" to "mike-2"),
        // The 60s power-pop band Spy at Schokoladen, and the US hardcore band SPY at Neue Zukunft beside Combust (V388,
        // #7275). The resident DJ Spy of Duncker's "Independent Tanzmusik" keeps `spy`.
        "schokoladen:" to mapOf("spy" to "spy-2"),
        "neue_zukunft:" to mapOf("spy" to "spy-3")
    )

/**
 * Known spelling/spacing variants of one act, keyed on the [normalizedKey] of the
 * de-shouted name and mapped to the spelling to display.
 *
 * This is the *only* way a word is ever changed here: the casing rules above cannot fold
 * a variant that differs by a space or a hyphen, because doing so algorithmically is
 * unsafe for band names. The key is punctuation- and space-insensitive, so one entry
 * covers every spacing variant with the same letters.
 *
 * Only add an entry when the two spellings are unambiguously the **same act** — this
 * merges artist entities, so a wrong entry silently collapses two real acts into one.
 * A same-letters coincidence is not enough: "Paul K" (a DJ billed at Ritter Butzke) and
 * "Paulk" (a live act at Badehaus) share a key and are deliberately *not* folded.
 */
private val NAME_CORRECTIONS: Map<String, String> =
    mapOf(
        // The Berlin punk band, written "OXO86" by one venue and "Oxo 86" by another. Its digit
        // keeps it out of the de-shouter (a stylised token), so the two spellings never converge.
        "oxo86" to "Oxo 86",
        // Stylisations the de-shouter cannot tell from a shouted word (#2082). A colon is not a
        // rule of its own: `KOS:MO` and `RE:NI` would come out no better.
        "ccosmo" to "CCOSMO",
        "formatb" to "Format:B",
        // The act writes its name in capitals, and ESNS, festivalinfo.nl and Säälchen bill it so (#3623).
        "micha" to "MICHA",
        // The Waldbühne bills a co-headline tour by surnames alone: "MAFFAY + OERDING".
        "maffay" to "Peter Maffay",
        "oerding" to "Johannes Oerding",
        // One DJ billed with and without the prefix: the same club, or the same scene at two (/artist-cleanup).
        "djbenwashington" to "Ben Washington",
        "djbuttchin" to "Buttchin",
        "djdannyd" to "Danny D",
        "djsterni" to "Sterni",
        "sterni" to "Sterni",
        "djtroymytea" to "Troy Mytea",
        "djallynx" to "Allynx",
        "djeggsdelicious" to "Eggs Delicious",
        "djlobotomy" to "Lobotomy",
        "djdonrogall" to "Don Rogall",
        // These acts bill themselves with the prefix on their own profiles.
        "schmolli" to "DJ Schmolli",
        "trustthegirl" to "DJ Trust.The.Girl",
        "littlea" to "DJ Little A",
        "djlittlea" to "DJ Little A",
        "deenoeree" to "DJ DeeNoeRee",
        // Acts that write their name on their own Instagram profile, which two venues spell two ways.
        "djbowtanic" to "BOW-tanic",
        "djfuckshimself" to "DJ Fucks Himself",
        "sundara" to "Sun Dara",
        "zickekuh" to "Zickekuh",
        "peelingflesh" to "PeelingFlesh",
        // One act spaced two ways (V392): Lotte Ahoi plays beside both NeoBeos, Golden Gate bills both Bonjour Bens,
        // Klunkerkranich both fatlips. NeoBeo and Bonjour Ben as their own profiles write them.
        "neobeo" to "NeoBeo",
        "bonjourben" to "Bonjour Ben",
        "fatlip" to "fatlip",
        // The same, decided by the operator (V415): Yorckschlösschen adds `The` to the swing band, and KitKatClub spaces the
        // psytrance DJ that [119] bills as one word.
        "thetimeragdepartment" to "Time Rag Department",
        "futuremoon" to "Futuremoon",
        // One act, spaced two ways by two venues.
        "bluesky" to "Blue Sky",
        "plattenpia" to "Platten Pia",
        "deanishome" to "DEANisHOME",
        "djoy" to "D'Joy",
        "traumamia" to "Trauma Mia",
        "limboboys" to "Limbo Boys",
        "uppercuts" to "The Uppercuts",
        "darktenor" to "The Dark Tenor",
        // 8MM Bar's 8MM Fest line-up adds a stray word to the Bangkok trio that ACUD bills as Makara (#4403).
        "makaramarcel" to "Makara",
        // KitKatClub and Lindenpark put the act's crew or band in brackets after its name.
        "kj11knallspielbelgium" to "KJ.11",
        "ankehachfeldmilamar" to "Anke Hachfeld",
        // One-word acts that write their name in capitals, as their venue's own prose and MusicBrainz do. Each has a
        // vowel, so no rule tells it from a shouted word, and `SIND` and `CAVE` are words inside other names.
        "muna" to "MUNA",
        "naft" to "NAFT",
        "jas" to "JAS",
        "rian" to "RIAN",
        "røry" to "RØRY",
        "tära" to "TÄRA",
        "sind" to "SIND",
        "rapk" to "RAPK",
        "unnv" to "UNNV",
        "jud" to "JUD",
        "cave" to "CAVE",
        "emf" to "EMF",
        "dosis" to "DOSIS",
        // Wild at Heart's German punk band, billed `"WHAT" (Punk-Rock - D)`.
        "what" to "WHAT",
        // Spellings the de-shouter cannot reach: Huxleys' `MR. HURLEY UND DIE PULVERAFFEN`, Neue Zukunft's `D*B*S`,
        // and Orwohaus's `TOKTOK VS. SOFFY O`, each written as MusicBrainz and the act's own prose write it.
        "mrhurleyunddiepulveraffen" to "Mr. Hurley & Die Pulveraffen",
        "dbs" to "DxBxSx",
        "toktokvssoffyo" to "Toktok vs. Soffy O.",
        // One act stored twice, which the operator confirmed (/artist-cleanup): Der Weiße Hase's techno
        // nights, KitKat's Symbiotikka residents, one Eschschloraque night billing both, Zig Zag with and without
        // `The`, and Beate Uwe dropping the apostrophe.
        "dontom" to "Don Tom",
        "ladybird" to "LadyBird",
        "djmoe" to "M.O.E.",
        "djangoreinhardtorchestra" to "The Django Reinhardt Orchestra",
        "ravedamor" to "Rave d’Amor",
        // The same, decided by the operator (V225): one DJ billed with and without `DJ `, and one act spelled with
        // and without a space. `DJ Rokit` and `DJ PayPaul` stay apart on purpose.
        "djoberstpanizza" to "Oberst Panizza",
        "djjonaspoppe" to "Jonas Poppe",
        "djginadorio" to "Gina d'Orio",
        "djlarsvegas" to "Lars Vegas",
        "djmanubeatz" to "Manu Beatz",
        "djmissparker" to "Miss Parker",
        "djtestbild" to "Testbild",
        "muffcase" to "Muff Case",
        "lushlab" to "Lush Lab",
        "traumtrax" to "TraumTrax",
        "rifraf" to "Rif Raf",
        // The same, decided by the operator (V229). Wild at Heart prints both `DJ Louie Wray` and `DJs Peter + Louie Wray`.
        "djlouiewray" to "Louie Wray",
        "panamamama" to "Panama Mama",
        // The same, decided by the operator (V244): Soda's residents with and without `DJ `, one rare name at Renate and
        // Eschschloraque, and Hafenbar, Gretchen and VOID each billing one act two ways.
        "djdefjam" to "Defjam",
        "djbat" to "Bat",
        "djselektamik" to "Selekta Mik",
        "djangelicsintesis" to "Angelic Sintesis",
        "djhaukepauke" to "DJ HaukePauke",
        "djhighscore" to "High Score",
        "rabbigreen" to "Rabbi Green",
        // The same, decided by the operator (V279): Frannz, MAXXIM and Eschschloraque each billing one DJ with and without
        // `DJ `, Renate and MAXXIM spacing a name two ways, and one rare name at Kreuzwerk and Tresor.
        "djheymycommander" to "Hey my Commander",
        "djstan" to "Stan",
        "djmig" to "Mig",
        "djisamelnagera" to "Isamel Nagera",
        "djonef" to "DJ One F",
        "djbarox" to "Barox",
        "youngoldmann" to "youngoldmann",
        "elliephunk" to "elliephunk",
        "djvolvox" to "Volvox",
        // The same, decided by the operator (V286): Badehaus's title misspells the rapper that Bi Nuu bills the same night,
        // Schlot and LabSaal space one big band two ways, and Club OST and Lokschuppen bill one Polyamor DJ two ways.
        // `DJ Amuze` and `Amuze` stay apart on purpose.
        "jugoürgens" to "Jugo Ürdens",
        "bigbandkameleon" to "Bigband Kameleon",
        "satysfyre" to "Satys Fyre",
        // The same, decided by the operator (V322): 808 and Bi Nuu, Der Weiße Hase alone and with Crack Bellmer, Soulcat and
        // Konrad Tönz, two hand entries, and ÆDEN and migas each write one DJ two ways.
        "21vibez" to "21Vibez",
        "2f4rgone" to "2F4RGONE",
        "amok77" to "DJ Amok77",
        "jaykosy" to "JayKosy",
        "djyumyum" to "DJ YumYum",
        "rabibtiátable" to "Rabibti à table",
        "eleptic" to "e.leptic",
        // Frannz bills `JULIAN TSF`, and the de-shouter would write the initials `Tsf` (#5299).
        "juliantsf" to "Julian TSF",
        // Hafenbar bills its DJ with and without the full stops (#7070).
        "djupek" to "DJ U.P.E.K",
        // Ballhaus Spandau writes the initials in capitals; the de-shouter would lower them (event 22494).
        "djogb" to "DJ OGB",
        // The silent-film pianist: the Distel bills `Stephan v. Bothmer`, the Wühlmäuse the full title.
        "stephanvbothmer" to "Stephan Graf von Bothmer",
        "stephangrafvbothmer" to "Stephan Graf von Bothmer",
        // The Swedish band: the Uber Eats Music Hall bills it `Vildjharta`, its own spelling is `Vildhjarta` (#7428).
        "vildjharta" to "Vildhjarta",
        // Zur Klappe's title drops the `e` of the DJ whom Weekend bills and who spells it `Pascale` (event 22771).
        "pascalvoltaire" to "Pascale Voltaire",
        // Sisyphos bills the act both as `Click Click` and as `Click | Click`, Hoppetosse with the bar (#7978).
        "clickclick" to "Click Click"
    )

/** Lowercased, punctuation- and space-free lookup key for a name. */
private fun String.normalizedKey(): String = lowercase().replace(NON_WORD_REGEX, "")

/**
 * Everything but a letter of any script, the accent on it and a digit. A key that dropped `τέσ` from `τέσemfνπ` would
 * match the `emf` correction (#4611).
 */
private val NON_WORD_REGEX = Regex("""[^\p{L}\p{M}\p{N}]""")

private val WHITESPACE_REGEX = Regex("""\s+""")
