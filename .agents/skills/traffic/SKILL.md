---
name: traffic
description: "Sessions and page loads per day for the 14 days kept, less the crawlers that run the SPA; finds a new one by its night-time sessions; adds the account counts and the aggregate counters (top events, feature use, shop clicks); `/daily-check` runs it"
argument-hint: "[production|staging] [--hours N]"
---

# Traffic

How many people used the public site over the days OpenObserve keeps, whether a crawler is posing as them, how the accounts grow, and what visitors open and click. **Read-only**: the logs are the input,
a short answer in the terminal is the deliverable, and the only change it may propose is a new entry in `RENDERERS` or `CLOAKED_RENDERERS` in `scripts/o2-query.sh`.
[`/daily-check`](../daily-check/SKILL.md) runs Steps 1 to 4 in its Step 4. It also runs alone.

## Important

- **Needs the WireGuard tunnel and the production kubeconfig context.** `scripts/ej.sh status` says whether the tunnel is up. If it is down, say so and
  stop. Bringing it up takes `sudo`, which the operator runs. Step 4 also needs the importer forward that `scripts/ej.sh up production` opens.
- **Every traffic number is an estimate, never a visitor count.** No log carries an IP or any other visitor key. The account counts in Step 3 and the counters in Step 4 are exact. Say "about 250 sessions", never "250
  visitors".
- **Do not propose counting unique visitors, and do not propose storing daily totals.** The first is new processing under
  [Privacy & GDPR](../../../AGENTS.md#privacy--gdpr--re-check-when-infrastructure-or-features-change). The operator decided against the second: 14 days
  of retention is enough, and no all-time total is wanted.
- **Today is a partial day.** Say up to which hour (UTC) it runs. Never compare it with a full day without saying so.
- **One window is not a trend.** Compare whole weeks, Monday to Sunday where the window allows, before you say "up" or "down".
- `git --no-pager`, `gh` non-interactive.

## Arguments

```text
/traffic [production|staging] [--hours N]
```

- **environment**: defaults to `production`. Staging has no visitors; use it only to test the script.
- **`--hours N`**: the window, ending now. Defaults to `336`, the 14 days kept.

## Step 1 — The counts

```sh
scripts/o2-query.sh <env> traffic --hours "$HOURS" > temp/traffic-<env>.json
jq '.totals' temp/traffic-<env>.json
jq -r '.days[] | [.day, .frontend.page_loads, .bff.sessions, .bff.night_sessions, .bff.lists, .frontend.in_burst] | @tsv' temp/traffic-<env>.json
```

It takes about 90 seconds. [OPENOBSERVE.md § Traffic](../../../docs/ops/OPENOBSERVE.md#traffic-requests-not-visitors) says what each column counts. The
two to report:

| Column                | What it estimates                                                                                                                                         |
| --------------------- | --------------------------------------------------------------------------------------------------------------------------------------------------------- |
| `frontend.page_loads` | First pages of a visit, from browser user agents. A crawler that sends a browser agent stays in, unless `CLOAKED_RENDERERS` or `DIRECT_DETAIL` matches it |
| `bff.sessions`        | Starts of the SPA, less the crawlers in `RENDERERS`, `CLOAKED_RENDERERS` and `DIRECT_DETAIL`. Later pages of a visit never reach nginx, only this         |

The two should move together. Neither is a floor or a ceiling for the other.

## Step 2 — Is a crawler posing as people?

Read `night_sessions`: 00:00 to 04:00 UTC is 01:00 to 05:00 in Berlin in winter and 02:00 to 06:00 in summer. A normal night runs at about 10 to 40. Run Step 2 when one of these
holds:

- `night_sessions` is above about 60 on two nights in a row.
- `bff.sessions` jumps to a new level and stays there by day and by night.
- `bff.sessions` rises while `frontend.page_loads` does not.

```sh
scripts/o2-query.sh <env> renderers --hours 24 | jq -c '.agents[:8][]'
```

A row with a high `share`, `subtracted: false` and more than about 100 `detail_pages` may be a crawler that runs the SPA and is counted as sessions.
`share` can also be high because another crawler read the same slug within 60 seconds. So first count the `browser` calls to `/api/meta` in the seconds after
the agent's page loads, and compare that count with the number that chance gives. If the two are close, propose nothing. Otherwise propose
it for `RENDERERS` with its `delay` as the window, written `Name:low:high`. Check the result: rerun Step 1 with the entry added locally. `night_sessions`
must fall, and daytime sessions must stay above `page_loads`' level on a normal day. Do not commit or open a PR unless the operator asks.

A night count that stays high while `named_crawler_meta` is low is a crawler with a browser agent. Name the crawlers that do name themselves:

```sh
scripts/o2-query.sh <env> sql "SELECT clientkind, COUNT(*) AS n FROM default WHERE k8s_app_component = 'bff' AND path = '/api/meta' GROUP BY clientkind ORDER BY n DESC" --hours 24
```

A crawler that hides its name still sends one exact browser agent. Group a night hour's page loads by agent. Take the hour with the most `/api/meta` calls, and put its date and hour in the `^\[` pattern:

```sh
scripts/o2-query.sh <env> sql "SELECT regexp_replace(body, '^.*\" [0-9]+ [0-9]+ \"[^\"]*\" ', '') AS ua, COUNT(*) AS n FROM default WHERE k8s_app_component = 'frontend' AND regexp_like(body, '^\[18/Dec/2026:01:') AND regexp_like(body, '\"GET /(|de|en|de/[^ .]*|en/[^ .]*)(\?[^ ]*)? HTTP/[0-9.]+\" 200 ') GROUP BY ua ORDER BY n DESC LIMIT 12" --hours 30
```

A browser agent with hundreds of page loads in one hour is the crawler. Count the same agent per hour over the days before it appeared. If that count
is close to zero, no visitor sends it: propose it for `CLOAKED_RENDERERS`, written `low:high:<the whole agent>`. `renderers` then lists the agent in
full, and its `delay` is the window. If visitors also send the agent, do not propose it, because a window would remove their sessions too.

No single agent stands out when a crawler rotates several that visitors send. #7102 did that with six, and `DIRECT_DETAIL` in the script matches its page
loads instead: detail pages with no query and their sign-in links, with no referrer, from desktop Chrome. For the next one, group the night's page loads by referrer and page kind
too, and compare the group's count per day with the days before `night_sessions` rose. Report what the loads share, and how many loads a day matched before.

## Step 3 — Accounts

```sh
scripts/o2-query.sh <env> accounts --hours "$HOURS" > temp/accounts-<env>.json
jq '.now, .today' temp/accounts-<env>.json
jq -r '.days[] | [.day, .accounts.all, .accounts.active, .links.sent, .sign_ins.ok, .follows.follow, .follows.unfollow, .cleanup.deleted] | @tsv' temp/accounts-<env>.json
```

[OPENOBSERVE.md § Accounts](../../../docs/ops/OPENOBSERVE.md#accounts) says what each field counts. Unlike Step 1, these counts are exact: say
"12 accounts", not "about 12".

- **The account total comes from `now.accounts.all`, never from summing `sign_ins.ok`.** A sign-in is every use of a link, not a new account.
- **A `null` or empty `now.accounts` means the gauges are not there.** The BFF that publishes them is not deployed, or OpenObserve has no scrape yet.
  Say so and report the daily counters only.
- **`links.sent` well above `sign_ins.ok`** means people ask for links and do not use them. Report the ratio when `links.sent` is 5 or more.
- **Any `mail_unavailable`, `mail_failed` or cleanup `failed`** is a defect, not traffic. Name it, and point to `/log-check`.
- Never print or look up an address. The metrics have none, and this step needs none.

## Step 4 — The counters

```sh
scripts/counters.sh <env> --days 14 > temp/counters-<env>.json
jq -r '.events[:10][] | [.views, .ticketClicks, .sourceClicks, .eventDate, .venue, .title] | @tsv' temp/counters-<env>.json
jq -r '.daily | group_by(.kind)[] | [.[0].kind, (map(.count) | add)] | @tsv' temp/counters-<env>.json
jq -r --arg m "$(date +%Y-%m-01)" '.shops[] | select(.month == $m) | [.shopHost, .clicks] | @tsv' temp/counters-<env>.json
```

The BFF counts views and clicks per event, feature use and searches with no result per day, and clicks per ticket shop and month (#482). It counts
browsers only, and stores no visitor. These counts are exact: say "15 views", not "about 15".

- **Compare weeks only where both have counts.** The oldest day in `daily` shows when counting began. A window with fewer than two whole weeks of counts has no trend.
- **An event with `title: null` is gone.** Its counts stay until they age out. Report it by its `eventId` only.
- **A top event is not a finding.** Report the top three by views, with their clicks. Report a ticket shop only by its host and its clicks.
- **Clicks per shop answer #480, and nothing else.** Never propose to rank, order or show events by which shop gets clicks.
- **The script prints no search term.** The empty-search count has none. Do not look the terms up in the request log for this report.

## Step 5 — The answer

In the terminal, in this order. Write no file other than the JSON in `temp/`.

1. The headline: sessions and page loads for the window, and the window's dates.
2. A table of the days: `page_loads` and `sessions`. Mark today as partial.
3. The week-on-week change, from whole weeks only.
4. Accounts: the total and active now, live sessions, follows per kind, and the days' links sent, sign-ins and follows. A day table only when a day has
   a value above zero.
5. Counters: the top three events by views with their clicks, feature use and empty searches for the window per kind, and this month's clicks per shop.
6. Anything that distorts the numbers: a burst day (`in_burst`, usually the Sunday DAST run), a renderer found in Step 2, a deployment gap.
7. One next action, or "nothing to do".
