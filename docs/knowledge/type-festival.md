# Festivals in Berlin

The `FESTIVAL` event type: multi-day or multi-stage events ([EVENT_SCOPE.md](../EVENT_SCOPE.md)). The `festivals-may` post and the festival
dates in [berlin-calendar.md](berlin-calendar.md) read this note. The calendar note has the big festivals of each month. This note says how
to find a festival in our data.

## A festival is not always a `FESTIVAL`

Our data shows a festival in two ways:

- **The type `FESTIVAL`.** The venue lists the festival as one event, or as one event per day.
- **The `festival` field.** The festival lists each concert, party or talk as its own event, and each event links to the festival. These
  events keep their own type, such as `CONCERT` or `PARTY`.

Many festivals have neither. A festival that plays across many venues is often in our data only as separate events, with the festival's
name in the title.

So a festivals post searches three ways: `eventType=FESTIVAL`, the `festival` field, and the festival's name with `q=`.

## What our data shows

On 2026-12-26, these were the listings for January to August 2027:

- 44 events had the type `FESTIVAL`. Only 5 had an end date after the start date. Most multi-day festivals were one event per day.
- Of all about 7,300 events, only 28 had the `festival` field. 25 of them were CTM, with the types `CONCERT`, `PARTY` and `READING`.
- No `FESTIVAL` event had a spoken language. Few had a price.
- The `FESTIVAL` events with the most days were at silent green (transmediale, A MAZE.), the Columbia Theater (DESERTFEST) and Astra
  Kulturhaus (OUT OF LINE WEEKENDER).

```text
GET https://event-junkie.de/api/events?eventType=FESTIVAL&from=2027-01-01&to=2027-08-31&size=100&page=0
GET https://event-junkie.de/api/events?festival=ctm-festival-2027
GET https://event-junkie.de/api/events?q=<festival name>&from=<first day>&to=<last day>
```

Checked: 2026-12-26

## May 2027

The `festivals-may` post covers 5 to 8 May 2027.

- **A MAZE. / Berlin** is a festival of experimental games and playful media. It plays at silent green and other rooms. In 2027 it
  is the 16th edition, from 5 to 8 May.
- **OUT OF LINE WEEKENDER** at Astra Kulturhaus is listed from 6 to 8 May. The title is the only detail in our data. Check the line-up on the
  venue's page before the post.
- **DESERTFEST** at the Columbia Theater is listed from 14 to 16 May, after the post's dates.

Sources: [berlin.de, A MAZE. 2026](https://www.berlin.de/gamescapital/events/a-maze-berlin-2026-1656586.en.php) · our data, 2026-12-26
Checked: 2026-12-26

## The rules for a post

- A festival with one event per day is one festival. Count it once.
- Use the festival's own name and spelling, such as "A MAZE." with the dot.
- A festival day in our data often has no line-up. Take the line-up from the festival's own page, and check it again before the post.
