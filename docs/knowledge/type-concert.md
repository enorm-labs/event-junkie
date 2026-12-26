# Concerts in Berlin

The `CONCERT` event type: live music, from back rooms to arenas, with open stages and jam sessions too ([EVENT_SCOPE.md](../EVENT_SCOPE.md)).
It is the biggest type. The weekly posts and the genre spotlights read this note.

## Where the knowledge is

The genre notes hold the music and the rooms of each scene: [genre-rock.md](genre-rock.md), [genre-punk.md](genre-punk.md),
[genre-hip-hop.md](genre-hip-hop.md), [genre-jazz.md](genre-jazz.md) and [genre-techno.md](genre-techno.md).

## The formats

```text
Club show    — one band or act with a support act, in a club or a small hall
Hall show    — a touring act in a big hall or an arena
Open stage   — anyone can play a short set. A CONCERT with no act in our data.
Jam session  — musicians play together without a set line-up. Often jazz.
Support      — the act that plays before the main act. Billed second.
```

Sources: [EVENT_SCOPE.md § 2](../EVENT_SCOPE.md)
Checked: 2026-12-26

## What our data shows

On 2026-12-26, these were the listings for January to April 2027:

- There were about 2,000 concerts. Friday and Saturday were the busiest days, but every day had many. Most started at 20:00.
- Privatclub listed the most, then Arcanoa, Huxleys Neue Welt, the Columbia Theater and the A-Trane. No single room had more than about 4%.
- Almost 9 in 10 had at least one act. About 6 in 10 had a doors time.
- Few were free. The median presale price was about €27.
- About 40 were sold out already. Check `soldOut` before a post names a concert.
- Almost no concert had a spoken language, because the language is not a point for music.

```text
GET https://event-junkie.de/api/events?eventType=CONCERT&from=2027-01-01&to=2027-04-30&size=100&page=0
```

Checked: 2026-12-26

## The rules for a post

- Name the act first, then the room.
- Never post a sold-out concert as a tip. A post can name it as sold out, but the slide's other events must be ones a reader can go to.
- An open stage or a jam session is a reason for its own post, not a gap in the line-up. The `spotlight` of the open stages covers them.
