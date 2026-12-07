#!/usr/bin/env bash
#
# review-verdicts.sh — the judged review files, shared between machines on the orphan branch `review-verdicts` (#6098).
#
# A judged TSV in temp/ exists only on the machine that judged it. The branch holds the newest one of each kind and environment, so the next
# run on any machine carries its verdicts. The branch is never merged and no ruleset covers it: a push opens no pull request and starts no
# workflow. It is written through git plumbing, never checked out, so any number of worktrees can use it at once.
#
# Usage:
#   scripts/review-verdicts.sh pull          # the branch's files into temp/review-verdicts/<kind>-<env>-<date>.tsv
#   scripts/review-verdicts.sh push <file>   # a judged temp/<kind>-<env>-<date>[-…].tsv onto the branch, as <kind>-<env>.tsv
#
# <kind> is artist-cleanup, promoter-cleanup, genre-cleanup, genre-cleanup-wikidata or musicbrainz-review. The branch file carries no date;
# the commit subject `verdicts: <kind> <env> <date>` does, and `pull` puts it back into the name, so a reader takes the newest of temp/ and
# temp/review-verdicts/ by name. Each push replaces one file whole: the last push of a kind wins.
#
# Reaches only `origin`. The branch is as public as the repository: a reason never quotes a contact detail (AGENTS.md § Privacy).
set -euo pipefail

case "${1:-}" in
    -h | --help)
        awk '/^# Usage:/ { p = 1 } p && !/^#./ { exit } p { sub(/^# ?/, ""); print }' "$0"
        exit 0
        ;;
esac

BRANCH=review-verdicts
ROOT=$(git rev-parse --show-toplevel)
DIR="$ROOT/temp/review-verdicts"
KINDS='artist-cleanup|promoter-cleanup|genre-cleanup-wikidata|genre-cleanup|musicbrainz-review'

usage() {
    echo "usage: $0 pull | push <file>" >&2
    exit 2
}

# The branch's head on origin, or nothing when the branch does not exist yet.
remote_head() {
    git ls-remote --exit-code origin "refs/heads/$BRANCH" 2>/dev/null | cut -f1 || true
}

fetch() {
    local sha
    sha=$(remote_head)
    [ -n "$sha" ] || return 0
    git cat-file -e "$sha^{commit}" 2>/dev/null || git fetch -q origin "refs/heads/$BRANCH"
    echo "$sha"
}

case "${1:-}" in
    pull)
        head=$(fetch)
        rm -rf "$DIR"
        mkdir -p "$DIR"
        if [ -z "$head" ]; then
            echo "no branch $BRANCH on origin yet: nothing shared"
            exit 0
        fi
        n=0
        while IFS= read -r file; do
            case "$file" in *.tsv) ;; *) continue ;; esac
            subject=$(git log -1 --format=%s "$head" -- "$file")
            date=$(sed -nE 's/^verdicts: [^ ]+ [^ ]+ ([0-9]{4}-[0-9]{2}-[0-9]{2})$/\1/p' <<<"$subject")
            [ -n "$date" ] || {
                echo "skipped $file: no date in '$subject'" >&2; continue
            }
            git show "$head:$file" >"$DIR/${file%.tsv}-$date.tsv"
            echo "$DIR/${file%.tsv}-$date.tsv"
            n=$((n + 1))
        done < <(git ls-tree --name-only "$head")
        echo "$n file(s) from $BRANCH @ ${head:0:9}"
        ;;
    push)
        file=${2:-}
        [ -f "$file" ] || usage
        name=$(basename "$file")
        [[ "$name" =~ ^($KINDS)-(staging|production)-([0-9]{4}-[0-9]{2}-[0-9]{2}).*\.tsv$ ]] ||
            {
                echo "not a review file: $name" >&2; exit 2
            }
        kind=${BASH_REMATCH[1]} env=${BASH_REMATCH[2]} date=${BASH_REMATCH[3]}
        target="$kind-$env.tsv"
        for attempt in 1 2; do
            parent=$(fetch)
            index=$(mktemp)
            if [ -n "$parent" ]; then GIT_INDEX_FILE=$index git read-tree "$parent"; else GIT_INDEX_FILE=$index git read-tree --empty; fi
            blob=$(git hash-object -w "$file")
            GIT_INDEX_FILE=$index git update-index --add --cacheinfo "100644,$blob,$target"
            tree=$(GIT_INDEX_FILE=$index git write-tree)
            rm -f "$index"
            if [ -n "$parent" ] && [ "$tree" = "$(git rev-parse "$parent^{tree}")" ]; then
                echo "$target unchanged on $BRANCH"
                exit 0
            fi
            commit=$(git commit-tree "$tree" ${parent:+-p "$parent"} -m "verdicts: $kind $env $date")
            if git push -q origin "$commit:refs/heads/$BRANCH"; then
                echo "pushed $target ($kind $env $date) to $BRANCH @ ${commit:0:9}"
                exit 0
            fi
            echo "push $attempt rejected: another machine pushed first; building on its head" >&2
        done
        exit 1
        ;;
    *) usage ;;
esac
