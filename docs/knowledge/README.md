# Domain knowledge notes

Background knowledge for the agents that write public text: Instagram posts, topic pages, gap reports. People can read the notes too, but an agent is
the reader they are written for.

## The short version

- One topic per file, flat in this folder: `docs/knowledge/<area>-<topic>.md`. `scripts/ste-lint.sh` reads only one folder level below `docs/`.
- Every section of facts ends with a `Sources:` line and a `Checked:` date. A fact older than 180 days gets checked again before it goes into a public text.
- `scripts/knowledge-parity.sh` checks the queries, the dates and the table below. `scripts/knowledge-parity.sh due` lists the sections to check again today.
- An agent proposes a new fact as a diff. The operator reviews it. Nothing goes into a note without review.
- Write the notes in Simplified Technical English. Put quoted scene language in a code fence.
- No contact details, no private life. Name a person only for the public work the person publishes.

## The notes

| File                                                     | What it covers                                                                                              | Read by                                                     |
| -------------------------------------------------------- | ----------------------------------------------------------------------------------------------------------- | ----------------------------------------------------------- |
| [type-comedy.md](type-comedy.md)                         | Stand-up, Kabarett and improv in Berlin: the formats, the rooms                                             | `/instagram-post` (spotlight)                               |
| [type-reading.md](type-reading.md)                       | Readings, talks, slams and Lesebühnen, the rooms, what our data shows                                       | `/instagram-post` (`spotlight-reading`)                     |
| [type-festival.md](type-festival.md)                     | How to find a festival in our data, and the May festivals                                                   | `/instagram-post` (`festivals-may`)                         |
| [type-party.md](type-party.md)                           | Club nights in our data, with links to the scene and genre notes                                            | `/instagram-post`                                           |
| [type-concert.md](type-concert.md)                       | The concert formats, what our data shows, links to the genre notes                                          | `/instagram-post`                                           |
| [type-quiz.md](type-quiz.md)                             | Pub quizzes and game nights, the rooms, the language                                                        | `/instagram-post`                                           |
| [type-show.md](type-show.md)                             | Theatre, dance, musicals and variety: runs against single evenings, the rooms, the query trap               | `/instagram-post`                                           |
| [type-screening.md](type-screening.md)                   | Screenings, open-air cinema and public viewing, and why winter shows few                                    | `/instagram-post`                                           |
| [type-exhibition.md](type-exhibition.md)                 | Exhibitions as runs, the vernissage, and how to find what is open                                           | `/instagram-post`                                           |
| [industry-ticketing.md](industry-ticketing.md)           | Presale and box office, where Berlin sells tickets, sold out, cancelled and moved shows                     | `/instagram-post`, `/fix-events`, `/event-gaps`             |
| [industry-announcements.md](industry-announcements.md)   | How shows are announced, lead times, and what a gap far ahead means                                         | `/event-gaps`, `/instagram-post`                            |
| [industry-promoters.md](industry-promoters.md)           | Promoter against venue, the kinds in our data, the promoters that book many rooms, the Pyonen               | `/enrich`, `/fix-events`, `/event-gaps`, `/instagram-post`  |
| [music-history.md](music-history.md)                     | The turning points that still show: Hansa, the Dilletanten, Ostrock, after 1989, the clubs now, Berlin acts | `/instagram-post` (`year-ahead`, `numbers`, a caption line) |
| [music-labels-and-scenes.md](music-labels-and-scenes.md) | Echtzeitmusik, its rooms and festivals, the label rooms, and why our data shows little of it                | `/instagram-post`, `/event-gaps`                            |
| [genre-jazz.md](genre-jazz.md)                           | Jazz in Berlin: the clubs, the sessions, the festivals                                                      | `/instagram-post` (spotlight)                               |
| [genre-rock.md](genre-rock.md)                           | The rock family, indie included: the rooms, what our data shows                                             | `/instagram-post` (spotlight)                               |
| [genre-techno.md](genre-techno.md)                       | Techno: the history that still shows, the formats, late listings                                            | `/instagram-post` (spotlight)                               |
| [genre-hip-hop.md](genre-hip-hop.md)                     | The hip-hop family and R&B: the labels, concerts against parties                                            | `/instagram-post` (spotlight)                               |
| [genre-punk.md](genre-punk.md)                           | The punk family: SO36, KØPI, the festival, what our data shows                                              | `/instagram-post` (spotlight)                               |
| [scene-door-policy.md](scene-door-policy.md)             | How a club door works, the operator's advice, the rules for a post                                          | `/instagram-post`                                           |
| [scene-photo-rules.md](scene-photo-rules.md)             | Why clubs ban photos, and what a post can show                                                              | `/instagram-post` (cover photo)                             |
| [scene-venues.md](scene-venues.md)                       | What some club buildings were before, with sources, and the rules for a post                                | `/instagram-post`                                           |
| [scene-formats.md](scene-formats.md)                     | The formats of a club night, and how each shows in our data                                                 | `/instagram-post`                                           |
| [scene-vocabulary.md](scene-vocabulary.md)               | The words a caption uses and avoids, and the rules for queer spaces                                         | `/instagram-post` (caption)                                 |
| [berlin-calendar.md](berlin-calendar.md)                 | The recurring dates of the Berlin year, and the holiday rules                                               | `/instagram-post` (big date)                                |
| [berlin-districts.md](berlin-districts.md)               | The district names we use, and what each district holds                                                     | `/instagram-post`                                           |
| [berlin-customs.md](berlin-customs.md)                   | Start times, getting home, Spätis, cash, bottle deposits                                                    | `/instagram-post`                                           |

## File names

The first word of a file name is its area:

| Prefix      | The area                                                                                     |
| ----------- | -------------------------------------------------------------------------------------------- |
| `type-`     | One event type from `EventType`, such as `type-comedy.md`                                    |
| `genre-`    | One genre or one genre family from `/api/genres`, such as `genre-jazz.md` or `genre-rock.md` |
| `berlin-`   | The city: districts, transport, seasons, local customs                                       |
| `scene-`    | Club culture: door policy, photo rules, how the scene talks about itself                     |
| `industry-` | The event business: promoters, ticketing, how a line-up is announced                         |
| `music-`    | Music history and the Berlin scenes that a genre note does not cover                         |

Add a file only when it has content. Do not add an empty file for an area.

## How a note is written

A note is a list of short facts under headings. An agent reads every sentence literally. So write one fact per sentence, and keep every hedge.
If two sources disagree, write that they disagree, and name both.

End each section of facts with these two lines. A section of rules for a post, or of links to other notes, has neither:

```markdown
Sources: [visitBerlin, Distel](https://www.visitberlin.de/en/distel-cabaret-theatre) · `GET /api/events?eventType=COMEDY&from=…&to=…`
Checked: 2026-12-26
```

### Facts from our own data

Our database already holds the venues, the events and the genres. Do not copy that data into a note, because it goes out of date. Write the query
instead. A note can give a measurement with its date: "On 2026-12-26, Downstairs Comedy Club listed the most comedy events for January to March."
A room that lists many events of a genre is not always a room of that genre. A big mixed room can rank high by count alone. Before a note
calls a venue a punk room or a hip-hop club, compare its count with all its events in the same weeks (`venue=<slug>`). The public API is
`https://event-junkie.de/api/events`. Its filters include `eventType`, `genre`, `venue`, `district`, `language` and `free`.

### Facts from the web

- Write a fact in your own words, and link the source. Do not copy a paragraph from Wikipedia, a venue or a magazine.
- Prefer the venue's own site or a primary source to a tourist guide.
- MusicBrainz is available offline through `scripts/musicbrainz-mirror.py`. Its core data (artists, aliases, areas) is CC0, and a note can use it.
- The MusicBrainz tags are CC BY-NC-SA. They stay on the operator's machine. A note can give a conclusion from the tags, but never the tag lists or counts.

### People

The repository is public, and a name is personal data ([LEGAL.md §7.3](../LEGAL.md)). Write about venues, series and formats first. Name a person
only for public work that the person publishes, such as a residency, a label or a founded venue. Never write contact details or private life.

### Quoted language

Scene vocabulary and tone examples are not STE. Put them in a code fence, which `ste-lint.sh` does not read:

```text
"Open mic" — anyone can sign up for a short set, often five minutes
```

## How a note grows

1. An agent reads the note that matches its task before it writes.
2. If the run finds a missing or wrong fact, the agent shows the change as a diff.
3. The operator accepts or rejects it. An accepted change goes into a normal PR.

Every skill in the "Read by" column follows these steps. `scripts/knowledge-parity.sh` fails when a skill in that column does not name this folder.

### When a note changes

| The occasion                                                      | What tells you                                                       |
| ----------------------------------------------------------------- | -------------------------------------------------------------------- |
| A skill run finds a missing or wrong fact                         | The skill's last step proposes a diff                                |
| A change renames a filter, an event type or a genre family        | `scripts/knowledge-parity.sh` fails in `validate-docs.yml`           |
| A section's `Checked:` date is 150 or more days old               | `/daily-check` runs `scripts/knowledge-parity.sh due`                |
| A session learns a fact about the city, the scene or the business | `/wrap-up` Step 5 proposes a diff                                    |
| A skill starts to write public text                               | Add the skill to the "Read by" column, and the read step to its file |

The re-check starts at 150 days. Each day, `due` lists the oldest sections: at least five, and enough to check all of them before they pass 180 days.
A re-check writes the date of the check, never an earlier or a later date. So the dates of the notes spread over the days of the re-check.
