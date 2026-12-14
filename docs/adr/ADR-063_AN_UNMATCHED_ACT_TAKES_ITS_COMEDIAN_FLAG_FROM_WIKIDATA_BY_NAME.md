# ADR-063: An act without a MusicBrainz match takes its comedian flag from Wikidata by name

## Status

**Accepted (2026-12-14) — an act without an `EXACT` MusicBrainz match can headline a night that its venue did not type. Then the importer searches
Wikidata for the act's exact name. One human comedian with that label sets `comedian`. Several are narrowed to a German, Austrian or Swiss citizen. Only the flag is
stored.**

**Implementation tracked in [#5733](https://github.com/enorm-labs/event-junkie/issues/5733).** The operator decided it in that issue on 2026-12-14.

**Amends [ADR-031](ADR-031_ARTIST_IDENTITY_HUB.md) and [ADR-039](ADR-039_A_COMEDIAN_HEADLINER_TYPES_AN_UNTYPED_NIGHT.md). Supersedes neither.** ADR-031
runs enrichment only on an `EXACT` row. This decision makes one exception, for one flag. ADR-039 said that an act without an `EXACT` match stays
`CONCERT`. That consequence no longer holds for an act that Wikidata knows by name.

## Context

ADR-039 types a fallback night `COMEDY` when its headliner is a comedian on Wikidata. It reads only an act with an `EXACT` MusicBrainz match, through the
item that MusicBrainz links. Comedians are rarely in MusicBrainz. On 2026-10-03, 71 of 144 upcoming Tempodrom `CONCERT` rows had no `EXACT` match.

After the Tempodrom prose cue, 4 or 5 comedy nights a quarter stay `CONCERT`. Their pages name no comedy and bill no stage programme. Examples are Ariana
Baborie (event 1056), Olaf Schubert (1113, 9919) and James Malikey (12953). Wikidata has an item for the first two. Each item is a human with a comedy
occupation and German citizenship.

### The constraints a candidate had to satisfy

- **No network call on the import path** (ADR-031). The search runs on the artist lookup tick.
- **A wrong identity must not reach a reader.** ADR-031 put verification before enrichment, because a wrong match shows a stranger's picture and text.
- **Only CC0 data is stored** (ADR-031). Wikidata is CC0.
- **A verified identity wins.** When an act later gets an `EXACT` match, its linked item decides the flag.

## Candidate options

- **A. Exact-label lookup, one human hit only.** Search Wikidata for the exact label. Accept only when exactly one item is a human with a comedy occupation.
  Store `comedian` and nothing else.
- **B. A, and a Berlin or German signal.** Also require citizenship of Germany, Austria or Switzerland, or a German label. Fewer false hits. It misses
  international comedians such as James Malikey.
- **C. No.** Keep ADR-039 as written. The remaining nights stay `CONCERT`.

## Decision

**A, with one tie-breaker from B.**

- **Who is read.** An act with a `NONE` or `AMBIGUOUS` verdict that headlines a night not yet over and whose type is the venue's default
  (`type_is_fallback`). Only there does the flag change a night. Today that is Tempodrom only.
- **The search.** A Wikidata full-text search for the quoted name, narrowed to `P31` human and a `P106` of comedian, stand-up comedian or cabaret performer.
  Then the labels and claims of each hit.
- **The match.** A hit counts when it is a human with one of those occupations. One of its labels must also fold to the name, as ADR-031 folds a
  MusicBrainz name. An alias is never enough.
- **The verdict.** One hit that counts sets `comedian` true. Several are narrowed to a `P27` of Germany, Austria or Switzerland. Exactly one left sets
  `comedian` true. Anything else sets it false. This is the narrowing that ADR-031 rule 2 applies to MusicBrainz candidates.
- **What is stored.** The flag and `comedian_by_name_at`, the time of the search. No item id, link, label or description is stored.
- **When it is read again.** After `app.wikimedia.reread-after`, as the occupation read is. An `EXACT` read of the row replaces the flag and clears the
  stamp.

The reason that settled it: a wrong hit changes only the type of one night. It adds no name, picture or text to the act. So the cost of a namesake is small,
and the verification that ADR-031 requires protects nothing here.

## Consequences

- **A namesake comedian types a night `COMEDY`.** If a different person with the same label is the only comedian on Wikidata, the night is filed under
  comedy. The operator accepted this.
- **An act's name now leaves the stack to Wikidata.** Before, the importer sent Wikidata only item ids. LEGAL.md §7 and both privacy notices say so.
- **Two more requests per read act at Wikimedia.** The queue is a few dozen headliners, so the load is small.
- **An international comedian with a namesake comedian stays `CONCERT`** when neither is German, Austrian or Swiss.
- **An act with an `EXACT` match and no Wikidata link is still not read.** This decision covers only acts without an `EXACT` match.

## When to revisit

- **If the replay after a release shows a music night typed `COMEDY` by a name read.** Then require option B in full.
- **If a second fact wants a name read.** A picture or a description from an unverified identity is the risk ADR-031 exists for. That needs its own ADR.

## References

- [#5733](https://github.com/enorm-labs/event-junkie/issues/5733) — the question and the decision
- [ADR-031](ADR-031_ARTIST_IDENTITY_HUB.md) — the `EXACT` rule and the name folding this reuses
- [ADR-039](ADR-039_A_COMEDIAN_HEADLINER_TYPES_AN_UNTYPED_NIGHT.md) — the comedian flag and the fallback night
- [Wikidata search with `haswbstatement`](https://www.mediawiki.org/wiki/Help:Extension:WikibaseCirrusSearch) ·
  [P27](https://www.wikidata.org/wiki/Property:P27) · [P31](https://www.wikidata.org/wiki/Property:P31) · [P106](https://www.wikidata.org/wiki/Property:P106)
