-- Descriptions for the 51 venues that had none on production on 2026-12-18. 47 are squares, parks and market sites that
-- the Christmas-market import created, which no seed file describes. Abstand, Drugstore and KØPI never had one. Flughafen
-- Tempelhof gets the text of its seed file, which never reached the row because the venue existed before the seed.
--
-- Each text is our own prose, with facts from German Wikipedia, the berlin.de and visitBerlin listings and the venues' own
-- pages. The operator read every row. Each statement writes only where the description is still empty, so a description
-- written by hand since then stays, and a database without the venue changes nothing.
--
-- Unqualified table names, deliberately: Flyway sets `search_path` from `spring.flyway.schemas` (ADR-004).

UPDATE venue
SET description = 'A bar on Rigaer Straße in Friedrichshain with concerts and parties, announced through its radar.squat.net group.',
    description_language = 'en',
    description_alt = 'Eine Bar in der Rigaer Straße in Friedrichshain mit Konzerten und Partys, angekündigt über ihre radar.squat.net-Gruppe.',
    description_alt_language = 'de'
WHERE slug = 'abstand' AND coalesce(description, '') = '';

UPDATE venue
SET description = 'The square at the north-eastern edge of Berlin''s historic centre, named after Tsar Alexander I in 1805 and rebuilt as an East Berlin pedestrian plaza in the 1960s, with a Christmas market in Advent.',
    description_language = 'en',
    description_alt = 'Der Platz am nordöstlichen Rand der historischen Mitte, 1805 nach Zar Alexander I. benannt und in den 1960er-Jahren zum Ost-Berliner Fußgängerplatz umgebaut, mit einem Weihnachtsmarkt im Advent.',
    description_alt_language = 'de'
WHERE slug = 'alexanderplatz' AND coalesce(description, '') = '';

UPDATE venue
SET description = 'The central square of Hellersdorf, by the U-Bahn station and the Alice Salomon University, with a Christmas market in Advent.',
    description_language = 'en',
    description_alt = 'Der zentrale Platz Hellersdorfs am U-Bahnhof und an der Alice-Salomon-Hochschule, mit einem Weihnachtsmarkt im Advent.',
    description_alt_language = 'de'
WHERE slug = 'alice-salomon-platz' AND coalesce(description, '') = '';

UPDATE venue
SET description = 'The listed village green of Kaulsdorf, laid out around its medieval church and still lit by gas lamps.',
    description_language = 'en',
    description_alt = 'Der denkmalgeschützte Dorfanger von Kaulsdorf rund um die mittelalterliche Dorfkirche, noch immer mit Gasbeleuchtung.',
    description_alt_language = 'de'
WHERE slug = 'alt-kaulsdorf' AND coalesce(description, '') = '';

UPDATE venue
SET description = 'The old village centre of Lichtenrade, a listed green with its village church and pond.',
    description_language = 'en',
    description_alt = 'Der alte Dorfkern von Lichtenrade, ein denkmalgeschützter Anger mit Dorfkirche und Dorfteich.',
    description_alt_language = 'de'
WHERE slug = 'alt-lichtenrade' AND coalesce(description, '') = '';

UPDATE venue
SET description = 'The Krokusstraße in Rudow''s old village centre, closed for the Rudower Weihnachtsmeile, a weekend Christmas market with crafts, live music and a children''s programme.',
    description_language = 'en',
    description_alt = 'Die Krokusstraße im alten Rudower Dorfkern, gesperrt für die Rudower Weihnachtsmeile, einen Wochenend-Weihnachtsmarkt mit Kunsthandwerk, Livemusik und Kinderprogramm.',
    description_alt_language = 'de'
WHERE slug = 'alt-rudow' AND coalesce(description, '') = '';

UPDATE venue
SET description = 'The old Borsig works in Tegel around the Borsigturm of 1922–24, Berlin''s first high-rise, whose factory halls now hold a shopping centre and the Nordberliner Weihnachtsrummel in winter.',
    description_language = 'en',
    description_alt = 'Das alte Borsig-Werk in Tegel am Borsigturm von 1922–24, dem ersten Hochhaus Berlins, dessen Werkhallen heute ein Einkaufszentrum und im Winter den Nordberliner Weihnachtsrummel beherbergen.',
    description_alt_language = 'de'
WHERE slug = 'am-borsigturm' AND coalesce(description, '') = '';

UPDATE venue
SET description = 'Friedrichshagen''s 1.3-kilometre main street, named after the writer Wilhelm Bölsche of the Friedrichshagen poets'' circle, which turns into a Christmas market in Advent.',
    description_language = 'en',
    description_alt = 'Die 1,3 Kilometer lange Hauptstraße Friedrichshagens, benannt nach Wilhelm Bölsche vom Friedrichshagener Dichterkreis, die sich im Advent in einen Weihnachtsmarkt verwandelt.',
    description_alt_language = 'de'
WHERE slug = 'bolschestrasse' AND coalesce(description, '') = '';

UPDATE venue
SET description = 'The City West square around the ruined tower of the Kaiser Wilhelm Memorial Church, between Kurfürstendamm and Tauentzienstraße, with a Christmas market around the church in Advent.',
    description_language = 'en',
    description_alt = 'Der Platz der City West um die Turmruine der Kaiser-Wilhelm-Gedächtniskirche zwischen Kurfürstendamm und Tauentzienstraße, mit einem Weihnachtsmarkt rund um die Kirche im Advent.',
    description_alt_language = 'de'
WHERE slug = 'breitscheidplatz' AND coalesce(description, '') = '';

UPDATE venue
SET description = 'A landscape park in southern Neukölln made from the grounds of the 1985 Federal Garden Show, which hosts Winter Wonderland in the winter months.',
    description_language = 'en',
    description_alt = 'Ein Landschaftspark im Süden Neuköllns auf dem Gelände der Bundesgartenschau 1985, in dem im Winter das Winter Wonderland stattfindet.',
    description_alt_language = 'de'
WHERE slug = 'britzer-garten' AND coalesce(description, '') = '';

UPDATE venue
SET description = 'The manor farm of the old village of Dahlem, farmed for more than 800 years and now an open-air museum of farming and food with an ecological focus, which holds an Advent market.',
    description_language = 'en',
    description_alt = 'Das Rittergut des alten Dorfes Dahlem, seit über 800 Jahren bewirtschaftet und heute ein Freilandmuseum für Agrar- und Ernährungskultur mit ökologischem Schwerpunkt, mit einem Adventsmarkt.',
    description_alt_language = 'de'
WHERE slug = 'domane-dahlem' AND coalesce(description, '') = '';

UPDATE venue
SET description = 'The village green at the historic core of Zehlendorf, around the octagonal village church of 1768, with a Christmas market in Advent.',
    description_language = 'en',
    description_alt = 'Der Dorfanger im historischen Kern Zehlendorfs um die achteckige Dorfkirche von 1768, mit einem Weihnachtsmarkt im Advent.',
    description_alt_language = 'de'
WHERE slug = 'dorfaue-zehlendorf' AND coalesce(description, '') = '';

UPDATE venue
SET description = 'Berlin''s oldest self-run youth centre, founded in 1972, where young people put on their own concerts, now held at the Berliner Rockhaus in Lichtenberg after it lost its Schöneberg home in 2019.',
    description_language = 'en',
    description_alt = 'Berlins ältestes selbstverwaltetes Jugendzentrum, 1972 gegründet, in dem Jugendliche ihre Konzerte selbst veranstalten, seit dem Verlust des Schöneberger Hauses 2019 im Berliner Rockhaus in Lichtenberg.',
    description_alt_language = 'de'
WHERE slug = 'drugstore' AND coalesce(description, '') = '';

UPDATE venue
SET description = 'The former airport is Europe''s largest listed monument, and its covered 25-hectare apron hosts stadium-size open-air concerts, while the THF TOWER holds talks.',
    description_language = 'en',
    description_alt = 'Der ehemalige Flughafen ist Europas größtes Baudenkmal: Auf dem überdachten, 25 Hektar großen Vorfeld laufen Open-Air-Konzerte in Stadiongröße, im THF TOWER Talks.',
    description_alt_language = 'de'
WHERE slug = 'flughafen-tempelhof' AND coalesce(description, '') = '';

UPDATE venue
SET description = 'The Protestant parish centre of Altglienicke on Rosestraße, near the S-Bahn station.',
    description_language = 'en',
    description_alt = 'Das Gemeindezentrum der evangelischen Kirchengemeinde Altglienicke in der Rosestraße, nahe dem S-Bahnhof.',
    description_alt_language = 'de'
WHERE slug = 'gemeindezentrum-altglienicke' AND coalesce(description, '') = '';

UPDATE venue
SET description = 'A square laid out in 1688 and framed by Schinkel''s Konzerthaus and the German and French Cathedrals, with the Weihnachtszauber Christmas market in Advent.',
    description_language = 'en',
    description_alt = 'Ein 1688 angelegter Platz zwischen Schinkels Konzerthaus und dem Deutschen und Französischen Dom, mit dem Weihnachtszauber im Advent.',
    description_alt_language = 'de'
WHERE slug = 'gendarmenmarkt' AND coalesce(description, '') = '';

UPDATE venue
SET description = 'A 14-hectare park in Kreuzberg on the site of the old Görlitzer Bahnhof, with a children''s farm, a pond and two viewing hills.',
    description_language = 'en',
    description_alt = 'Ein 14 Hektar großer Park in Kreuzberg auf dem Gelände des alten Görlitzer Bahnhofs, mit Kinderbauernhof, kleinem See und zwei Aussichtshügeln.',
    description_alt_language = 'de'
WHERE slug = 'gorlitzer-park' AND coalesce(description, '') = '';

UPDATE venue
SET description = 'A late-Gothic-style stone church in the villa quarter of Grunewald, rebuilt from 1956 to 1959 after war damage.',
    description_language = 'en',
    description_alt = 'Eine Werksteinkirche in spätgotischen Formen im Villenviertel Grunewald, nach Kriegsschäden 1956 bis 1959 wiederhergestellt.',
    description_alt_language = 'de'
WHERE slug = 'grunewaldkirche' AND coalesce(description, '') = '';

UPDATE venue
SET description = 'The old village centre of Buckow around its fieldstone church and pond, where a local association and the parish have held a volunteer-run Advent market for more than 30 years.',
    description_language = 'en',
    description_alt = 'Der alte Buckower Dorfkern um Feldsteinkirche und Dorfteich, wo ein Ortsverein und die Kirchengemeinde seit über 30 Jahren einen ehrenamtlichen Adventsmarkt ausrichten.',
    description_alt_language = 'de'
WHERE slug = 'gutshof-alt-buckow' AND coalesce(description, '') = '';

UPDATE venue
SET description = 'The manor farm of Schloss Britz, beside the Gründerzeit museum and its 300-year-old park, home to the Nordische Märchenweihnacht in Advent.',
    description_language = 'en',
    description_alt = 'Der Gutshof von Schloss Britz neben dem Gründerzeitmuseum und dem 300 Jahre alten Gutspark, Schauplatz der Nordischen Märchenweihnacht im Advent.',
    description_alt_language = 'de'
WHERE slug = 'gutshof-britz' AND coalesce(description, '') = '';

UPDATE venue
SET description = 'A park on the Spree in Niederschöneweide around the Hasselwerder villa, home of the art project Novilla.',
    description_language = 'en',
    description_alt = 'Ein Park an der Spree in Niederschöneweide rund um die Hasselwerder Villa, Sitz des Kunstprojekts Novilla.',
    description_alt_language = 'de'
WHERE slug = 'hasselwerder-park' AND coalesce(description, '') = '';

UPDATE venue
SET description = 'Historic industrial courtyards on Heynstraße in Pankow, whose association runs a curated Advent market of local crafts with live music.',
    description_language = 'en',
    description_alt = 'Historische Gewerbehöfe in der Heynstraße in Pankow, deren Verein einen kuratierten Adventsmarkt mit regionalem Kunsthandwerk und Livemusik ausrichtet.',
    description_alt_language = 'de'
WHERE slug = 'heynhofe' AND coalesce(description, '') = '';

UPDATE venue
SET description = 'A cooperative quarter on the Spree in Friedrichshain, built from 2013 to 2017 by the people behind Bar 25 and Kater Holzig, with the club Kater Blau, studios, restaurants and a riverside park.',
    description_language = 'en',
    description_alt = 'Ein genossenschaftliches Quartier an der Spree in Friedrichshain, 2013 bis 2017 von den Machern der Bar 25 und des Kater Holzig gebaut, mit dem Club Kater Blau, Ateliers, Gastronomie und Uferpark.',
    description_alt_language = 'de'
WHERE slug = 'holzmarkt' AND coalesce(description, '') = '';

UPDATE venue
SET description = 'Berlin''s oldest surviving palace, a Renaissance hunting lodge of 1542 on the shore of the Grunewaldsee.',
    description_language = 'en',
    description_alt = 'Berlins ältester erhaltener Schlossbau, ein Renaissance-Jagdschloss von 1542 am Ufer des Grunewaldsees.',
    description_alt_language = 'de'
WHERE slug = 'jagdschloss-grunewald' AND coalesce(description, '') = '';

UPDATE venue
SET description = 'The former post office site opposite the Spandau Arcaden, where the Spandauer Winterland funfair puts up its 38-metre Ferris wheel each winter.',
    description_language = 'en',
    description_alt = 'Das frühere Postgelände gegenüber den Spandau Arcaden, auf dem jeden Winter der Rummel Spandauer Winterland sein 38 Meter hohes Riesenrad aufstellt.',
    description_alt_language = 'de'
WHERE slug = 'klosterstrasse-38' AND coalesce(description, '') = '';

UPDATE venue
SET description = 'A house on Köpenicker Straße squatted in 1990 and legalised in 1991, now an autonomous housing project and cultural centre with concerts and parties.',
    description_language = 'en',
    description_alt = 'Ein 1990 besetztes und 1991 legalisiertes Haus in der Köpenicker Straße, heute autonomes Wohnprojekt und Kulturzentrum mit Konzerten und Partys.',
    description_alt_language = 'de'
WHERE slug = 'kopi' AND coalesce(description, '') = '';

UPDATE venue
SET description = 'A square in Neukölln that holds the Dicke Linda regional market, and before Christmas its festive edition with produce from Brandenburg.',
    description_language = 'en',
    description_alt = 'Ein Platz in Neukölln mit dem Regionalmarkt Dicke Linda und vor Weihnachten dessen Festausgabe mit Produkten aus Brandenburg.',
    description_alt_language = 'de'
WHERE slug = 'kranoldplatz' AND coalesce(description, '') = '';

UPDATE venue
SET description = 'A listed 19th-century brewery complex in Prenzlauer Berg whose brick courtyards hold cinemas, theatres, clubs and event halls, and the Swedish-style Lucia Christmas market in Advent.',
    description_language = 'en',
    description_alt = 'Ein denkmalgeschütztes Brauereiensemble des 19. Jahrhunderts in Prenzlauer Berg, dessen Backsteinhöfe Kinos, Theater, Clubs und Veranstaltungssäle und im Advent den schwedischen Lucia-Weihnachtsmarkt beherbergen.',
    description_alt_language = 'de'
WHERE slug = 'kulturbrauerei' AND coalesce(description, '') = '';

UPDATE venue
SET description = 'A fairground site on Landsberger Allee in Lichtenberg, home of the Lichtenberger Winterzeit, a winter funfair with around 80 rides and a panoramic Ferris wheel.',
    description_language = 'en',
    description_alt = 'Ein Festplatz an der Landsberger Allee in Lichtenberg, Schauplatz der Lichtenberger Winterzeit, eines Winterrummels mit rund 80 Fahrgeschäften und einem Panorama-Riesenrad.',
    description_alt_language = 'de'
WHERE slug = 'landsberger-allee-300' AND coalesce(description, '') = '';

UPDATE venue
SET description = 'Wedding''s long central square, named after Prince Leopold I of Anhalt-Dessau since 1891, with a winter market in December.',
    description_language = 'en',
    description_alt = 'Der lang gestreckte zentrale Platz im Wedding, seit 1891 nach Fürst Leopold I. von Anhalt-Dessau benannt, mit einem Wintermarkt im Dezember.',
    description_alt_language = 'de'
WHERE slug = 'leopoldplatz' AND coalesce(description, '') = '';

UPDATE venue
SET description = 'An island where the Landwehrkanal meets the Spree, once on the line of the Berlin Wall, with listed bridges, Berlin''s first petrol station and a Christmas market in Advent.',
    description_language = 'en',
    description_alt = 'Eine Insel an der Mündung des Landwehrkanals in die Spree, einst Grenzgebiet, mit denkmalgeschützten Brücken, der ersten Berliner Tankstelle und einem Weihnachtsmarkt im Advent.',
    description_alt_language = 'de'
WHERE slug = 'lohmuhleninsel' AND coalesce(description, '') = '';

UPDATE venue
SET description = 'A Kreuzberg market hall of 1891, one of Berlin''s original municipal halls, now known for regional food, street-food evenings and its Christmas market.',
    description_language = 'en',
    description_alt = 'Eine Kreuzberger Markthalle von 1891, eine der ursprünglichen städtischen Markthallen Berlins, heute bekannt für regionale Lebensmittel, Streetfood-Abende und ihren Weihnachtsmarkt.',
    description_alt_language = 'de'
WHERE slug = 'markthalle-neun' AND coalesce(description, '') = '';

UPDATE venue
SET description = 'The market square of Spandau''s old town, a town since 1232, and the heart of the Spandau Christmas market in Advent.',
    description_language = 'en',
    description_alt = 'Der Marktplatz der Spandauer Altstadt, seit 1232 Stadt, und Mittelpunkt des Spandauer Weihnachtsmarkts im Advent.',
    description_alt_language = 'de'
WHERE slug = 'marktplatz-spandau' AND coalesce(description, '') = '';

UPDATE venue
SET description = 'A square in Steglitz by the Markuskirche, a reform-style church of 1911, with a Christmas market that puts sustainability and less waste first.',
    description_language = 'en',
    description_alt = 'Ein Platz in Steglitz an der Markuskirche, einem Reformbau von 1911, mit einem Weihnachtsmarkt, der auf Nachhaltigkeit und wenig Müll setzt.',
    description_alt_language = 'de'
WHERE slug = 'markusplatz' AND coalesce(description, '') = '';

UPDATE venue
SET description = 'The centre of Marzahn, a pedestrian shopping street among the prefab blocks between Eastgate and the Freizeitforum.',
    description_language = 'en',
    description_alt = 'Das Zentrum Marzahns, eine Fußgängerzone zwischen den Plattenbauten vom Eastgate bis zum Freizeitforum.',
    description_alt_language = 'de'
WHERE slug = 'marzahner-promenade' AND coalesce(description, '') = '';

UPDATE venue
SET description = 'Reinhold Begas''s neo-baroque fountain of 1891, moved in 1969 between the Rotes Rathaus and the Marienkirche, where the Berliner Weihnachtszeit Christmas market sets up.',
    description_language = 'en',
    description_alt = 'Reinhold Begas'' neobarocker Brunnen von 1891, seit 1969 zwischen Rotem Rathaus und Marienkirche, wo die Berliner Weihnachtszeit ihren Weihnachtsmarkt aufbaut.',
    description_alt_language = 'de'
WHERE slug = 'neptunbrunnen' AND coalesce(description, '') = '';

UPDATE venue
SET description = 'A traffic hub in northern Schöneberg served by four U-Bahn lines, at the centre of the city''s historic gay quarter, with the Christmas Avenue market in Advent.',
    description_language = 'en',
    description_alt = 'Ein Verkehrsknoten im Norden Schönebergs mit vier U-Bahn-Linien, im Zentrum des historischen schwulen Kiezes, mit dem Markt Christmas Avenue im Advent.',
    description_alt_language = 'de'
WHERE slug = 'nollendorfplatz' AND coalesce(description, '') = '';

UPDATE venue
SET description = 'The rebuilt square between Mitte and Tiergarten, once a busy 19th-century traffic hub and now ringed by high-rises, with the Winterwelt and its toboggan run in winter.',
    description_language = 'en',
    description_alt = 'Der wiederaufgebaute Platz zwischen Mitte und Tiergarten, einst Verkehrsknoten des 19. Jahrhunderts und heute von Hochhäusern umgeben, mit der Winterwelt und ihrer Rodelbahn im Winter.',
    description_alt_language = 'de'
WHERE slug = 'potsdamer-platz' AND coalesce(description, '') = '';

UPDATE venue
SET description = 'A street in Westend that holds a weekly market and, before Christmas, the Weihnachten in Westend market.',
    description_language = 'en',
    description_alt = 'Eine Straße im Westend mit einem Wochenmarkt und vor Weihnachten dem Markt Weihnachten in Westend.',
    description_alt_language = 'de'
WHERE slug = 'preussenallee' AND coalesce(description, '') = '';

UPDATE venue
SET description = 'The neo-Gothic brick town hall of Lichtenberg on Möllendorffstraße, built at the end of the 19th century and still the seat of the district office.',
    description_language = 'en',
    description_alt = 'Das neogotische Backsteinrathaus Lichtenbergs an der Möllendorffstraße, Ende des 19. Jahrhunderts gebaut und bis heute Sitz des Bezirksamts.',
    description_alt_language = 'de'
WHERE slug = 'rathaus-lichtenberg' AND coalesce(description, '') = '';

UPDATE venue
SET description = 'A former railway repair works by Warschauer Straße, now a self-run area of clubs, bars, sport and studios, with a historical Christmas market in Advent.',
    description_language = 'en',
    description_alt = 'Ein früheres Reichsbahnausbesserungswerk an der Warschauer Straße, heute selbstverwaltetes Gelände mit Clubs, Bars, Sport und Ateliers, mit einem historischen Weihnachtsmarkt im Advent.',
    description_alt_language = 'de'
WHERE slug = 'raw-gelande' AND coalesce(description, '') = '';

UPDATE venue
SET description = 'The village green of old Rixdorf in Neukölln, known for its historical Christmas market run by local associations.',
    description_language = 'en',
    description_alt = 'Der Dorfanger des alten Rixdorf in Neukölln, bekannt für seinen historischen Weihnachtsmarkt, den örtliche Vereine ausrichten.',
    description_alt_language = 'de'
WHERE slug = 'richardplatz' AND coalesce(description, '') = '';

UPDATE venue
SET description = 'The Sage Club''s sandy beach bar on the Spree in Kreuzberg, with loungers, food trucks and DJs from Berlin''s club scene.',
    description_language = 'en',
    description_alt = 'Die Strandbar des Sage Clubs an der Spree in Kreuzberg, mit Sand, Liegestühlen, Foodtrucks und DJs aus der Berliner Clubszene.',
    description_alt_language = 'de'
WHERE slug = 'sage-beach' AND coalesce(description, '') = '';

UPDATE venue
SET description = 'The summer residence of the Prussian kings from 1701, a baroque palace with a park on the Spree, whose forecourt holds a romantic Christmas market in Advent.',
    description_language = 'en',
    description_alt = 'Die Sommerresidenz der preußischen Könige ab 1701, ein Barockschloss mit Park an der Spree, vor dem im Advent ein romantischer Weihnachtsmarkt steht.',
    description_alt_language = 'de'
WHERE slug = 'schloss-charlottenburg' AND coalesce(description, '') = '';

UPDATE venue
SET description = 'A square in Köpenick''s old town facing the palace island, with two bronze horses, a large clock and a glass-walled brewery.',
    description_language = 'en',
    description_alt = 'Ein Platz in der Köpenicker Altstadt gegenüber der Schlossinsel, mit zwei Bronzepferden, einer großen Uhr und einer gläsernen Brauerei.',
    description_alt_language = 'de'
WHERE slug = 'schlossplatz-kopenick' AND coalesce(description, '') = '';

UPDATE venue
SET description = 'A street in the Spandauer Vorstadt lined with restored 18th-century houses and the Handwerkervereinshaus, with an environmental Christmas market in Advent.',
    description_language = 'en',
    description_alt = 'Eine Straße in der Spandauer Vorstadt mit restaurierten Häusern des 18. Jahrhunderts und dem Handwerkervereinshaus, mit einem Umwelt- und Weihnachtsmarkt im Advent.',
    description_alt_language = 'de'
WHERE slug = 'sophienstrasse' AND coalesce(description, '') = '';

UPDATE venue
SET description = 'A tree nursery founded in 1720 that was the world''s largest in 1900, with the Späth arboretum laid out from 1879.',
    description_language = 'en',
    description_alt = 'Eine 1720 gegründete Baumschule, um 1900 die größte der Welt, mit dem ab 1879 angelegten Späth-Arboretum.',
    description_alt_language = 'de'
WHERE slug = 'spathsche-baumschulen' AND coalesce(description, '') = '';

UPDATE venue
SET description = 'A former grain warehouse of the Osthafen beside the Oberbaum Bridge, built from 1907 to Friedrich Krause''s design and now an event venue with terraces on the Spree.',
    description_language = 'en',
    description_alt = 'Ein früherer Getreidespeicher des Osthafens an der Oberbaumbrücke, ab 1907 nach Plänen von Friedrich Krause gebaut und heute ein Veranstaltungsort mit Terrassen an der Spree.',
    description_alt_language = 'de'
WHERE slug = 'spreespeicher' AND coalesce(description, '') = '';

UPDATE venue
SET description = 'A historic 37-hectare harness-racing track in Karlshorst, run by an association as an equestrian park, sports ground and event site.',
    description_language = 'en',
    description_alt = 'Eine historische, 37 Hektar große Trabrennbahn in Karlshorst, die ein Verein als Pferdesportpark, Sport- und Veranstaltungsstätte betreibt.',
    description_alt_language = 'de'
WHERE slug = 'trabrennbahn-karlshorst' AND coalesce(description, '') = '';

UPDATE venue
SET description = 'The square in front of the Uber Arena in Friedrichshain, called Mercedes-Platz until 2025, with the Glühwald winter market.',
    description_language = 'en',
    description_alt = 'Der Platz vor der Uber Arena in Friedrichshain, bis 2025 Mercedes-Platz, mit dem Wintermarkt Glühwald.',
    description_alt_language = 'de'
WHERE slug = 'uber-platz' AND coalesce(description, '') = '';

UPDATE venue
SET description = 'A square on Tauentzienstraße in Schöneberg, laid out from 1889 and home to the KaDeWe department store, with a Christmas market beside it.',
    description_language = 'en',
    description_alt = 'Ein Platz an der Tauentzienstraße in Schöneberg, ab 1889 angelegt, mit dem Kaufhaus KaDeWe und einem Weihnachtsmarkt daneben.',
    description_alt_language = 'de'
WHERE slug = 'wittenbergplatz' AND coalesce(description, '') = '';
