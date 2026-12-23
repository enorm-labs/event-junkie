#!/usr/bin/env python3
"""Puts the sound under a reel that post-reel.mjs recorded (#7239): the taps, the push, the stamp, music and clips.

    python3 scripts/post-reel-sound.py build/reel/ad-2026-12-23.mp4
    python3 scripts/post-reel-sound.py build/reel/ad-2026-12-23.mp4 --music track.mp3 --drop 219.4 --music-end 35
    python3 scripts/post-reel-sound.py build/reel/ad-2026-12-23.mp4 --music track.mp3 --mix voice.wav@32.6

Writes <reel>-sound.mp4 beside the reel. The picture is copied, not encoded again. The times come from <reel>.cues.json,
which post-reel.mjs writes beside the reel.

ffmpeg makes the tap, the push chime and the stamp here, from sine waves and noise, so they need no licence. The music
and a clip are the operator's: whoever posts the reel needs the right to use them, and a credit in the caption is no
licence.

The music starts at --music-at (default: where the second shot starts), from --drop seconds into the track. It eases
down before the stamp and under each --mix clip, and fades out to end at --music-end (default: 1 s before the reel
ends). When the reel was recorded with --bpm, the start in the track moves back by less than one beat, so that the
kicks land on the club's glow. Give the track's own tempo to post-reel.mjs, or the two drift apart.
"""

import argparse
import array
import json
import pathlib
import subprocess
import sys

RATE = 48000
MUSIC_GAIN_DB = -14
RAMP = 0.4  # seconds the music takes to ease down or up
MERGE = 1.0  # two dips closer than this become one, so the music does not bob up between them
STAMP_LEVEL = 0.45
CLIP_LEVEL = 0.4
FADE_OUT = 1.6

# Each cue's sound: an ffmpeg graph from aevalsrc, its delay after the cue, and its gain. The levels were set by ear on
# the 72-hours ad: the taps tick under the music, the chime is above it, the stamp is the loudest thing in the reel.
TAP = "aevalsrc='0.6*sin(2*PI*1700*t)*exp(-t*280)+0.35*(random(0)*2-1)*exp(-t*700)':s=48000:d=0.08,highpass=f=600"
CHIME = (
    "aevalsrc='0.45*sin(2*PI*1046.5*t)*exp(-t*9)+0.08*sin(2*PI*2093*t)*exp(-t*14)"
    "+gte(t,0.13)*(0.45*sin(2*PI*1568*(t-0.13))*exp(-(t-0.13)*6)+0.06*sin(2*PI*3136*(t-0.13))*exp(-(t-0.13)*12))'"
    ":s=48000:d=1.0,afade=t=in:d=0.004,afade=t=out:st=0.8:d=0.2"
)
# The stamp is a falling low thud and a short slap of band-passed noise; {p} keeps each stamp's labels apart.
STAMP = (
    "aevalsrc='0.9*sin(2*PI*t*(55+70*exp(-t*25)))*exp(-t*16)':s=48000:d=0.6[{p}t];"
    "aevalsrc='(random(0)*2-1)*exp(-t*80)':s=48000:d=0.6,highpass=f=900,lowpass=f=4500,volume=0.6[{p}n];"
    "[{p}t][{p}n]amix=inputs=2:normalize=0,aecho=0.7:0.4:35:0.2,afade=t=out:st=0.4:d=0.2"
)
SOUNDS = {"tap": (TAP, 0.05, -4), "push": (CHIME, 0.05, 0), "stamp": (STAMP, 0.0, 10)}


def parse_mix(text):
    """FILE@SECONDS, split at the last @, so a file name may hold one."""
    name, _, at = text.rpartition("@")
    if not name:
        raise argparse.ArgumentTypeError(f"{text}: give FILE@SECONDS")
    try:
        return pathlib.Path(name), float(at)
    except ValueError:
        raise argparse.ArgumentTypeError(f"{text}: {at} is no number of seconds") from None


def dips(cues, clips):
    """Where the music goes down, as (start, end, level) in reel seconds: from the stamp, and under each clip.

    Two dips closer than MERGE become one at the lower level.
    """
    found = sorted([(c["at"], c["at"] + 0.3, STAMP_LEVEL) for c in cues if c["type"] == "stamp"] + clips)
    merged = []
    for start, end, level in found:
        if merged and start - merged[-1][1] < MERGE:
            last = merged.pop()
            start, end, level = last[0], max(last[1], end), min(last[2], level)
        merged.append((start, end, level))
    return merged


def envelope(dipped, offset):
    """The music's gain over its own time t as an ffmpeg expression: 1, with a smooth dip for each of [dipped].

    [offset] is where the music starts in the reel. The expression uses only clip, min, pow and arithmetic, so the test
    evaluates the same text in Python.
    """
    parts = []
    for start, end, level in dipped:
        a, b = start - offset, end - offset
        x = f"min(clip((t-{a - RAMP:.3f})/{RAMP},0,1),clip(({b + RAMP:.3f}-t)/{RAMP},0,1))"
        parts.append(f"(1-{1 - level:.3f}*(3*pow({x},2)-2*pow({x},3)))")
    return "*".join(parts) or "1"


def onsets(track, start, seconds=20):
    """The kick's onset strength every 5 ms from [start] in [track]: the rise of the energy under 120 Hz."""
    raw = subprocess.run(
        ["ffmpeg", "-v", "error", "-ss", f"{start}", "-t", f"{seconds}", "-i", str(track)]
        + ["-af", "lowpass=f=120,lowpass=f=120", "-ac", "1", "-ar", "8000", "-f", "s16le", "-"],
        capture_output=True,
        check=True,
    ).stdout
    samples = array.array("h", raw[: len(raw) // 2 * 2])
    hop = 40
    energy = [sum(abs(v) for v in samples[i : i + hop]) for i in range(0, len(samples) - hop, hop)]
    return [0] + [max(0, energy[i] - energy[i - 1]) for i in range(1, len(energy))]


def kick_phase(strength, beat, step=0.005):
    """The time of the first kick, in [0, beat), where onsets one [beat] apart are strongest together."""
    period = beat / step
    best = (-1.0, 0.0)
    for start in range(int(period)):
        hits = [strength[round(start + k * period)] for k in range(int((len(strength) - 1 - start) / period) + 1)]
        best = max(best, (sum(hits) / len(hits), start * step))
    return best[1]


def track_start(drop, music_at, phase, glow, beat):
    """Where in the track to start, so that its kicks land on the glow: at most one beat before [drop]."""
    return drop - ((glow - music_at - phase) % beat)


def duration(path):
    said = subprocess.run(
        ["ffprobe", "-v", "error", "-show_entries", "format=duration", "-of", "csv=p=0", str(path)],
        capture_output=True,
        text=True,
        check=True,
    )
    return float(said.stdout)


def graph(cues, length, music=None, clips=()):
    """The filter graph: a silent bed of [length] seconds, a sound for each cue, the music and the clips, mixed.

    [music] is (input, offset, envelope, end) and [clips] is (input, at); an input is the ffmpeg input number.
    """
    lines = [f"anullsrc=r={RATE}:cl=stereo,atrim=0:{length}[bed]"]
    names = ["[bed]"]
    for i, cue in enumerate(c for c in cues if c["type"] in SOUNDS):
        source, after, gain = SOUNDS[cue["type"]]
        delay = round((cue["at"] + after) * 1000)
        lines.append(
            f"{source.format(p=f's{i}')},volume={gain}dB,aformat=channel_layouts=stereo,adelay={delay}:all=1[s{i}]"
        )
        names.append(f"[s{i}]")
    if music:
        number, offset, gain, end = music
        lines.append(
            f"[{number}:a]aresample={RATE},aformat=channel_layouts=stereo,volume={MUSIC_GAIN_DB}dB,afade=t=in:d=0.05,"
            f"volume='{gain}':eval=frame,afade=t=out:st={end - offset - FADE_OUT:.3f}:d={FADE_OUT},"
            f"adelay={round(offset * 1000)}:all=1[m]"
        )
        names.append("[m]")
    for i, (number, at) in enumerate(clips):
        lines.append(
            f"[{number}:a]aresample={RATE},aformat=channel_layouts=stereo,adelay={round(at * 1000)}:all=1[c{i}]"
        )
        names.append(f"[c{i}]")
    lines.append(f"{''.join(names)}amix=inputs={len(names)}:normalize=0:duration=first,alimiter=limit=0.95[a]")
    return ";\n".join(lines)


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("reel", type=pathlib.Path, help="the MP4 post-reel.mjs wrote, its cues.json beside it")
    parser.add_argument("--music", type=pathlib.Path, help="a track to put under the reel")
    parser.add_argument("--drop", type=float, default=0.0, help="seconds into the track where the music starts")
    parser.add_argument("--music-at", type=float, help="where in the reel the music starts (default: the second shot)")
    parser.add_argument("--music-end", type=float, help="where it has faded out (default: 1 s before the end)")
    parser.add_argument("--mix", type=parse_mix, action="append", default=[], metavar="FILE@SECONDS", help="a clip")
    parser.add_argument("--out", type=pathlib.Path, help="the file to write (default: <reel>-sound.mp4)")
    args = parser.parse_args()

    cues_file = args.reel.with_suffix(".cues.json")
    if not cues_file.exists():
        print(f"No {cues_file}: record the reel with post-reel.mjs", file=sys.stderr)
        return 1
    sheet = json.loads(cues_file.read_text(encoding="utf-8"))
    length, cues = sheet["duration"], sheet["cues"]
    clips = [(path, at, duration(path)) for path, at in args.mix]
    inputs = ["-i", str(args.reel)]
    music = None
    if args.music:
        music_at = sheet["shots"][0] if args.music_at is None else args.music_at
        end = length - 1 if args.music_end is None else args.music_end
        start = args.drop
        glow = next((c for c in cues if c["type"] == "glow"), None)
        if glow and sheet.get("bpm"):
            beat = 60 / sheet["bpm"]
            start = track_start(args.drop, music_at, kick_phase(onsets(args.music, args.drop), beat), glow["at"], beat)
            print(f"The track starts at {start:.3f} s, so its kicks land on the glow", file=sys.stderr)
        dipped = dips(cues, [(at, at + seconds, CLIP_LEVEL) for _, at, seconds in clips])
        inputs += ["-ss", f"{max(0.0, start):.3f}", "-t", f"{end - music_at + 0.1:.3f}", "-i", str(args.music)]
        music = (1, music_at, envelope(dipped, music_at), end)
    first_clip = 2 if music else 1
    for path, _, _ in clips:
        inputs += ["-i", str(path)]
    numbered = [(first_clip + i, at) for i, (_, at, _) in enumerate(clips)]
    out = args.out or args.reel.with_name(f"{args.reel.stem}-sound.mp4")
    done = subprocess.run(
        ["ffmpeg", "-v", "error", "-y"]
        + inputs
        + ["-filter_complex", graph(cues, length, music, numbered), "-map", "0:v", "-map", "[a]"]
        + ["-c:v", "copy", "-c:a", "aac", "-b:a", "192k", "-t", f"{length}", "-movflags", "+faststart", str(out)]
    )
    if done.returncode:
        return done.returncode
    print(out)
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
