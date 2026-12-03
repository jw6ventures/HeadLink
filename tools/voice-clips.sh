#!/bin/sh
# Makes the voice assistant's test clips: every row of tools/voice-clips/phrases.tsv spoken
# by eSpeak NG (US English) inside localhost/openauto-emulator:smoke, offline, and written
# to [outdir] (default $OPENAUTO_CACHE/voice-clips) as <id>.pcm with a copy of phrases.tsv.
#
# A clip is raw signed 16-bit little-endian mono PCM at 16 000 Hz, the car microphone's
# format: 600 ms of low dither (about -66 dBFS, never digital zero) before the speech and
# 1 500 ms after it, so the end-of-speech detector calibrates and ends as it would in a car.
# eSpeak's 22 050 Hz output has its own leading and trailing silence trimmed, its peak set
# to -6 dBFS and is resampled to 16 kHz by a fixed windowed-sinc filter; the dither comes
# from a fixed generator seeded by the id, so the same rows always give the same bytes.
#
# Read by VoiceAudioTest (VOICE_CLIPS for tools/android-build.sh) and by the emulator lab's
# assistant script. Synthesized speech in a quiet room is not a driver in a car: the clips
# show the path works end to end, not how well it hears people.
#
# Needs the emulator image with espeak-ng (tools/emulator-image.sh).
set -eu
cd "$(dirname "$0")/.."
. tools/podman-env.sh
EMULATOR_IMAGE=localhost/openauto-emulator:smoke
out=${1:-$CACHE_ROOT/voice-clips}
podman image exists "$EMULATOR_IMAGE" \
    || { echo "voice-clips: $EMULATOR_IMAGE missing; build it with tools/emulator-image.sh" >&2; exit 1; }
mkdir -p "$out"
out=$(cd "$out" && pwd)
podman_run -i --network=none -v "$out:/out" "$EMULATOR_IMAGE" \
    python3 - tools/voice-clips/phrases.tsv /out "$EMULATOR_IMAGE" <<'EOF'
import math
import operator
import os
import re
import shutil
import struct
import subprocess
import sys
import tempfile
import wave
import zlib

table, out, image = sys.argv[1], sys.argv[2], sys.argv[3]
RATE = 16000
LEAD = RATE * 600 // 1000
TAIL = RATE * 1500 // 1000
PEAK = 16422  # -6 dBFS
DITHER = 28  # uniform over -28..-1 and 1..28: about -66 dBFS RMS, never zero

if shutil.which("espeak-ng") is None:
    sys.exit("voice-clips: %s has no espeak-ng; rebuild it with tools/emulator-image.sh" % image)

rows = []
with open(table, encoding="utf-8") as f:
    for number, line in enumerate(f, 1):
        line = line.rstrip("\n")
        if not line.strip() or line.startswith("#"):
            continue
        cols = line.split("\t")
        if len(cols) not in (3, 4) or not re.fullmatch(r"[a-z0-9-]+", cols[0]) or not cols[1].strip() or cols[1].startswith("-"):
            sys.exit("voice-clips: %s line %d is not id<TAB>text<TAB>expect[<TAB>known miss]" % (table, number))
        if any(cols[0] == row[0] for row in rows):
            sys.exit("voice-clips: %s line %d repeats the id %s" % (table, number, cols[0]))
        rows.append(cols[:3])

# 22 050 Hz * 320 / 441 = 16 000 Hz. One Blackman-windowed sinc kernel per output phase,
# 16 input samples either side, cut off at 7.6 kHz (under the output's 8 kHz Nyquist),
# each normalized to unit gain.
UP, DOWN, HALF = 320, 441, 16
CUTOFF = 7600.0 / 22050.0


def kernel(phase):
    frac = phase / UP
    taps = []
    for k in range(-HALF + 1, HALF + 1):
        t = k - frac
        s = 2 * CUTOFF if t == 0 else math.sin(2 * math.pi * CUTOFF * t) / (math.pi * t)
        w = 0.42 + 0.5 * math.cos(math.pi * t / HALF) + 0.08 * math.cos(2 * math.pi * t / HALF)
        taps.append(s * w)
    total = sum(taps)
    return [v / total for v in taps]


KERNELS = [kernel(p) for p in range(UP)]


def resample(x):
    padded = [0.0] * HALF + x + [0.0] * HALF
    y = []
    for n in range(len(x) * UP // DOWN):
        i = n * DOWN // UP
        y.append(sum(map(operator.mul, padded[i + 1:i + 2 * HALF + 1], KERNELS[n * DOWN % UP])))
    return y


def dither(seed):
    state = seed | 1
    while True:
        state ^= (state << 13) & 0xFFFFFFFF
        state ^= state >> 17
        state ^= (state << 5) & 0xFFFFFFFF
        v = state % (2 * DITHER)
        yield v - DITHER if v < DITHER else v - DITHER + 1


def clamp(v):
    return max(-32768, min(32767, v))


with tempfile.TemporaryDirectory() as work:
    for clip_id, text, _ in rows:
        wav = os.path.join(work, clip_id + ".wav")
        subprocess.run(["espeak-ng", "-v", "en-us", "-s", "160", "-w", wav, text], check=True)
        with wave.open(wav, "rb") as w:
            if w.getnchannels() != 1 or w.getsampwidth() != 2 or w.getframerate() != 22050:
                sys.exit("voice-clips: espeak-ng wrote %d channels, %d bytes, %d Hz; expected mono 16-bit 22050 Hz"
                         % (w.getnchannels(), w.getsampwidth(), w.getframerate()))
            raw = w.readframes(w.getnframes())
        x = struct.unpack("<%dh" % (len(raw) // 2), raw)
        peak = max(abs(v) for v in x)
        if peak == 0:
            sys.exit("voice-clips: espeak-ng said nothing for %s" % clip_id)
        loud = [i for i, v in enumerate(x) if abs(v) > peak / 1000]
        gain = PEAK / peak
        speech = resample([v * gain for v in x[loud[0]:loud[-1] + 1]])
        noise = dither(zlib.crc32(clip_id.encode("utf-8")))
        clip = [next(noise) for _ in range(LEAD)]
        clip += [clamp(int(round(v)) + next(noise)) for v in speech]
        clip += [next(noise) for _ in range(TAIL)]
        part = os.path.join(out, clip_id + ".pcm.part")
        with open(part, "wb") as f:
            f.write(struct.pack("<%dh" % len(clip), *clip))
        os.replace(part, os.path.join(out, clip_id + ".pcm"))
        print("voice-clips: %s %d ms" % (clip_id, len(clip) * 1000 // RATE))
shutil.copyfile(table, os.path.join(out, "phrases.tsv"))
print("voice-clips: %d clips" % len(rows))
EOF
echo "voice-clips: written to $out"
