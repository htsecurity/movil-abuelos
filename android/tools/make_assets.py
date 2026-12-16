"""Build-time images for AbueloOS:
- Header & splash crops of the family photo
- Auto-trimmed high-definition Nano Banana 3D tactile illustrations (nb_tile_*, nb_avatar_*)
- Tactile app launcher icon
- Radio station logos (res_logos/radio_*.png -> logo_radio_*.png)
"""
import sys
from pathlib import Path

from PIL import Image, ImageChops, ImageDraw, ImageFilter, ImageFont, ImageOps

SCREEN_W, SCREEN_H = 1080, 2352
HEADER_ASPECT = 360 / 124
FACES_X = 0.42
HEADER_CENTER_Y = 0.40
ICON_PX = 192
TILE_PX = 512
ICON_BG = (15, 23, 42)
JPEG_QUALITY = 88

ASSET_NAMES = [
    "tile_phone",
    "tile_ask",
    "tile_photos",
    "tile_camera",
    "tile_radio",
    "tile_bank",
    "tile_sos",
    "avatar_hijos",
    "avatar_nietos",
    "avatar_casa",
    # No name may be a prefix of another: the glob below takes the last "<name>*" match.
    "tile_lupa",
    "tile_more",
    "tile_web_tv",
    "tile_web_news",
    "tile_web_music",
    "tile_web_chapel",
    "reminder_pills",
    "reminder_ayunas",
]


def crop_aspect(im, aspect, cx_frac, cy_frac):
    w0, h0 = im.size
    if w0 / h0 > aspect:
        w, h = int(h0 * aspect), h0
    else:
        w, h = w0, int(w0 / aspect)
    x0 = min(max(int(w0 * cx_frac) - w // 2, 0), w0 - w)
    y0 = min(max(int(h0 * cy_frac) - h // 2, 0), h0 - h)
    return im.crop((x0, y0, x0 + w, y0 + h))


def bold_font(size):
    for path in (
            "/System/Library/Fonts/Supplemental/Arial Bold.ttf",
            "/Library/Fonts/Arial Bold.ttf",
            "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf",
            "/usr/share/fonts/truetype/liberation/LiberationSans-Bold.ttf",
    ):
        if Path(path).exists():
            return ImageFont.truetype(path, size)
    return ImageFont.load_default()


def smart_square_trim(im: Image.Image, out_px: int, pad_ratio: float = 0.06) -> Image.Image:
    """Trims excess outer pure-white margins so the 3D illustration fills ~88% of the card cleanly."""
    rgb = im.convert("RGB")
    bg = Image.new("RGB", rgb.size, (255, 255, 255))
    diff = ImageChops.difference(rgb, bg).convert("L")
    # Threshold out faint JPEG white noise (< 10)
    mask = diff.point(lambda p: 255 if p > 10 else 0)
    bbox = mask.getbbox()
    if bbox:
        x0, y0, x1, y1 = bbox
        bw, bh = x1 - x0, y1 - y0
        side = max(bw, bh)
        pad = int(side * pad_ratio)
        cx, cy = (x0 + x1) // 2, (y0 + y1) // 2
        half = side // 2 + pad
        canvas_side = half * 2
        canvas = Image.new("RGB", (canvas_side, canvas_side), (255, 255, 255))
        paste_x = half - cx
        paste_y = half - cy
        canvas.paste(rgb, (paste_x, paste_y))
        return canvas.resize((out_px, out_px), Image.LANCZOS)
    return rgb.resize((out_px, out_px), Image.LANCZOS)


def render_fallback_3d(name: str, px: int) -> Image.Image:
    """Glossy tactile 3D vector fallback in case any single asset isn't on disk yet."""
    img = Image.new("RGBA", (px, px), (255, 255, 255, 255))
    shadow = Image.new("RGBA", (px, px), (0, 0, 0, 0))
    sd = ImageDraw.Draw(shadow)
    sd.ellipse((int(px * 0.16), int(px * 0.78), int(px * 0.84), int(px * 0.91)), fill=(15, 23, 42, 48))
    shadow = shadow.filter(ImageFilter.GaussianBlur(10))
    img = Image.alpha_composite(img, shadow)
    d = ImageDraw.Draw(img)

    if name == "tile_sos":
        # Glossy 3D scarlet physical emergency help button with white heart/cross
        d.ellipse((int(px * 0.14), int(px * 0.16), int(px * 0.86), int(px * 0.86)), fill=(153, 27, 27, 255))
        d.ellipse((int(px * 0.14), int(px * 0.11), int(px * 0.86), int(px * 0.81)), fill=(220, 38, 38, 255))
        d.ellipse((int(px * 0.20), int(px * 0.15), int(px * 0.80), int(px * 0.45)), fill=(248, 113, 113, 90))
        # Bold white medical cross in center
        cw, cl = int(px * 0.13), int(px * 0.42)
        cx, cy = px // 2, int(px * 0.46)
        d.rounded_rectangle((cx - cw // 2, cy - cl // 2, cx + cw // 2, cy + cl // 2), radius=10, fill=(255, 255, 255, 255))
        d.rounded_rectangle((cx - cl // 2, cy - cw // 2, cx + cl // 2, cy + cw // 2), radius=10, fill=(255, 255, 255, 255))
    elif name == "avatar_casa":
        # Warm amber circle with Spanish terracotta roof cottage
        d.ellipse((int(px * 0.08), int(px * 0.08), int(px * 0.92), int(px * 0.92)), fill=(254, 243, 199, 255))
        # White facade
        d.rounded_rectangle((int(px * 0.28), int(px * 0.46), int(px * 0.72), int(px * 0.78)), radius=12, fill=(255, 255, 255, 255))
        # Terracotta roof
        d.polygon([(int(px * 0.20), int(px * 0.49)), (px // 2, int(px * 0.23)), (int(px * 0.80), int(px * 0.49))], fill=(194, 65, 12, 255))
        # Wooden door & windows
        d.rounded_rectangle((int(px * 0.44), int(px * 0.58), int(px * 0.56), int(px * 0.78)), radius=8, fill=(146, 64, 14, 255))
        d.rectangle((int(px * 0.33), int(px * 0.54), int(px * 0.40), int(px * 0.62)), fill=(56, 189, 248, 255))
        d.rectangle((int(px * 0.60), int(px * 0.54), int(px * 0.67), int(px * 0.62)), fill=(56, 189, 248, 255))
    return img.convert("RGB")


# Station logos for RadioActivity: file stem in res_logos/ -> short label for the fallback.
RADIO_LOGOS = {"rne": "RNE", "cope": "COPE", "ser": "SER", "clasica": "CLÁSICA"}
LOGO_BOX = (420, 240)  # max size; the button shows it at about 112x64 dp


def trim_logo(im: Image.Image) -> Image.Image:
    """Cuts transparent or plain-white margins so every logo fills its box the same way."""
    im = im.convert("RGBA")
    alpha_box = im.getchannel("A").point(lambda a: 255 if a > 8 else 0).getbbox()
    if alpha_box and alpha_box != (0, 0, im.width, im.height):
        return im.crop(alpha_box)
    white = Image.new("RGB", im.size, (255, 255, 255))
    diff = ImageChops.difference(im.convert("RGB"), white).convert("L").point(lambda v: 255 if v > 12 else 0)
    box = diff.getbbox()
    return im.crop(box) if box else im


def render_logo_fallback(label: str) -> Image.Image:
    w, h = LOGO_BOX
    img = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    d = ImageDraw.Draw(img)
    d.rounded_rectangle((0, 0, w - 1, h - 1), radius=h // 5, fill=ICON_BG)
    size = int(h * 0.5)
    font = bold_font(size)
    while size > 20 and d.textlength(label, font=font) > w * 0.86:
        size -= 4
        font = bold_font(size)
    d.text((w / 2, h / 2), label, font=font, fill="white", anchor="mm")
    return img


def make_radio_logos(logo_dir: Path, drawable: Path):
    for stem, label in RADIO_LOGOS.items():
        src = logo_dir / f"radio_{stem}.png"
        if src.exists():
            logo = trim_logo(Image.open(src))
            logo.thumbnail(LOGO_BOX, Image.LANCZOS)
        else:
            logo = render_logo_fallback(label)
        logo.save(drawable / f"logo_radio_{stem}.png", optimize=True)


def main():
    photo, out = Path(sys.argv[1]), Path(sys.argv[2])
    project_dir = Path(__file__).resolve().parent.parent
    nano_dir = project_dir / "res_nano"
    missing = [name for name in ASSET_NAMES if not any(nano_dir.glob(f"{name}*.*"))]
    if missing:
        raise SystemExit("Missing required res_nano art: " + ", ".join(missing))

    im = ImageOps.exif_transpose(Image.open(photo)).convert("RGB")

    drawable = out / "drawable-nodpi"
    drawable.mkdir(parents=True, exist_ok=True)
    header = crop_aspect(im, HEADER_ASPECT, 0.5, HEADER_CENTER_Y)
    header.resize((720, round(720 / HEADER_ASPECT)), Image.LANCZOS).save(
        drawable / "header.jpg", quality=JPEG_QUALITY)
    splash = crop_aspect(im, 720 / 1600, FACES_X, 0.5)
    splash.resize((720, 1600), Image.LANCZOS).save(drawable / "splash.jpg", quality=JPEG_QUALITY)

    # Process Nano Banana assets from res_nano/
    for name in ASSET_NAMES:
        candidates = sorted(nano_dir.glob(f"{name}*.*"))
        with Image.open(candidates[-1]) as src_img:
            pad = 0.03 if name.startswith("avatar_") else 0.07
            processed = smart_square_trim(src_img, TILE_PX, pad_ratio=pad)
        # Reject empty cards and shadow-only images before signing.
        top = processed.convert("L").crop((0, 0, TILE_PX, TILE_PX * 2 // 3))
        if sum(top.histogram()[:210]) < top.width * top.height // 100:
            raise SystemExit(f"Empty illustration: {name}")
        processed.save(drawable / f"nb_{name}.jpg", "JPEG", quality=92)

    make_radio_logos(project_dir / "res_logos", drawable)

    mipmap = out / "mipmap-xxxhdpi"
    mipmap.mkdir(parents=True, exist_ok=True)
    phone_icon = drawable / "nb_tile_phone.jpg"
    if phone_icon.exists():
        ic = Image.open(phone_icon).resize((ICON_PX, ICON_PX), Image.LANCZOS)
        ic.save(mipmap / "ic_launcher.png")
    else:
        icon = Image.new("RGBA", (ICON_PX, ICON_PX), (0, 0, 0, 0))
        d = ImageDraw.Draw(icon)
        d.rounded_rectangle((0, 0, ICON_PX - 1, ICON_PX - 1), radius=ICON_PX // 4, fill=ICON_BG)
        d.text((ICON_PX / 2, ICON_PX / 2), "A", font=bold_font(int(ICON_PX * 0.62)), fill="white", anchor="mm")
        icon.save(mipmap / "ic_launcher.png")

    print("assets:", sorted(str(p.relative_to(out)) for p in out.rglob("*.*")))


if __name__ == "__main__":
    main()
