"""Turns the raw recording from scripts/record-tour.mjs into the tour files in frontend/src/assets/tour (the build gives each a content hash in its name).

Usage: python3 scripts/make-tour.py /tmp/tour frontend/src/assets/tour
Needs ffmpeg with libx264 and libvpx-vp9. Writes a WebM (VP9) and an MP4 (H.264) with no sound track,
a WebVTT captions file that repeats the on-screen captions, and a poster image.
"""
import json
import subprocess
import sys

src, dest = sys.argv[1], sys.argv[2]
raw = f"{src}/raw.webm"
caps = json.load(open(f"{src}/captions.json"))
duration = float(subprocess.check_output(["ffprobe", "-v", "error", "-show_entries", "format=duration", "-of", "csv=p=0", raw]))
# The recording starts a moment before the script's clock does; line the captions up with the picture.
offset = max(0.0, duration - caps[-1]["at"])
# Played a little faster than it was recorded, so the tour stays under 90 seconds.
SPEED = 1.1

def ff(*args):
    subprocess.run(["ffmpeg", "-v", "error", "-y", "-i", raw, *args], check=True)

ff("-an", "-vf", f"setpts=PTS/{SPEED}", "-r", "25", "-c:v", "libx264", "-preset", "slow", "-crf", "30", "-pix_fmt", "yuv420p", "-movflags", "+faststart",
   f"{dest}/splitmint-tour.mp4")
ff("-an", "-vf", f"setpts=PTS/{SPEED}", "-r", "25", "-c:v", "libvpx-vp9", "-crf", "42", "-b:v", "0", "-row-mt", "1", "-deadline", "good", "-cpu-used", "2",
   f"{dest}/splitmint-tour.webm")

def stamp(t):
    h, rem = divmod(max(t, 0.0), 3600)
    m, s = divmod(rem, 60)
    return f"{int(h):02d}:{int(m):02d}:{s:06.3f}"

lines = ["WEBVTT", ""]
for a, b in zip(caps, caps[1:]):
    if a["text"]:
        lines += [f"{stamp((a['at'] + offset) / SPEED)} --> {stamp((b['at'] + offset) / SPEED)}", a["text"], ""]
open(f"{dest}/splitmint-tour.vtt", "w").write("\n".join(lines))

# The poster: the UPI step, a few seconds in, when the QR code is on screen.
upi = next(c["at"] for c in caps if c["text"].startswith("Step 5"))
subprocess.run(["ffmpeg", "-v", "error", "-y", "-ss", f"{upi + offset + 4.5:.2f}", "-i", raw, "-frames:v", "1", "-q:v", "4",
                f"{dest}/poster.jpg"], check=True)
print(f"{duration / SPEED:.1f} s, captions shifted by {offset:.2f} s")
