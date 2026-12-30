# The club buildings

What some Berlin club buildings were before they became clubs. A caption can use one line of this as context. Each fact has a source that is not a
club guide.

## Kreuzberg and Treptow

- **Gretchen** (Kreuzberg) is in the former stables of the Prussian 1st Garde-Dragoner-Regiment, built in the 1850s. The cross vaults and the columns of
  the stables are the rooms of the club. The club opened in 2011.
- **Prince Charles** (Kreuzberg) is in the courtyard of the Aufbau Haus at Moritzplatz. The Aufbau Haus stands on the site of the former Bechstein
  piano factory. The dance floor is in the former staff swimming pool.
- **Ritter Butzke** (Kreuzberg) is in two former workshop halls of the Butzke works. It opened in 2007 without permits, and closed after a complaint.
  It opened again in October 2009 at Ritterstraße 26, with a permit.
- **Club der Visionäre** is on the Flutgraben, at the border of Alt-Treptow and Kreuzberg. It has one floor and an outdoor area on the water. Its
  opening date is not known, but it goes back to 2000 or earlier.

```text
GET https://event-junkie.de/api/events?venue=gretchen&size=100
```

Sources: [Wikipedia, Gretchen](<https://de.wikipedia.org/wiki/Gretchen_(Club)>) · [Wikipedia, Garde-Dragoner-Kaserne](https://de.wikipedia.org/wiki/Garde-Dragoner-Kaserne) · [visitBerlin, Prince Charles](https://www.visitberlin.de/de/prince-charles) · [Wikipedia, Aufbau Haus](https://de.wikipedia.org/wiki/Aufbau_Haus) · [Wikipedia, Ritter Butzke](https://de.wikipedia.org/wiki/Ritter_Butzke) · [Wikipedia, Club der Visionäre](https://de.wikipedia.org/wiki/Club_der_Vision%C3%A4re)
Checked: 2026-12-27

## Mitte and Schöneweide

- **OHM** (Mitte) is in the battery room of a former power station, next to Tresor on Köpenicker Straße. It opened in 2014 and opened again on
  3 June 2022.
- **RSO.Berlin** is in the Revier Südost, on the site of the former Bärenquell brewery in Niederschöneweide. The Revier Südost is the next project of
  the Griessmühle team, after the Griessmühle on Sonnenallee closed in 2020. The team opened the outdoor area, the Baergarten, in September 2020.
  The club started to run under the name RSO in 2021.

Sources: [CEE CEE, OHM](https://ceecee.cc/en/die-beats-sind-zurueck-im-club-ohm-empfohlen-von-caroline-whiteley/) · [visitBerlin, RSO.Berlin](https://www.visitberlin.de/de/revier-suedost-und-rsoberlin) · [Crack, Baergarten](https://crackmagazine.net/2020/09/revier-sudost-berlin-griessmuehle/) · [Groove, five years of RSO](https://groove.de/2026/11/17/fuenf-jahre-rso-berlin-jubilaeums-line-up-bekanntgegeben/)
Checked: 2026-12-27

## Friedrichshain

- **Kater** is on the north bank of the Spree, at the edge of the Holzmarkt 25 quarter. It is almost on the site of the former Bar 25.
- **Bar 25** was an open-air bar on that bank from 2003 to 2010. It closed in September 2010 after a five-day party.
- After Bar 25, its team opened **Kater Holzig** on the other bank of the Spree, in a former soap factory. The club Planet used the same rooms until 1993.
- The landlords limited Kater Holzig to three years from the start. Later, its operating company became insolvent.
- In 2012, the Swiss foundation Stiftung Abendrot bought the Bar 25 land. The cooperative Holzmarkt 25 eG of the Bar 25 team got a 75-year building
  lease on it.
- The team opened **Kater Blau** there on the first weekend of August 2014. The club changed its name to Kater in August 2025.

Sources: [Wikipedia, Bar 25](https://de.wikipedia.org/wiki/Bar_25) · [Wikipedia, Kater Blau](https://de.wikipedia.org/wiki/Kater_Blau) · [Wikipedia, Holzmarkt 25](https://de.wikipedia.org/wiki/Holzmarkt_25)
Checked: 2026-12-30

## What our data can say

- A venue's description in `http/importer/seed/venues/<slug>.json` names its building in one sentence. A venue's page on the site shows it.
- Our data does not say when a venue opened, or what was on the site before.
- Prince Charles and RSO are Blocked rows in `docs/EVENT_DATA_SOURCES.md`. No importer reads their own pages.

## The rules for a post

- Use a building fact only from this note or from the venue's own page. A club guide or a listing site is not enough.
- Write the past as the past. Ritter Butzke had no permit in 2007, and that is history, not a feature of the club now.
- A club that moved is a new place. Do not call the RSO "the Griessmühle".
- Not checked, so not for a post: that ÆDEN is in the former Burg Schnabel, and that OHM was the club Shift before. No page outside a club guide says
  so.
