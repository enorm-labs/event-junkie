# events-importer — the scrapers, the scheduler, and the admin API.
#
# Build context is `events-importer/build/docker`, NOT the module directory:
#
#     ./gradlew :events-importer:bootJarLayers
#     docker buildx build -f events-importer/Dockerfile events-importer/build/docker \
#       --platform linux/amd64,linux/arm64 --build-arg VERSION=… --build-arg REVISION=…
#
# The structure below is identical to `events-bff/Dockerfile`, and the reasoning for every line of
# it — why there is no builder stage and no `RUN` that does build work, why a named `apk upgrade`
# is the one exception, why the base image is pinned by digest, why the user is numeric, why the
# AOT cache is deliberately not used — is written out there. Read that one before changing either.
#
# The two files are kept separate rather than generated from a shared template: they differ in the
# labels and the exposed port, a template would need parameters for both, and a reviewer expects to
# find a service's Dockerfile next to its source.

# Liberica rather than Temurin — ADR-017, and the reasoning is set out at length in
# `events-bff/Dockerfile`. In short: Temurin's Ubuntu-based JRE carries `/usr/bin/pebble`, whose Go
# stdlib only moves when Temurin rebuilds, so every Go CVE arrived as a finding marked fixable that
# we could not fix (#492). The build JDK stays Temurin; only the runtime moved.
#
# **The two backend images must pin the same base**, which is also why Dependabot groups all three
# Dockerfiles into one PR — see `.github/dependabot.yml`.
FROM bellsoft/liberica-openjre-alpine:25@sha256:59fe4ed4c6eb5baabe8801ad19a79d01b5b3f9f6af2534b4515de3f705109eec

ARG VERSION=unspecified
ARG REVISION=unknown

LABEL org.opencontainers.image.source="https://github.com/enorm-labs/event-junkie" \
      org.opencontainers.image.title="event-junkie-importer" \
      org.opencontainers.image.description="Scrapers, scheduling and the admin API for Event Junkie" \
      org.opencontainers.image.licenses="BUSL-1.1" \
      org.opencontainers.image.version="${VERSION}" \
      org.opencontainers.image.revision="${REVISION}"

# **A base-image CVE fix that has not arrived upstream, taken here instead.** CVE-2026-124709
# (HIGH), a denial of service through a memory leak in OpenSSL's QUIC stream handling, is fixed in
# Alpine 3.24's `openssl 3.5.9-r2` for both architectures, but the Liberica base still ships
# 3.5.9-r1 and `25` already resolves to the digest above, so no digest bump is available and
# Dependabot has nothing to propose. This is what fails `release.yml` at *Scan the images*, and a
# fixable finding is fixed here rather than waived.
#
# **Delete this once the base ships 3.5.9-r2 or later**: an upgrade kept past its purpose hides
# that the base has caught up and quietly becomes the thing choosing the version. Check with
# `docker run --rm --platform linux/amd64 --entrypoint sh <ref> -c 'apk list --installed |
# grep -E "^libssl3"'` on the pinned digest. `USER 0` (root) because apk needs write access, and
# numeric because hadolint's DL3066 refuses a name; the final `USER` below is unaffected.
USER 0
RUN apk upgrade --no-cache libssl3 libcrypto3

WORKDIR /application

COPY dependencies/ ./
COPY spring-boot-loader/ ./
COPY snapshot-dependencies/ ./
COPY application/ ./

# Numeric and above 10000 — see events-bff/Dockerfile for the full reasoning, and #448. In short: a
# UID below the host's own user range lands as a real account if a container ever escapes its
# namespace, and nothing in the 10000+ range maps to anything. `scripts/uid-consistency.sh` asserts
# this matches `security.runAsUser` in the chart.
USER 10001:10001

# 8081 is this module's `server.port`; 9001 is the management port the chart moves actuator to.
# Neither is reachable from outside the cluster — the importer has no ingress at all, by design.
EXPOSE 8081 9001

ENTRYPOINT ["java", "-jar", "application.jar"]
