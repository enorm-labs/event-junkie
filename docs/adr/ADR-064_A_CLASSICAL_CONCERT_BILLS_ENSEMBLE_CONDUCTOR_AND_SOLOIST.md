# ADR-064: A classical concert bills its ensemble, conductor and soloists

## Status

**Accepted (2027-01-02). `ArtistRole` gains `ENSEMBLE`, `CONDUCTOR` and `SOLOIST`. A classical concert bills its acts with these three roles, and never
as headliner and support. Classical concerts are in scope as soon as the roles are released.**

Not implemented. The model question comes from [#335](https://github.com/enorm-labs/event-junkie/issues/335).

Does not supersede anything. [ADR-003](ADR-003_ENTITY_DOMAIN_SEPARATION.md) fixes the shape of the event path, and this decision adds no table to it.
[ADR-031](ADR-031_ARTIST_IDENTITY_HUB.md) already types an act as `PERSON`, `GROUP`, `ORCHESTRA` or `CHOIR`. That type says what an act is. It does not say
what the act does on one night. This decision does not cover opera and ballet, which stay open in #335.

## Context

The site has no classical concerts. EVENT_SCOPE.md §3.4 defers them, and the reason is the data model. `ArtistRole` has `HEADLINER`, `SUPPORT`, `GUEST`, `DJ` and
`LIVE`. None of them says "conductor", and an orchestra has no support act. An import with today's roles would store wrong data across hundreds of events.

The genre half is solved. The `CLASSICAL` genre family exists, and `klassik` folds onto `Classical`. Only the roles are missing.

The houses publish the roles. On 2027-01-02, the concert pages of two sites named each performer with a function:

| Source                 | Concert                     | What the page names                                                                                   |
| ---------------------- | --------------------------- | ----------------------------------------------------------------------------------------------------- |
| Konzerthaus Berlin     | 2027-01-11, RSB             | The orchestra, Sir Mark Elder (`Dirigent`), Gautier Capuçon (`Violoncello`)                           |
| Konzerthaus Berlin     | 2027-01-10, Junges Ensemble | An orchestra, a choir, a `Leitung`, a pianist and five singers, each with a voice                     |
| Konzerthaus Berlin     | 2027-01-17, chamber matinee | Eight musicians with their instruments, and no ensemble                                               |
| ROC Berlin (Sendesaal) | 2027-01-20, Ultraschall     | The orchestra, Vitali Alekseenok (`Dirigent`), Tamara Stefanovich (`Klavier`)                         |
| ROC Berlin (Sendesaal) | 2027-01-14, La voix humaine | The orchestra, and Barbara Hannigan as `Dirigentin und Sopran`. The list also names three technicians |

Thus a parser can read the role from the page. It does not have to guess.

### The constraints a candidate had to satisfy

- **One act has one row per event.** `event_artist` is unique on `event_id` and `artist_id` (`docs/architecture/schema.sql`). Barbara Hannigan cannot have
  two rows on one night.
- **An unknown role becomes `HEADLINER`.** `ArtistRole.parseOrDefault` does this. A backend that does not know a new role shows a conductor as the headliner.
- **No new category of personal data** without a change to LEGAL.md §7.3a. The name of a performer and the billing are already in §7.3.

## Candidate options

1. **Three new roles in `ArtistRole`.** One enum grows. `event_artist.role` is a text column with no check constraint, so no migration is necessary.
2. **The existing roles.** The orchestra is the headliner, and the conductor and the soloists are guests. This costs nothing, but the site then states
   something false. #335 rejects it.
3. **The ensemble as the only act.** The conductor and the soloists stay in the title and the description. No visitor could then follow a pianist or find
   the next concert of a conductor.
4. **A membership table.** An act has members, as [#5830](https://github.com/enorm-labs/event-junkie/issues/5830) proposes. Membership is a lasting fact about two
   acts. A guest conductor and a soloist belong to one night, so the table does not answer this question.

## Decision

**Option 1.** The function belongs to one night, and `event_artist` is the row that describes one act on one night.

The rules:

1. **`ENSEMBLE`** is an orchestra, a choir, a chamber orchestra or a chamber group that performs under one name. A concert can have more than one.
2. **`CONDUCTOR`** is the person who leads the performance: `Dirigent`, `Dirigentin`, `Leitung` or `Musikalische Leitung`.
3. **`SOLOIST`** is a performer whom the source names with an instrument or a voice. This includes a pianist who plays a recital alone, and each musician of
   a chamber concert with no named ensemble.
4. **A person with two functions gets one row.** `CONDUCTOR` wins over `SOLOIST`.
5. **The billing order is ensembles, then conductors, then soloists.** Inside one role, the order of the source stays.
6. **A composer is not an act.** The same applies to a technician, a moderator and an author of an introduction. They get no row.
7. **The source must state the function.** A parser does not read it from a name or from a title. An act with no stated function gets `ENSEMBLE` only when the source
   lists it as the ensemble. Otherwise the parser bills nobody.
8. **The roles are for classical concerts only.** A jazz quartet, a band with an orchestra and a film concert keep the roles of today.

## Consequences

- **The roles ship before the first importer that writes them.** Otherwise the BFF shows each conductor as a headliner. The roles and the first importer are two
  pull requests, and the first one must be released.
- **Every list of roles changes by hand**: the enum, both generated API schemas, `ARTIST_ROLES` in `events-admin/src/api/events.ts` and the `events.role`
  labels in both languages.
- **A role label appears on each row of a classical line-up.** `EventLineup.vue` shows the labels when one act is not a headliner. A concert with six soloists
  repeats "Soloist" six times.
- **The instrument is lost.** The page says "Soloist", not "Piano". The source publishes the instrument, so a later column can hold it after a new import.
- **The second function is lost.** The line-up does not say that Barbara Hannigan also sings. The title and the description can still say it.
- **The genre rules need no change.** `GenreDerivationService` leaves out `SUPPORT` and `GUEST` only, so the three roles count as acts that carry a genre.
- **The comedian rule does not apply.** `PerformerTyping` reads `HEADLINER` only, which is correct for a classical concert.
- **Many more natural persons get an artist page.** The data category stays the same, and so does the removal route of LEGAL.md §7.3. The number of rows
  for the MusicBrainz lookup and for the review grows.
- **Students are not covered by this argument.** A class recital at a university names students. Their names need a separate decision before an import.
- **The importers that drop classical nights keep their filters.** EVENT_SCOPE.md §3.4 lists them. Each filter goes in a change of its own, because the page of
  each house must name the functions.
- **Documents change with the implementation**: EVENT_SCOPE.md §3.4 and §5, EVENT_DATA_SOURCES.md, DATA_MODEL.md and the scope text of the About page.

## When to revisit

- When opera or ballet comes into scope. Then a director, a choreographer and a company need a place.
- When visitors ask for the instrument, or when rule 4 hides a second function often.
- When #5830 adds membership. A chamber group could then list its musicians on its own page.

## References

- [#335](https://github.com/enorm-labs/event-junkie/issues/335) — the deferral, and the model question
- [#5830](https://github.com/enorm-labs/event-junkie/issues/5830) — members of an ensemble, the related model question
- [#5359](https://github.com/enorm-labs/event-junkie/issues/5359), [#2925](https://github.com/enorm-labs/event-junkie/issues/2925) — `GUEST` and `LIVE`, the two roles added
  before
- [ADR-031](ADR-031_ARTIST_IDENTITY_HUB.md) — the artist type
- [EVENT_SCOPE.md §3.4](../EVENT_SCOPE.md) — classical concerts and orchestras
- [Konzerthaus Berlin, programme](https://www.konzerthaus.de/de/programm) · [ROC Berlin, calendar](https://www.roc-berlin.de/kalender/) — read on 2027-01-02
