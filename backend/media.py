"""Local media downloading, WebP compression, and Bilibili videoshot cropping."""
import base64
import hashlib
import io
import logging
from pathlib import Path
from urllib.parse import urlsplit

import httpx
from PIL import Image, ImageOps, ImageStat

USER_AGENT = (
    "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 "
    "(KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
)
MAX_IMAGE_BYTES = 8_000_000


def normalize_url(url: str) -> str:
    url = (url or "").strip()
    if url.startswith("//"):
        return "https:" + url
    return url


def safe_name(key: str) -> str:
    digest = hashlib.sha256(key.encode("utf-8")).hexdigest()[:16]
    return digest


def _convert_and_save(img: Image.Image, dest: Path, max_width: int, quality: int = 80) -> None:
    rgb = img.convert("RGB")
    if rgb.width > max_width and rgb.width > 0:
        height = max(1, int(rgb.height * (max_width / rgb.width)))
        rgb = rgb.resize((max_width, height), Image.Resampling.LANCZOS)
    dest.parent.mkdir(parents=True, exist_ok=True)
    rgb.save(dest, format="WEBP", quality=quality, method=4)


async def _download_bytes(
    client: httpx.AsyncClient,
    url: str,
    referer: str = "",
    max_bytes: int = MAX_IMAGE_BYTES,
) -> bytes | None:
    url = normalize_url(url)
    parsed = urlsplit(url)
    if parsed.scheme not in ("http", "https") or not parsed.hostname:
        return None
    headers = {"User-Agent": USER_AGENT}
    if referer:
        headers["Referer"] = referer
    try:
        async with client.stream("GET", url, headers=headers, follow_redirects=True, timeout=20) as r:
            r.raise_for_status()
            buf = bytearray()
            async for chunk in r.aiter_bytes():
                buf.extend(chunk)
                if len(buf) > max_bytes:
                    return None
            return bytes(buf)
    except httpx.HTTPError as exc:
        logging.warning("Image fetch failed (%s): %s", parsed.hostname, type(exc).__name__)
        return None


async def save_image(
    client: httpx.AsyncClient,
    url: str,
    media_dir: Path,
    prefix: str,
    referer: str = "",
    max_width: int = 720,
) -> str:
    url = normalize_url(url)
    if not url:
        return ""
    filename = f"{prefix}_{safe_name(url)}.webp"
    dest = media_dir / filename
    if dest.is_file() and dest.stat().st_size > 0:
        return f"/media/{filename}"
    raw = await _download_bytes(client, url, referer=referer)
    if not raw:
        return ""
    try:
        with Image.open(io.BytesIO(raw)) as img:
            if img.width < 60 or img.height < 60:
                return ""
            _convert_and_save(img, dest, max_width=max_width)
        return f"/media/{filename}"
    except Exception as exc:
        logging.warning("Image decode failed (%s): %s", prefix, type(exc).__name__)
        return ""


def _is_mostly_blank(img: Image.Image) -> bool:
    stat = ImageStat.Stat(img.convert("L"))
    return stat.stddev[0] < 6.0


async def extract_videoshot_frames(
    client: httpx.AsyncClient,
    shot_data: dict,
    media_dir: Path,
    bvid: str,
    count: int = 4,
) -> list[str]:
    sheets = [normalize_url(u) for u in (shot_data.get("image") or []) if u]
    if not sheets:
        return []
    x_len = int(shot_data.get("img_x_len") or 10)
    y_len = int(shot_data.get("img_y_len") or 10)
    x_size = int(shot_data.get("img_x_size") or 160)
    y_size = int(shot_data.get("img_y_size") or 90)
    if x_len <= 0 or y_len <= 0:
        return []

    per_sheet = x_len * y_len
    index_list = shot_data.get("index") or []
    total_frames = len(index_list) if isinstance(index_list, list) and index_list else len(sheets) * per_sheet
    total_frames = min(total_frames, len(sheets) * per_sheet)
    if total_frames <= 0:
        return []

    # Pick evenly spaced indices avoiding intro/outro black frames.
    if total_frames <= count:
        targets = list(range(total_frames))
    else:
        ratios = [0.15, 0.38, 0.62, 0.85] if count == 4 else [(i + 1) / (count + 1) for i in range(count)]
        targets = sorted({min(total_frames - 1, max(0, int(total_frames * r))) for r in ratios})

    sheet_cache: dict[int, Image.Image | None] = {}
    saved: list[str] = []

    try:
        for slot, frame_idx in enumerate(targets):
            sheet_idx = frame_idx // per_sheet
            local_idx = frame_idx % per_sheet
            if sheet_idx >= len(sheets):
                continue

            filename = f"{bvid.lower()}_f{slot}.webp"
            dest = media_dir / filename
            if dest.is_file() and dest.stat().st_size > 0:
                saved.append(f"/media/{filename}")
                continue

            if sheet_idx not in sheet_cache:
                raw = await _download_bytes(client, sheets[sheet_idx], referer="https://www.bilibili.com/")
                if raw:
                    try:
                        sheet_cache[sheet_idx] = Image.open(io.BytesIO(raw)).convert("RGB")
                    except Exception:
                        sheet_cache[sheet_idx] = None
                else:
                    sheet_cache[sheet_idx] = None

            sheet = sheet_cache[sheet_idx]
            if sheet is None:
                continue

            cell_w = x_size if (x_size > 0 and x_size * x_len <= sheet.width + 4) else max(1, sheet.width // x_len)
            cell_h = y_size if (y_size > 0 and y_size <= sheet.height) else max(1, sheet.height // y_len)
            col = local_idx % x_len
            row = local_idx // x_len
            left = col * cell_w
            top = row * cell_h
            right = min(sheet.width, left + cell_w)
            bottom = min(sheet.height, top + cell_h)
            if right - left < 40 or bottom - top < 24:
                continue

            crop = sheet.crop((left, top, right, bottom))
            if _is_mostly_blank(crop) and frame_idx + 1 < total_frames:
                # Shift by 1 frame if we hit a pure black transition frame.
                alt_local = (frame_idx + 1) % per_sheet
                if (frame_idx + 1) // per_sheet == sheet_idx:
                    a_left = (alt_local % x_len) * cell_w
                    a_top = (alt_local // x_len) * cell_h
                    if a_left + cell_w <= sheet.width and a_top + cell_h <= sheet.height:
                        crop = sheet.crop((a_left, a_top, a_left + cell_w, a_top + cell_h))

            _convert_and_save(crop, dest, max_width=480, quality=82)
            saved.append(f"/media/{filename}")
    finally:
        for img in sheet_cache.values():
            if img is not None:
                img.close()

    return saved


def build_contact_sheet_b64(
    media_dir: Path,
    image_paths: list[str] | None = None,
    cover_path: str = "",
) -> str:
    """Stitch up to 4 local video frames into a compact 640x360 2x2 WebP data URI for multimodal LLM."""
    candidates: list[Path] = []
    for rel in (image_paths or [])[:4]:
        name = Path(str(rel)).name
        if name:
            p = media_dir / name
            if p.is_file() and p.stat().st_size > 0:
                candidates.append(p)
    if not candidates and cover_path:
        name = Path(str(cover_path)).name
        if name:
            p = media_dir / name
            if p.is_file() and p.stat().st_size > 0:
                candidates.append(p)
    if not candidates:
        return ""

    try:
        if len(candidates) == 1:
            with Image.open(candidates[0]) as im:
                rgb = im.convert("RGB")
                if rgb.width > 480:
                    h = max(1, int(rgb.height * (480 / rgb.width)))
                    rgb = rgb.resize((480, h), Image.Resampling.LANCZOS)
                buf = io.BytesIO()
                rgb.save(buf, format="WEBP", quality=72, method=4)
                return "data:image/webp;base64," + base64.b64encode(buf.getvalue()).decode("ascii")

        tile_w, tile_h = 320, 180
        canvas = Image.new("RGB", (tile_w * 2, tile_h * 2), (20, 26, 32))
        positions = [(0, 0), (tile_w, 0), (0, tile_h), (tile_w, tile_h)]
        for idx, path in enumerate(candidates[:4]):
            with Image.open(path) as im:
                fitted = ImageOps.fit(im.convert("RGB"), (tile_w, tile_h), method=Image.Resampling.LANCZOS)
                canvas.paste(fitted, positions[idx])
        buf = io.BytesIO()
        canvas.save(buf, format="WEBP", quality=72, method=4)
        return "data:image/webp;base64," + base64.b64encode(buf.getvalue()).decode("ascii")
    except Exception as exc:
        logging.warning("Contact sheet build failed: %s", type(exc).__name__)
        return ""
