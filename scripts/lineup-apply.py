#!/usr/bin/env python3
"""Applies an approved `/lineup` proposal: the numbered steps of a JSON plan, through the admin API.

    python3 scripts/lineup-apply.py plan.json --env production                     # a dry run of every step
    python3 scripts/lineup-apply.py plan.json --env production --only 1,2 --apply  # writes steps 1 and 2

The plan names the event and its steps. Each step has the number `n` of the proposal and one of these kinds:

    {"event": 7660, "steps": [
      {"n": 1, "fields":    {"startTime": "23:00"}, "expect": {"startTime": null}},
      {"n": 2, "artists":   [{"name": "Ethereal Logic"}, {"name": "Romero", "beside": [939]}]},
      {"n": 3, "lineup":    [{"artist": 8084, "role": "DJ", "stage": "Upper Deck", "slot": 1},
                             {"artist": "Ethereal Logic", "role": "DJ", "stage": "Lower Deck"}], "expect": [8084]},
      {"n": 4, "timetable": [{"artist": 8084, "start": "23:00", "end": "02:00", "day": 0}]},
      {"n": 5, "promoter":  {"name": "Slow Life", "kind": "party", "instagramUrl": "https://www.instagram.com/x/"}},
      {"n": 6, "links":     [{"artist": 8084, "field": "soundcloudUrl", "value": "https://soundcloud.com/x"}]}
    ]}

- An `artist` is a stored id, or a name that an `artists` step finds or creates. `beside` lists the ids of the other
  acts of that name and creates a second one (`--homonym` in admin-write.py).
- A `lineup` replaces the whole lineup, in billing order. Its `expect` is the artist ids read for the proposal, in
  that order: a lineup that changed since is refused. An act left out is removed, and a `stage` left out is cleared.
- A `timetable` replaces every set time. `end` null is an open end, `day` counts nights from the event date.
- A `promoter` is an id to credit, or a body to create and credit in one step: `OrphanPromoterSweep` deletes a promoter
  that no event credits. A stored promoter of that name is credited and not changed.
- A `links` row takes `artist` or `promoter`, and an `expect` that is null when left out, so a stored link is kept.

The steps run in the order of the list above, whatever their numbers, because a timetable reads the start time and the
lineup. Every field goes through admin-write.py: its dry run, its `expect`, its pin check and its undo line. A value
that is already stored is skipped, so a run that stopped can run again.

The plan is checked before the first write. The run stops at the first refusal, and says which steps were written and
which were not. After the writes it reads the rows back and compares them with the plan.

Exit code: 0 done, 1 a step was refused or the rows differ afterwards, 2 a bad plan or another cluster's forward.
"""

import argparse
import datetime
import importlib.util
import json
import pathlib
import re
import sys
import urllib.error
import urllib.parse
import zoneinfo

SCRIPTS = pathlib.Path(__file__).resolve().parent
sys.path.insert(0, str(SCRIPTS))

KINDS = ("fields", "artists", "lineup", "timetable", "promoter", "links")
ROLES = ("HEADLINER", "SUPPORT", "GUEST", "DJ", "LIVE")
SECONDS = re.compile(r"^(\d\d:\d\d):00$")
BERLIN = zoneinfo.ZoneInfo("Europe/Berlin")


def load_sibling():
    # The hyphen in the file name rules out a plain import. admin-write.py owns each one-field write.
    spec = importlib.util.spec_from_file_location("admin_write", SCRIPTS / "admin-write.py")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


admin_write = load_sibling()
admin_api = admin_write.admin_api


class BadPlan(Exception):
    """The plan cannot run as written. Nothing was sent."""


class Stop(Exception):
    """A step was refused, by this script before its write or by the importer."""


def same(a, b) -> bool:
    """Whether two stored values are equal, `06:00` and `06:00:00` included."""
    a, b = (SECONDS.sub(r"\1", v) if isinstance(v, str) else v for v in (a, b))
    return a == b


def kind_of(step: dict) -> str:
    kinds = [k for k in KINDS if k in step]
    if len(kinds) != 1:
        raise BadPlan(f"step {step.get('n')}: needs exactly one of {', '.join(KINDS)}")
    return kinds[0]


def refs_of(step: dict) -> list:
    """Every `artist` the step points at, an id or a name."""
    kind = kind_of(step)
    return [row["artist"] for row in step[kind] if "artist" in row] if kind in ("lineup", "timetable", "links") else []


def names_of(step: dict) -> list:
    return [row["name"] for row in step["artists"]] if "artists" in step else []


def require(ok, message: str) -> None:
    if not ok:
        raise BadPlan(message)


def check_step(step: dict) -> None:
    n, kind = step["n"], kind_of(step)
    rows = step[kind]
    if kind == "fields":
        require(isinstance(rows, dict) and rows, f"step {n}: fields is an object")
        require(set(step.get("expect") or {}) == set(rows), f"step {n}: expect needs the stored value of each field")
        require(not {"artists", "promoterIds"} & set(rows), f"step {n}: use a lineup or a promoter step for that field")
    elif kind == "promoter":
        new = isinstance(rows, dict)
        require(new or isinstance(rows, int), f"step {n}: promoter is an id or an object")
        require(not new or (rows.get("name") and rows.get("kind")), f"step {n}: a new promoter needs a name and a kind")
    else:
        require(isinstance(rows, list) and rows, f"step {n}: {kind} is a list with at least one row")
    if kind == "artists":
        require(all(row.get("name") for row in rows), f"step {n}: each artist needs a name")
    if kind in ("lineup", "timetable"):
        acts = [row.get("artist") for row in rows]
        require(all(acts), f"step {n}: each row needs an artist")
        require(len(set(acts)) == len(acts), f"step {n}: an act appears twice; one lineup row holds one set")
    if kind == "lineup":
        require(isinstance(step.get("expect"), list), f"step {n}: expect lists the artist ids read for the proposal")
        require(all(row.get("role") in ROLES for row in rows), f"step {n}: each role is one of {', '.join(ROLES)}")
    if kind == "timetable":
        require(all(row.get("start") and "end" in row for row in rows), f"step {n}: each set needs a start and an end")
    if kind == "links":
        whole = all(("artist" in r) != ("promoter" in r) and r.get("field") and r.get("value") for r in rows)
        require(whole, f"step {n}: each link needs an artist or a promoter, a field and a value")


def check_plan(plan: dict, only: set | None) -> list:
    """The chosen steps in the order they run. Raises BadPlan for anything the run could only find out halfway."""
    steps = plan.get("steps") or []
    require(isinstance(plan.get("event"), int) and steps, "a plan needs an event id and steps")
    numbers = [step.get("n") for step in steps]
    require(all(isinstance(n, int) for n in numbers), "each step needs its number n")
    require(len(set(numbers)) == len(numbers), "two steps have the same number")
    for step in steps:
        check_step(step)
    unknown = (only or set()) - set(numbers)
    require(not unknown, f"--only names no step: {', '.join(map(str, sorted(unknown)))}")
    chosen = [step for step in steps if not only or step["n"] in only]
    for step in steps:
        known = {name for other in steps for name in names_of(other)}
        missing = [ref for ref in refs_of(step) if isinstance(ref, str) and ref not in known]
        require(not missing, f"step {step['n']}: no artists step names {', '.join(missing)}")
    return sorted(chosen, key=lambda step: KINDS.index(kind_of(step)))


class Run:
    """One pass over the steps. [ids] maps each name of an `artists` step to its stored id, None when not created."""

    def __init__(self, api: str, plan: dict, env: str, apply: bool):
        self.api, self.env, self.apply = api, env, apply
        self.event_id = plan["event"]
        self.rows = {row["name"]: row for step in plan["steps"] if "artists" in step for row in step["artists"]}
        self.ids = {name: self.stored_artist(row) for name, row in self.rows.items()}
        self.promoter_id = None
        self.planned = None

    def event(self) -> dict:
        return admin_api.http_request(f"{self.api}/events/{self.event_id}")

    def stored_artist(self, row: dict) -> int | None:
        """The stored act a name means, without the other acts in `beside`. More than one is the operator's choice."""
        found = [a for a in admin_write.exact(self.api, row["name"]) if a["id"] not in (row.get("beside") or [])]
        if len(found) > 1:
            raise BadPlan(f"{len(found)} artists are named {row['name']!r}: use the id, or list the others in beside")
        return found[0]["id"] if found else None

    def require_created(self, steps: list) -> None:
        """A name whose `artists` step `--only` leaves out must be stored already."""
        made = {name for step in steps for name in names_of(step)}
        for step in steps:
            for ref in refs_of(step):
                if isinstance(ref, str) and ref not in made and self.ids[ref] is None:
                    raise BadPlan(f"step {step['n']} needs {ref!r}, which is not stored and whose step is not chosen")

    def id_of(self, ref) -> int | None:
        return self.ids[ref] if isinstance(ref, str) else ref

    def write_field(self, kind: str, row_id: int, field: str, value, expect) -> None:
        """One field through admin-write.py, unless it holds the value already."""
        stored = admin_api.http_request(f"{self.api}/{kind}s/{row_id}")
        if same(stored.get(field), value):
            print(f"{kind} {row_id}: {field} is already stored")
            return
        args = argparse.Namespace(
            set=f"{field}={json.dumps(value)}", expect=json.dumps(expect), env=self.env, apply=self.apply
        )
        if kind == "artist":
            args.name, args.chosen, args.homonym = str(row_id), None, False
        else:
            args.id = row_id
        getattr(admin_write, kind)(self.api, args)

    def fields(self, step: dict) -> None:
        for field, value in step["fields"].items():
            self.write_field("event", self.event_id, field, value, step["expect"][field])

    def artists(self, step: dict) -> None:
        for row in step["artists"]:
            name = row["name"]
            if self.ids[name]:
                print(f"artist {name!r} is stored: {self.ids[name]}")
                continue
            # The plan spells the name on purpose, so `chosen` answers admin-write.py's question about an RA tag.
            args = argparse.Namespace(
                name=name, chosen=name, set=None, expect=None, homonym=bool(row.get("beside")), apply=self.apply
            )
            admin_write.artist(self.api, args)
            if self.apply:
                self.ids[name] = self.stored_artist(row)
                if not self.ids[name]:
                    raise Stop(f"{name!r} was created and cannot be found again")

    def lineup(self, step: dict) -> None:
        stored = self.event()["artists"]
        wanted = []
        for order, row in enumerate(step["lineup"]):
            body = {"artistId": self.id_of(row["artist"]), "role": row["role"], "billingOrder": order}
            wanted.append({**body, "stage": row.get("stage"), "slot": row.get("slot")})
        self.planned = {row["artistId"] for row in wanted}
        before = [{key: act.get(key) for key in wanted[0]} for act in sorted(stored, key=lambda a: a["billingOrder"])]
        if before == wanted:
            print("lineup: already stored")
            return
        ids = [act["artistId"] for act in before]
        if ids != step["expect"]:
            raise Stop(f"the lineup changed since the proposal: it holds {ids}, the plan expects {step['expect']}")
        print(f"event {self.event_id}: lineup")
        for act in before:
            print(f"  - {act_line(act['artistId'], act)}")
        for row, act in zip(step["lineup"], wanted, strict=True):
            print(f"  + {act_line(act['artistId'] or row['artist'], act)}")
        url = f"{self.api}/events/{self.event_id}"
        if None in self.planned:
            print("dry run: an act is not created yet, so the importer did not check this lineup.")
            return
        preview = admin_write.send_patch(f"{url}?dryRun=true", {"artists": wanted})
        print(f"  pins it adds: {', '.join(admin_write.new_pins(self.event(), preview)) or 'none'}")
        if self.apply:
            admin_write.send_patch(url, {"artists": wanted})
            print("written.")

    def timetable(self, step: dict) -> None:
        stored = {act["artistId"]: act for act in self.event()["artists"]}
        on_bill = self.planned if self.planned is not None and not self.apply else set(stored)
        slots = []
        for row in step["timetable"]:
            act = self.id_of(row["artist"])
            if act not in on_bill:
                raise Stop(f"{row['artist']} is not on the lineup, so it can have no set time")
            slots.append({"artistId": act, "day": row.get("day", 0), "start": row["start"], "end": row["end"]})
        print(f"event {self.event_id}: timetable, {len(slots)} slots")
        for row, slot in zip(step["timetable"], slots, strict=True):
            night = f", night {slot['day']}" if slot["day"] else ""
            print(f"  + {row['artist']} {slot['start']} – {slot['end'] or 'open end'}{night}")
        timed = {slot["artistId"] for slot in slots}
        for act in stored.values():
            if act.get("setStart") and act["artistId"] not in timed:
                print(f"  - {act['artistId']} loses its set time")
        if self.apply:
            admin_api.http_request(f"{self.api}/events/{self.event_id}/timetable", "PUT", {"slots": slots})
            print("written.")

    def promoter(self, step: dict) -> None:
        wanted = step["promoter"]
        self.promoter_id = wanted if isinstance(wanted, int) else self.stored_promoter(wanted)
        if self.promoter_id is None:
            print(f"promoter {wanted['name']!r}: new, {wanted['kind']}")
            if not self.apply:
                print("dry run: would create the promoter and credit it on the event.")
                return
            self.promoter_id = admin_api.http_request(f"{self.api}/promoters", "POST", wanted)["id"]
            print(f"created {self.promoter_id}")
        credited = self.event()["promoterIds"]
        if self.promoter_id in credited:
            print(f"promoter {self.promoter_id} is already credited")
            return
        self.write_field("event", self.event_id, "promoterIds", [*credited, self.promoter_id], credited)

    def stored_promoter(self, wanted: dict) -> int | None:
        name = wanted["name"].casefold()
        url = f"{self.api}/promoters?name={urllib.parse.quote(wanted['name'])}"
        found = [p for p in admin_api.pages(admin_api.http_get, url) if p["name"].casefold() == name]
        if not found:
            return None
        row = found[0]
        account = wanted.get("instagramUrl")
        if account and row.get("instagramUrl") and row["instagramUrl"].rstrip("/") != account.rstrip("/"):
            raise Stop(f"promoter {row['id']} {row['name']!r} holds another account, {row['instagramUrl']}")
        print(f"promoter {row['name']!r} is stored: {row['id']}. Its own fields stay as they are.")
        return row["id"]

    def links(self, step: dict) -> None:
        for row in step["links"]:
            kind = "artist" if "artist" in row else "promoter"
            row_id = self.id_of(row[kind])
            if row_id is None:
                print(f"{row[kind]!r}: would set {row['field']} {row['value']} once created")
                continue
            self.write_field(kind, row_id, row["field"], row["value"], row.get("expect"))

    def differences(self, steps: list) -> list:
        """What the importer holds after the writes that the plan did not ask for, one line each."""
        event, found = self.event(), []
        acts = {act["artistId"]: act for act in event["artists"]}
        for step in steps:
            kind = kind_of(step)
            if kind == "fields":
                for field, value in step["fields"].items():
                    if not same(event.get(field), value):
                        found.append(f"{field} reads {event.get(field)!r}, planned {value!r}")
            elif kind == "lineup":
                planned = [(self.id_of(r["artist"]), r["role"], r.get("stage"), r.get("slot")) for r in step["lineup"]]
                rows = sorted(event["artists"], key=lambda a: a["billingOrder"])
                stored = [(a["artistId"], a["role"], a.get("stage"), a.get("slot")) for a in rows]
                if stored != planned:
                    found.append(f"the lineup reads {stored}, planned {planned}")
            elif kind == "timetable":
                for row in step["timetable"]:
                    act = acts.get(self.id_of(row["artist"])) or {}
                    times = (clock(act.get("setStart")), clock(act.get("setEnd")))
                    if times != (row["start"], row["end"]):
                        found.append(f"{row['artist']} plays {times}, planned {(row['start'], row['end'])}")
            elif kind == "promoter" and self.promoter_id not in event["promoterIds"]:
                found.append(f"promoter {self.promoter_id} is not credited")
            elif kind == "links":
                for row in step["links"]:
                    owner = "artist" if "artist" in row else "promoter"
                    stored = admin_api.http_request(f"{self.api}/{owner}s/{self.id_of(row[owner])}")
                    if stored.get(row["field"]) != row["value"]:
                        found.append(f"{owner} {stored['id']}: {row['field']} reads {stored.get(row['field'])!r}")
        return found


def act_line(who, act: dict) -> str:
    slot = f"slot {act['slot']}" if act["slot"] else ""
    return " ".join(str(part) for part in (who, act["role"], act["stage"], slot) if part)


def clock(instant: str | None) -> str | None:
    """`2026-09-26T21:00:00Z` as the Berlin clock time `23:00`."""
    if not instant:
        return None
    return datetime.datetime.fromisoformat(instant).astimezone(BERLIN).strftime("%H:%M")


def numbers(steps: list) -> str:
    return ", ".join(str(step["n"]) for step in steps) or "none"


def refusal(error: Exception) -> str:
    if isinstance(error, admin_write.Refused):
        return error.message
    if isinstance(error, urllib.error.HTTPError):
        return f"{error.code} from {error.url}: {error.read().decode(errors='replace')[:500]}"
    return str(error)


def perform(run: Run, steps: list) -> int:
    """Runs the steps and stops at the first refusal, on a dry run too."""
    for position, step in enumerate(steps):
        print(f"\n== {step['n']} {kind_of(step)}")
        try:
            getattr(run, kind_of(step))(step)
        except (Stop, admin_write.Refused, urllib.error.URLError, TimeoutError) as error:
            sys.stdout.flush()
            print(f"\nStopped in step {step['n']}: {refusal(error)}", file=sys.stderr)
            if run.apply:
                print(f"Written: {numbers(steps[:position])}. Step {step['n']} may be written in part, as shown above.")
                print(f"Not written: {numbers(steps[position + 1 :])}.")
            return 1
    if not run.apply:
        print("\nDry run: nothing written. Add --apply to write.")
        return 0
    differences = run.differences(steps)
    print(f"\nWritten: {numbers(steps)}. Read back: {'as planned' if not differences else 'different'}.")
    for line in differences:
        print(f"  {line}")
    return 1 if differences else 0


def parse_only(raw: str | None) -> set | None:
    if raw is None:
        return None
    try:
        return {int(part) for part in raw.split(",")}
    except ValueError:
        raise BadPlan(f"--only takes step numbers such as 1,3, got {raw!r}") from None


def main(argv=None) -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("plan", type=pathlib.Path, help="the JSON plan")
    parser.add_argument("--only", metavar="N,N", help="the step numbers the operator approved; all when left out")
    parser.add_argument("--apply", action="store_true", help="write; without it, a dry run")
    admin_api.add_env_argument(parser)
    args = parser.parse_args(argv)
    try:
        plan = json.loads(args.plan.read_text())
        steps = check_plan(plan, parse_only(args.only))
        run = Run(f"{admin_api.importer_for(args.env)}/api/admin", plan, args.env, args.apply)
        run.require_created(steps)
    except (BadPlan, OSError, json.JSONDecodeError) as error:
        print(f"Nothing sent: {error}", file=sys.stderr)
        return 2
    return perform(run, steps)


if __name__ == "__main__":
    sys.exit(main())
