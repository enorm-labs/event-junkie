#!/usr/bin/env python3
"""Asserts where post-reel-sound.py puts the sounds, how the music dips, and where in the track it starts.

Usage:
    python3 scripts/test_post_reel_sound.py

A plain script, not pytest: it counts its checks and exits non-zero on the first failed run.
validate-python.yml runs it. Runs no ffmpeg and reads no file: the music's gain is the expression ffmpeg would get,
evaluated here.
"""

import argparse
import importlib.util
import pathlib
import sys

HERE = pathlib.Path(__file__).resolve().parent


def load():
    # The hyphen in the file name rules out a plain import.
    spec = importlib.util.spec_from_file_location("post_reel_sound", HERE / "post-reel-sound.py")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module


def gain(expression, t):
    """The expression ffmpeg's volume filter gets, at the music's time t."""
    clip = lambda x, low, high: min(max(x, low), high)  # noqa: E731
    return eval(expression, {"__builtins__": {}}, {"clip": clip, "min": min, "pow": pow, "t": t})


def refused(m, text):
    try:
        m.parse_mix(text)
    except argparse.ArgumentTypeError:
        return True
    return False


def main():
    argparse.ArgumentParser(description=__doc__.splitlines()[0]).parse_args()
    m = load()
    cues = [
        {"type": "slam", "at": 2.4},
        {"type": "tap", "at": 6.5},
        {"type": "glow", "at": 14.7, "beat": 0.4286},
        {"type": "tap", "at": 22.4},
        {"type": "push", "at": 30.0},
        {"type": "stamp", "at": 33.5},
    ]
    clip = [(34.2, 38.0, m.CLIP_LEVEL)]
    one = m.dips(cues, clip)
    apart = m.dips(cues, [(36.0, 38.0, m.CLIP_LEVEL)])
    curve = m.envelope(one, 5.0)
    at = lambda reel: gain(curve, reel - 5.0)  # noqa: E731
    falling = [at(33.5 - 0.4 + i * 0.05) for i in range(9)]
    built = m.graph(cues, 39.0, (1, 5.0, curve, 35.5), [(2, 34.2)])
    stamps = m.graph([cues[-1]] * 2, 39.0)

    # A strength list with a kick every 0.4 s, the first at 0.15 s, and weaker hats between.
    strength = [0] * 4000
    for k in range(50):
        strength[round((0.15 + k * 0.4) / 0.005)] = 100
        strength[round((0.35 + k * 0.4) / 0.005)] = 30
    phase = m.kick_phase(strength, 0.4)
    start = m.track_start(219.4, 5.2, 0.12, 14.73, 60 / 140)
    first_kick = 5.2 + (219.4 + 0.12 - start)

    checks = [
        ("a clip is FILE@SECONDS", m.parse_mix("voice.wav@32.6") == (pathlib.Path("voice.wav"), 32.6)),
        ("a file name may hold an @", m.parse_mix("a@b.wav@1") == (pathlib.Path("a@b.wav"), 1.0)),
        ("a clip without seconds is refused", refused(m, "voice.wav@soon") and refused(m, "@3")),
        ("the stamp and a clip right after it are one dip", one == [(33.5, 38.0, m.CLIP_LEVEL)]),
        ("a dip far from the stamp stays apart", len(apart) == 2),
        ("no dip leaves the music at full gain", m.envelope([], 0) == "1"),
        ("the music is at full gain away from a dip", at(20.0) == 1 and at(32.0) == 1),
        ("the music is down to the dip's level inside it", abs(at(35.0) - m.CLIP_LEVEL) < 1e-9),
        ("the music eases down over RAMP seconds", abs(at(33.5 - m.RAMP / 2) - (1 + m.CLIP_LEVEL) / 2) < 1e-9),
        ("easing down never goes up", all(a >= b for a, b in zip(falling, falling[1:], strict=False))),
        ("the kick is found, not the hat", abs(phase - 0.15) < 0.006),
        ("the track starts at most one beat before the drop", 219.4 - 60 / 140 < start <= 219.4),
        ("the kicks land on the glow", abs(((first_kick - 14.73 + 0.2) % (60 / 140)) - 0.2) < 1e-9),
        ("a sound for each tap, the push and the stamp", built.count("aevalsrc") == 5),
        ("the slam and the glow make no sound", "2400" not in built and "14700" not in built),
        ("the tap follows its dot", "adelay=6550:all=1" in built),
        ("two stamps keep their labels apart", "[s0t]" in stamps and "[s1t]" in stamps),
        ("the clip is delayed to its place", "adelay=34200:all=1[c0]" in built),
        ("the music fades out to end at its end", "afade=t=out:st=28.900:d=1.6" in built),
        ("everything is mixed over the silent bed", "[bed][s0][s1][s2][s3][m][c0]amix=inputs=7" in built),
    ]
    failed = [name for name, ok in checks if not ok]
    for name in failed:
        print(f"FAIL: {name}", file=sys.stderr)
    print(f"{len(checks) - len(failed)} of {len(checks)} checks passed")
    return 1 if failed else 0


if __name__ == "__main__":
    raise SystemExit(main())
