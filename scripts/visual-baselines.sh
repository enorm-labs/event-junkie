#!/usr/bin/env bash
#
# visual-baselines.sh — renders the screenshot baselines of events-frontend/e2e/visual.spec.ts in the Playwright image
# the frontend e2e job runs, so they match CI's font rendering pixel for pixel.
#
# Usage:
#   scripts/visual-baselines.sh            # update every baseline; commit the PNGs with the change that moved them
#   scripts/visual-baselines.sh --check    # compare only, as CI does; a failure leaves diffs in events-frontend/test-results/
#
# Requires: Docker, Node and events-frontend/node_modules on the host, which builds dist/.
# Downloads the image the lockfile's @playwright/test names, and the Node major in events-frontend/.nvmrc into a Docker volume.
# Writes the baselines under events-frontend/e2e/visual.spec.ts-snapshots/ and events-frontend/dist/.
#
# WHY DOCKER: a baseline rendered on macOS differs from CI's in every glyph. The image runs native, arm64 on Apple
# silicon: Chromium crashes under amd64 emulation. Named volumes, one per architecture, keep Linux node_modules and
# Node apart from the host's. In a worktree whose events-frontend/node_modules is a symlink, the mount replaces it with a
# directory that holds only Linux bindings, and the next host build fails: put the symlink back afterwards.

set -euo pipefail

case "${1:-}" in
    -h | --help)
        awk '/^# Usage:/ { p = 1 } p && !/^#/ { exit } p { sub(/^# ?/, ""); print }' "$0"
        exit 0
        ;;
    --check) update='' ;;
    '') update='--update-snapshots' ;;
    *)
        echo "unknown argument: $1 (see --help)" >&2
        exit 2
        ;;
esac

repo="$(git rev-parse --show-toplevel)"
version="$(node -p "require('$repo/events-frontend/package-lock.json').packages['node_modules/@playwright/test'].version")"
node_major="$(tr -dc '0-9' <"$repo/events-frontend/.nvmrc")"
image="mcr.microsoft.com/playwright:v${version}-noble"
arch="$(docker info --format '{{.Architecture}}' | sed 's/aarch64/arm64/; s/x86_64/amd64/')"

# dist/ is the same on every OS, and the build needs more memory than a Docker VM shared with other containers has.
echo "visual-baselines: building dist/ on the host" >&2
(cd "$repo/events-frontend" && npm run build >/dev/null)
echo "visual-baselines: $image ($arch), Node $node_major" >&2
docker run --rm --ipc=host --platform "linux/$arch" \
    -v "$repo:/work" -w /work/events-frontend \
    -v "ej-visual-node-modules-$arch:/work/events-frontend/node_modules" \
    -v "ej-visual-node-$arch:/opt/node" \
    -e CI=1 -e NODE_MAJOR="$node_major" -e UPDATE="$update" \
    "$image" bash -euo pipefail -c '
        base="https://nodejs.org/dist/latest-v${NODE_MAJOR}.x"
        if ! /opt/node/bin/node --version 2>/dev/null | grep -q "^v${NODE_MAJOR}\."; then
            case "$(uname -m)" in aarch64) platform=linux-arm64 ;; *) platform=linux-x64 ;; esac
            tarball="$(curl -fsSL "$base/SHASUMS256.txt" | awk -v p="$platform" '"'"'$2 ~ p".tar.gz$" {print $2}'"'"')"
            curl -fsSL "$base/$tarball" | tar -xz --strip-components=1 -C /opt/node
        fi
        export PATH="/opt/node/bin:$PATH"
        npm ci --no-audit --no-fund >/dev/null
        npx playwright test e2e/visual.spec.ts --project=chromium --reporter=list $UPDATE
    '
