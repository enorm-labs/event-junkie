# Berlin's districts at night

What each district holds in our data. A caption that names a district reads this note.

## The district names we use

- Our data uses the 23 districts that Berlin had from 1986 to 2000, not the 12 boroughs that replaced them in 2001. So a venue is in Kreuzberg or Friedrichshain, never in "Friedrichshain-Kreuzberg".
- People in Berlin still use the old names for their part of the city. So the old names are also the clearer ones in a caption.
- The towns in fare zone C, such as Potsdam, are one value each. A caption must not call a venue in Potsdam a Berlin venue. Say "in Potsdam" or "just outside Berlin".
- The list of values is in `events-frontend/src/lib/districts.ts`. The filter is `district=<slug>`.

Sources: `events-frontend/src/lib/districts.ts` · [Wikipedia, Boroughs and neighborhoods of Berlin](https://en.wikipedia.org/wiki/Boroughs_and_neighborhoods_of_Berlin)
Checked: 2026-12-26

## What our data shows

On 2026-12-26, these were the listings from January to March 2027, the busiest Berlin districts first, then Potsdam. A venue name in brackets is one of the busiest in
its district.

- **Mitte** listed the most events, about a fifth of all events. Shows and comedy lead, then parties and concerts. (Downstairs Comedy Club, Deutsches Theater, KitKatClub, the DISTEL, Admiralspalast)
- **Kreuzberg** is the concert district. About half of its events were concerts, then parties and comedy. (BKA Theater, Privatclub, Arcanoa, Ratibortheater, Gretchen)
- **Prenzlauer Berg** mixes shows, comedy, concerts and readings. The planetarium alone listed many shows. (Zeiss-Großplanetarium, Mad Monkey Room, Pfefferberg Theater, Frannz Club)
- **Friedrichshain** has the most parties after Mitte, and the most free events of the districts here. (Minimal Bar, Badehaus, Neue Zukunft, The Wall Comedy Club)
- **Charlottenburg** holds comedy, theatre and jazz. It had very few free events. (Die Wühlmäuse, Renaissance-Theater, A-Trane, Quasimodo)
- **Neukölln** listed fewer events than Charlottenburg, mostly concerts and shows. Our data can miss some of its small bars. (Heimathafen Neukölln, Huxleys Neue Welt, Neuköllner Oper, Comedy Café Berlin)
- **Schöneberg** has variety theatre, jazz and church concerts. (Scheinbar Varieté, Mein Freund Harvey, Apostel-Paulus-Kirche, Metropol)
- **Wilmersdorf** is theatre and cabaret. (Schaubühne am Lehniner Platz, Bar jeder Vernunft)
- **Tiergarten** has the TIPI am Kanzleramt and the Philharmonie.
- **Treptow** has Festsaal Kreuzberg, which is in Alt-Treptow despite its name. It also has the club ship MS Hoppetosse. (Festsaal Kreuzberg, Kulturhaus Insel Berlin, Archenhold-Sternwarte, RSO.Berlin)
- **Wedding** is small in our data, but it holds silent green, where transmediale and CTM play. (Ballhaus Wedding, silent green)
- **Lichtenberg** holds the clubs Sisyphos and OXI. Both list few dates in our data.
- **Potsdam** listed about as many events as Schöneberg. (Waschhaus Potsdam, Kabarett Obelisk, Hans Otto Theater)

```text
GET https://event-junkie.de/api/events?from=2027-01-01&to=2027-03-31&district=<slug>&size=100&page=0
```

A district's count depends on which of its venues are sources. A small count is not proof that a district is quiet.

Checked: 2026-12-26
