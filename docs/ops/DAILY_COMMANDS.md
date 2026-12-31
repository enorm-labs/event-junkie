# Daily commands

The things you actually type, in one place. **Every one of these is explained somewhere else.** This page is the index, not the reasoning, and it links to the
reasoning rather than restating it.

## The short version

```sh
scripts/ej.sh up staging                           # tunnel, handshake check, three port-forwards and the database tunnel
scripts/ej.sh urls                                 # the OpenAPI documents, OpenObserve and PostgreSQL, on localhost
kubectl --context event-junkie-staging get pods -A
scripts/cluster-state.sh staging                   # one read-only verdict: is this environment whole
scripts/ej.sh down staging                         # the forwards it started, then the tunnel
open docs/ops/dashboard/index.html                 # the operations page: every link above, with a dot per forward
(cd events-admin && npm run dev -- --mode staging) # the admin app on localhost:5174, through the forward above
```

`scripts/ej.sh` is the session. `up` is `wg-quick up` plus the handshake check and a look at `/etc/hosts`. Then it starts one `kubectl port-forward`
each for the importer admin API, the BFF's OpenAPI document and OpenObserve, and one SSH forward to PostgreSQL. The ports do not collide between the two environments or with `dev-env.sh`.
`status` is one screen of both tunnels, both clusters and anything not Ready. `versions` is what each cluster runs beside what Flux would resolve next.
`source scripts/shell-aliases.sh` gives every command below a short name.

- **Two environments, and the difference matters more than the commands do.** Staging is not on the public internet at all. Production is running but **dark**:
  the domain resolves to nothing until `publish_dns` is flipped.
- **Both are tunnel-only** for anything administrative.
- **`cluster-state.sh` is the one-command answer to "is everything all right".** Nodes, every Flux object, the hand-made secrets nothing recreates, the
  certificate's expiry, the row counts and the backups, with an exit code for the verdict. It writes nothing anywhere. `--out DIR` saves the raw answers too.
  That is what makes a rebuild a comparison rather than an impression. It does not cover the OpenObserve dashboards and alert rules. Those are API objects on
  the node's own disk, and `deploy/dashboards/apply.sh --diff` and `deploy/alerts/apply.sh --diff` are their check.
- **Never `tofu plan/apply/destroy/import` on your own initiative.** [`infra/AGENTS.md`](../../infra/AGENTS.md) opens with that rule.

## Start of the day

```sh
scripts/ej.sh status && scripts/ej.sh versions     # both clusters whole, and on the expected versions
for env in staging production; do scripts/o2-query.sh "$env" sql "SELECT _timestamp, alert, value FROM alert_history ORDER BY _timestamp DESC LIMIT 200"; done  # every alert that fired in the last day
scripts/daily-check.sh | jq '.failed_runs, .stuck_runs, .disabled_workflows, .missed_schedules, .release_main.conclusion, [.reports[] | select(.unanswered) | .url]'
gh pr list --state open                            # bot pull requests to read and merge, and your own
scripts/new-artists.sh production                  # artists created in the last day; a flag marks a name that looks like no act
scripts/new-artists.sh production --kind promoters # promoters created in the last day; `near` names an older one it may duplicate
scripts/worklist.sh production --summary           # the data-quality worklist, one line per issue and venue
curl -s 'http://localhost:28081/api/admin/data-quality/suggestions?status=OPEN&size=100' | jq '.totalElements'  # open suggested fixes
curl -s 'http://localhost:28081/api/admin/venues/manual' | jq -r 'sort_by(.programmeCheckedAt // "", .name) | .[:8][] | [.name, (.programmeUrl // "-")] | @tsv'  # the 8 manual venues most due: read each programme, enter its events on the "Manual venues" page, press Checked
scripts/instagram-posts.sh <handle>                # an Instagram-only venue's recent posts, through Business Discovery
scripts/o2-query.sh production traffic --hours 336 | jq -r '.days[] | [.day, .frontend.page_loads, .bff.sessions, .bff.night_sessions] | @tsv'  # sessions per day
scripts/counters.sh production | jq -r '.events[:3][] | [.views, .ticketClicks, .title] | @tsv'  # the most-viewed events of the last 14 days, with their ticket clicks
python3 scripts/search-console.py summary | jq -c '.weeks[], .sitemaps[]'  # Google Search clicks and impressions per week, and the sitemap status
python3 scripts/search-console.py inspect | jq -c '.indexed, .by_kind'      # how many of a sample of 20 detail pages Google has indexed
python3 scripts/post-slides.py due                 # the Instagram post of the day, if there is one
python3 scripts/instagram-lineups.py next           # Instagram posts that hold a line-up or set times our event lacks
python3 scripts/post-publish.py comments --days 1  # the new comments on our posts without a reply from us
```

`/daily-check` does all of this and more, and writes one report with an action list. Without an agent, check these in this order:

1. **Both clusters.** `ej.sh status` shows nothing under `not ready`. That list names each Flux object that is not Ready. It also names each pod that is
   down, not ready, or restarted in the last hour. After a node or k3s restart, one line names the restart instead of every pod.
   `ej.sh versions` shows staging on the newest snapshot and production on the latest release.
   The `alert_history` query lists every alert that fired in the last 24 hours. Name a cause for each one, or open an issue. An alert that fires for no
   reason teaches you to ignore the mail.
2. **Failed workflows.** A red `release.yml` on `main` blocks every release. See [RELEASING.md § Publishing is blocked](RELEASING.md#publishing-is-blocked).
   A scheduled workflow starts 4.5 to 7 hours after its cron time. A nightly run that is missing before midday UTC is late, not failed.
3. **Issues that a workflow opened.** These are the reminders, a publish failure and seed drift. Each issue names its action.
   **Issues that are due.** An issue that waits for a date carries a `Due: YYYY-MM-DD` line in its body. Do the first step of each one dated today or earlier.
4. **The reports.** Read the newest plausibility comment on the monthly issue and the weekly OWASP comment. Answer each with the issues you filed.
5. **Security.** Look at new code-scanning alerts, Dependabot alerts and Code Quality findings. `/security-report` gives the detail.
6. **Bot pull requests.** Read each diff. Merge the green ones with `gh pr merge <n> --rebase`. A `claude[bot]` pull request needs your approval first.
7. **Logs.** `/log-check` sorts both clusters' logs and alerts into noise, known, explained and new.
   **Traffic.** Compare yesterday's sessions with the same day last week. Night sessions above about 60 on two nights can be a crawler that runs the SPA.
   `/traffic` checks for one. It also adds the account counts and the counters: top events, feature use and clicks per ticket shop.
   **Search.** Compare last week's Google clicks and impressions with the week before. A sitemap error is a defect. If few of the sampled
   detail pages are indexed for a week, ADR-014's trigger for server rendering holds. `/seo-check` reads both.
8. **The data.** Read each flagged row of `new-artists.sh`, for artists and for promoters. Then read the worklist summary, one row per issue and venue. `/worklist` gives each row a
   verdict, writes issue drafts and proposes hand fixes. It changes nothing until you name the fixes to apply.
   Then work the admin app's review pages: "Suggested fixes", "Instagram drafts", "Artists to review" and "Venues to review". `/admin-review` gives
   each item a verdict and applies the ones you name. Three or more suggestions for one field at one venue are a parser defect.
   File it, and do not accept each one.
   `python3 scripts/enrichment-coverage.py` prints how many promoters and venues with upcoming events have a website, an Instagram link and a
   description. `/enrich` raises the numbers, and `/maintain` runs it once a week.
   `python3 scripts/event-gaps.py due` says whether to compare our events with Berlin's listing sites again. `/event-gaps` does that.
   Open the site of each `FAILED` source with `curl -4`. The pods have no IPv6 address, and a browser can reach a site over IPv6 that refuses IPv4 (#5366).
   Look for an enabled source with no success for more than 4 days. If its site is still down, disable it on
   both clusters. #4175 has the commands. The alerts stop within a minute, with no restart (#6282). No alert tells you when a disabled source's site is back. When the cause in its
   `lastError` is gone, enable the source again and force an import.
   Check a disabled source by hand when its issue has a `Manual read: <url>` line. Open that page once in your browser.
   Enter the missing events on the "Manual venues" page. Such a page is often a ticket shop behind a bot queue. A script does not read it, because the queue stops scripts.
9. **The two places no command reads.** Look at the `alerts@` mailbox and the healthchecks.io dashboard ([HEALTHCHECKS.md](HEALTHCHECKS.md)).
10. **A release.** If `main` has product commits since the last release, cut one. See [RELEASING.md](RELEASING.md).

## Get in

```sh
sudo wg-quick up ~/.wireguard/staging.conf        # staging   -> 10.10.1.1
sudo wg-quick up ~/.wireguard/production.conf     # production -> 10.10.0.1
sudo wg show                                       # look for "latest handshake"
```

Both can be up at once — separate keypairs on separate subnets (`10.10.1.x` and `10.10.0.x`), which is why the ranges were chosen that way.

**`latest handshake` is the only line that proves it worked.** The interface appears and routes are added either way. No handshake usually means outbound
UDP/51820 is blocked, not that the node is broken — [CLUSTER_ACCESS.md](CLUSTER_ACCESS.md) §1.

```sh
sudo wg-quick down ~/.wireguard/staging.conf
```

## Cluster

Both contexts are in `~/.kube/config`. **Staging is the default**, deliberately.

```sh
kubectl config get-contexts
kubectl config use-context event-junkie-staging

kubectl --context event-junkie-staging get pods -A
kubectl --context event-junkie-production get pods -A

k9s --context event-junkie-staging
```

> **Pass `--context` explicitly for anything that writes.** Both clusters are one `use-context` away, and [`deploy/AGENTS.md`](../../deploy/AGENTS.md) forbids
> `helm install/upgrade/uninstall` and Flux commands against anything but `k3d-*` unless asked. Merging the kubeconfigs made that rule rest entirely on
> discipline.

## Flux

```sh
flux --context event-junkie-staging get all -A
flux --context event-junkie-staging get all -A --status-selector ready=false

flux --context event-junkie-staging reconcile kustomization flux-system --with-source
flux --context event-junkie-staging reconcile helmrelease event-junkie -n flux-system --with-source
```

**`--status-selector ready=false` misses `Unknown`**, which is what an in-progress install reports. A release still installing looks identical to a healthy one
through that filter. Check the full listing after any change.

## The site

```sh
curl -I -k --resolve 'staging.event-junkie.de:443:10.10.1.1' https://staging.event-junkie.de/
curl -sk --resolve 'staging.event-junkie.de:443:10.10.1.1' 'https://staging.event-junkie.de/api/events?size=1'
```

**`-k` is correct here and must not be "fixed".** Staging issues from Let's Encrypt's _staging_ CA, so the production rate limit is not burned. The warning is the
design working. [CLUSTER_ACCESS.md](CLUSTER_ACCESS.md) §6.

**Do not port-forward the site.** It skips TLS, the ingress rules and the middlewares — the things being tested. That is the opposite of the OpenObserve advice
below, and both are deliberate.

Production serves nothing publicly yet. Through its tunnel, once the application is installed:

```sh
curl -I -k --resolve 'event-junkie.de:443:10.10.0.1' https://event-junkie.de/
```

## Is one venue importing?

The question `/next-importer` and every "did that scraper break?" ends in. **Two commands, no `psql`, no `sudo`.** The second answers the better half, because a row
in `event_source` is not the same claim as an event a visitor can see.

```sh
ej-venue quasimodo
```

Or by hand. The source row — status, retry budget, when it last succeeded, how many events that run wrote, and the error if there is one:

```sh
kubectl --context event-junkie-staging -n event-junkie port-forward svc/event-junkie-importer 8081:8081
curl -s localhost:8081/api/admin/event-sources/quasimodo | jq
```

And what the site would actually serve for it:

```sh
curl -sk --resolve 'staging.event-junkie.de:443:10.10.1.1' \
  'https://staging.event-junkie.de/api/events?venue=quasimodo&size=3'
```

**The two numbers should agree**, and a disagreement is the finding. `lastEventCount` is what the run wrote. `totalElements` is what survives as a future
event. A run that wrote 29 and a site that shows 0 is a venue publishing only past dates, which no infrastructure check sees.

**The importer needs a port-forward and the site must not have one.** No Ingress path names the importer, and nothing in its namespace may reach it ([#416](https://github.com/enorm-labs/event-junkie/issues/416)). Port-forward works only because node-originated traffic is not subject to NetworkPolicy in k3s. The site goes through the ingress for the opposite reason: TLS, routing and the middlewares are part of what is being checked.

**This replaces the older recipe** of `scp`-ing a `.sql` file to the node and running `sudo -u postgres psql`. That still works and is below, but it needs the
superuser shell for a read-only question and it stops at the database.

## A venue asks to be taken down

The route [`SCRAPING_POSITION.md`](../SCRAPING_POSITION.md) §5 promises and `ForVenuesView` publishes. **Order matters, and only in one place.** The cached
images are found through the venue's events. Deleting the events first leaves nothing to join on.

```sh
kubectl --context event-junkie-staging -n event-junkie port-forward svc/event-junkie-importer 8081:8081

# 1. The images, first, while the events still point at them.
curl -s -X DELETE localhost:8081/api/admin/images/venues/quasimodo | jq

# 2. The source, so nothing imports it again.
curl -s -X PATCH localhost:8081/api/admin/event-sources/quasimodo \
  -H 'Content-Type: application/json' -d '{"enabled": false}' | jq
```

Then remove the venue's events, and answer the operator within seven days.

**A narrower objection takes a narrower remedy.** An objection to the photographs alone is `{"imageLicence": "PROHIBITED"}` on the same `PATCH`. That clears
every stored `image_url` for the source, and stops the field being imported again. Run the image takedown first there too, for the same reason.

**The takedown deletes whatever `images.sweep.enabled` says.** That switch governs the scheduled orphan sweep, which reports before it is trusted to act. An
operator asking for their images to go is not a rule being watched.

The sweep runs itself every six hours. To see what it would do now:

```sh
curl -s -X POST localhost:8081/api/admin/images/sweep | jq
```

`deleted: false` in the answer means the counts are a report and nothing was removed.

## Database

`scripts/ej.sh up` opens the database tunnel: `15432` for staging, `15433` for production. Then connect read-only:

```sh
PGPASSWORD="$(kubectl --context event-junkie-staging get secret events-db -n event-junkie \
  -o jsonpath='{.data.password}' | base64 -d)" PGOPTIONS='-c default_transaction_read_only=on' psql -h 127.0.0.1 -p 15432 -U events -d events
PGPASSWORD="$(kubectl --context event-junkie-production get secret events-db -n event-junkie \
  -o jsonpath='{.data.password}' | base64 -d)" PGOPTIONS='-c default_transaction_read_only=on' psql -h 127.0.0.1 -p 15433 -U events -d events
```

Without `ej.sh`, open the tunnel by hand. Production's database is a **separate node** with no public inbound, reached through the k3s node:

```sh
ssh -f -N -i ~/.ssh/id_ed25519_hetzner -L 15432:localhost:5432 ops@10.10.1.1     # staging
ssh -f -N -i ~/.ssh/id_ed25519_hetzner -L 15433:10.0.1.21:5432 ops@10.10.0.1     # production
```

A superuser shell, for anything `CREATE ROLE`-shaped — the forward above connects as `events`, which cannot:

```sh
ssh -i ~/.ssh/id_ed25519_hetzner ops@10.10.1.1 'sudo -u postgres psql -d events'
```

## OpenObserve

```sh
kubectl --context event-junkie-staging -n observability \
  port-forward svc/openobserve-openobserve-standalone 5080:5080
# then http://localhost:5080/ — root credentials from the password manager
```

**A port-forward is right here**, unlike for the site. Nothing about OpenObserve is under test. It is an operator console, so the shortest path is correct.

```sh
cd deploy/dashboards && ./apply.sh            # push the dashboard
cd deploy/dashboards && ./apply.sh --check    # do the panels return data?
cd deploy/dashboards && ./apply.sh --diff     # is the cluster running this file?
cd deploy/alerts && ./apply.sh                # push the alert rules
cd deploy/alerts && ./apply.sh --check        # can each rule fire, and would any fire now?
cd deploy/alerts && ./apply.sh --diff         # is the cluster running these rules?
```

**`--diff` is the one to run after a deploy, and the one to reach for when an alert's behaviour is surprising.** Nothing reconciles these objects, so a fix
committed here reaches the cluster only when somebody runs `apply.sh`. `ej-site-down` spent 26 hours fixed in git and broken in the cluster, firing 17 times,
while `--check` stayed green because `--check` reads the file (#702).

Operating it, including the stream-count trap that causes ingestion to stop: [OPENOBSERVE.md](OPENOBSERVE.md).

## Backups

```sh
ssh -i ~/.ssh/id_ed25519_hetzner ops@10.10.1.1 'sudo -u postgres walg check'
ssh -J ops@10.10.0.1 ops@10.0.1.21 'sudo -u postgres walg check'
```

The second line carries no `-i` on purpose. A jump host never receives it, so the key belongs in `~/.ssh/config` —
[CLUSTER_ACCESS.md](CLUSTER_ACCESS.md) §_Two environments_ has the block.

Expect `ok: newest <timestamp>, disk N%`. **`systemctl status` is not the check** — the timers can be green while every archive fails.
[BACKUPS.md](BACKUPS.md), [HEALTHCHECKS.md](HEALTHCHECKS.md).

## Infrastructure

```sh
cd infra && ./check-capacity.sh --probe staging      # orders a server and deletes it
cd infra && ./check-capacity.sh --all                # advertised inventory
cd infra && ./check-capacity.sh --probe cx33@nbg1    # one type, before an environment uses it
scripts/upstream-node-pins.sh                        # are k3s, wal-g and rclone behind upstream?
```

**No node pin bump is routine, and none needs a rebuild.** `node-pin-reminder.yml` opens an issue weekly when one is behind, and never a pull request.
[`K3S_UPGRADE.md`](K3S_UPGRADE.md) is the k3s procedure. `scripts/walg-upgrade.sh <env>` installs the wal-g pin in place, and
[`BACKUPS.md`](BACKUPS.md) §8 says how and why. `scripts/rclone-upgrade.sh production` installs the rclone pin in place, and BACKUPS.md §3a says how.

**Only `--probe` answers the question.** The advertisement disagreed with the order path three times out of four, in both directions.

Never `tofu plan/apply/destroy/import` on your own initiative. [`infra/AGENTS.md`](../../infra/AGENTS.md) opens with that, and it is the file to read before
touching anything there.

## Aliases

`scripts/shell-aliases.sh` — source it from `~/.zshrc`:

```sh
echo 'source ~/repos/event-junkie/scripts/shell-aliases.sh' >> ~/.zshrc
```

It is a file in the repository rather than a block to paste, for one reason. **A cheatsheet drifts from reality silently, and a sourced file drifts loudly.**
It is reviewed in PRs and linted by ShellCheck in `pre-commit`. A wrong path fails in your terminal, instead of quietly reading wrong on a page.

What it defines:

|                                    |                                                                   |
| ---------------------------------- | ----------------------------------------------------------------- |
| `ej-up` / `ej-up-prod` / `ej-down` | `scripts/ej.sh up` and `down`: the tunnel and the four forwards   |
| `ejk` / `ejkp`                     | `kubectl` with `--context` already pinned to staging / production |
| `ejf` / `ejfp`                     | the same for `flux`                                               |
| `ej-site` / `ej-api`               | curl the staging site and API with the right `--resolve` and `-k` |
| `ej-venue <slug>`                  | one venue end to end: the source row, then what the site serves   |
| `ej-db` / `ej-db-prod`             | a `psql`, on the `ej.sh` tunnel or on one it opens and closes     |
| `ej-backups` / `ej-backups-prod`   | `walg check` on the right node                                    |
| `ej-status` / `ej-versions`        | `scripts/ej.sh status` and `versions`                             |

**No alias wraps `tofu`, `helm upgrade`, or anything that writes to production.** Those want the friction.
