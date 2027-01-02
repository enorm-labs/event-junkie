package de.norm.events.genretag

import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class DescriptionGenresTest {
    @Test
    fun `known genre words are read in order of mention`() {
        descriptionGenres("Eine Nacht voller Techno und Drum & Bass, dazu etwas Jazz.") shouldBe listOf("Techno", "Drum & Bass", "Jazz")
    }

    // #5857: a description may carry the Markdown subset.
    @Test
    fun `reads the words of a description with headings and emphasis`() {
        descriptionGenres("## Line-up\n\nEine Nacht voller **Techno** und _Drum & Bass_.") shouldBe listOf("Techno", "Drum & Bass")
    }

    @Test
    fun `a ceilidh is Folk (event 22841)`() {
        descriptionGenres("Ein Ceilidh war traditionell eine soziale Zusammenkunft, getanzt wird zu Livemusik.") shouldBe listOf("Folk")
    }

    @Test
    fun `a two-word genre is one genre`() {
        descriptionGenres("Classic hip hop and punk rock all night") shouldBe listOf("Hip-Hop", "Punk")
    }

    @Test
    fun `two genres a comma separates are no two-word genre`() {
        // Event 15934, Treptow at SO36, was tagged Indie-Punk.
        descriptionGenres("Indie, Punk und Pop mit trockenem Humor und unaufgeregtem Optimismus.") shouldBe listOf("Indie", "Punk", "Pop")
    }

    @Test
    fun `an avant-garde pop act is Pop`() {
        // Event 14886, Sophe at Kulturhaus Insel, had no genre: the hyphenated word is one key. Its breakbeats are a style too (#5592).
        descriptionGenres(
            "SOPHE macht Avantgarde-Pop, der Erinnerungen nicht einfach konserviert.\nBreakbeats treffen auf 80er-Synths, jazzige Arrangements."
        ) shouldBe listOf("Pop", "Breakbeat")
        descriptionGenres("An avant-pop trio from Leipzig") shouldBe listOf("Pop")
    }

    @Test
    fun `Popmusik is Pop`() {
        // Event 16038, Prêt-à-danser at Tiffany Club, had no genre: its subtitle names the style.
        descriptionGenres("deutsch-französische Popmusik") shouldBe listOf("Pop")
    }

    @Test
    fun `a hyphenated word whose last part is a genre gives that genre`() {
        // Event 14991, Fliegende Haie at Kulturhaus Insel, had no genre.
        descriptionGenres("Der Haie-Hyperpop ist seit der letzten Tour 2025 düsterer geworden, doch live energiegeladen wie eh und je.") shouldBe
            listOf("Hyperpop")
        descriptionGenres("Ein Abend mit Garagen-Punk aus Leipzig") shouldBe listOf("Punk")
    }

    @Test
    fun `a hyphenated word gives nothing for a genre in its first part, a dance night or a trip`() {
        descriptionGenres("Eine Rock-Legende kommt zurück, dazu ein Pop-Up-Store im Foyer.").shouldBeEmpty()
        descriptionGenres("Danach wird bei der Kinder-Disco getanzt.").shouldBeEmpty()
        descriptionGenres("Tales of cross-country greyhound trips").shouldBeEmpty()
    }

    @Test
    fun `a genre word ending in -sound or -artig gives the genre`() {
        // Event 14992, OVE at Kulturhaus Insel, had no genre.
        descriptionGenres(
            "Die Stücke wurden live eingespielt, sodass schrabbeliger Indiesound, verzerrte Gitarren und warme Synthesizer immer wieder " +
                "in krautrockartige, verspielte Auswüchse münden."
        ) shouldBe listOf("Indie", "Krautrock")
        descriptionGenres("Ein jazzartiger Abend, ganz großartig, mit viel Sound.") shouldBe listOf("Jazz")
    }

    @Test
    fun `a genre in a support or guest clause is skipped`() {
        descriptionGenres("Indie pop from Leipzig. Support for a metal band.").shouldBe(listOf("Indie"))
        descriptionGenres("Jazz quartet, Support von einer Punk-Band") shouldBe listOf("Jazz")
        descriptionGenres("Folk duo plus a reggae DJ") shouldBe listOf("Folk")
        descriptionGenres("Soul night with special guest from the techno scene") shouldBe listOf("Soul")
        descriptionGenres("Blues trio + metal openers") shouldBe listOf("Blues")
    }

    @Test
    fun `a vocabulary word that prose uses in another sense is skipped`() {
        descriptionGenres("Bands from around the world in the Opera House, the party is in full swing").shouldBeEmpty()
        descriptionGenres("An experimental film about the Berlin techno scene") shouldBe listOf("Techno")
        descriptionGenres("Experimental theatre with live music").shouldBeEmpty()
        descriptionGenres("A downbeat comedy about a band on tour").shouldBeEmpty()
        // Events 166, 754 and 3342 took a Top40 tag from a chart placing.
        descriptionGenres("Eine unausweichliche Präsenz in den Top 40 einbrachte").shouldBeEmpty()
        descriptionGenres("They scored 13 UK Top 40 singles").shouldBeEmpty()
        descriptionGenres("Ambient and down tempo sets by the pool") shouldBe listOf("Ambient", "Downtempo")
    }

    @Test
    fun `industrial in prose is an adjective, not a genre`() {
        // #5089: feeble little horse at Kantine am Berghain, a noise-pop act, was tagged Industrial.
        descriptionGenres("A study of a young woman born in the shadow of the Steel City’s industrial ghosts.").shouldBeEmpty()
        descriptionGenres("INDUSTRIAL GHOSTS OF THE STEEL CITY").shouldBeEmpty()
        descriptionGenres("Nach dem Studium der Industrial Engineering in Berlin wurde sie Musikerin.").shouldBeEmpty()
        descriptionGenres("Sie spielen in einer alten Industrial Halle.").shouldBeEmpty()
        descriptionGenres("Their sound is post-industrial.").shouldBeEmpty()
    }

    @Test
    fun `industrial beside a genre or a music word is a genre`() {
        descriptionGenres("A night of industrial techno") shouldBe listOf("Industrial", "Techno")
        descriptionGenres("A night of INDUSTRIAL TECHNO") shouldBe listOf("Industrial", "Techno")
        descriptionGenres("A night of Industrial-Techno") shouldBe listOf("Industrial", "Techno")
        descriptionGenres("Pioneers of industrial music") shouldBe listOf("Industrial")
        descriptionGenres("Twelve industrial metal songs and gale-force industrial pop") shouldBe listOf("Industrial", "Metal", "Pop")
        descriptionGenres("Industrial noise from Leeds") shouldBe listOf("Industrial")
        descriptionGenres("A fragile art folk with industrial touches") shouldBe listOf("Folk", "Industrial")
        descriptionGenres("Noise, Industrial, Drone") shouldBe listOf("Industrial")
        descriptionGenres("Drawing influence from 90s grunge and electro to industrial and dance-punk") shouldBe listOf("Industrial", "Punk")
        descriptionGenres("DJ-Set: Post-Punk, Batcave, Industrial, Electro") shouldBe listOf("Post-Punk", "Industrial")
        descriptionGenres("The fusion of metal, industrial, goth and pop") shouldBe listOf("Metal", "Industrial", "Pop")
        descriptionGenres("Fractured new wave, and industrial grime") shouldBe listOf("New Wave", "Industrial")
        descriptionGenres("Raw electronic energy and industrial/post punk textures") shouldBe listOf("Electronic", "Industrial", "Post-Punk")
        descriptionGenres("Sounds like: Industrial / Ambient") shouldBe listOf("Industrial", "Ambient")
    }

    @Test
    fun `footwork beside a genre or a music word is a genre, and juke always is`() {
        // #7736: TEKLIFE's night at Panke (event 22265) took no genre.
        descriptionGenres("Footwork and juke from Chicago") shouldBe listOf("Footwork")
        descriptionGenres("Chicago footwork music all night") shouldBe listOf("Footwork")
        descriptionGenres("Juke from the South Side") shouldBe listOf("Footwork")
        descriptionGenres("Footwork, Techno, Ambient") shouldBe listOf("Footwork", "Techno", "Ambient")
    }

    @Test
    fun `footwork in prose is a dance word, not a genre`() {
        descriptionGenres("The dancers show off their fast footwork on the stage.").shouldBeEmpty()
        descriptionGenres("Ein Workshop für Footwork und Koordination").shouldBeEmpty()
    }

    @Test
    fun `industrial in a German sentence counts beside a genre or a music word`() {
        descriptionGenres("Er gilt als eine der prägenden Kräfte hinter dem frühen Industrial Rock.") shouldBe listOf("Industrial", "Rock")
        descriptionGenres("Der Noise früher europäischer Industrial-Pioniere") shouldBe listOf("Industrial")
        descriptionGenres("Ein Abend zwischen Industrial und Noise") shouldBe listOf("Industrial")
        descriptionGenres("Eine Mischung aus Industrial Grooves und harten Riffs") shouldBe listOf("Industrial")
        descriptionGenres("Mit ihrem Projekt machen Planta Industrial bereits im Titel deutlich, worum es geht.").shouldBeEmpty()
    }

    @Test
    fun `a decade right before a genre is a genre, a decade in prose is not`() {
        // Bi Nuu, event 17273.
        descriptionGenres("y2k pop & queer anthems. Die besten 2000er Pop- und Queer-Hymnen. All night long 2000s pop") shouldBe listOf("2000s", "Pop")
        descriptionGenres("Eine Nacht mit 90s Hip Hop") shouldBe listOf("90s", "Hip-Hop")
        descriptionGenres("Played in bands since the 80s").shouldBeEmpty()
        descriptionGenres("In the 90s she moved to Berlin").shouldBeEmpty()
        descriptionGenres("The 80s, pop and rock") shouldBe listOf("Pop", "Rock")
    }

    @Test
    fun `a genre word inside a quoted title is skipped`() {
        descriptionGenres("Kingstar präsentiert: \"Whiskey Tango Foxtrot”, zurück zum Punk") shouldBe listOf("Punk")
        descriptionGenres("Ihr Album „Soul Kitchen“ ist Rock") shouldBe listOf("Rock")
        descriptionGenres("Their single ‘Disco Inferno’ and «Jazz Club» are rock songs") shouldBe listOf("Rock")
    }

    @Test
    fun `a band in a sounds-like list gives no genre, a genre item in it does`() {
        // #4359: event 2235 was tagged Disco by "Panic! At The Disco", event 3970 Soul by "De La Soul".
        descriptionGenres("The Home of Core\nAlternative // Nu Metal // PopPunk\nSounds like: Korn • Panic! At The Disco • Papa Roach") shouldBe
            listOf("Metal", "Punk")
        descriptionGenres("Sounds like: A tribe called quest, Nas, De La Soul, Gang Starr").shouldBeEmpty()
        // Event 2247: the list's own genre items count, its bands do not.
        descriptionGenres("Sounds like: 80s Party + Pop Hits, 70s Disco / Abba / Iggy Pop / Joy Division") shouldBe listOf("Pop", "Disco")
        descriptionGenres("We love: Iggy Pop").shouldBeEmpty()
    }

    @Test
    fun `two words that join into a key by accident are not a genre`() {
        // Events 13495 and MOJELA: "in die" was read as Indie.
        descriptionGenres("Am 7. Januar führt diese musikalische Reise in die Tausend.").shouldBeEmpty()
        descriptionGenres("Let's go a little further tonight").shouldBeEmpty()
        descriptionGenres("Indie Pop und Reisen in die Ferne") shouldBe listOf("Indie")
    }

    @Test
    fun `a decade the title bills as a party is a genre, a bare decade is not`() {
        // Events 13541 and 13511.
        titleDecadeGenres("80er/90er Party im Spiegelsaal", null) shouldBe listOf("80s", "90s")
        titleDecadeGenres("DANCING WITH TEARS IN YOUR EYES", "Die 80er Party - Tanzen wie früher") shouldBe listOf("80s")
        titleDecadeGenres("80'S & 90'S PARTY VOL. 2") shouldBe listOf("80s", "90s")
        titleDecadeGenres("Y2K 2000er-Party") shouldBe listOf("2000s")
        // Event 20140.
        titleDecadeGenres("Memories", "Die 2010er Party") shouldBe listOf("2010s")
        titleDecadeGenres("Hits of the 80s", "since the 90s").shouldBeEmpty()
        titleDecadeGenres("Silvester 2026 Party").shouldBeEmpty()
        titleDecadeGenres("70er Party").shouldBeEmpty()
    }

    @Test
    fun `a genre before a format noun in a hyphenated word is a genre`() {
        // Event 14719 at The Cloud and event 14771 at the Uber Eats Music Hall.
        descriptionGenres("Feiert mit uns eine letzte K-POP-Party in diesem Jahr!") shouldBe listOf("K-Pop")
        descriptionGenres("Das deutsche Techno-Produzenten-Duo bringt seinen Stil nach Berlin.") shouldBe listOf("Techno")
        descriptionGenres("Eine Jazz-Nacht mit Freunden") shouldBe listOf("Jazz")
        descriptionGenres("Die Bachata-Nacht im Ballsaal") shouldBe listOf("Latin")
        descriptionGenres("Eine Rock-Band aus Leipzig") shouldBe listOf("Rock")
        descriptionGenres("Die erste Indie-Pop-Night im Haus") shouldBe listOf("Indie")
    }

    @Test
    fun `a hyphenated word with no format noun, or with a key prose uses in another sense, gives no genre`() {
        descriptionGenres("Eine House-Party bei Freunden").shouldBeEmpty()
        descriptionGenres("Die Latin-Nacht im Club").shouldBeEmpty()
        descriptionGenres("Der Pop-up-Chor singt mit allen").shouldBeEmpty()
        descriptionGenres("Die Ü30-Party am Freitag").shouldBeEmpty()
        descriptionGenres("Die Party-Band spielt Hits").shouldBeEmpty()
        descriptionGenres("Eine Silvester-Party mit Feuerwerk").shouldBeEmpty()
    }

    @Test
    fun `a hyphenated word the vocabulary knows whole stays one genre`() {
        descriptionGenres("Ein Abend voller Hip-Hop") shouldBe listOf("Hip-Hop")
        descriptionGenres("A night of Industrial-Techno") shouldBe listOf("Industrial", "Techno")
    }

    @Test
    fun `a title names a genre only in a hyphenated format word`() {
        // Events 9696 at Konrad Tönz, 6958 at Ballhaus Wedding and 14867 at Metropol.
        titleCompoundGenres("Jazz-Nacht im Toenz", null) shouldBe listOf("Jazz")
        titleCompoundGenres("Bachata-Nacht") shouldBe listOf("Latin")
        titleCompoundGenres("Nackt-Schlager-Ball") shouldBe listOf("Schlager")
        titleCompoundGenres("Sahra PARTY", "Techno-Night | Swana FLINTA Edition") shouldBe listOf("Techno")
        titleCompoundGenres("Discofox-Nacht").shouldBeEmpty()
        titleCompoundGenres("House-Party").shouldBeEmpty()
        titleCompoundGenres("Jazz im Garten", "Punk Rock Night").shouldBeEmpty()
        titleCompoundGenres("K-POP- & KHIPHOP-Party").shouldBeEmpty()
    }

    @Test
    fun `German electronic-music phrases are genres, the single words are not`() {
        // Event 13495, Hidéo at Bar Tausend.
        descriptionGenres("Hidéo versteht elektronische Musik als Erzählung.") shouldBe listOf("Electronic")
        descriptionGenres("Melodischer House, organische Rhythmen und atmosphärische Klanglandschaften") shouldBe listOf("House")
        descriptionGenres("Ein Abend mit Organic House und Deep Grooves") shouldBe listOf("House")
        descriptionGenres("Er spielt elektronische Gitarre im Trio.").shouldBeEmpty()
        descriptionGenres("Live in the Opera House").shouldBeEmpty()
    }

    @Test
    fun `free text that names no known genre gives nothing`() {
        descriptionGenres("Die Band spielt Lieder aus ihrem neuen Album.").shouldBeEmpty()
        descriptionGenres(null).shouldBeEmpty()
        descriptionGenres("   ").shouldBeEmpty()
    }

    @Test
    fun `at most three genres are kept, and a long description is read whole`() {
        val long = "x ".repeat(5000) + "Rock, Pop, Jazz, Blues and Funk"
        descriptionGenres(long) shouldBe listOf("Rock", "Pop", "Jazz")
    }

    @Test
    fun `a billed act's name is masked before the words are read (#6493)`() {
        descriptionGenres(withoutActNames("mit DJ Dog Rock", listOf("Dog Rock"))).shouldBeEmpty()
        descriptionGenres(withoutActNames("House & Rock mit DJ dog rock", listOf("Dog Rock"))) shouldBe listOf("Rock")
    }

    @Test
    fun `the mask takes whole words, the longest name first, and leaves a two-letter name`() {
        withoutActNames("Rocker Rock", listOf("Rock")) shouldBe "Rocker  "
        withoutActNames("Frozen Soul und Soul", listOf("Soul", "Frozen Soul")) shouldBe "  und  "
        withoutActNames("Mädchen Rock", listOf("MÄDCHEN ROCK")) shouldBe " "
        withoutActNames("MC Soul", listOf("MC")) shouldBe "MC Soul"
        withoutActNames(null, listOf("Rock")) shouldBe null
    }

    @Test
    fun `an act whose name holds a genre word names no genre, as event 20140`() {
        descriptionGenres("Die besten Hits von:\nSEAN PAUL - BLACK EYED PEAS - DAFT PUNK - PITBULL").shouldBeEmpty()
        descriptionGenres("Von Daft Punk bis Punk") shouldBe listOf("Punk")
    }

    // Event 22489, Dancing Queens at Ballhaus Spandau, named its styles only in compounds with a music noun.
    @Test
    fun `a genre before a music noun is a genre, also one prose uses in another sense`() {
        descriptionGenres("Disco-Klassiker. Neu als House-Mix.") shouldBe listOf("Disco", "House")
        descriptionGenres("Die größten Disco-Hymnen werden zu treibenden House-Tracks") shouldBe listOf("Disco", "House")
        descriptionGenres("Eine House-Party bei Freunden").shouldBeEmpty()
    }
}
