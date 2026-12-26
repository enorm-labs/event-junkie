# Techno in Berlin

The `spotlight-techno` post reads this note. The door, the photos and the club formats are in [scene-door-policy.md](scene-door-policy.md), [scene-photo-rules.md](scene-photo-rules.md) and
[scene-formats.md](scene-formats.md).

## What the spotlight counts

`draft spotlight techno` takes the one genre `techno`, in the family `electronic`. It does not count house, trance or the rest of the family. Many
techno nights also carry the tag House.

```text
GET https://event-junkie.de/api/events?genre=techno&from=2027-03-29&to=2027-04-25&size=100&page=0
```

Checked: 2026-12-26

## The history that still shows

- After the Wall came down in 1989, empty buildings in the east of the city became clubs. Techno grew out of these spaces in the 1990s.
- **Tresor** opened in March 1991 in the vaults of a former department store on Leipziger Straße. It had to leave in 2005. Since 2007 it is in a former power station on Köpenicker Straße.
- **Berghain** opened in 2004 in a former power station in Friedrichshain. It came from the club Ostgut, which opened in 1998 and closed in 2003.
- In March 2024, Berlin's techno culture was added to Germany's national list of intangible cultural heritage. This is the German list under the UNESCO convention. It is not the UNESCO World Heritage list, as some headlines said.

Sources: [Wikipedia, Tresor](https://en.wikipedia.org/wiki/Tresor_%28club%29) · [visitBerlin, Tresor](https://www.visitberlin.de/en/tresor) · [Wikipedia, Berghain](https://en.wikipedia.org/wiki/Berghain) · [The Local, techno and UNESCO](https://www.thelocal.de/20240314/berlins-techno-scene-added-to-unesco-world-heritage-list)
Checked: 2026-12-26

## The formats

```text
Club night   — one night, with a door time and no end time
Weekend      — a club open from Saturday night to Monday, as one event
Day party    — a party that starts in the afternoon or the morning
Open-air     — a summer party outside, often on a Sunday
Label night  — a night booked by a record label or a collective
```

A weekend can show as one event in our data. So a club that runs weekends can list few dates.

Checked: 2026-12-26

## What our data shows

On 2026-12-26, these were the listings for January to April 2027:

- Almost all were parties. Friday and Saturday had most of them.
- KitKatClub listed by far the most, about four in ten. Then Tresor, Ritter Butzke, Kreuzwerk, Sisyphos and Berghain / Panorama Bar.
- A spotlight that shows only the busiest room is not a fair picture. Pick from different clubs.
- Most parties start at 22:00 or later, and some in the morning.
- Very few have a presale price, and almost none are free.

**Techno nights are listed late.** On 2026-12-26 we held 87 techno events for the next two weeks, but only 18 for two weeks in April. Our data suggests that
many clubs publish their line-ups only a week or two ahead. So draft a techno spotlight late, and build it again on the day of the upload.

```text
GET https://event-junkie.de/api/events?genre=techno&from=2027-04-01&to=2027-04-14&size=1   # totalElements is the count
```

Checked: 2026-12-26
