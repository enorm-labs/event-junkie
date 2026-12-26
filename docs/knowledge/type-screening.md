# Screenings in Berlin

The `SCREENING` event type: a film screening, open-air cinema or a football public viewing at a venue ([EVENT_SCOPE.md](../EVENT_SCOPE.md)).

## What counts

- A screening that is an event: a film with a talk or with live music, a short-film night, or a club's monthly film night.
- **Open-air cinema:** a film outdoors in the summer, for example in a park venue.
- **Public viewing:** a football match on a screen at a venue. A livestream with no venue to go to is out.
- A cinema's daily programme is out. A planetarium dome show is out too, because it plays several times a day, as a film does.

Sources: [EVENT_SCOPE.md § 2 and § 5](../EVENT_SCOPE.md)
Checked: 2026-12-26

## The season

- Open-air cinema and public viewing take place outdoors. Expect them from late spring to early autumn.
- So a count in winter says nothing about the summer. Do not compare a January count with a July count.
- Public viewing usually follows a big football tournament.

Sources: [EVENT_SCOPE.md § 2](../EVENT_SCOPE.md)
Checked: 2026-12-26

## What our data shows

On 2026-12-26, these were the listings for January to April 2027:

- There were 13 screenings. The type is small, so a post about it needs the summer.
- Lindenpark Potsdam and the Humboldt Forum listed 3 each. The others were at the Volksbühne, silent green, Urania, ZK/U and other mixed rooms.
- No venue is a cinema room by the share rule in the [README](README.md). Each one lists many other events.
- 5 of the 13 were free. The median presale price was €5, from the 5 that state a price.
- Lindenpark Potsdam has a monthly film night with a bar.

```text
GET https://event-junkie.de/api/events?eventType=SCREENING&from=2027-01-01&to=2027-04-30
GET https://event-junkie.de/api/events?eventType=SCREENING&free=true
```

Checked: 2026-12-26
