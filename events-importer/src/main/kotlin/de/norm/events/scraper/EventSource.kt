package de.norm.events.scraper

/**
 * Known event import sources, one per venue-specific [EventImporter]; an enum so every
 * registered source must have a matching importer bean. The entries describe only the venue:
 * how its programme is published and every parsing quirk lives on that venue's importer and
 * scrapers in `scraper/<venue>/`.
 */
enum class EventSource {
    /** A-Trane – the jazz club on Bleibtreustraße in Charlottenburg, open since 1992, with a concert most nights. */
    A_TRANE,

    /** Abstand Berlin – a punk bar at Rigaer Straße 78 in Friedrichshain, with concerts and solidarity nights. */
    ABSTAND,

    /** ACUD MACHT NEU Berlin – an arts house in a Mitte apartment block that artists took over in 1991, with a club, a studio and a gallery. */
    ACUD_MACHT_NEU,

    /** ÆDEN Berlin – a techno club on the Spree in Kreuzberg with two floors and a garden. */
    AEDEN,

    /** Admiralspalast Berlin – the Friedrichstraße variety theatre: musicals, comedy, concerts and dance in a 1910 revue house. */
    ADMIRALSPALAST,

    /** AMT Club Berlin – a techno club in the S-Bahn arches near Alexanderplatz. */
    AMT,

    /** Alte Kantine Berlin – a club and concert space in the Kulturbrauerei, mixing live gigs, club nights and themed parties. */
    ALTE_KANTINE,

    /** Alte Münze – a cultural quarter in Berlin's former state mint on the Spree, with exhibitions, festivals, performances and opera days. */
    ALTE_MUENZE,

    /** Apostel-Paulus-Kirche – Franz Schwechten's 1894 parish church in Schöneberg, which hosts gospel tours, Candlelight nights and jazz. */
    APOSTEL_PAULUS_KIRCHE,

    /** Archenhold-Sternwarte – the oldest public observatory in Germany, in Treptower Park, home of the longest movable refracting telescope on Earth. */
    ARCHENHOLD_STERNWARTE,

    /** Arcanoa Berlin – a tiny Kreuzberg bar running since 1988: independent live acts at the weekend, open stages and jam sessions midweek. */
    ARCANOA,

    /** ART Stalker Berlin – a Charlottenburg event bar that doubles as a gallery, with a stage for young and established acts. */
    ART_STALKER,

    /** Astra Kulturhaus Berlin – a large concert venue on the RAW-Gelände hosting touring rock, pop, indie and electronic acts. */
    ASTRA,

    /** ausland – a basement venue in the former Lychi 60 squat in Prenzlauer Berg, for improvised and experimental music, film and performance. */
    AUSLAND,

    /** B-Flat – a Mitte jazz club founded by musicians in 1995, with a concert most nights and a jam session every Wednesday. */
    B_FLAT,

    /** Baiz – a smokers' pub on Schönhauser Allee whose name stands for Berlin Informationszentrum, with readings, talks and concerts on its small stage. */
    BAIZ,

    /** Backsteinboot – an artist-run space in the former Royal Fireworks Laboratory on Eiswerder island, with club nights, concerts and talks. */
    BACKSTEINBOOT,

    /** Ballhaus Berlin – a ballroom on Chausseestraße from 1905, for swing and Latin dance nights, dance bands, burlesque and themed balls. */
    BALLHAUS_BERLIN,

    /** Ballhaus Ost – the free scene's stage for theatre, performance and music theatre in a 1907 Prenzlauer Berg assembly hall. */
    BALLHAUS_OST,

    /** Ballhaus Spandau – a disco on Dorfstraße in Spandau, open on Fridays and Saturdays with 80s, 90s, rock and Schlager nights. */
    BALLHAUS_SPANDAU,

    /** Ballhaus Wedding Berlin – an 1899 back-courtyard ballroom with concerts, dance socials, slams, improv and variety evenings. */
    BALLHAUS_WEDDING,

    /** Bar jeder Vernunft Berlin – a 1912 mirror tent (Spiegelzelt) in Wilmersdorf staging cabaret, chanson, musical revues and variety shows. */
    BAR_JEDER_VERNUNFT,

    /** Beate Uwe – a non-smoking house club by Jannowitzbrücke with label showcases on Saturdays and barefoot downtempo on Sundays. */
    BEATE_UWE,

    /**
     * Berghain Berlin – the techno institution in a former power plant near Ostbahnhof.
     *
     * Two source rows share this value: the club's own floors (Berghain, Panorama Bar, Säule,
     * Halle) and the adjacent Kantine am Berghain concert hall, which is served by the same
     * importer off an identical page template.
     */
    BERGHAIN,

    /** Bergwerk-Club Potsdam – a club in the vaulted cellar of a listed villa on Hegelallee, with DJ nights at the weekend. */
    BERGWERK,

    /** Badehaus Berlin – an intimate live-music venue and club on the RAW-Gelände. */
    BADEHAUS,

    /** Berliner Ensemble – Bertolt Brecht's theatre in the Theater am Schiffbauerdamm, where The Threepenny Opera premiered in 1928. */
    BERLINER_ENSEMBLE,

    /** Haus der Berliner Festspiele – Fritz Bornemann's 1963 theatre in Wilmersdorf, home of MaerzMusik, Jazzfest Berlin and the Theatertreffen. */
    BERLINER_FESTSPIELE,

    /** Berliner Kriminal Theater – a house for crime plays and thrillers only, in the Umspannwerk Ost, a former transformer station in Friedrichshain. */
    BERLINER_KRIMINAL_THEATER,

    /** Bi Nuu Berlin – a live-music club under the U-Bahn viaduct at Schlesisches Tor. */
    BINUU,

    /** BKA Theater – the Berliner Kabarett Anstalt, on a fifth floor at Mehringdamm since 1988: queer and political cabaret, drag, improv and concerts. */
    BKA_THEATER,

    /** B.L.O. Kantine – the former canteen of a railway works in Lichtenberg, run by the B.L.O. artist studios around it as a stage for underground bands. */
    BLO_KANTINE,

    /** BlueMax Theater – the house on Marlene-Dietrich-Platz where the Blue Man Group played for years, now a stage for musicals and thrillers. */
    BLUEMAX_THEATER,

    /** Bricks – a hip-hop club in Mitte below the Hilton on Gendarmenmarkt, with three floors and a ceiling full of subwoofers. */
    BRICKS,

    /** Brotfabrik Berlin – an 1890 bakery in Weißensee, an arts centre since 1990 with a cinema, a gallery and a stage for theatre and readings. */
    BROTFABRIK,

    /** Bürgerhaus Neuenhagen – the municipality's house beside the station, a village inn of 1867 with a stage, for concerts, shows and comedy. */
    BUERGERHAUS_NEUENHAGEN,

    /** Café Köpenick – an antifascist youth club on Seelenbinderstraße with punk and band nights, parties and a weekly open jam. */
    CAFE_KOEPENICK,

    /** CAPITOL Königs Wusterhausen – the town's cinema on Bahnhofstraße, whose Kulturbühne series brings cabaret, readings and concerts to its hall. */
    CAPITOL_KOENIGS_WUSTERHAUSEN,

    /** Cassiopeia Berlin – a multi-room club and cultural venue on the RAW-Gelände, from reggae and drum & bass to indie and electronic nights. */
    CASSIOPEIA,

    /** Chamäleon – the stage for contemporary circus in the Hackesche Höfe, where most shows have their premiere. */
    CHAMAELEON,

    /** Clärchens Ballhaus Berlin – the 1913 ballroom in the Auguststraße, with dance nights and Sunday concerts in its mirrored hall. */
    CLAERCHENS_BALLHAUS,

    /** Clash Berlin – a punk, ska and rock'n'roll bar and concert spot near Mehringdamm. */
    CLASH,

    /** Club der Visionäre Berlin – the open-air shack and terrace on the Flutgraben, a summer institution for house and minimal techno. */
    CLUB_DER_VISIONAERE,

    /** [119] – a techno club opened in October 2026 on Storkower Straße in Prenzlauer Berg, with two floors, Block and Halle. */
    CLUB_119,

    /** Club OST Berlin – a techno club on the Rummelsburger Bucht in Alt-Stralau, programming raves and club nights. */
    CLUB_OST,

    /** Colosseum Berlin – a former Prenzlauer Berg cinema on Gleimstraße, run as an event house for readings, book premieres, talks and live podcasts. */
    COLOSSEUM,

    /** Columbia Theater Berlin – a mid-sized concert hall at Tempelhofer Feld, next door to the Columbiahalle. */
    COLUMBIA_THEATER,

    /** Columbiahalle Berlin – the 3,500-capacity hall at Tempelhofer Feld, hosting touring rock, metal, hip hop and pop acts. */
    COLUMBIAHALLE,

    /** Comedy Café Berlin – a Neukölln comedy theatre, school and bar with a 60-seat room for improv, stand-up and sketch in English and German. */
    COMEDY_CAFE,

    /** Cosmic Comedy Berlin – one of the city's longest-running English-language stand-up clubs. */
    COSMIC_COMEDY,

    /** Crack Bellmer Berlin – a RAW-Gelände microclub and dance bar mixing house and techno nights with drag shows, swing parties and live jazz. */
    CRACK_BELLMER,

    /** DARK MATTER – Christopher Bauder's light-art museum on a former factory site in Rummelsburg, with seasonal shows in its TRANSFORMATOR hall. */
    DARK_MATTER,

    /** Der Weiße Hase Berlin – a techno club in the RAW-Gelände arches on Revaler Straße, running raves and DJ nights. */
    DER_WEISSE_HASE,

    /** Deutsche Oper Berlin – the opera house on Bismarckstraße, with experimental music and jazz in its Tischlerei and club nights in its foyer. */
    DEUTSCHE_OPER_BERLIN,

    /** Deutsches Theater Berlin – the former state theatre on Schumannstraße, once Max Reinhardt's house, with the DT Bühne, the Kammer and the Box. */
    DEUTSCHES_THEATER,

    /** Kabarett-Theater DISTEL – Germany's largest ensemble Kabarett, in the front building of the Admiralspalast at Friedrichstraße station. */
    DISTEL,

    /** Donau115 – a shopfront bar in Neukölln founded in 2012, with jazz, improvised and experimental music five nights a week. */
    DONAU115,

    /** Downstairs Comedy Club – Felix Lobrecht's stand-up club on Oranienburger Straße, with house showcases most nights and guest solo shows. */
    DOWNSTAIRS,

    /** Drugstore Berlin – the city's oldest self-run youth centre, founded in 1972, with punk and hardcore concerts in the Rockhaus. */
    DRUGSTORE,

    /** DSTRKT – a modular event space on Storkower Straße with three 1,000 m² halls and a garden, for techno nights, concerts and brand events. */
    DSTRKT,

    /** Duncker Club Berlin – a long-running goth, wave and indie club in Prenzlauer Berg. */
    DUNCKER,

    /** 800A Bar & Cabaret – an international bar with a cabaret stage in Wedding, for burlesque, comedy, theatre and an open stage every Thursday. */
    EIGHT_HUNDRED_A,

    /** 8MM Bar – a DIY music bar on Schönhauser Allee since 2002, where bands keep all the door money. */
    EIGHT_MM,

    /** Erreichbar – a bar in the back building of Reichenberger Straße 63a in Kreuzberg, with a punk bar night every second Thursday. */
    ERREICHBAR,

    /** Eschschloraque Rümschrümp Berlin – a Künstlerclub in a Mitte backyard off Rosenthaler Straße, mixing DJ nights, live sets and variety evenings. */
    ESCHSCHLORAQUE,

    /** fabrik Potsdam – a house for contemporary dance on the Schiffbauergasse, founded in a squatted brewery in 1991, home of the Potsdamer Tanztage. */
    FABRIK_POTSDAM,

    /** Festsaal Kreuzberg Berlin – a concert hall and event space by the Flutgraben, with a wide-ranging concert and club programme. */
    FESTSAAL,

    /** FEZ-Berlin – the children's and youth centre in the Wuhlheide park, whose Astrid-Lindgren-Bühne plays theatre and concerts for children. */
    FEZ,

    /** Fitzroy Berlin – LARK's sister club, opened in 2018 in a former warehouse on the Spree next to it. */
    FITZROY,

    /** Flughafen Tempelhof – the former airport, Europe's largest listed monument, whose 25-hectare apron hosts stadium-size open-air concerts. */
    FLUGHAFEN_TEMPELHOF,

    /** Frachtkante Berlin – the khisdapaze collective's former freight canteen at Tegel airport, for open airs, club nights and markets by the runway. */
    FRACHTKANTE,

    /** Frannz Club Berlin – a club and concert venue in the Kulturbrauerei, across pop, indie, hip-hop and electronic music. */
    FRANNZ,

    /** freiheit fünfzehn – a historic brick hall with a beer garden on the Spree in Köpenick's old town, with themed parties and concerts. */
    FREIHEIT_FUENFZEHN,

    /** freiLand Potsdam – a self-organised youth and arts centre on a former factory site, with the Spartacus club and the hausZwei. */
    FREILAND,

    /** Friedrichstadt-Palast – the revue theatre on Friedrichstraße, home of the Grand Show, which also hosts concerts and guest shows. */
    FRIEDRICHSTADTPALAST,

    /** Gärten der Welt Berlin – the Marzahn landscape park of international themed gardens, whose Arena stages open-air concerts and park festivals. */
    GAERTEN_DER_WELT,

    /** Galiläakirche Berlin – a 1910 brick Gothic Revival church on Rigaer Straße, no longer holding services, now a stage for concerts, film and theatre. */
    GALILAEAKIRCHE,

    /** gART.n Berlin – an open-air garden club on the Rummelsburger Bucht, running daytime techno and house parties at the weekend. */
    GARTN,

    /** Kaiser-Wilhelm-Gedächtnis-Kirche – Egon Eiermann's blue-glass church by the ruined tower on Breitscheidplatz, home of the InSpirit jazz series. */
    GEDAECHTNISKIRCHE,

    /** Giri – an independent room on Hermannstraße between club and bar, with donation-entry DJ nights, live electronic showcases and jazz dinners. */
    GIRI,

    /** Golden Gate Berlin – a small techno club in the S-Bahn arches at Jannowitzbrücke, open Thursday to Saturday with door-only entry. */
    GOLDEN_GATE,

    /** Gretchen Berlin – a club in the vaulted former stables of a 19th-century Kreuzberg barracks, known for bass-driven electronic nights. */
    GRETCHEN,

    /** Gutenberg100 – a bar with a stage on Potsdam's Kurfürstenstraße, open Thursday to Saturday for karaoke, DJ dance nights and party bands, mostly free. */
    GUTENBERG100,

    /** HAU1 – the main house of HAU Hebbel am Ufer, the Hebbel-Theater on Stresemannstraße, for international theatre, dance, performance and concerts. */
    HAU1,

    /** HAU2 – HAU Hebbel am Ufer's house on Hallesches Ufer, with the WAU bar: dance, performance and theatre, plus concerts and DJ sets at the WAU. */
    HAU2,

    /** HAU3 – HAU Hebbel am Ufer's smallest house, up three flights at Tempelhofer Ufer, with the Houseclub for young people: performance and theatre games. */
    HAU3,

    /** Haus der Statistik – the former GDR statistics office at Alexanderplatz, now a model quarter with concerts and talks in its OTTO pavilion. */
    HAUS_DER_STATISTIK,

    /** Haus der Sinne – a culture stage in Prenzlauer Berg, run by an association: tango milongas with DJs and live orchestras, concerts and Lesebühnen. */
    HAUS_DER_SINNE,

    /** Hafenbar – a maritime dance hall at Alexanderplatz, home of the Friday Schlagerparty since 1996 and a pop and dance night on Saturdays. */
    HAFENBAR,

    /** Hans Otto Theater – Potsdam's city theatre on the Schiffbauergasse, in Gottfried Böhm's 2006 building on the Tiefer See and the Reithalle. */
    HANS_OTTO_THEATER,

    /** Havanna Berlin – a multi-floor Latin dance club in Schöneberg running the same resident nights every week, with lessons before the party. */
    HAVANNA,

    /** Heideglühen Berlin – an open-air techno party in a former nursery off Beusselstraße, one long Saturday-into-Sunday session a week. */
    HEIDEGLUEHEN,

    /** Heimathafen Neukölln Berlin – a Saal and Studio venue in a historic ballroom: concerts, theatre, comedy, readings and its own productions. */
    HEIMATHAFEN,

    /** Helleum II – the Stiftung Planetarium Berlin's youth research centre in Hellersdorf, for workshops and school classes. */
    HELLEUM_II,

    /** Hole 44 Berlin – a Neukölln concert hall geared towards touring rock, metal, punk and alternative bands. */
    HOLE44,

    /** House of Music Berlin – a stage hall, 23 rehearsal rooms and a café-bar on the RAW grounds, with release concerts and jam sessions. */
    HOUSE_OF_MUSIC,

    /** Humboldt Forum – the rebuilt Berlin Palace on Schlossplatz, home of two state museums, with exhibitions, talks, concerts and dance nights of its own. */
    HUMBOLDT_FORUM,

    /** Humboldthain Club Berlin – a techno club in Wedding with an indoor floor and a large garden, running collective-booked nights. */
    HUMBOLDTHAIN,

    /** Huxleys Neue Welt Berlin – a 1,600-capacity concert hall in a former ballroom on the Hasenheide. */
    HUXLEYS,

    /** Incognito Showpalast – a 60-seat travesty stage in Schöneberg hosted by Tina de Vinta, with drag revues, solo shows, concerts and karaoke. */
    INCOGNITO,

    /** Kulturhaus Insel Berlin – the concert house on the Insel der Jugend, a Spree island in Treptower Park, with a hall and a summer garden. */
    INSEL,

    /** Interkosmos – a café and bar near Lichtenberg station, with the BuchBar author readings, comedy nights and poetry slams. */
    INTERKOSMOS,

    /** Jonny Knüppel Berlin – a collective-run club on the diskoBabel site, a former freight yard on Greifswalder Straße, for all-night raves and open airs. */
    JONNY_KNUPPEL,

    /**
     * Junction Bar Berlin – a basement live-music and DJ bar near Mehringdamm.
     *
     * The venue runs two independent programmes — nightly concerts and DJ sets — which are merged
     * into this one source.
     */
    JUNCTION_BAR,

    /** Kabarett Obelisk Potsdam – the city's political cabaret, since 1997 in the baroque Charlottenstraße, with its own ensemble and guests. */
    KABARETT_OBELISK,

    /** Kallasch& Berlin – a Moabit programme pub grown out of the Musique Maudite festival, with free concerts, a jazz series, quizzes and a poetry slam. */
    KALLASCH,

    /** KAOS Berlin – the Kreative Arbeitsgemeinschaft Oberschöneweide, a Spree-side warehouse of studios with concerts, open airs and improv comedy. */
    KAOS_BERLIN,

    /** Karakas – a cellar bar on Kurfürstenstraße from the late 1980s, under a rose ceiling, with stand-up comedy several nights a week and pub quizzes. */
    KARAKAS,

    /** Kater Berlin – the techno club and garden on the Spree at Holzmarkt, formerly Kater Blau, with several floors and weekend-spanning parties. */
    KATER,

    /** Kesselhaus Berlin – the listed Schwechten boiler house of the Schultheiss brewery in the Kulturbrauerei, a concert hall since the early 1990s. */
    KESSELHAUS,

    /** KitKatClub Berlin – the hedonistic dress-code club in Mitte with a pool, sex-positive techno nights and its Saturday CarneBall Bizarre. */
    KITKATCLUB,

    /** Klubhaus Ludwigsfelde – the town's cultural house since 1959, with a hall, a lounge and a cinema, for concerts, parties and family shows. */
    KLUBHAUS_LUDWIGSFELDE,

    /** Klunkerkranich Berlin – the rooftop culture garden above the Neukölln Arcaden: a bar, stage and club running a nightly programme. */
    KLUNKERKRANICH,

    /** KØPI Berlin – the squatted house project at Köpenicker Straße 137, running punk, hardcore and metal concerts. */
    KOEPI,

    /** Komödie am Kurfürstendamm – the boulevard theatre Max Reinhardt founded in 1924, run by the Woelffer family since 1950. */
    KOMOEDIE_AM_KURFUERSTENDAMM,

    /** Komödie im Ernst-Reuter-Saal – the Komödie am Kurfürstendamm's guest season in the hall of the Rathaus Reinickendorf, until its new house opens. */
    KOMOEDIE_ERNST_REUTER_SAAL,

    /** KREUZWERK – a club near Moritzplatz built around queer and FLINTA* voices, with techno, house and queer party series and a no-photo floor. */
    KREUZWERK,

    /** Konrad Tönz – a Kreuzberg smokers' bar since 1996 where DJs play 1950s to 1970s records, with a Sunday jazz night. */
    KONRAD_TOENZ,

    /** Kühlspot Social Club – a volunteer-run club in a listed Weißensee courtyard for improvised and experimental music and free jazz. */
    KUEHLSPOT,

    /** KW Institute for Contemporary Art – a Mitte art house in an old margarine factory, home to the Berlin Biennale, with concerts, performances, talks. */
    KW_INSTITUTE,

    /** Kugelbar – a Wedding corner bar with two retro bowling lanes in the basement, quiz and bingo nights and open-deck DJ nights. */
    KUGELBAR,

    /** Kulturgießerei Schöneiche – a former GDR art-trade building, run by a local arts association since 1990, for concerts, Kabarett and theatre. */
    KULTURGIESSEREI,

    /** Kulturhaus Alte Schule – a society-run cultural centre in Woltersdorf's old school, with concerts, readings and talks. */
    KULTURHAUS_ALTE_SCHULE,

    /** Kulturhaus Babelsberg – the old Nowawes town hall in Potsdam, with a jazz series, a reading salon, improv and puppet theatre. */
    KULTURHAUS_BABELSBERG,

    /** Kulturhaus Spandau – the district's own arts centre on Mauerstraße, with a theatre hall for comedy, operetta, poetry slams and magic shows. */
    KULTURHAUS_SPANDAU,

    /** LabSaal Lübars – the 1896 ballroom of the village inn on the Lübars green, with concerts, dance nights, theatre and talks. */
    LABSAAL,

    /** LARK Berlin – a live-music club in the railway arches on Holzmarktstraße, programming indie, folk, pop and singer-songwriter shows. */
    LARK,

    /** Leopold Bloom – a 43-seat jazz club in Charlottenburg, laid out like a living room, with international jazz on most Monday and Wednesday nights. */
    LEOPOLD_BLOOM,

    /** Lido Berlin – a former 1950s cinema on the Spree staging touring indie, rock and electronic acts as well as club nights. */
    LIDO,

    /** Lindenpark Potsdam – a Babelsberg house of 1896 and a home of East Germany's punk scene in the 1980s, now with concerts, comedy and club nights. */
    LINDENPARK,

    /** Liquidrom – a saltwater bath under the dome of the Tempodrom, with DJ nights and light and dance performances above and under the water. */
    LIQUIDROM,

    /** Loge Berlin – an intimate, collectively run bar and events space in Friedrichshain. */
    LOGE,

    /** L.U.X – a small Kreuzberg dance bar on Schlesische Straße, without live music, whose DJs mostly play vinyl. */
    LUX,

    /** MAAYA Berlin – an Afro-diasporic cultural venue on the RAW-Gelände built around a heated open-air pool, with a gallery, garden and market. */
    MAAYA,

    /** Madame Claude Berlin – a cosy upside-down-themed bar and live venue near Schlesisches Tor, with free-entry concerts and DJ nights. */
    MADAME_CLAUDE,

    /** Mad Monkey Room – a stand-up comedy club on Danziger Straße in Prenzlauer Berg, founded in 2017, with a show every night on two stages. */
    MAD_MONKEY_ROOM,

    /** Marmorbar – a bar and gallery in a royal waterways office's brick former wheelhouse at Schlesisches Tor, with DJ nights and exhibitions. */
    MARMORBAR,

    /** Maschinenhaus Berlin – the former machine house of the Schultheiss brewery, the Kesselhaus's small sister stage in the Kulturbrauerei. */
    MASCHINENHAUS,

    /** Matrix Berlin – a large multi-floor mainstream club in the arches at Warschauer Straße, open every night with resident DJs. */
    MATRIX,

    /** Max-Schmeling-Halle Berlin – a multi-purpose arena at Falkplatz, one of the three halls Velomax runs and programmes together. */
    MAX_SCHMELING_HALLE,

    /** Maxim Gorki Theater – the smallest of Berlin's state theatres, in the former Sing-Akademie, with a post-migrant ensemble. */
    MAXIM_GORKI_THEATER,

    /** MAXXIM Berlin – a party club off the Ku'damm, open nightly with a 90s/2000s, pop and house DJ programme. */
    MAXXIM,

    /** M-BIA Berlin – a club for electronic music on Dircksenstraße near Alexanderplatz, with goa, psytrance, techno and bass nights. */
    M_BIA,

    /** Mehringhof-Theater – a 230-seat Kreuzberg Kabarett stage since 1985, a first address for German-language political Kabarett and stand-up. */
    MEHRINGHOF,

    /** Mein Freund Harvey – a 1930s-style cocktail bar near Kleistpark whose small stage hosts English stand-up comedy and live jazz piano every week. */
    MEIN_FREUND_HARVEY,

    /** Metropol Berlin – a 1906 theatre on Nollendorfplatz, later a cinema and a 1980s disco, now a concert hall for touring acts. */
    METROPOL,

    /** migas Berlin – a Wedding listening bar where booked selectors play records to a seated audience, alongside full-album playback nights. */
    MIGAS,

    /** Mikropol Berlin – a small underground club in Schöneberg spanning rock, metal, electronic and alternative styles. */
    MIKROPOL,

    /** Minimal Bar – a five-room bar on Rigaer Straße in Friedrichshain with a DJ every night, free entrance and table tennis in the back room. */
    MINIMAL_BAR,

    /** Modus Berlin – a club and concert room on the Ritter Butzke grounds in Kreuzberg, programming touring acts and spoken-word nights. */
    MODUS,

    /** Monarch Berlin – a bar and club overlooking Kottbusser Tor, hosting DJ nights and live sets across electronic, indie and experimental music. */
    MONARCH,

    /** Monster Ronson's Ichiban Karaoke Berlin – the Friedrichshain karaoke bar with a big stage and private boxes, hosted nightly by drag and cabaret MCs. */
    MONSTER_RONSONS,

    /** Morphine Raum Berlin – the Kreuzberg backyard room of the Morphine Records label, staging experimental, improvised and non-Western concerts. */
    MORPHINE,

    /** MS Hoppetosse Berlin – the moored Spree salon boat that is Club der Visionäre's winter location, with a club floor and an upper-deck bar. */
    MS_HOPPETOSSE,

    /** 808 Nachtklub Berlin – a weekend club in the Bikini Berlin building by the Zoo, with the Heartbreak party every Friday. */
    NACHTKLUB_808,

    /** Neue Kammerspiele – the 1930s cinema in Kleinmachnow, run by a cultural cooperative, with theatre, readings, comedy and foyer concerts on its stage. */
    NEUE_KAMMERSPIELE,

    /** Neue Zukunft Berlin – a cultural venue and club on the Stralau peninsula, blending concerts, club nights and arts events. */
    NEUE_ZUKUNFT,

    /** Neuköllner Oper – the free scene's music theatre a composer founded in 1977, in the ballroom of the Passage Neukölln since 1988. */
    NEUKOELLNER_OPER,

    /** Ofenhaus am Gaswerk – a hall at the old gasworks in Bernau, run by the BigFeeling agency, for a few concerts a year. */
    OFENHAUS_AM_GASWERK,

    /** OHM Berlin – a small bass and techno club inside the Tresor power-station complex. */
    OHM,

    /** Olympiastadion Berlin – the 1936 stadium in Westend, home of Hertha BSC, which stages a few stadium concerts each summer. */
    OLYMPIASTADION,

    /** Orangerie Neukölln – the café and bar in the neo-baroque orangery of Körnerpark, with free DJ evenings and live Parkside Sessions. */
    ORANGERIE_NEUKOELLN,

    /** Orangerie Oranienburg – the orangery in Oranienburg's palace park, reopened in 2003 as a hall for crime dinners, shows and readings. */
    ORANGERIE_ORANIENBURG,

    /** Orania.Berlin – the bar of a Kreuzberg hotel in the 1912 Oranienpalast, with free jazz, piano and soul concerts booked by pianist Matti Klein. */
    ORANIA,

    /** ORWOhaus – a former ORWO film factory in Marzahn, run by its musicians' association as a rehearsal complex with band nights and jam sessions. */
    ORWOHAUS,

    /** Paloma – a club bar at Kottbusser Tor with a bar, a dance floor and DJ nights from Thursday to Sunday. */
    PALOMA,

    /** PANDA platforma – a non-profit Kulturbrauerei art space for East European artists: jazz, experimental music, theatre and readings. */
    PANDA_PLATFORMA,

    /** Panke Culture Berlin – a club, café and gallery in a Wedding backyard: club nights, live music, markets and exhibitions. */
    PANKE,

    /** Theater an der Parkaue – Berlin's state theatre for young audiences in Lichtenberg, playing for children and teenagers on three stages. */
    PARKAUE,

    /** Parkdeck Eventlocation – a party hall in Potsdam-Babelsberg with Schlager, 80s and 90s and Ü30 to Ü60 nights and a children's disco. */
    PARKDECK,

    /** PAS – Petersburg Art Space, a non-profit art space and artist residency on the Spree in Moabit, for free improvisation and experimental music. */
    PAS,

    /** Passionskirche – a 1908 neo-Romanesque church on Marheinekeplatz, a concert hall since 1974 for rock, folk, jazz and gospel. */
    PASSIONSKIRCHE,

    /** Pastiche – a hi-fi listening room on Weserstraße that is also a record shop and day café, for seated listening sessions and live sets. */
    PASTICHE,

    /** Kulturhaus Peter Edel Berlin – the Weißensee Bildungs- und Kulturzentrum, mixing concerts, comedy, theatre, readings and dance teas. */
    PETER_EDEL,

    /** Pfefferberg Haus 13 Berlin – a hall on the old brewery site, run with Pfefferwerk trainees, for rock and metal concerts and book premieres. */
    PFEFFERBERG_HAUS_13,

    /** Pfefferberg Theater – a stage in the old brewery's restored Schankhalle since 2013: new circus, readings, comedy, dance and children's theatre. */
    PFEFFERBERG_THEATER,

    /** PKH Warehouse – a club near Friedrichstraße station on two levels with five areas, for techno, trance and pop nights. */
    PKH_WAREHOUSE,

    /** Pirates Berlin – a pirate-themed restaurant and club on the Spree by the Oberbaumbrücke, with Schlager, theme and singles parties. */
    PIRATES,

    /** Pirschheide – the listed 1958 tower station Potsdam Süd, once the city's main station, restored in 2012 as a hall for party nights and rock nights. */
    PIRSCHHEIDE,

    /** Planetarium am Insulaner – the Stiftung Planetarium Berlin's dome on the Insulaner hill in Steglitz, closed for rebuilding since July 2023. */
    PLANETARIUM_AM_INSULANER,

    /** Privatclub Berlin – a club below the Markthalle near Schlesisches Tor, across soul, funk, indie, hip-hop and electronic music. */
    PRIVATCLUB,

    /** PUNCH L!NE Club Berlin – a comedy club at Potsdamer Platz with German and international stand-up tours, mixed shows and concerts. */
    PUNCHLINE,

    /** Quasimodo Berlin – the city's oldest jazz cellar, off the Ku'damm, programming jazz, blues and soul concerts plus themed DJ nights. */
    QUASIMODO,

    /** Quatsch Comedy Club – Thomas Hermanns' stand-up club in the former Kleine Revue under the Friedrichstadt-Palast. */
    QUATSCH,

    /** Radialsystem – an 1881 sewage pumping station on the Spree in Friedrichshain, an arts house for dance, music theatre and new music. */
    RADIALSYSTEM,

    /** RambaZamba Theater – an inclusive theatre in the Kulturbrauerei since 1990, its ensemble actors with disabilities. */
    RAMBAZAMBA,

    /** Ratibortheater – the Kreuzberg backyard stage of the improv ensemble Die Gorillas, playing improvised theatre almost nightly. */
    RATIBORTHEATER,

    /** Renaissance-Theater Berlin – Europe's only fully preserved Art Deco theatre, in Charlottenburg, with plays and Bruckner-Foyer readings. */
    RENAISSANCE_THEATER,

    /** Renate (Wilde Renate) Berlin – a warren of a techno club in a derelict Friedrichshain apartment house, with several floors and a summer garden. */
    RENATE,

    /** Richten25 Berlin – a volunteer-run Wedding space for experimental music and art, kept by Odamusik e.V., with several concerts a week. */
    RICHTEN25,

    /** Ritter Butzke Berlin – a long-running Kreuzberg techno club in a former factory, running several floors a night. */
    RITTER_BUTZKE,

    /** Roadrunner's Paradise Berlin – a courtyard rock'n'roll club in Prenzlauer Berg: rockabilly, psychobilly, punk and garage. */
    ROADRUNNER,

    /** ROSA Berlin – a sex-positive club and cultural venue programming queer party nights. */
    ROSA,

    /** Säälchen Berlin – the concert hall on the Holzmarkt riverside grounds beside the Spree. */
    SAALCHEN,

    /** Scala Kulturpalast – Werder's cinema of 1940, with seats at tables and a stage for concerts, Kabarett, readings and a poetry slam. */
    SCALA,

    /** Schaubühne am Lehniner Platz – Thomas Ostermeier's ensemble theatre in Erich Mendelsohn's 1920s building on the Kurfürstendamm. */
    SCHAUBUEHNE,

    /** Scheinbar Varieté – Germany's smallest variety theatre, founded in Schöneberg in 1984, with an Open Stage of seven-minute acts four nights a week. */
    SCHEINBAR,

    /** Schlosspark Theater – Dieter Hallervorden's Steglitz playhouse since 2008, with comedies, readings, concerts and Kabarett. */
    SCHLOSSPARK_THEATER,

    /** Schokoladen Mitte Berlin – a collectively run cultural venue with roots in the post-Wende squat scene: intimate concerts, readings and club nights. */
    SCHOKOLADEN,

    /** Showfenster Theater Berlin – a Reinickendorf theatre with an old-Berlin interior and its own variety show, beside concerts, comedy and Kabarett. */
    SHOWFENSTER,

    /** silent green Berlin – a Wedding cultural quarter in a 1911 crematorium: experimental concerts, exhibitions, film and talks across its halls. */
    SILENT_GREEN,

    /** Sisyphos Berlin – the sprawling Rummelsburg garden club in a former dog-biscuit factory, running weekend-long techno and house parties. */
    SISYPHOS,

    /** Slap'd Berlin – a bar on Revaler Straße with a stage, running Afro and Latin dance nights, poetry and murder-mystery parties. */
    SLAPD,

    /** Slaughterhouse Berlin – a volunteer-run club in the courtyard of the Kulturfabrik Moabit, with young bands and the monthly Factory wave party. */
    SLAUGHTERHOUSE,

    /** SO36 Berlin – the Oranienstraße club central to Berlin's punk and new-wave history, today mixing punk, rock, queer parties and club nights. */
    SO36,

    /** Soda Club Berlin – a large five-floor discotheque in the Kulturbrauerei running resident nights, salsa evenings and summer open airs. */
    SODA,

    /** Sonnenraum Berlin – the indoor concert room next to Club der Visionäre, with a resident Monday live-band night. */
    SONNENRAUM,

    /** Sophiensæle – a production house for Berlin's independent performing arts, founded in 1996 in the 1905 craftsmen's association house. */
    SOPHIENSAELE,

    /** Soulcat Berlin – a cash-only Neukölln music bar playing 1950s and 1960s soul, R&B and rock'n'roll records, vinyl only, with guest DJs nightly. */
    SOULCAT,

    /** Speakeazy Berlin – a former Schöneberg backyard theatre, now a 70-seat stage and recording studio for folk, rock, jazz and cabaret. */
    SPEAKEAZY,

    /** Speiches Rock- und Blueskneipe Berlin – the Prenzlauer Berg blues pub of Monokel bassist Jörg "Speiche" Schütze, with free live blues. */
    SPEICHES,

    /** Spindler & Klatt Berlin – an event location on the Spree at the former East-West border, whose club hosts themed party nights. */
    SPINDLER_KLATT,

    /** Die Stachelschweine – Berlin's oldest Kabarett, founded in 1949 and playing political satire with music in the Europa-Center since 1965. */
    STACHELSCHWEINE,

    /** Stadthalle am Steintor – Bernau's town hall for concerts, tribute and variety shows, comedy and Ü50 parties, run by BigFeeling. */
    STADTHALLE_AM_STEINTOR,

    /** Stadthalle Falkensee – the town's hall in Seegefeld, for touring concerts, tribute shows, family musicals, comedy and party nights. */
    STADTHALLE_FALKENSEE,

    /** Stadtklubhaus Hennigsdorf – the town's clubhouse on Edisonstraße, for comedy, tribute concerts, theatre and a monthly dance tea. */
    STADTKLUBHAUS_HENNIGSDORF,

    /** Studio IIII – an art and social club on Potsdamer Straße with a residency for moving-image artists, installations and DJ nights. */
    STUDIO_IIII,

    /** Supamolly Berlin – a former squat turned collectively run venue near Traveplatz: punk, ska and hardcore concerts, theatre, film and socials. */
    SUPAMOLLY,

    /** Surprise Club – a Potsdamer Straße nightclub for Black music, with weekend parties for Afrobeats, hip hop, RnB, dancehall and salsa. */
    SURPRISE,

    /** S Arena Bernau – the town's basketball hall, which BigFeeling also books for concerts, club nights, comedy and ice shows. */
    S_ARENA_BERNAU,

    /** T-Werk – the theatre workshop on the Schiffbauergasse in Potsdam: children's theatre, guest companies and the Winterzirkus. */
    T_WERK,

    /** Bar Tausend Berlin – the cocktail bar behind an unmarked steel door under the S-Bahn arches at Friedrichstraße, with house DJs and live nights. */
    TAUSEND,

    /** TD Berlin – a free-scene theatre on the Molkenmarkt in Mitte, founded in 2003, showing new text-based theatre by independent companies. */
    TD_BERLIN,

    /** Tempodrom Berlin – the tented concert hall by the former Anhalter Bahnhof, hosting concerts, comedy, shows and congresses. */
    TEMPODROM,

    /** Theaterschiff Potsdam – the Sturmvogel, a towed barge from 1924 with a stage and a pub in its hull, moored at the Schiffbauergasse. */
    THEATERSCHIFF_POTSDAM,

    /** Theater der kleinen Form – a puppet and object theatre for children and families on the Comeniusplatz in Friedrichshain, with guest companies. */
    THEATER_DER_KLEINEN_FORM,

    /** Theater im Delphi Berlin – a 1929 silent-cinema building in Weißensee, run as a theatre and concert hall for dance, music theatre and talks. */
    THEATER_IM_DELPHI,

    /** Theater JARO – a children's theatre founded in 1991, with its own stage in Wilmersdorf since 2011 for plays that mix acting, puppets and music. */
    THEATER_JARO,

    /** The Cloud – a rentable event space at Alexanderplatz that hosts galas and private parties as well as weekend club nights and live shows. */
    THE_CLOUD,

    /** The Door – a boutique club near Kurfürstendamm with a strict door, VIP tables and house nights on Fridays and Saturdays. */
    THE_DOOR,

    /** The Playce – the former Potsdamer Platz Arkaden, a mall with the Manifesto Market food hall and its SOOT Bar. */
    THE_PLAYCE,

    /** The Wall Comedy Club – a Friedrichshain stand-up club named for the fall of the Berlin Wall, with English-language shows most nights. */
    THE_WALL,

    /** Tiffany Club – a club on Rosmarinstraße in Mitte, behind Unter den Linden, with student, Latin and K-pop nights, stand-up comedy and concerts. */
    TIFFANY_CLUB,

    /** TIPI am Kanzleramt – a permanent tent theatre in the Tiergarten, sister stage of Bar jeder Vernunft, with cabaret, chanson, musicals and music shows. */
    TIPI_AM_KANZLERAMT,

    /** Torhaus Berlin – a members' community space in the former gatehouse of Tempelhof Airport, home to THF Radio and a cooking collective. */
    TORHAUS_BERLIN,

    /** Tresor Berlin – the techno institution in a disused power plant on Köpenicker Straße, with the Tresor vault, the Globus floor and the Aurora Bar. */
    TRESOR,

    /** Uber Arena Berlin – the city's largest indoor arena, on the Spree in Friedrichshain, hosting touring concerts, shows and comedy. */
    UBER_ARENA,

    /** Uber Eats Music Hall Berlin – the arena's smaller neighbour, programming touring bands, comedy and staged shows. */
    UBER_EATS_MUSIC_HALL,

    /** ufaFabrik Berlin – a live-and-work community in Tempelhof's former UFA film works since 1979, with three stages for concerts, cabaret and theatre. */
    UFA_FABRIK,

    /** UFO im Velodrom Berlin – the smaller hall configured inside the Velodrom, listed as its own venue on the shared Velomax programme. */
    UFO_IM_VELODROM,

    /** Urania Berlin – the Schöneberg science and culture house, programming lectures, panel discussions and talks across two halls. */
    URANIA,

    /** Urban Spree Berlin – a RAW-Gelände artist space combining gallery, shop and beer garden with a concert hall for post-punk, dark wave and metal. */
    URBAN_SPREE,

    /** Velodrom Berlin – the cycling arena at Landsberger Allee that doubles as one of the city's larger concert venues. */
    VELODROM,

    /** Volksbühne Berlin – Oskar Kaufmann's 1914 playhouse on Rosa-Luxemburg-Platz: theatre, dance, concerts and talks in its salons. */
    VOLKSBUEHNE,

    /** Volksbühne Prater – the Volksbühne's second house on Kastanienallee in Prenzlauer Berg, for theatre and talks. */
    VOLKSBUEHNE_PRATER,

    /** VOID Club Berlin – a two-room techno club in a Lichtenberg backyard, programming drum & bass, hardtechno, trance and bass nights. */
    VOID_CLUB,

    /** WABE – Pankow's octagonal 1986 hall for jazz, pop, song and theatre, playing in Schönfließer Straße 7 while it is renovated. */
    WABE,

    /** Waldbühne Berlin – the 22,290-place open-air amphitheatre in a wooded hollow beside the Olympiastadion, for summer concerts by touring stars. */
    WALDBUEHNE,

    /** Waschhaus Potsdam – a squat of the early 1990s at the Schiffbauergasse, now a non-profit house for concerts, club nights, comedy, readings and dance. */
    WASCHHAUS,

    /** Weekend – a club on the 15th floor of the former Haus des Reisens at Alexanderplatz, with a rooftop facing the TV tower. */
    WEEKEND,

    /** Weltwirtschaft – the restaurant, beer garden and rooftop kiosk of the Haus der Kulturen der Welt, with a monthly DJ night. */
    WELTWIRTSCHAFT,

    /** Wiener Blut – a Kreuzberg pub on Wiener Straße with DJs most nights, football on screen and live bands. */
    WIENER_BLUT,

    /** Wilhelm-Foerster-Sternwarte – the public observatory on the Insulaner hill in Steglitz, open for observing nights. */
    WILHELM_FOERSTER_STERNWARTE,

    /** Wild at Heart Berlin – a rock'n'roll bar and live club near Schlesisches Tor: rockabilly, punk, garage and surf. */
    WILD_AT_HEART,

    /** Wintergarten Varieté – the Potsdamer Straße variety theatre that revived the name of Berlin's great pre-war variety house. */
    WINTERGARTEN,

    /** Die Wühlmäuse – Dieter Hallervorden's 516-seat Kabarett theatre in Westend, with touring Kabarett, comedy, magic and music shows. */
    WUEHLMAEUSE,

    /** Parkbühne Wuhlheide Berlin – a large open-air amphitheatre in the Wuhlheide park, running a seasonal summer concert programme. */
    WUHLHEIDE,

    /** YAAM – the Young African Art Market, a non-profit socio-cultural centre and beach on the Spree at Schillingbrücke. */
    YAAM,

    /** Yorckschlösschen – a Kreuzberg pub on Yorckstraße, an artists' haunt since the 1970s, with jazz, swing and rhythm & blues from Wednesday to Saturday. */
    YORCKSCHLOESSCHEN,

    /** Z Bar – a cocktail bar in a former Mitte bakery since 1993, with stand-up comedy several nights a week, reading stages and a small cinema. */
    Z_BAR,

    /** Zebrano-Theater – a 65-seat stage by Ostkreuz in a former puppet theatre, run by a volunteer association for cabaret, chanson and readings. */
    ZEBRANO_THEATER,

    /** Zeiss-Großplanetarium – the 1987 dome on Prenzlauer Allee, a science theatre with music shows, audio plays, talks and children's shows. */
    ZEISS_GROSSPLANETARIUM,

    /** Zenner Berlin – a riverside venue in Treptower Park with a historic Saal, a club, a beer garden and a wine garden. */
    ZENNER,

    /** Zig Zag Hall – the Zig Zag Jazz Club's concert hall on the EUREF-Campus in Schöneberg, where the club books its bigger concerts. */
    ZIG_ZAG_HALL,

    /** Zig Zag Jazz Club – a jazz club on Hauptstraße in Schöneberg, by Innsbrucker Platz, with a concert most nights and a weekly jam session. */
    ZIG_ZAG_JAZZ_CLUB,

    /** ZIMMER 16 Berlin – MIKADO e.V.'s volunteer-run stage in a former Pankow cinema, with concerts, theatre, comedy and film evenings. */
    ZIMMER_16,

    /** Zirkus Mond – a small circus and variety stage on the Rudolfplatz in Friedrichshain, with family matinees and open stages. */
    ZIRKUS_MOND,

    /** Zitadelle Spandau – the Renaissance fortress whose courtyard hosts the Citadel Music Festival, an open-air concert series each summer. */
    ZITADELLE,

    /** Zita Club & Bar – a nightclub and cocktail bar under the stone vaults of the Zitadelle Spandau, with DJ nights from current hits to classic rock. */
    ZITA_CLUB,

    /** ZK/U Berlin – an artist-run residency and project space in a converted Moabit railway depot, with talks, film evenings, concerts and club nights. */
    ZKU,

    /** Zosch – a pub on Tucholskystraße in Mitte that calls itself a Veranstaltungskneipe, with a jazz band on most Wednesday and Thursday evenings. */
    ZOSCH,

    /** Zur Klappe Berlin – a one-room club in a former public toilet at Yorckstraße and Mehringdamm in Kreuzberg. */
    ZUR_KLAPPE;

    /**
     * Prefix for `sourceId` values, the enum name in lowercase (`"cassiopeia:some-event-slug"`).
     */
    val sourceIdPrefix: String get() = "${name.lowercase()}:"
}
