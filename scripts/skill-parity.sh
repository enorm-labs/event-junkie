#!/usr/bin/env bash
#
# skill-parity.sh — every skill is a directory with a valid SKILL.md, every agent reaches it, and .agents/skills/README.md lists it.
#
# Usage:
#   scripts/skill-parity.sh          # exits 1 listing whatever is out of step
#
# Reaches no network and writes nothing.
#
# `.agents/skills/<name>/SKILL.md` is the only copy of a skill. Codex, Copilot, Cursor, Gemini CLI and
# Junie read `.agents/skills/` directly; Claude Code reads only `.claude/skills/`, which is one
# directory symlink onto it. A skill whose frontmatter `name` differs from its directory, or that has
# no `description`, is skipped or mislisted by some agent without an error.
#
# The README list is checked in the same pass, because it is the copy a contributor reads first.
# The vendored skills (the ones with a VENDORED.md) are not slash commands of ours and are not listed.
#
# No SKILL.md may hold a `$` followed by a digit: Claude Code puts the skill's arguments in for $0, $1 …
# before the agent reads the body, so a shell or awk positional reaches it already rewritten (#7433).
#

set -euo pipefail

case "${1:-}" in
    -h | --help)
        awk '/^# Usage:/ { p = 1 } p && !/^#./ { exit } p { sub(/^# ?/, ""); print }' "$0"
        exit 0
        ;;
esac

REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$REPO_ROOT"

LIST=.agents/skills/README.md
problems=0

note() {
    printf '  %s\n' "$1" >&2
    problems=1
}

# The value of one frontmatter key, quotes stripped; empty when the key is absent.
frontmatter() {
    awk -v key="$2" '
        NR == 1 && $0 != "---" { exit }
        NR > 1 && $0 == "---" { exit }
        index($0, key ":") == 1 { v = substr($0, length(key) + 2); sub(/^ +/, "", v); gsub(/^"|"$/, "", v); print v; exit }
    ' "$1"
}

if [ ! -L .claude/skills ]; then
    note ".claude/skills is not a symlink — rm -rf .claude/skills && ln -s ../.agents/skills .claude/skills"
elif [ "$(readlink .claude/skills)" != "../.agents/skills" ]; then
    note ".claude/skills points at $(readlink .claude/skills), not ../.agents/skills"
fi

# The trees this layout replaced. Each one would make an agent list a skill twice, or an old copy.
for gone in .claude/commands .github/prompts .github/skills; do
    [ -e "$gone" ] && note "$gone exists; skills live only in .agents/skills/"
done

ours=""
for dir in .agents/skills/*/; do
    dir="${dir%/}"
    name="$(basename "$dir")"
    file="$dir/SKILL.md"
    if [ ! -f "$file" ]; then
        note "$dir has no SKILL.md"
        continue
    fi
    [ "$(frontmatter "$file" name)" = "$name" ] || note "$file: frontmatter name is not '$name'"
    [ -n "$(frontmatter "$file" description)" ] || note "$file: no frontmatter description"
    [ -f "$dir/VENDORED.md" ] || ours="$ours$name"$'\n'
    # Claude Code replaces $0, $1 … with a skill's arguments before the agent reads it (#7433).
    while IFS= read -r hit; do
        note "$file:$hit: \$<digit> becomes a skill argument (#7433); name shell arguments, write awk fields as \$(N)"
    done < <(grep -nE '\$[0-9]' "$file" | cut -d: -f1)
done

# The README lists each one as a `- `/name`` bullet, optionally followed by arguments.
while read -r name; do
    [ -z "$name" ] && continue
    grep -qE "^- \`/${name}[\` ]" "$LIST" || note "/$name is not listed in $LIST"
done <<<"$ours"

# A here-string rather than a pipe: `note` has to reach `problems`, and a pipeline is a subshell.
listed="$(grep -oE '^- `/[a-z][a-z0-9-]*' "$LIST" | sed 's/^- `\///' | sort -u)"
while read -r name; do
    [ -z "$name" ] && continue
    [ -f ".agents/skills/$name/SKILL.md" ] || note "$LIST lists /$name, which is not a skill"
done <<<"$listed"

if [ "$problems" -ne 0 ]; then
    echo >&2
    echo "Skills and $LIST disagree. See AGENTS.md § Project skills." >&2
    exit 1
fi

printf 'Skills agree: %s of ours, each with a name and a description, all listed in %s; .claude/skills links to .agents/skills.\n' \
    "$(echo "$ours" | grep -c .)" "$LIST"
