# Berlin scenes outside the genre notes

The scenes that no genre note covers well, and the festivals and labels that carry them. `/instagram-post` and `/event-gaps` read this note.

## Echtzeitmusik: the experimental and improvised scene

- **Echtzeitmusik** ("real-time music") is the name of Berlin's scene for experimental and improvised music. It grew in the empty rooms of
  East Berlin after 1989. The name first appeared on a concert flyer in 1994.
- The musicians say it is not a genre. It is a name for experimental music with a shared do-it-yourself way of working.
- The scene plays in small rooms. Its musicians name **ausland**, **KM28** and **Sowieso** among the important ones.
- **biegungen im ausland** is one of the oldest Berlin series for experimental and improvised music.

Sources: [Free Jazz Collective, Echtzeit@30](https://www.freejazzblog.org/2021/12/echtzeit30-introduction-day-1.html) · [field notes, biegungen im ausland](https://field-notes.berlin/en/resources/scene/biegungen-im-ausland)
Checked: 2026-12-26

## What our data shows

On 2026-12-26, these were the listings for January to April 2027:

- 50 events had an ambient, experimental or noise genre tag.
- The rooms with the most were bigger rooms: Berghain, RSO.Berlin, Neue Zukunft, silent green and Liquidrom.
- ausland, Kühlspot Social Club and Morphine Raum are imported sources, but none of them listed an event in these months. Kühlspot had one on
  28 December 2026.
- KM28 and Sowieso are not in our data.

So our data shows only a small part of this scene. The small rooms probably list their concerts only a short time before the date. A post
about the scene uses the next two weeks, not the next two months.

```text
GET https://event-junkie.de/api/events?venue=ausland&size=100
GET https://event-junkie.de/api/events?genre=experimental&from=2027-01-01&to=2027-04-30
```

Checked: 2026-12-26

## The festivals that carry it

- **CTM** in January and **Berlin Atonal** in August are the big festivals for experimental electronic music. Their dates are in
  [berlin-calendar.md](berlin-calendar.md).
- **MaerzMusik** is the Berliner Festspiele's festival for contemporary music, every March since 2002. It calls itself a festival for "time
  issues". In 2027 it has its 25th edition, and it opens on 10 March at the Haus der Berliner Festspiele.
- On 2026-12-26, our data held no MaerzMusik event. An `/event-gaps` run can check it.

Sources: [visitBerlin, MaerzMusik 2027](https://www.visitberlin.de/en/event/maerzmusik-2027) · [berlin-calendar.md](berlin-calendar.md)
Checked: 2026-12-26

## Labels and rooms

- Some Berlin rooms belong to a label. **Morphine Raum** is the room of the label Morphine Records, and its programme is on the label's site.
- **Tresor** has its own label, Tresor Records. **Berghain** has Ostgut Ton. See [genre-techno.md](genre-techno.md) for the clubs.
- A label night is a format of its own ([scene-formats.md](scene-formats.md)). A caption names the label when the venue does.

Sources: [EVENT_DATA_SOURCES.md](../EVENT_DATA_SOURCES.md) · [Wikipedia, Tresor](https://en.wikipedia.org/wiki/Tresor_%28club%29) · [Wikipedia, Berghain](https://en.wikipedia.org/wiki/Berghain)
Checked: 2026-12-26
