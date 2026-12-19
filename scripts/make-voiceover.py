"""Adds the spoken guide to the tour video, with Kokoro (an open-weight, Apache-licensed voice model that runs offline).

Usage, in a Python environment with `pip install kokoro-onnx soundfile` and the model files
kokoro-v1.0.onnx and voices-v1.0.bin from the kokoro-onnx project's "model-files-v1.0" release:
  python scripts/make-voiceover.py /path/to/model-dir frontend/src/assets/tour [voice]
Each line in scripts/tour-narration.json starts at its "at" second, or just after the line before it ends.
The video's last frame is held if the voice runs past the end. It rewrites splitmint-tour.mp4/.webm with
sound, and splitmint-tour.vtt with captions that follow the voice. To use a recorded voice instead,
pass a WAV file as the voice and it's used as it is.
"""
import json
import os
import subprocess
import sys
import numpy as np
import soundfile as sf

models, tour = sys.argv[1], sys.argv[2]
voice = sys.argv[3] if len(sys.argv) > 3 else "af_heart"
here = os.path.dirname(os.path.abspath(__file__))
lines = json.load(open(os.path.join(here, "tour-narration.json")))
RATE, GAP = 24000, 0.3

def duration(path):
    return float(subprocess.check_output(["ffprobe", "-v", "error", "-show_entries", "format=duration", "-of", "csv=p=0", path]))

# Start from the silent videos that scripts/make-tour.py wrote, so the picture isn't encoded twice.
silent = {}
for ext in ("mp4", "webm"):
    silent[ext] = f"{tour}/splitmint-tour-silent.{ext}"
    if not os.path.exists(silent[ext]):
        os.rename(f"{tour}/splitmint-tour.{ext}", silent[ext])
video_len = duration(silent["mp4"])

if voice.endswith(".wav"):
    track, RATE = sf.read(voice, dtype="float32")
    timed = [(l["at"], l["at"] + 4, l["show"]) for l in lines]  # rough; edit the .vtt to match your recording
else:
    from kokoro_onnx import Kokoro
    k = Kokoro(f"{models}/kokoro-v1.0.onnx", f"{models}/voices-v1.0.bin")
    clips, timed, t = [], [], 0.0
    for l in lines:
        audio, sr = k.create(l["say"], voice=voice, speed=1.05, lang="en-us")
        assert sr == RATE
        start = max(l["at"], t + GAP)
        clips.append((start, audio))
        t = start + len(audio) / RATE
        timed.append((start, t, l["show"]))
    total = max(video_len, t + 0.6)
    track = np.zeros(int(total * RATE), dtype=np.float32)
    for start, audio in clips:
        i = int(start * RATE)
        track[i:i + len(audio)] += audio
    peak = float(np.max(np.abs(track))) or 1.0
    track = track / peak * 0.89  # about -1 dB, no clipping
sf.write("/tmp/tour-voice.wav", track, RATE)
total = len(track) / RATE
hold = max(0.0, total - video_len)

def mux(ext, vcodec, acodec):
    # The picture is copied as it is, unless the voice runs past the end and the last frame has to be held.
    video = ["-vf", f"tpad=stop_mode=clone:stop_duration={hold:.2f}", *vcodec] if hold > 0.05 else ["-c:v", "copy"]
    subprocess.run(["ffmpeg", "-v", "error", "-y", "-i", silent[ext], "-i", "/tmp/tour-voice.wav", *video, *acodec, "-ac", "1",
                    "-map", "0:v", "-map", "1:a", "-t", f"{max(total, video_len):.2f}",
                    *(["-movflags", "+faststart"] if ext == "mp4" else []), f"{tour}/splitmint-tour.{ext}"], check=True)
    os.remove(silent[ext])

mux("mp4", ["-c:v", "libx264", "-preset", "slow", "-crf", "30", "-pix_fmt", "yuv420p"], ["-c:a", "aac", "-b:a", "48k"])
mux("webm", ["-c:v", "libvpx-vp9", "-crf", "42", "-b:v", "0", "-row-mt", "1", "-deadline", "good", "-cpu-used", "2"],
    ["-c:a", "libopus", "-b:a", "32k"])

# Captions that follow the voice, cut into lines short enough to read.
def stamp(x):
    m, s = divmod(x, 60)
    return f"00:{int(m):02d}:{s:06.3f}"

out = ["WEBVTT", ""]
for start, end, text in timed:
    words, chunks, cur = text.split(), [], []
    for w in words:
        if cur and len(" ".join(cur + [w])) > 70:
            chunks.append(" ".join(cur)); cur = []
        cur.append(w)
    chunks.append(" ".join(cur))
    total_chars = sum(len(c) for c in chunks)
    a = start
    for c in chunks:
        b = a + (end - start) * len(c) / total_chars
        out += [f"{stamp(a)} --> {stamp(b)}", c, ""]
        a = b
open(f"{tour}/splitmint-tour.vtt", "w").write("\n".join(out))
for s, e, text in timed:
    print(f"{s:6.2f}-{e:6.2f}  {text[:60]}")
print(f"voice {voice}, {total:.1f} s, held the last frame {hold:.1f} s")
