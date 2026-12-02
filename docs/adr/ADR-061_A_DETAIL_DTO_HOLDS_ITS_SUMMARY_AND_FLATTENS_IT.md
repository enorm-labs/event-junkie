# ADR-061: A detail DTO holds its summary and flattens it

## Status

**Accepted (2026-12-02). A public detail DTO of the BFF holds its summary DTO as a property with `@get:JsonUnwrapped`, and does not repeat the summary's
fields. When the summary has a field that the detail must not carry, both hold a shared core type instead.**

Decided in [#5860](https://github.com/enorm-labs/event-junkie/issues/5860) and implemented in the same change.

**Supersedes nothing.** The admin API of the importer has no summary and detail pair, so this decision does not apply to it.

## Context

Each detail DTO of the BFF repeated every field of its summary DTO by hand:

| File (`events-bff/src/main/kotlin/de/norm/events/`) | Summary                     | Repeated in                  | Shared fields |
| --------------------------------------------------- | --------------------------- | ---------------------------- | ------------: |
| `event/EventResponses.kt`                           | `EventSummaryResponse` (34) | `EventDetailResponse` (53)   |      33 of 34 |
| `venue/VenueResponse.kt`                            | `VenueSummaryResponse` (16) | `VenueListItemResponse` (24) |      16 of 16 |
| `venue/VenueResponse.kt`                            | `VenueSummaryResponse` (16) | `VenueDetailResponse` (32)   |      16 of 16 |

These were the two largest clones that `scripts/duplication.sh report` found. A new field had to be added two or three times, with its KDoc and its
`@Schema` annotation each time. Nothing failed when one copy was forgotten.

Any solution had to satisfy two constraints:

- The JSON that a client receives stays the same. Only the order of the keys can change.
- The OpenAPI document stays the same. `scripts/api-schema-parity.sh check` compares the frontend's `schema.d.ts` with it.

The one event field that the detail does not repeat is `artistNames`. The detail carries the full lineup in its place.

## Candidate options

1. **Keep the copies.** No risk, and the cost of each new field stays.
2. **Composition with `@JsonUnwrapped`.** The detail holds the summary, and Jackson writes the summary's fields at the top level of the detail.
3. **A shared Kotlin interface.** Each field is still declared in both classes with `override val`. This removes the KDoc copies only, and only if the
   annotations move onto the interface.

## Decision

Option 2. A spike on `VenueListItemResponse` showed that springdoc 3.2.0 flattens `@JsonUnwrapped`. Each property keeps its type, its nullability and its
description. The type that is unwrapped does not become a new component of the document.

The event pair needed one more step. `@JsonIgnoreProperties("artistNames")` on the unwrapped property removes the field from the JSON. Springdoc ignores
that annotation, so the field stays in the detail's schema. Thus the 33 shared fields moved to `EventCoreResponse`.
`EventSummaryResponse` holds the core and `artistNames`. `EventDetailResponse` holds the core and its own fields.

The proof of the change:

- The OpenAPI document is equal before and after, when its keys are sorted. The one difference is the example of `capacity` in the venue list item and the
  venue detail. These now show the example of the summary.
- `schema.d.ts` changes only in the order of its lines, and in that example.
- 57 responses of a local BFF are equal before and after `jq -S`: the event list, the venue list, 40 event details and 15 venue details.

## Consequences

- A new shared field is written once, in the summary or the core. It then reaches every DTO that holds it.
- Kotlin code reads a shared field through the property: `detail.summary.name`, `summary.core.title`. The feed code takes `EventCoreResponse` where it
  reads only shared fields.
- A field that the detail computes differently from the summary cannot be shared. Each detail factory calls the summary factory, so a shared field has
  one value in both.
- The order of the keys in the JSON changed once. The summary's fields come first in each detail. The ETag of each detail response changed once, at
  deploy.
- `@Schema` on a field of the summary is the only description of that field in the document. An example that suited one DTO but not the other is now
  the same for both.

## When to revisit

When a springdoc release honours `@JsonIgnoreProperties` on an unwrapped property. Then the event detail can hold `EventSummaryResponse` directly, and
`EventCoreResponse` can go.

## References

- [#5860](https://github.com/enorm-labs/event-junkie/issues/5860): the decision issue
- [#5839](https://github.com/enorm-labs/event-junkie/pull/5839): the refactor audit that found the clones
- `scripts/api-schema-parity.sh`: the check that the frontend's types match the document
