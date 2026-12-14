"""Builds the Play Store images from screens rendered by StoreScreenshotsTest.

usage: python3 store/compose.py <screenshots-dir>
  where <screenshots-dir> is android/app/build/screenshots after
  ./gradlew :app:testDebugUnitTest --tests app.ascend.StoreScreenshotsTest -Pascend.screenshots

Writes, next to this file:
  phone/      1080 x 1920 (9:16)
  tablet-10/  2560 x 1440 (16:9)
  tablet-7/   1920 x 1080 (16:9)
  icon-512.png, feature-graphic.png (1024 x 500, no alpha)

Style follows the app: dark first, one purple accent, a 4 pt grid, Inter.
"""
import os
import sys

from PIL import Image, ImageDraw, ImageFilter, ImageFont

OUT = os.path.dirname(os.path.abspath(__file__))
FONTS = "/usr/share/fonts/opentype/inter"
PURPLE = (139, 124, 255)
MINT = (120, 230, 176)
AMBER = (243, 188, 101)
LIGHT = {"bg": (245, 245, 247), "title": (17, 17, 17), "sub": (110, 110, 115), "edge": (229, 229, 234)}
DARK = {"bg": (13, 17, 23), "title": (244, 246, 250), "sub": (166, 176, 192), "edge": (40, 50, 65)}

SHOTS = [
    # (render name, title, accent word in title, subtitle, dark)
    ("1-today", "Your day, planned.", "planned.", "Tasks, routines and habits in one view.", True),
    ("2-habits", "Streaks you can see.", "see.", "Every day of the week at a glance.", True),
    ("3-focus", "Protect your focus.", "focus.", "Pause the apps you choose until the session ends.", True),
    ("4-reports", "See what works.", "works.", "Each week compared with the one before.", True),
    ("5-goals", "Goals, step by step.", "step by step.", "Milestones and progress, updated in a tap.", True),
    ("6-leaderboard", "Friendly competition.", "competition.", "Leave the leaderboard any time in Settings.", True),
]


def font(name, size):
    return ImageFont.truetype(os.path.join(FONTS, name), size)


def rounded(img, radius):
    mask = Image.new("L", img.size, 0)
    ImageDraw.Draw(mask).rounded_rectangle((0, 0, img.width - 1, img.height - 1), radius, fill=255)
    out = img.copy()
    out.putalpha(mask)
    return out


def title_line(draw, xy, text, accent, f, colour, anchor="la"):
    """Draws a title with its accent words in purple."""
    head = text[: len(text) - len(accent)] if text.endswith(accent) else text
    tail = accent if text.endswith(accent) else ""
    x, y = xy
    if anchor == "ma":
        width = draw.textlength(head + tail, font=f)
        x -= width / 2
    draw.text((x, y), head, font=f, fill=colour)
    draw.text((x + draw.textlength(head, font=f), y), tail, font=f, fill=PURPLE)


def device(screen, width, radius, palette):
    """The screen with rounded corners, a hairline edge and a soft shadow."""
    scale = width / screen.width
    shot = screen.convert("RGB").resize((width, round(screen.height * scale)), Image.LANCZOS)
    border = 4
    framed = Image.new("RGB", (shot.width + 2 * border, shot.height + 2 * border), palette["edge"])
    framed.paste(shot, (border, border))
    framed = rounded(framed, radius)
    shadow = Image.new("RGBA", (framed.width + 160, framed.height + 160), (0, 0, 0, 0))
    alpha = 60 if palette is LIGHT else 0
    ImageDraw.Draw(shadow).rounded_rectangle((80, 96, 80 + framed.width, 96 + framed.height), radius, fill=(0, 0, 0, alpha))
    shadow = shadow.filter(ImageFilter.GaussianBlur(32))
    shadow.alpha_composite(framed, (80, 80))
    return shadow


def phone(src, name, title, accent, sub, dark):
    p = DARK if dark else LIGHT
    canvas = Image.new("RGB", (1080, 1920), p["bg"])
    d = ImageDraw.Draw(canvas)
    title_line(d, (540, 136), title, accent, font("InterDisplay-Bold.otf", 80), p["title"], anchor="ma")
    d.text((540, 248), sub, font=font("Inter-Regular.otf", 38), fill=p["sub"], anchor="ma")
    shot = device(Image.open(os.path.join(src, f"store-phone-{name}.png")), 840, 56, p)
    canvas.paste(shot, ((1080 - shot.width) // 2, 336), shot)
    return canvas


def tablet(src, name, title, accent, sub, dark):
    p = DARK if dark else LIGHT
    canvas = Image.new("RGB", (2560, 1440), p["bg"])
    d = ImageDraw.Draw(canvas)
    title_line(d, (1280, 96), title, accent, font("InterDisplay-Bold.otf", 96), p["title"], anchor="ma")
    d.text((1280, 224), sub, font=font("Inter-Regular.otf", 44), fill=p["sub"], anchor="ma")
    shot = device(Image.open(os.path.join(src, f"store-tablet-{name}.png")), 2080, 48, p)
    canvas.paste(shot, ((2560 - shot.width) // 2, 312), shot)
    return canvas


def feature_graphic(src):
    canvas = Image.new("RGB", (1024, 500), DARK["bg"])
    d = ImageDraw.Draw(canvas)
    icon = Image.open(os.path.join(src, "store-icon-512.png")).convert("RGBA").resize((168, 168), Image.LANCZOS)
    canvas.paste(rounded(icon, 40), (88, 104), rounded(icon, 40))
    d.text((296, 104), "Ascend", font=font("InterDisplay-Bold.otf", 104), fill=DARK["title"])
    d.text((300, 232), "Plan the day. Keep the streak.", font=font("Inter-Medium.otf", 36), fill=DARK["sub"])
    d.text((300, 276), "Protect your focus.", font=font("Inter-Medium.otf", 36), fill=PURPLE)
    # The seven-day streak, as the app draws it in dark mode: deepening mint, then amber for a full week.
    shades = [(28, 58, 48), (36, 84, 67), (47, 112, 88), (74, 157, 123), (95, 196, 150), MINT, AMBER]
    x, y, w, h, gap = 88, 368, 116, 36, 12
    for i, colour in enumerate(shades):
        d.rounded_rectangle((x + i * (w + gap), y, x + i * (w + gap) + w, y + h), 10, fill=colour)
    return canvas


def main(src):
    for folder in ("phone", "tablet-10", "tablet-7"):
        os.makedirs(os.path.join(OUT, folder), exist_ok=True)
    for name, title, accent, sub, dark in SHOTS:
        phone(src, name, title, accent, sub, dark).save(os.path.join(OUT, "phone", f"{name}.png"), optimize=True)
        if os.path.exists(os.path.join(src, f"store-tablet-{name}.png")):
            big = tablet(src, name, title, accent, sub, dark)
            big.save(os.path.join(OUT, "tablet-10", f"{name}.png"), optimize=True)
            big.resize((1920, 1080), Image.LANCZOS).save(os.path.join(OUT, "tablet-7", f"{name}.png"), optimize=True)
    Image.open(os.path.join(src, "store-icon-512.png")).convert("RGBA").save(os.path.join(OUT, "icon-512.png"), optimize=True)
    feature_graphic(src).save(os.path.join(OUT, "feature-graphic.png"), optimize=True)


if __name__ == "__main__":
    if len(sys.argv) != 2:
        sys.exit(__doc__)
    main(sys.argv[1])
