# Promoters

What a promoter does, how it differs from a venue, and how our data shows it. `/enrich`, `/fix-events`, `/event-gaps` and `/instagram-post`
read this note. The reviewed promoter data is in [docs/promoters/](../promoters/README.md). This note does not copy it.

## Promoter and venue

- **A venue** owns or rents the room. It runs the bar, the door and the technology.
- **A promoter** (Veranstalter) books the act, pays the fee, sets the ticket price and takes the risk of the show. It rents the room or splits
  the takings with the venue.
- **A tour promoter** books a whole tour in many cities. **A local promoter** books shows in one city, often in many rooms.
- **A venue that books its own programme** is its own promoter.
- The roles overlap. One company can own venues and promote tours at the same time.

Sources: [Wikipedia, promoter](<https://en.wikipedia.org/wiki/Promoter_(entertainment)>) · [Wikipedia, tour promoter](https://en.wikipedia.org/wiki/Tour_promoter)
Checked: 2026-12-26

## The kinds in our data

`docs/promoters/README.md` defines a `kind` for each promoter. A kind can be a business that books other acts, a collective, a label or a
media partner. It can also be a venue that credits itself, a sponsor, a party series, or an act that promotes itself. Read the kind before a caption calls a name a
"promoter". A magazine that presents a show is a media partner, not the promoter.

Sources: [docs/promoters/README.md](../promoters/README.md)
Checked: 2026-12-26

## What our data shows

On 2026-12-26, our data had 744 promoters, and 424 had upcoming events.

- Trinity Music had the most upcoming events, 368, in 28 venues. Huxleys Neue Welt, Hole 44 and Mikropol had the most of them.
- Landstreicher Konzerte had 136 in 26 venues, and Loft Concerts 70 in 22 venues.
- d2m berlin, Greyzone Concerts, All Rooms, Semmel Concerts, Concertbüro Zahlmann and New Berlin Konzerte had 46 to 62 each.
- In a sample of 400 events, about one in five named a promoter.

A big local promoter books many rooms. So the same promoter's shows can be at a small club one night and a big hall the next.

```text
GET https://event-junkie.de/api/promoters?size=100&page=0          # upcomingEventCount, kind
GET https://event-junkie.de/api/events?promoter=<slug>&size=100      # its events and venues
```

Checked: 2026-12-26

## The rules for a post

- Name the act and the venue first. Name a promoter only when the venue's page names it.
- Never name a person as a promoter. Some credits are a person's name. Leave them out.
- A promoter is not a reason for a post. The act, the room or the night is.
