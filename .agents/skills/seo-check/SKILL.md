---
name: seo-check
description: "What Google Search shows of the site, from the Search Console API: clicks and impressions per week, the top queries and pages, the sitemap status, and the index state of a daily sample of detail pages, which ADR-014's server-rendering trigger needs; `/daily-check` runs it"
argument-hint: "[--days N] [--per-kind N]"
---

# SEO check

How the public site does in Google Search, and whether Google indexes its detail pages. **Read-only**: the Search Console API is the input, a short
answer in the terminal is the deliverable. [`/daily-check`](../daily-check/SKILL.md) runs Steps 1 to 3 in its Step 4. It also runs alone.

## Important

- **Needs no tunnel**, only `gcloud` signed in as an owner of the property. Exit 2 from the script means the token is missing or refused. The fix is the
  operator's, because it opens a browser:
  `gcloud auth application-default login --scopes=https://www.googleapis.com/auth/webmasters.readonly,https://www.googleapis.com/auth/cloud-platform`.
  Say so and stop. A service account does not work: Search Console refuses a new one as "not found".
- **Google's data runs about three days behind.** The window ends on the newest day with data, which the JSON gives as `end`. Never call the last
  week a drop when it has fewer than 7 `days`.
- **The numbers are small, and Google leaves out rare queries.** The top-query rows do not add up to the week's clicks. Report the numbers Google gives,
  and do not compare weeks below about 50 impressions as a trend.
- **A query is a visitor's search text.** Report the top three in the terminal only. Never copy a query into an issue, a commit or a fixture.
- **The sitemap's own `indexed` count is not read.** The API stopped filling it. The sample in Step 2 is the measure.
- `git --no-pager`, `gh` non-interactive.

## Arguments

```text
/seo-check [--days N] [--per-kind N]
```

- **`--days N`**: the window for Step 1. Defaults to `28`, four weeks.
- **`--per-kind N`**: the URLs per kind in Step 2. Defaults to `5`, which is 20 inspections. The API allows 2,000 a day.

## Step 1 — Search traffic and the sitemap

```sh
python3 scripts/search-console.py summary --days "$DAYS" > temp/seo-summary.json
jq -r '.weeks[] | [.week, .days, .clicks, .impressions, .ctr, .position] | @tsv' temp/seo-summary.json
jq -r '.top_queries[:3][], .top_pages[:3][] | [.clicks, .impressions, .position, .key] | @tsv' temp/seo-summary.json
jq -c '.sitemaps[]' temp/seo-summary.json
```

- **A sitemap with `errors` or `warnings` above 0** is a defect in the sitemap routes. Read it in the Search Console UI and draft a 🐛 Bug.
- **A `last_downloaded` older than 30 days** means Google stopped reading the sitemap. The token is read-only, so the operator resubmits it in the
  UI: **Sitemaps**, then `https://event-junkie.de/sitemap.xml`.

## Step 2 — The index sample

```sh
python3 scripts/search-console.py inspect --per-kind "$PER_KIND" > temp/seo-inspect.json
jq -c '.sample, .indexed, .by_kind' temp/seo-inspect.json
jq -r '.rows[] | select(.verdict != "PASS") | [.kind, .coverage, .url] | @tsv' temp/seo-inspect.json
```

It takes a few minutes, because it reads every sitemap. The events in the sample start in the next 14 days, so a page that is not indexed now is indexed
late: the event is over before Google shows it. The sample is the same all day and changes every day. Exit 1 with "no address to sample" names each kind
that the sitemap gives nothing for, and inspects no page. That is a defect in the sitemap or in the script: draft a 🐛 Bug, and count no sample for the day.
`coverage` is Google's wording:

| `coverage`                                 | What it says                                                                                      |
| ------------------------------------------ | ------------------------------------------------------------------------------------------------- |
| `Submitted and indexed`                    | In the index                                                                                      |
| `URL is unknown to Google`                 | Never crawled. The sitemap lists it, but Google has not reached it yet                            |
| `Discovered - currently not indexed`       | Known, not crawled yet. Crawl priority, not a fault on the page                                   |
| `Crawled - currently not indexed`          | Crawled and left out. This is the one that can point at the rendering                             |
| Anything with `noindex`, `404` or `robots` | A defect: the sitemap lists a page Google cannot index. Open its `inspectionResultLink` in the UI |

**ADR-014's trigger** is "Search Console shows detail pages indexed late or not at all". One day's sample is not evidence. Look for the search lines of
the earlier `temp/daily-check-*.md` reports. The trigger holds when 1 or none of the sampled events is indexed on 7 reports in a row, or
`Crawled - currently not indexed` is the most common state for a kind on 7 reports in a row. Then say so, and name
[ADR-014 § Decision 4](../../../docs/adr/ADR-014_RENDERING_STRATEGY.md). Proposing the work is the operator's decision.

## Step 3 — The answer

In the terminal, in this order. Write no file other than the JSON in `temp/`.

1. The headline: the last full week's clicks and impressions against the week before, and the window's dates.
2. The top three queries and pages, with their clicks, impressions and position.
3. The sitemap: last downloaded, submitted URLs, errors and warnings.
4. The index sample: indexed of sampled, per kind, with every state that is not `Submitted and indexed`.
5. Whether ADR-014's trigger holds, from Step 2.
6. One next action, or "nothing to do".
