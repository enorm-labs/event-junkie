# Readings and talks in Berlin

The `READING` event type: literary readings, spoken word, poetry slams, talks and panels ([EVENT_SCOPE.md](../EVENT_SCOPE.md)). The
`spotlight-reading` post reads this note.

## Four formats in one type

The type holds four different kinds of evening. A caption names the kind, not only "a reading".

- **Lesung:** an author reads from a new book, often with a talk after it. Many are on a book tour.
- **Talk, Gespräch or panel:** two or more people discuss a book, a political topic or a science topic. Many debates are in this group.
- **Poetry slam:** poets perform short texts against a time limit, and the audience picks a winner. Science slams use the same rules for research.
- **Lesebühne:** a fixed group of authors reads short, funny texts every week, often with songs. It is a Berlin form.

Sources: [EVENT_SCOPE.md § 2](../EVENT_SCOPE.md)
Checked: 2026-12-26

## The Lesebühnen

- The Lesebühne grew in Berlin in the second half of the 1990s.
- The **Reformbühne Heim & Welt** is one of the oldest Lesebühnen that still read. Its texts are written to be read aloud.
- Wladimir Kaminer is the best-known author who came from the Berlin Lesebühnen.
- In our data, the Reformbühne reads at Baiz on Sunday evenings.
- A Lesebühne is not stand-up and not a slam. Its authors read from paper, and there is no winner.

Sources: [taz, Berlin and its Lesebühnen](https://taz.de/Zu-Hause-in-Berlin/!624127/) · [Studia theodisca, Lesebühne Ost](https://riviste.unimi.it/index.php/StudiaTheodisca/article/view/4400/4469)
Checked: 2026-12-26

## Poetry slam

- Slams came from the USA to Germany in the early 1990s. Berlin had one of the first German slams, at the Ex'n'Pop bar.
- The first German championship took place in Berlin in 1997.
- Berlin has German slams, English slams and themed slams, such as queer slams and science slams.

Sources: [Heimatkunde, slam poetry in Germany](https://heimatkunde.boell.de/de/node/1325) · [Study in Germany, poetry slams](https://www.study-in-germany.com/en/germany/discover-germany/poetry-slams/)
Checked: 2026-12-26

## The rooms

- **Pfefferberg Theater** in Prenzlauer Berg books author readings and talks almost every evening.
- **Volksbühne** and **Deutsches Theater** book talks and political debates beside their plays.
- **Urania** in Schöneberg is a public education house with talks on science and society.
- **Zeiss-Großplanetarium** and **Archenhold-Sternwarte** book talks on astronomy and science.
- **Humboldt Forum** books talks and discussion series.

The theatres book many other things. The share rule in the [README](README.md) applies before a caption calls a room a reading room.

Checked: 2026-12-26

## The calendar

- The **internationales literaturfestival berlin** is every September, at the Haus der Berliner Festspiele and across the city. It started in 2001.
- `spotlight-reading` posts in March, July and November ([calendar.tsv](../instagram/calendar.tsv)).

Sources: [visitBerlin, ilb 2027](https://www.visitberlin.de/en/node/2253805)
Checked: 2026-12-26

## What our data shows

On 2026-12-26, these were the listings for January to April 2027:

- There were about 400 readings. Sunday was the busiest day, then Tuesday to Thursday. Most started at 19:00 or 20:00.
- The busiest rooms were the Zeiss-Großplanetarium, the Pfefferberg Theater, the Volksbühne, the Deutsches Theater and Baiz.
- About one in eight was free. The median presale price was about €18.
- About 30 were slams, found by `slam` in the title.
- Almost 9 in 10 had no spoken language set. Most readings are in German. Before a caption calls one English, check the title and the venue's page.

```text
GET https://event-junkie.de/api/events?eventType=READING&from=2027-01-01&to=2027-04-30&size=100&page=0
GET https://event-junkie.de/api/events?eventType=READING&q=slam&from=2027-01-01&to=2027-04-30
```

Checked: 2026-12-26
