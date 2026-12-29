# Links

## The short version

Every external service, console and reference this project depends on, in one place. **Read the status column**:
production is public since 2026-09-24, but several accounts below are decided rather than opened. A link that
resolves is not evidence that the thing behind it is running.

Two companion files sit beside this one. [`event-junkie-bookmarks.html`](event-junkie-bookmarks.html) is the same set,
importable into a browser, and **generated from this file** by `scripts/dashboard-parity.sh`. So is the links section of
the local operations page, [`ops/dashboard/index.html`](ops/dashboard/index.html). Edit here, then regenerate.
[`CREDENTIALS.md`](CREDENTIALS.md) lists what you need in a password manager to actually use any of it.

Everything here is derived from the repository's own documentation. Some documents name a service but not its entry
point, such as INWX or the Hetzner status page. The obvious console URL is filled in there, and marked _(added)_.

---

## 1. The project on GitHub

| Link                                                                                        | What it is                                                                                    |
| ------------------------------------------------------------------------------------------- | --------------------------------------------------------------------------------------------- |
| <https://github.com/enorm-labs/event-junkie>                                                | The repository. Public, BUSL-1.1                                                              |
| <https://github.com/enorm-labs>                                                             | The organisation — deploy keys are enabled here, not per repository                           |
| <https://github.com/enorm-labs/event-junkie/issues>                                         | The backlog                                                                                   |
| <https://github.com/enorm-labs/event-junkie/milestones>                                     | `1.0.0 — Out of beta`, `Phase 3 — Accounts & personalization`, `Phase 4 — Social & ecosystem` |
| <https://github.com/enorm-labs/event-junkie/discussions>                                    | Questions and product ideas                                                                   |
| <https://github.com/enorm-labs/event-junkie/actions>                                        | CI                                                                                            |
| <https://github.com/enorm-labs/event-junkie/security>                                       | The Security tab, worked by `/security-triage`                                                |
| <https://github.com/enorm-labs/event-junkie/security/dependabot>                            | Dependabot alerts                                                                             |
| <https://github.com/enorm-labs/event-junkie/issues?q=is:issue+is:open+Dependency+Dashboard> | Renovate's Dependency Dashboard — where an update nobody acted on is visible                  |
| <https://developer.mend.io/github/enorm-labs>                                               | Mend's Renovate console — job logs, and why a pull request was or was not opened              |
| <https://github.com/enorm-labs/event-junkie/security/code-scanning>                         | Code scanning alerts                                                                          |
| <https://github.com/orgs/enorm-labs/packages>                                               | GHCR packages — **each is private on first publish and needs one click to flip**              |
| <https://github.com/enorm-labs/event-junkie/issues/new?template=1-wrong-event-data.yml>     | Public form: wrong or missing event data                                                      |
| <https://github.com/enorm-labs/event-junkie/issues/new?template=3-new-venue.yml>            | Public form: suggest a venue                                                                  |
| <https://github.com/enorm-labs/event-junkie/issues/new?template=2-bug.yml>                  | Public form: bug in the site or API                                                           |

### The published artifacts

Not browsable URLs — these are the OCI references CI pushes and Flux pulls. Four packages, one version, published by `release.yml`.

```
ghcr.io/enorm-labs/event-junkie/bff:<version>
ghcr.io/enorm-labs/event-junkie/importer:<version>
ghcr.io/enorm-labs/event-junkie/frontend:<version>
oci://ghcr.io/enorm-labs/charts/event-junkie:<version>
```

---

## 2. Hetzner — the one infrastructure provider

ADR-012, as amended on 2026-08-10, leaves exactly one infrastructure provider. Everything below is the same account.

| Link                                                                                               | What it is                                                                       | Status                                                  |
| -------------------------------------------------------------------------------------------------- | -------------------------------------------------------------------------------- | ------------------------------------------------------- |
| <https://console.hetzner.com>                                                                      | Cloud Console — projects, servers, volumes, firewalls, DNS zones, Object Storage | In use                                                  |
| <https://konsoleh.hetzner.com>                                                                     | **konsoleH** — Webhosting S, where the role mailboxes live. A separate login     | In use since 2026-08-21                                 |
| <https://webmail.your-server.de>                                                                   | Webmail for `hello@` and `security@`. IMAP/SMTP: `mail.your-server.de`, 993/465  | In use since 2026-08-21                                 |
| <https://accounts.hetzner.com/account/dpa>                                                         | The **AVV** (Art. 28 DPA), self-service                                          | Concluded 2026-08-19, amended 2026-10-24 and 2026-12-12 |
| <https://fsn1.your-objectstorage.com>                                                              | S3 endpoint, Falkenstein. Buckets `event-junkie-tfstate`, `-o2`, `-backups`      | `-tfstate` and `-backups` in use                        |
| <https://api.hetzner.cloud/v1>                                                                     | Cloud API — token-authenticated, not browsable                                   | In use                                                  |
| <https://docs.hetzner.com>                                                                         | Product documentation                                                            | Reference                                               |
| <https://community.hetzner.com>                                                                    | Tutorials — the k3s and hardening guides came from here                          | Reference                                               |
| <https://status.hetzner.com>                                                                       | Status page _(added)_                                                            | Reference                                               |
| <https://registry.terraform.io/providers/hetznercloud/hcloud/latest/docs/guides/s3-object-storage> | The S3 guide the OpenTofu backend is built against                               | Reference                                               |
| <https://registry.terraform.io/providers/hetznercloud/hcloud/latest/docs>                          | `hcloud` provider reference                                                      | Reference                                               |

**The buckets and what they hold** — one subscription, €4.99/month, 1 TB included, buckets free:

| Bucket                 | Holds                                                          | Versioning                        |
| ---------------------- | -------------------------------------------------------------- | --------------------------------- |
| `event-junkie-tfstate` | OpenTofu state. **Hand-made** — a backend cannot manage itself | On, 90-day noncurrent expiry      |
| `event-junkie-o2`      | OpenObserve's Parquet data (ADR-015)                           | Off                               |
| `event-junkie-backups` | `wal-g` WAL and base backups, 30-day window                    | **Off — deliberately.** See below |

> Versioning on `-backups` would keep a copy of everything `wal-g` deletes, so the retention window the privacy notice states would become decorative.

---

## 3. Domains, DNS and the sites

| Link                                                                                     | What it is                                                                                                                                                                                                      | Status                                    |
| ---------------------------------------------------------------------------------------- | --------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------------- | ----------------------------------------- |
| <https://www.inwx.de> _(added)_                                                          | **Registrar.** Where the nameservers point at Hetzner and where the DNSSEC DS record lives                                                                                                                      | Registered 2026-08-10; DNSSEC still to do |
| <https://event-junkie.de>                                                                | Production site                                                                                                                                                                                                 | Live since 2026-09-24                     |
| <https://staging.event-junkie.de>                                                        | Staging — **no public `A` record, reachable only over WireGuard**                                                                                                                                               | Live                                      |
| <https://event-junkie.com>                                                               | Defensive registration. Redirects to `event-junkie.de`, as does `www` on both domains                                                                                                                           | Live since 2026-09-24                     |
| <https://eventjunkie.de>                                                                 | Defensive registration. Redirects to `event-junkie.de`, as does its `www`                                                                                                                                       | Registered 2026-10-28                     |
| <https://search.google.com/search-console?resource_id=sc-domain%3Aevent-junkie.de&hl=de> | **Google Search Console**, domain property for `event-junkie.de`: indexing, the sitemap, rich results (#288). The API is read through the Google Cloud project `event-junkie-seo` (`scripts/search-console.py`) | Verified 2026-09-25 by DNS TXT            |
| <https://acme-v02.api.letsencrypt.org/directory>                                         | Let's Encrypt **production** ACME directory                                                                                                                                                                     | Production only                           |
| <https://acme-staging-v02.api.letsencrypt.org/directory>                                 | Let's Encrypt **staging** ACME directory — the default in every values file, including staging's                                                                                                                | In use                                    |

> The production ACME rate limit is **per registered domain**, and `event-junkie.de` is the same registered domain in both environments. Burning it from
> staging would lock production out for a week.

Both domains were registered at **INWX on 2026-08-10** and delegate to `hydrogen`/`oxygen`/`helium.ns.hetzner.com`.
That closed [#259](https://github.com/enorm-labs/event-junkie/issues/259), so the nameserver flip is done.

**DNSSEC is not**, see [#3423](https://github.com/enorm-labs/event-junkie/issues/3423).
[`infra/bootstrap/outputs.tf`](../infra/bootstrap/outputs.tf) calls it _"a separate, later sitting"_. A DS
record at INWX that does not match Hetzner's key makes the domain _unresolvable_ rather than merely wrong. That is why
it is a deliberate sitting rather than a follow-on.

Role mailboxes `hello@event-junkie.de` and `security@event-junkie.de` are **live since 2026-08-21**, on Hetzner
Webhosting S, and proven in both directions. Mail arrives, and replies authenticate `spf=pass` / `dkim=pass` /
`dmarc=pass` against a `p=reject` policy. Every published reporting route reaches somebody. How they were built, what
they cost and which DNS records carry them: [`ops/EMAIL.md`](ops/EMAIL.md).

---

## 4. Monitoring and alerting

Two layers, and the second is not optional: an alerting path that runs on the node it monitors cannot tell you the node is dead.

| Link                                               | What it is                                                                                   | Status                                                                                  |
| -------------------------------------------------- | -------------------------------------------------------------------------------------------- | --------------------------------------------------------------------------------------- |
| <https://uptime.betterstack.com>                   | **The site monitor**, off Hetzner. Polls every 3 min, alerts on a failure (ADR-021)          | Live — `site-production`, monitor `4876693`                                             |
| <https://betterstack.com/docs/uptime/api/>         | The Uptime API. `BETTERSTACK_API_TOKEN` reads the monitor back, so CI can assert it          | Live — asserted daily by `site-probe.yml`                                               |
| <https://healthchecks.io>                          | **The dead-man's switches.** Silence is the alarm, so it survives what it watches            | Live — `walg-staging`, `walg-production`, `site-production`                             |
| `https://hc-ping.com/<uuid>`                       | The ping endpoint. **Every ping URL is a credential** — see CREDENTIALS.md                   | Live                                                                                    |
| <https://github.com/openobserve/openobserve>       | OpenObserve — logs, metrics, dashboards, alerting. AGPL-3.0, in-cluster, Parquet to `-o2`    | **Deployed on both clusters.** Operating it: [`ops/OPENOBSERVE.md`](ops/OPENOBSERVE.md) |
| <https://github.com/bbernhard/signal-cli-rest-api> | The Signal alert bridge — OpenObserve webhook → signal-cli. The deferred alert route         | **Deployed on staging, unregistered** — deferred (#1812)                                |
| <https://www.netdata.cloud>                        | Netdata, **self-hosted only** — connecting it to Netdata Cloud would reintroduce a processor | Optional complement                                                                     |

---

## 5. Delivery, GitOps and the cluster

| Link                                                                                             | What it is                                                                        |
| ------------------------------------------------------------------------------------------------ | --------------------------------------------------------------------------------- |
| <https://fluxcd.io>                                                                              | Flux — pull-based delivery. CI holds no cluster credential (ADR-016)              |
| <https://cert-manager.io/docs/>                                                                  | cert-manager — Let's Encrypt, HTTP-01 in production, DNS-01 in staging            |
| <https://docs.k3s.io>                                                                            | k3s — the Kubernetes distribution, Traefik bundled                                |
| <https://get.k3s.io>                                                                             | The k3s install script, invoked from cloud-init                                   |
| <https://helm.sh/docs/>                                                                          | Helm — the chart lives in `deploy/charts/event-junkie`                            |
| <https://k9scli.io>                                                                              | k9s — for anything more than one `kubectl` command                                |
| <https://charts.jetstack.io>                                                                     | cert-manager's Helm repository                                                    |
| <https://charts.hetzner.cloud>                                                                   | Hetzner's Helm repository                                                         |
| <https://wal-g.readthedocs.io>                                                                   | `wal-g` — WAL archiving and base backups to S3                                    |
| <https://registry.opentofu.org>                                                                  | OpenTofu provider registry                                                        |
| <https://direnv.net/>                                                                            | direnv — loads `infra/.envrc` on entry and **unloads it on leaving**              |
| <https://charts.openobserve.ai>                                                                  | OpenObserve's Helm repository — `openobserve-standalone`, `openobserve-collector` |
| <https://opentelemetry.io/docs/collector/>                                                       | The OTel collector. **Everything is filtered here, not at OpenObserve**           |
| <https://github.com/open-telemetry/opentelemetry-collector-contrib/blob/main/pkg/ottl/README.md> | OTTL — the language the drop rules are written in                                 |
| <https://github.com/hetzner/cert-manager-webhook-hetzner>                                        | The DNS-01 solver staging needs, since it has no public address                   |

---

## 6. Legal and business

| Link                                                 | What it is                                                                            | Status                                                  |
| ---------------------------------------------------- | ------------------------------------------------------------------------------------- | ------------------------------------------------------- |
| <https://accounts.hetzner.com/account/dpa>           | The Hetzner **AVV**, an Art. 28 contract (LEGAL.md §7.3a)                             | Concluded 2026-08-19, amended 2026-10-24 and 2026-12-12 |
| <https://www.postflex.de/>                           | Rented _ladungsfähige Anschrift_ for the § 5 DDG imprint                              | **Rented 2026-08-21** — €47.48/yr, in the imprint       |
| <https://ko-fi.com/eventjunkie>                      | The **donation page**, linked from About `#support` and `FUNDING.yml` (LEGAL.md §8.4) | Live since 2026-12-12                                   |
| <https://ko-fi.com/manage/supportreceived> _(added)_ | Ko-fi "Payments and orders": each donation, its message, the CSV export for `/books`  | In use                                                  |
| <https://dashboard.stripe.com> _(added)_             | Stripe, the card payments behind Ko-fi. Fees, payouts, the donor's e-mail address     | In use since 2026-12-12                                 |
| <https://www.paypal.com/mep/dashboard> _(added)_     | PayPal Business, the PayPal payments behind Ko-fi                                     | In use since 2026-12-12                                 |
| <https://datenschutz-generator.de/>                  | Second-opinion cross-check on the German privacy notice (§7.8)                        | Not done                                                |
| <https://www.contributor-covenant.org>               | Contributor Covenant 3.0 — the Code of Conduct's source                               | Adopted                                                 |
| <https://github.com/oss-review-toolkit/ort>          | ORT — evaluated and **rejected** as disproportionate (LEGAL.md §9.1)                  | Not used                                                |

The site's own legal pages, once deployed, are `/legal/privacy`, `/legal/imprint` and `/legal/notices` under whichever origin is serving.

---

## 7. Anthropic — the one AI vendor

Nothing is sent here today. The importer's translation engine is off in every environment, and even
switched on it translates only for a source whose licence grants it (ADR-026). This is where the
spend cap that makes that safe is set and read.

| Link                                          | What it is                                                                         | Status                            |
| --------------------------------------------- | ---------------------------------------------------------------------------------- | --------------------------------- |
| <https://platform.claude.com/dashboard>       | **The Console.** Usage, spend and the limit on the `event-junkie` workspace        | In use since 2026-09-08           |
| <https://platform.claude.com/settings/keys>   | Where `event-junkie-app` was created. A key is shown once — see CREDENTIALS.md #26 | In use                            |
| <https://platform.claude.com/settings/limits> | The workspace spend cap. **The ceiling that makes a runaway loop harmless**        | Set on the workspace, not the key |

---

## 8. Scaleway — the mail relay

Product mail leaves through Scaleway Transactional Email, from `notify.event-junkie.de` (ADR-054). The role mailboxes stay
at Hetzner (§2). The project is `event-junkie`. Its keys are SMTP-only and expire on 2027-10-24 (CREDENTIALS.md #29).

| Link                                                 | What it is                                                                       | Status                  |
| ---------------------------------------------------- | -------------------------------------------------------------------------------- | ----------------------- |
| <https://console.scaleway.com/organization/overview> | **The Console.** The organisation, the `event-junkie` project, billing, IAM, TEM | In use since 2026-10-24 |

---

## 9. Security and dependency scanning

| Link                                                 | What it is                                                                      |
| ---------------------------------------------------- | ------------------------------------------------------------------------------- |
| <https://nvd.nist.gov/>                              | The National Vulnerability Database — what OWASP Dependency-Check scans against |
| <https://nvd.nist.gov/developers/request-an-api-key> | Where `NVD_API_KEY` comes from                                                  |
| <https://github.com/aquasecurity/trivy>              | Trivy — gates `release.yml` on fixable CRITICAL/HIGH before anything is pushed  |
| <https://github.com/gitleaks/gitleaks>               | gitleaks — pre-commit secret scanning, configured in `.gitleaks.toml`           |
| <https://github.com/zizmorcore/zizmor>               | zizmor — GitHub Actions static analysis, configured in `zizmor.yml`             |

---

## 10. Local development

Nothing here is a service you have an account with. It is the set of addresses `scripts/dev-env.sh up` and the admin app's dev server produce.

| Address                                               | What                                          |
| ----------------------------------------------------- | --------------------------------------------- |
| <http://localhost:5173>                               | Frontend (Vite dev server)                    |
| <http://localhost:8080/swagger-ui/index.html>         | `events-bff` Swagger UI                       |
| <http://localhost:8081/webjars/swagger-ui/index.html> | `events-importer` Swagger UI                  |
| `localhost:56298`                                     | PostgreSQL, started by Spring Docker Compose  |
| <http://localhost:5174>                               | `events-admin`, against one cluster's forward |

---

## 11. Stack reference documentation

The docs actually consulted while working on this repository, rather than a link farm. Each framework has two rows:
the documentation, then its release notes. Read the release notes on a version bump and before a feature that the
current version may already have. An agent asks the `context7` MCP server first, which returns the docs for the pinned
version. The links here are for people.

| Link                                                                               | For                                                                                   |
| ---------------------------------------------------------------------------------- | ------------------------------------------------------------------------------------- |
| <https://docs.spring.io/spring-data/relational/reference/r2dbc/query-methods.html> | R2DBC query derivation — its limits are a recurring gotcha                            |
| <https://spring.io/projects/spring-boot>                                           | Spring Boot 4                                                                         |
| <https://github.com/spring-projects/spring-boot/wiki>                              | Spring Boot release notes, one wiki page per minor version                            |
| <https://kotlinlang.org>                                                           | Kotlin 2.5                                                                            |
| <https://kotlinlang.org/docs/whatsnew25.html>                                      | What's new in Kotlin — `whatsnew<major><minor>.html`, move it with the version bump   |
| <https://openjdk.org>                                                              | Java 25                                                                               |
| <https://github.com/microsoft/TypeScript/releases>                                 | TypeScript release notes                                                              |
| <https://vuejs.org>                                                                | Vue 3                                                                                 |
| <https://github.com/vuejs/core/releases>                                           | Vue release notes                                                                     |
| <https://vue-i18n.intlify.dev>                                                     | Localisation (ADR-013)                                                                |
| <https://github.com/intlify/vue-i18n/releases>                                     | vue-i18n release notes                                                                |
| <https://fullcalendar.io>                                                          | Calendar (ADR-011) — **keep the premium plugins out**, they are commercially licensed |
| <https://github.com/fullcalendar/fullcalendar/releases>                            | FullCalendar release notes                                                            |
| <https://tailwindcss.com/docs>                                                     | Styling (ADR-010) — Tailwind v4, not the v2 or v3 site                                |
| <https://github.com/tailwindlabs/tailwindcss/releases>                             | Tailwind release notes                                                                |
| <https://jsoup.org>                                                                | Jsoup — every scraper's parser                                                        |
| <https://jsoup.org/news/>                                                          | Jsoup release notes                                                                   |
| <https://playwright.dev>                                                           | End-to-end tests                                                                      |
| <https://playwright.dev/docs/release-notes>                                        | Playwright release notes                                                              |
| <https://docs.gradle.org/current/release-notes.html>                               | Gradle release notes                                                                  |
| <https://sdkman.io/>                                                               | JDK management, see `.sdkmanrc`                                                       |
| <https://www.conventionalcommits.org>                                              | Commit message format                                                                 |
| <https://platform.claude.com/docs/en/api/messages>                                 | The Messages API, which Spring AI calls for translation (ADR-026)                     |
| <https://developers.facebook.com/documentation/instagram-platform>                 | The Instagram Platform: publishing, comments and Business Discovery (ADR-048)         |
| <https://developers.facebook.com/docs/graph-api/changelog>                         | Graph API changelog. A version stays available for at least two years                 |
| <https://help.instagram.com/1631821640426723/>                                     | Instagram photo sizes: 1080 px wide, 1.91:1 to 3:4. Why a slide is 1080 × 1350        |

---

## 12. Brave Search — the agents' web search

The operator's agents search the web through Brave's API, through Brave's MCP server, set up per person (DEVELOPMENT.md). Nothing of the product calls it.
A query holds what the agent searches for, such as an act's name.

| Link                                               | What it is                                                                   | Status                  |
| -------------------------------------------------- | ---------------------------------------------------------------------------- | ----------------------- |
| <https://api-dashboard.search.brave.com/>          | **The API dashboard.** The key, the plan, and the month's queries against it | In use since 2026-12-28 |
| <https://github.com/brave/brave-search-mcp-server> | Brave's MCP server, pinned in the `claude mcp add` line of DEVELOPMENT.md    | In use since 2026-12-28 |

---

## 13. Jamendo — music for a reel

`scripts/music-search.py` finds a CC0 or CC BY track for a reel through Jamendo's API, and fetches it. Nothing of the product calls it.
A query holds a genre or a few words.

| Link                                             | What it is                                                                                                                     | Status                  |
| ------------------------------------------------ | ------------------------------------------------------------------------------------------------------------------------------ | ----------------------- |
| <https://devportal.jamendo.com/>                 | **The developer portal.** The app `Event Junkie` and its `client_id`                                                           | In use since 2026-12-29 |
| <https://developer.jamendo.com/v3.0/tracks>      | The `tracks` method that `music-search.py` calls                                                                               | In use since 2026-12-29 |
| <https://devportal.jamendo.com/api_terms_of_use> | **The API terms.** Free for non-commercial use only (§3.3). Each track needs the artist, Jamendo and a link to its page (§4.1) | In use since 2026-12-29 |

---

## 14. Where the detail lives, in this repository

| Document                                                    | Answers                                                                                       |
| ----------------------------------------------------------- | --------------------------------------------------------------------------------------------- |
| [`docs/ops/PLATFORM_SETUP.md`](ops/PLATFORM_SETUP.md)       | The whole platform plan — sizing, what to order, what runs where                              |
| [`docs/ops/CLUSTER_BOOTSTRAP.md`](ops/CLUSTER_BOOTSTRAP.md) | Standing a cluster up from nothing, including every hand-made secret                          |
| [`docs/ops/CLUSTER_ACCESS.md`](ops/CLUSTER_ACCESS.md)       | Day-to-day access: WireGuard, kubeconfig, the database                                        |
| [`docs/ops/DAILY_COMMANDS.md`](ops/DAILY_COMMANDS.md)       | The same commands with the reasoning stripped out, plus `scripts/shell-aliases.sh`            |
| [`docs/ops/OPENOBSERVE.md`](ops/OPENOBSERVE.md)             | Operating OpenObserve — streams, filters, dashboards, upgrades                                |
| [`docs/ops/COSTS.md`](ops/COSTS.md)                         | What it costs to run, measured from the API rather than the price list                        |
| [`docs/ops/EMAIL.md`](ops/EMAIL.md)                         | Ordering the role mailboxes at Hetzner, and the DNS records that change with them             |
| [`docs/ops/SECRETS.md`](ops/SECRETS.md)                     | SOPS + age, and why some secrets are encrypted into a public repo                             |
| [`docs/ops/BACKUPS.md`](ops/BACKUPS.md)                     | `wal-g`, retention, and how you know it is working                                            |
| [`docs/ops/RESTORE_RUNBOOK.md`](ops/RESTORE_RUNBOOK.md)     | Restoring, including PITR                                                                     |
| [`docs/ops/TROUBLESHOOTING.md`](ops/TROUBLESHOOTING.md)     | What you see, the check that tells the causes apart, the fix, and where the reasoning lives   |
| [`docs/ops/HEALTHCHECKS.md`](ops/HEALTHCHECKS.md)           | Watching from outside: the site monitor, the dead-man's switches, and how to prove each fires |
| [`docs/ops/RELEASING.md`](ops/RELEASING.md)                 | Commit → image → chart → cluster                                                              |
| [`docs/ops/K3S_UPGRADE.md`](ops/K3S_UPGRADE.md)             | Moving `k3s_version` in place, without rebuilding the node                                    |
| [`docs/ops/REMOTE_CONTROL.md`](ops/REMOTE_CONTROL.md)       | Driving this machine's sessions from another computer that cannot reach the clusters          |
| [`docs/LEGAL.md`](LEGAL.md)                                 | Processors, the AVV, the imprint, what is not signed off                                      |
| [`infra/README.md`](../infra/README.md)                     | The OpenTofu operator's guide, and the three things only a human can do                       |
