"""Turns the frames from scripts/record-demo.mjs into docs/demo.gif, small enough for a README.

Usage: python3 scripts/make-gif.py /tmp/frames docs/demo.gif
Each frame gets a caption strip in the app's colours, is shrunk to 880px wide and shares one
256-colour palette, so the file stays a few MB at most.
"""
import json
import sys
from PIL import Image, ImageDraw, ImageFont

src, dest = sys.argv[1], sys.argv[2]
frames = json.load(open(f"{src}/frames.json"))
WIDTH, STRIP = 880, 46
INK, PAPER = (28, 26, 22), (239, 232, 219)

def font(size):
    for name in ("DejaVuSans-Bold.ttf", "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf"):
        try:
            return ImageFont.truetype(name, size)
        except OSError:
            pass
    return ImageFont.load_default()

f = font(17)
out, durations, caption = [], [], ""
for fr in frames:
    caption = fr.get("caption") or caption
    img = Image.open(f"{src}/{fr['file']}").convert("RGB")
    h = round(img.height * WIDTH / img.width)
    img = img.resize((WIDTH, h), Image.LANCZOS)
    canvas = Image.new("RGB", (WIDTH, h + STRIP), INK)
    canvas.paste(img, (0, 0))
    d = ImageDraw.Draw(canvas)
    d.text((18, h + 13), caption, font=f, fill=PAPER)
    out.append(canvas)
    durations.append(fr["ms"])

palette = out[len(out) // 2].quantize(colors=255, method=Image.Quantize.MEDIANCUT)
quant = [im.quantize(palette=palette, dither=Image.Dither.NONE) for im in out]
quant[0].save(dest, save_all=True, append_images=quant[1:], duration=durations, loop=0, optimize=True, disposal=1)
print(dest, len(quant), "frames", sum(durations) / 1000, "seconds")
