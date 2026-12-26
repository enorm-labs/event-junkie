# Parties in Berlin

The `PARTY` event type: club nights and parties, one-off or recurring ([EVENT_SCOPE.md](../EVENT_SCOPE.md)). Every club night is a `PARTY`.
There is no separate club-night type. Party posts, `spotlight-techno` and `spotlight-hip-hop` read this note.

## Where the knowledge is

This note is short, because other notes hold the content:

- The door, the photos, the formats and the words: [scene-door-policy.md](scene-door-policy.md), [scene-photo-rules.md](scene-photo-rules.md),
  [scene-formats.md](scene-formats.md) and [scene-vocabulary.md](scene-vocabulary.md).
- The music: [genre-techno.md](genre-techno.md) and [genre-hip-hop.md](genre-hip-hop.md).

## What our data shows

On 2026-12-26, these were the listings for January to April 2027:

- There were about 930 parties. Most were on Saturday and Friday. Most started from 20:00 to 23:00, and about one in seven had no start time.
- KitKatClub listed the most, then Minimal Bar, Ballhaus Wedding, Alte Kantine and Crack Bellmer.
- About half had an act. A party title often names the night, not an act. Some venues publish no line-up, and then we store none.
- About one in eight was free. The median presale price was about €13. Most parties had no presale price, only a box office price or none.
- No party had a spoken language.
- Techno clubs list their nights late. Many are in our data only one or two weeks before the night. See [genre-techno.md](genre-techno.md).

```text
GET https://event-junkie.de/api/events?eventType=PARTY&from=2027-01-01&to=2027-04-30&size=100&page=0
```

Checked: 2026-12-26

## The rules for a post

- KitKatClub and the other venues with the tag `sex-positive` run sex-positive nights. Ask the operator before a post about them
  ([scene-vocabulary.md](scene-vocabulary.md)).
- Draft a party post late, because the listings arrive late.
- Name the night and the collective, and the acts only when the venue names them.
