# Exhibitions in Berlin

The `EXHIBITION` event type: an exhibition as one run, from the opening day to the closing day ([EVENT_SCOPE.md](../EVENT_SCOPE.md)).

## A run and its evening

- An exhibition is one row. `eventDate` is the opening day and `endDate` is the closing day. The row has no `endTime`.
- The **vernissage** is the opening evening. Its time is the row's `startTime` when the venue states one.
- A **finissage** is the closing evening. Some venues list it as a row of its own.
- A gallery that lists the show once for each open day is folded into one row by the importer.
- A caption names the run by its dates, for example "until 6 June". It names the vernissage only with its own date and time.

```text
"Vernissage" — the opening evening, often with drinks and the artists
"Finissage" — the closing evening
```

Sources: [EVENT_SCOPE.md § 2](../EVENT_SCOPE.md)
Checked: 2026-12-26

## The query trap

A date range with `from` lists only the rows that **start** in the range. Most exhibitions started before it.

- On 2026-12-26, the list without `from` held 21 exhibitions. 13 of them were runs that started in 2025 or 2026.
- A query from 2027-01-01 to 2027-04-30 found only 8.
- To find what is open now, query without `from`.

```text
GET https://event-junkie.de/api/events?eventType=EXHIBITION
GET https://event-junkie.de/api/events?eventType=EXHIBITION&from=2027-01-01&to=2027-04-30
```

Checked: 2026-12-26

## The rooms

- The **Humboldt Forum** held most of the long runs on 2026-12-26. Some of them run for more than a year.
- **silent green** and **Kraftwerk Berlin** list runs of a few weeks, such as an installation.
- Galleries, project spaces and culture houses list single evenings: a vernissage or a finissage. Examples are Zimmer 16, the Orangerie Neukölln and the Kulturhaus Babelsberg.
- No venue in our data is an exhibition room by the share rule in the [README](README.md). The Humboldt Forum books talks and screenings too, and a culture house that lists one vernissage is a mixed room.

Checked: 2026-12-26

## What our data shows

On 2026-12-26:

- There were 21 exhibitions in the list without `from`. The Humboldt Forum held 8 of them, more than any other venue.
- 7 of the 8 that start in January to April 2027 were free. None stated a presale price.
- None had a spoken language set.

Checked: 2026-12-26
