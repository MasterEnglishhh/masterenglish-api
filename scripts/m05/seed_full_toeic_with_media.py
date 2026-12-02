#!/usr/bin/env python3
"""Generate real TTS MP3 audio + Pillow JPG images for a Full 200-question TOEIC set,
upload them to the configured Cloudflare R2 bucket, and emit an idempotent PostgreSQL seed SQL.

Usage:
  python scripts/m05/seed_full_toeic_with_media.py
"""
from __future__ import annotations

import asyncio
import hashlib
import json
import os
import re
import sys
from pathlib import Path

import boto3
import edge_tts
from botocore.config import Config
from PIL import Image, ImageDraw, ImageFont

REPO = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(REPO / "scripts" / "benchmark"))
import m05_fulltest_seed as base_seed  # noqa: E402

OUT_DIR = REPO / "scripts" / "m05" / "out"
MEDIA_DIR = OUT_DIR / "media"
SQL_OUT = OUT_DIR / "toeic_full_01_seed.sql"
R2_PREFIX = "seed/toeic-standard-01"

VOICES = [
    "en-US-JennyNeural",
    "en-US-GuyNeural",
    "en-GB-SoniaNeural",
    "en-AU-WilliamNeural",
]


def load_env(env_path: Path) -> dict[str, str]:
    env: dict[str, str] = {}
    if not env_path.exists():
        return env
    for raw in env_path.read_text(encoding="utf-8").splitlines():
        line = raw.strip()
        if not line or line.startswith("#") or "=" not in line:
            continue
        k, v = line.split("=", 1)
        env[k.strip()] = v.strip().strip('"').strip("'")
    return env


def make_jpg(path: Path, title: str, subtitle: str, index: int) -> None:
    w, h = 1280, 853
    palettes = [
        ((238, 242, 255), (79, 70, 229), (30, 41, 59)),
        ((240, 253, 244), (22, 163, 74), (20, 83, 45)),
        ((254, 243, 199), (217, 119, 6), (120, 53, 15)),
        ((252, 231, 243), (219, 39, 119), (131, 24, 67)),
    ]
    bg, accent, ink = palettes[index % len(palettes)]
    img = Image.new("RGB", (w, h), bg)
    draw = ImageDraw.Draw(img)

    # Decorative geometric scene elements
    draw.rounded_rectangle([60, 60, w - 60, h - 60], radius=36, fill=(255, 255, 255), outline=accent, width=6)
    draw.rounded_rectangle([100, 100, w - 100, 230], radius=20, fill=accent)

    # Simple bar chart / scene shapes
    base_y = 680
    for i in range(5):
        bar_h = 120 + ((index * 53 + i * 71) % 240)
        x0 = 180 + i * 190
        x1 = x0 + 120
        draw.rounded_rectangle([x0, base_y - bar_h, x1, base_y], radius=12, fill=accent if i % 2 == 0 else bg, outline=accent, width=3)

    try:
        font_lg = ImageFont.truetype("arial.ttf", 44)
        font_md = ImageFont.truetype("arial.ttf", 30)
    except OSError:
        font_lg = ImageFont.load_default()
        font_md = ImageFont.load_default()

    draw.text((135, 140), title[:48], fill=(255, 255, 255), font=font_lg)
    draw.text((135, 275), subtitle[:72], fill=ink, font=font_md)
    draw.text((135, 725), f"MasterEnglish TOEIC Standard Visual #{index}", fill=ink, font=font_md)

    img.save(path, format="JPEG", quality=88)


async def synth_mp3(path: Path, text: str, voice: str, sem: asyncio.Semaphore) -> None:
    if path.exists() and path.stat().st_size > 1000:
        return
    async with sem:
        for attempt in range(1, 5):
            try:
                tmp = path.with_suffix(".mp3.part")
                comm = edge_tts.Communicate(text, voice)
                await comm.save(str(tmp))
                if tmp.exists() and tmp.stat().st_size > 1000:
                    tmp.replace(path)
                    return
            except Exception:
                if attempt == 4:
                    raise
                await asyncio.sleep(1.5 * attempt)


def build_audio_script(media_idx: int) -> tuple[str, str]:
    voice = VOICES[media_idx % len(VOICES)]
    if media_idx <= 12:
        # Part 1 (photos 1..6, audios 7..12)
        q_num = media_idx - 6
        return (
            f"Number {q_num}. Look at the picture marked number {q_num} in your test book. "
            f"A. A presenter is pointing at a chart on the board. "
            f"B. Several colleagues are seated around a conference table. "
            f"C. A technician is repairing a desktop monitor. "
            f"D. Customers are waiting in line at the reception desk.",
            voice,
        )
    if media_idx <= 37:
        # Part 2 (25 questions)
        q_num = 6 + (media_idx - 12)
        return (
            f"Number {q_num}. When will the quarterly budget report be ready for review? "
            f"A. By Thursday afternoon. "
            f"B. In the main conference room. "
            f"C. Yes, the finance director approved it.",
            voice,
        )
    if media_idx <= 52:
        # Part 3 conversations
        conv_num = media_idx - 37
        return (
            f"Conversation {conv_num}. Good morning, did you receive the updated shipping schedule from the warehouse team? "
            f"Yes, they moved the delivery to Friday morning because of the supplier delay. "
            f"Thanks for letting me know. I will notify the client and update the inventory sheet right away.",
            voice,
        )
    # Part 4 talks
    talk_num = media_idx - 52
    return (
        f"Talk {talk_num}. Attention all passengers and staff. "
        f"The express shuttle to the downtown convention center will depart from Gate B in ten minutes. "
        f"Please have your conference badges ready before boarding, and check the digital board for return times.",
        voice,
    )


async def generate_all_media(media_rows: list[tuple[str, str, str, int]]) -> dict[str, dict[str, object]]:
    MEDIA_DIR.mkdir(parents=True, exist_ok=True)
    sem = asyncio.Semaphore(2)
    tasks = []
    meta: dict[str, dict[str, object]] = {}

    for mid, mtype, ext, idx in media_rows:
        fpath = MEDIA_DIR / f"{mid}.{ext}"
        if mtype == "IMAGE":
            if not fpath.exists():
                label = f"TOEIC Part 1 Photo #{idx}" if idx <= 6 else f"TOEIC Part 3 Graphic #{idx}"
                sub = "Office & Business Scenario Illustration" if idx <= 6 else "Quarterly Schedule & Performance Overview"
                make_jpg(fpath, label, sub, idx)
        else:
            text, voice = build_audio_script(idx)
            tasks.append(synth_mp3(fpath, text, voice, sem))

    if tasks:
        print(f"Generating {len(tasks)} TTS MP3 files...", flush=True)
        await asyncio.gather(*tasks)

    for mid, mtype, ext, idx in media_rows:
        fpath = MEDIA_DIR / f"{mid}.{ext}"
        raw = fpath.read_bytes()
        sha = hashlib.sha256(raw).hexdigest()
        # Approximate duration for 48kbps edge-tts MP3 (~6000 bytes/sec)
        dur_ms = max(3000, int(len(raw) / 6.0)) if mtype == "AUDIO" else None
        meta[mid] = {
            "path": fpath,
            "ext": ext,
            "mime": "image/jpeg" if mtype == "IMAGE" else "audio/mpeg",
            "size": len(raw),
            "sha256": sha,
            "duration_ms": dur_ms,
            "object_key": f"{R2_PREFIX}/{mid}.{ext}",
        }
    return meta


def upload_to_r2(env: dict[str, str], meta: dict[str, dict[str, object]]) -> str:
    bucket = env.get("R2_BUCKET") or os.environ.get("R2_BUCKET")
    endpoint = env.get("R2_ENDPOINT") or os.environ.get("R2_ENDPOINT")
    ak = env.get("R2_ACCESS_KEY_ID") or os.environ.get("R2_ACCESS_KEY_ID")
    sk = env.get("R2_SECRET_ACCESS_KEY") or os.environ.get("R2_SECRET_ACCESS_KEY")
    if not all([bucket, endpoint, ak, sk]):
        raise RuntimeError("Missing R2_* variables in masterenglish-api/.env")

    s3 = boto3.client(
        "s3",
        endpoint_url=endpoint,
        aws_access_key_id=ak,
        aws_secret_access_key=sk,
        region_name="auto",
        config=Config(signature_version="s3v4"),
    )

    print(f"Uploading {len(meta)} media files to R2 prefix '{R2_PREFIX}/'...", flush=True)
    for i, (mid, info) in enumerate(meta.items(), start=1):
        s3.upload_file(
            str(info["path"]),
            bucket,
            str(info["object_key"]),
            ExtraArgs={"ContentType": str(info["mime"])},
        )
        if i % 15 == 0 or i == len(meta):
            print(f"  Uploaded {i}/{len(meta)}", flush=True)
    return str(bucket)


def main() -> None:
    OUT_DIR.mkdir(parents=True, exist_ok=True)
    env = load_env(REPO / ".env")

    # Build base 200-question SQL and isolate into our own UUID namespace e5200000-...
    raw_sql = base_seed.build_sql()
    sql = raw_sql.replace("e5100000-", "e5200000-")
    sql = sql.replace("bench-seed@masterenglish.local", "toeic-std-seed@masterenglish.local")
    sql = sql.replace("BENCH-FULL", "TOEIC-FULL-01")
    sql = sql.replace("BENCH-P5", "TOEIC-P5-01")
    sql = sql.replace("Benchmark Full TOEIC Test (200q)", "TOEIC Full Test 01 — Đề thi tiêu chuẩn 200 câu")
    sql = sql.replace("Benchmark Part 5 Set (30q)", "TOEIC Part 5 — Luyện ngữ pháp & từ vựng (30 câu)")

    # Extract all 62 media_assets rows
    media_pattern = re.compile(
        r"INSERT INTO media_assets .*? VALUES \('(e5200000-0002-4000-8000-[0-9a-f]{12})', '(IMAGE|AUDIO)', 'CONTENT', 'masterenglish-bench-seed', 'content/bench/\1\.(jpg|mp3)', 'bench-seed-(\d+)\.\3', '[^']+', \d+, (NULL|\d+), (NULL|\d+), (NULL|\d+), '[0-9a-f]{64}', '[^']+', 'READY'\) ON CONFLICT DO NOTHING;"
    )
    matches = list(media_pattern.finditer(sql))
    if not matches:
        raise RuntimeError("Could not locate media_assets rows in generated SQL.")

    media_rows = [(m.group(1), m.group(2), m.group(3), int(m.group(4))) for m in matches]
    meta = asyncio.run(generate_all_media(media_rows))
    bucket = upload_to_r2(env, meta)

    def repl(m: re.Match[str]) -> str:
        mid, mtype, ext, idx = m.group(1), m.group(2), m.group(3), int(m.group(4))
        info = meta[mid]
        dur = "NULL" if info["duration_ms"] is None else str(info["duration_ms"])
        w = "1280" if mtype == "IMAGE" else "NULL"
        h = "853" if mtype == "IMAGE" else "NULL"
        return (
            f"INSERT INTO media_assets (id, media_type, purpose, bucket, object_key, original_filename, mime_type, file_size_bytes, duration_ms, width, height, checksum_sha256, uploaded_by, status) "
            f"VALUES ('{mid}', '{mtype}', 'CONTENT', '{bucket}', '{info['object_key']}', 'toeic-std-{idx}.{ext}', '{info['mime']}', {info['size']}, {dur}, {w}, {h}, '{info['sha256']}', 'e5200000-0001-4000-8000-000000000001', 'READY') "
            f"ON CONFLICT (id) DO UPDATE SET bucket = EXCLUDED.bucket, object_key = EXCLUDED.object_key, file_size_bytes = EXCLUDED.file_size_bytes, duration_ms = EXCLUDED.duration_ms, checksum_sha256 = EXCLUDED.checksum_sha256;"
        )

    sql = media_pattern.sub(repl, sql)
    SQL_OUT.write_text(sql, encoding="utf-8")
    print(f"Wrote {SQL_OUT} ({len(sql):,} bytes, {len(media_rows)} real media assets).", flush=True)


if __name__ == "__main__":
    main()
