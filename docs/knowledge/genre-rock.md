# Rock and indie in Berlin

The `spotlight-rock` post reads this note.

## What the spotlight counts

`draft spotlight rock` takes the genre family `rock`, which the site calls "Rock & Indie". So it counts every genre in the family, not only rock.
The family includes indie, alternative, krautrock, garage rock, grunge, hard rock and many more. The list is in `/api/genres`, filtered by
`"family": "rock"`.

A post about "rock" must also show indie. On 2026-12-26, more than a third of the family's events from January to April 2027 carried the tag Indie.

```text
GET https://event-junkie.de/api/events?family=rock&from=2027-03-01&to=2027-03-28&size=100&page=0
```

Checked: 2026-12-26

## The rooms

- **SO36** in Kreuzberg opened in August 1978, out of the West Berlin squat scene. It was a centre of punk for a long time, and it still books concerts and parties. The name is the old postcode of the area.
- **Lido** in Kreuzberg is a 1950s cinema. Since 2006 it is a mid-size room for indie and rock, for about 500 people.
- **Columbia Theater** in Tempelhof is a mid-size room, next to the larger Columbiahalle.
- **Privatclub** in Kreuzberg is a small concert room.
- **Schokoladen** in Mitte is a small underground room in a former chocolate factory.
- **Wild at Heart** in Kreuzberg is a rock'n'roll and punk bar with concerts.

Sources: [Wikipedia, SO36](https://en.wikipedia.org/wiki/SO36) · [visitBerlin, SO36](https://visitberlin.de/en/so36) · [visitBerlin, Lido](https://www.visitberlin.de/en/lido) · [Time Out, Lido](https://www.timeout.com/berlin/attractions-and-museums/lido)
Checked: 2026-12-26

## What our data shows

On 2026-12-26, these were the listings of the family for January to April 2027:

- Almost all were concerts. A few were parties, such as 80s and soul nights.
- Privatclub listed the most, ahead of Schokoladen, Frannz Club, Hole 44, Wild at Heart and Huxleys Neue Welt.
- Kreuzberg had the most events, then Friedrichshain, Prenzlauer Berg and Neukölln.
- Most concerts start at 20:00. Friday and Saturday are the busiest days.
- Very few were free. The median presale price was about €27.
- The tags are wide. After Rock and Indie, the most usual were Pop, Punk, Alternative, Folk and Metal. A post must check that a pick is really rock or indie.
- Our data holds rock concerts months ahead. The count for a fortnight in April was about as high as for one in January. So a spotlight can be drafted early.

Checked: 2026-12-26
