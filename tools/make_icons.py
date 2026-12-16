"""Genera el ícono (96x96) y el banner de Android TV (320x180) de la app."""
import sys
from PIL import Image, ImageDraw, ImageFont

out = sys.argv[1]
BG = (18, 24, 38)
ACCENT = (64, 156, 255)
WHITE = (240, 244, 250)


def font(size):
    for p in ("/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf",):
        try:
            return ImageFont.truetype(p, size)
        except OSError:
            pass
    return ImageFont.load_default()


def tv(draw, x, y, w, h, line):
    """Dibuja un televisor simple con antena."""
    draw.rounded_rectangle((x, y, x + w, y + h), radius=h // 8, outline=ACCENT, width=line)
    inner = line * 2
    draw.rounded_rectangle((x + inner, y + inner, x + w - inner, y + h - inner),
                           radius=h // 12, fill=(30, 44, 70))
    cx = x + w // 2
    draw.line((cx, y, cx - w // 6, y - h // 5), fill=ACCENT, width=line)
    draw.line((cx, y, cx + w // 6, y - h // 5), fill=ACCENT, width=line)
    # triángulo de "play"
    px, py = x + w // 2, y + h // 2
    s = h // 4
    draw.polygon([(px - s // 2, py - s), (px - s // 2, py + s), (px + s, py)], fill=WHITE)


# Ícono
icon = Image.new("RGB", (96, 96), BG)
d = ImageDraw.Draw(icon)
tv(d, 14, 26, 68, 50, 4)
icon.save(f"{out}/icon.png")

# Banner (Android TV)
banner = Image.new("RGB", (320, 180), BG)
d = ImageDraw.Draw(banner)
tv(d, 28, 52, 96, 72, 5)
d.text((142, 70), "TV", font=font(44), fill=WHITE)
d.text((142, 116), "Canales", font=font(30), fill=ACCENT)
banner.save(f"{out}/banner.png")

# Íconos chicos (blanco sobre transparente): botones de la ventana flotante y notificación
def glyph(name, draw_fn, size=48):
    im = Image.new("RGBA", (size, size), (0, 0, 0, 0))
    draw_fn(ImageDraw.Draw(im), size)
    im.save(f"{out}/{name}.png")


def prev_icon(dr, s):
    dr.rectangle((s * 0.20, s * 0.22, s * 0.28, s * 0.78), fill=(255, 255, 255, 255))
    dr.polygon([(s * 0.78, s * 0.22), (s * 0.78, s * 0.78), (s * 0.34, s * 0.50)], fill=(255, 255, 255, 255))


def next_icon(dr, s):
    dr.rectangle((s * 0.72, s * 0.22, s * 0.80, s * 0.78), fill=(255, 255, 255, 255))
    dr.polygon([(s * 0.22, s * 0.22), (s * 0.22, s * 0.78), (s * 0.66, s * 0.50)], fill=(255, 255, 255, 255))


def stat_icon(dr, s):
    w = (255, 255, 255, 255)
    dr.rounded_rectangle((s * 0.10, s * 0.22, s * 0.90, s * 0.78), radius=s * 0.06, outline=w, width=max(2, int(s * 0.07)))
    dr.arc((s * 0.14, s * 0.46, s * 0.62, s * 0.94), 180, 270, fill=w, width=max(2, int(s * 0.07)))
    dr.arc((s * 0.14, s * 0.30, s * 0.78, s * 0.94), 180, 270, fill=w, width=max(2, int(s * 0.07)))


glyph("ic_prev", prev_icon)
glyph("ic_next", next_icon)
glyph("ic_stat_cast", stat_icon)
print("ok")
