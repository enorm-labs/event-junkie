# Theatre and shows in Berlin

The `SHOW` event type: staged performance, from a repertoire play to a variety revue ([EVENT_SCOPE.md](../EVENT_SCOPE.md)). The site calls
the type "Theatre & shows", in German "Theater & Show".

## The formats in one type

The type holds very different evenings. A caption names the kind, not only "a show".

- **Theatre:** a play in the repertoire of a city theatre, such as the Deutsches Theater or the Schaubühne. Each evening is one row.
- **Dance:** dance and dance theatre. There is no separate dance type, so dance is a `SHOW`.
- **Musical:** a staged musical, from a small cabaret room to the Admiralspalast.
- **Variety and revue:** acrobatics, magic and music in one evening, such as the Wintergarten, the Chamäleon, the Scheinbar Varieté and the Friedrichstadt-Palast.
- **Burlesque, drag and cabaret revues:** for example at the 800A Bar & Cabaret and the Bar jeder Vernunft. Kabarett with one speaker is `COMEDY`, not `SHOW`.
- **Circus and ice shows:** a circus season or an ice revue in a hall, such as Tempodrom.
- **Music shows in the planetarium dome:** a light show to recorded music, such as a Queen evening. The astronomy dome shows are out of scope.

On 2026-12-26, a title search found these counts in the shows of January to April 2027.
Variety 59, musical 42, dance 40, improvisation 24, circus 10, burlesque 9. A word in a title is not a type, so treat these counts as an estimate. A search for `drag` found
mostly the planetarium's Imagine Dragons show, so it gives no count.

Sources: [EVENT_SCOPE.md § 2 and § 5](../EVENT_SCOPE.md) · `GET /api/events?eventType=SHOW&from=2027-01-01&to=2027-04-30`
Checked: 2026-12-26

## A run against single evenings

- A long-running show is one row, from the first performance to the last. The row has an `endDate` and no `endTime`.
  The Friedrichstadt-Palast, the Wintergarten, the Chamäleon, Tempodrom and Cirque du Soleil at the Theater am Potsdamer Platz are stored like this.
- A play in a repertoire is not a run. Its performances are single evenings between other plays, so each one is a row.
- A caption names a run by its dates, for example "until 3 July". Do not call a run "tonight" without the time of one performance.

```text
"Bis 3. Juli im Friedrichstadt-Palast" — a run, named by its last day
```

Sources: [EVENT_SCOPE.md § 2](../EVENT_SCOPE.md)
Checked: 2026-12-26

## The query trap

A date range with `from` lists only the rows that **start** in the range. A run that started before the range is not in the result.

- On 2026-12-26, the Friedrichstadt-Palast show _Blinded by Delight_ ran from 2026-12-22 to 2027-07-03. A query from 2027-01-01 did not show it.
- The list without `from` starts today, and it includes the runs that are already on.
- Before a post says that a month has no show at a house, query the house without `from`.

```text
GET https://event-junkie.de/api/events?eventType=SHOW&venue=friedrichstadt-palast
GET https://event-junkie.de/api/events?eventType=SHOW&from=2027-01-01&to=2027-04-30
```

Checked: 2026-12-26

## The rooms

On 2026-12-26, these houses listed the most shows for January to April 2027, against all their events in the same months:

- Schlosspark Theater, 104 of 125
- Deutsches Theater, 81 of 99
- Schaubühne am Lehniner Platz, 70 of 79
- Berliner Ensemble, 68 of 78
- Renaissance-Theater, 63 of 83
- Scheinbar Varieté, 53 of 53

These are theatre rooms by the share rule in the [README](README.md). The Zeiss-Großplanetarium (88 of 367), the Pfefferberg Theater
(55 of 129), the Admiralspalast (54 of 102) and Heimathafen Neukölln (53 of 89) are mixed rooms. A caption does not call them theatres for that count alone.

Checked: 2026-12-26

## The calendar

- The **Theatertreffen** is every May at the Haus der Berliner Festspiele. A critics' jury picks the ten most remarkable productions of the German-speaking theatre.
- The Berliner Festspiele also book a performing-arts season in January.
- The Grand Shows and the variety houses run through the winter. The Wintergarten's Christmas show of 2026 ran until 2027-01-24.

Sources: [Berliner Festspiele, Theatertreffen](https://www.berlinerfestspiele.de/theatertreffen)
Checked: 2026-12-26

## What our data shows

On 2026-12-26, these were the listings for January to April 2027:

- There were about 1,350 shows. Saturday was the busiest day, then Friday and Sunday. Monday was the quietest.
- Most started at 20:00 or 19:00.
- Almost none were free. The median presale price was about €20, from the shows that state a price.
- About 5 in 6 had no spoken language set. Most theatre is in German. Before a caption calls a show English, or without words, check the house's page.

```text
GET https://event-junkie.de/api/events?eventType=SHOW&from=2027-01-01&to=2027-04-30&size=100&page=0
GET https://event-junkie.de/api/events?eventType=SHOW&language=en
```

Checked: 2026-12-26
