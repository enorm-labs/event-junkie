# How shows are announced

How a tour, a show or a line-up becomes public, and what that means for our data. `/event-gaps` and `/instagram-post` read this note.

## The order

A concert or a tour usually goes public in three steps:

1. **The announcement.** The act, the promoter or the venue names the date and the room.
2. **The presale.** For a few days, some buyers can buy first: a fan club, a newsletter, or the customers of one shop.
3. **The general sale.** Everyone can buy. It often starts a few days or a week or two after the presale.

Sources: [Ticket Fairy, presale timing](https://www.ticketfairy.com/tools/presale-timing-planner)
Checked: 2026-12-26

## Lead times

- There is no fixed lead time. It depends on the size of the act and the room.
- A US ticket seller found that pop fans had almost six months on average between the announcement and the show. Other genres had less.
- A ticketing tool plans a rock tour with the announcement about three months before the show. This is a planning default, not a measurement.
- Club nights are announced late. Many techno nights appear only one or two weeks before the night ([genre-techno.md](genre-techno.md)).

Treat these numbers as rough. They come from ticket sellers, not from a study of Berlin.

Sources: [Vivid Seats, time to plan](https://www.vividseats.com/blog/music-genres-most-time-to-plan-for-concerts) · [Ticket Fairy, presale timing](https://www.ticketfairy.com/tools/presale-timing-planner)
Checked: 2026-12-26

## What our data shows

On 2026-12-26, our data held these events per month:

```text
2027-01   2,334
2027-02   1,601
2027-03   1,195
2027-04     902
2027-05     588
2027-06     338
2027-07     180
2027-08     166
```

The further ahead the month, the fewer events. Many venues publish only a few weeks or months ahead.

```text
GET https://event-junkie.de/api/events?from=2027-05-01&to=2027-05-31&size=1    # totalElements
```

Checked: 2026-12-26

## What it means for `/event-gaps`

- A gap more than about two months ahead is often only "not announced yet". Check the venue's page before you call it a missing import.
- A listing site can show a tour date that is not on the venue's own page yet. That is not our gap. The venue's page is our source.
- A gap in the next two weeks is a real gap. The show is announced, and a reader can go.
