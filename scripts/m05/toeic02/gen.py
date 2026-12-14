#!/usr/bin/env python3
"""Sinh TOEIC Full Test 02 (nội dung tự soạn): ảnh, audio TTS và SQL seed idempotent.

  python scripts/m05/toeic02/gen.py            # sinh media + SQL vào scripts/m05/out/toeic02/
  python scripts/m05/toeic02/gen.py --upload   # tải media lên R2 (đọc R2_* trong .env)
"""
from __future__ import annotations

import asyncio
import hashlib
import json
import random
import re
import sys
from pathlib import Path

from PIL import Image, ImageDraw

HERE = Path(__file__).resolve().parent
REPO = HERE.parents[2]
sys.path[:0] = [str(HERE), str(HERE.parent), str(REPO / "scripts" / "benchmark")]
import m05_fulltest_seed as base  # noqa: E402
import seed_full_toeic_with_media as std  # noqa: E402
from listening import PART1, PART2, PART3, PART4  # noqa: E402
from reading import PART5, PART6, PART7  # noqa: E402

OUT = REPO / "scripts" / "m05" / "out" / "toeic02"
MEDIA = OUT / "media"
BUCKET = "masterenglish-media-production"  # trùng bucket của bộ 01 đang có trong DB
PREFIX = "seed/toeic-standard-02"
VOICES = {"N": "en-US-GuyNeural", "W-Am": "en-US-JennyNeural", "W-Br": "en-GB-SoniaNeural",
          "M-Au": "en-AU-WilliamNeural", "M-Cn": "en-CA-LiamNeural"}
SPEAKERS = ["M-Au", "W-Am", "M-Cn", "W-Br"]
q = base.sql_str
rng = random.Random(2026)


# ---------- ảnh Part 1 ----------
def draw_scene(name: str, path: Path) -> None:
    img = Image.new("RGB", (1280, 853), (228, 235, 241))
    d = ImageDraw.Draw(img)
    ink, wood, skin, blue, red, box = (45, 52, 66), (150, 106, 70), (233, 185, 145), (54, 105, 170), (178, 70, 62), (199, 158, 104)
    d.rectangle([0, 640, 1280, 853], fill=(190, 180, 168))

    def line(*pts, color=ink, w=34):
        d.line(list(pts), fill=color, width=w, joint="curve")

    def head(x, y, hair=ink, long=False):
        if long:
            d.ellipse([x - 66, y - 66, x + 66, y + 100], fill=hair)
        d.ellipse([x - 52, y - 52, x + 52, y + 56], fill=skin)
        d.pieslice([x - 55, y - 58, x + 55, y + 40], 180, 360, fill=hair)

    def table(x0, x1, y):
        d.rectangle([x0, y, x1, y + 30], fill=wood)
        for x in (x0 + 30, x1 - 55):
            d.rectangle([x, y + 30, x + 25, 760], fill=wood)

    def seated(x, facing, shirt):
        back = x - 60 * facing
        line((back, 330), (back, 590), color=(90, 90, 100), w=20)
        line((back, 590), (back + 110 * facing, 590), color=(90, 90, 100), w=20)
        line((back, 590), (back, 760), color=(90, 90, 100), w=20)
        line((x, 350), (x, 560), color=shirt, w=90)
        line((x, 560), (x + 120 * facing, 570), (x + 130 * facing, 750), w=48)
        head(x, 290)

    if name == "typing":
        seated(420, 1, blue)
        table(500, 980, 500)
        d.polygon([(640, 500), (800, 500), (800, 486), (640, 486)], fill=ink)
        d.polygon([(800, 495), (850, 350), (868, 354), (818, 500)], fill=ink)
        line((430, 390), (540, 480), (660, 478), color=blue, w=34)
        d.ellipse([648, 462, 694, 494], fill=skin)
    elif name == "whiteboard":
        d.rectangle([520, 110, 1150, 560], fill=(255, 255, 255), outline=ink, width=12)
        for i, h in enumerate((130, 220, 170, 300)):
            d.rectangle([620 + i * 125, 500 - h, 700 + i * 125, 500], fill=blue)
        line((590, 500), (1100, 500), w=6)
        line((330, 560), (300, 760), w=48)
        line((370, 560), (400, 760), w=48)
        line((350, 330), (350, 570), color=red, w=100)
        head(350, 255, hair=(90, 55, 35), long=True)
        line((375, 370), (500, 340), (600, 320), color=red, w=34)
        d.ellipse([590, 298, 636, 342], fill=skin)
        line((630, 318), (692, 308), color=skin, w=14)
    elif name == "boxes":
        for x in (760, 1180):
            d.rectangle([x, 120, x + 20, 760], fill=ink)
        for y in (320, 540):
            d.rectangle([760, y, 1200, y + 20], fill=ink)
            for x in (800, 940, 1070):
                d.rectangle([x, y - 120, x + 100, y], fill=box, outline=ink, width=4)
        line((340, 520), (300, 760), w=52)
        line((380, 520), (450, 760), w=52)
        line((360, 300), (360, 530), color=(214, 140, 40), w=110)
        head(360, 220)
        d.rectangle([450, 330, 650, 490], fill=box, outline=ink, width=6)
        line((550, 330), (550, 380), color=(230, 205, 160), w=30)
        line((370, 340), (390, 470), (480, 480), color=(214, 140, 40), w=36)
        d.ellipse([468, 456, 520, 506], fill=skin)
    elif name == "bicycles":
        d.rectangle([80, 80, 1200, 640], fill=(196, 130, 105))
        for x in range(150, 1100, 190):
            for y in (140, 300):
                d.rectangle([x, y, x + 100, y + 100], fill=(190, 220, 240), outline=ink, width=6)
        for cx, color in ((290, red), (850, blue)):
            for wx in (cx - 120, cx + 120):
                d.ellipse([wx - 90, 590, wx + 90, 770], outline=ink, width=14)
            line((cx - 120, 680), (cx - 50, 560), (cx + 80, 560), (cx, 680), (cx - 120, 680), color=color, w=14)
            line((cx - 62, 535), (cx, 680), color=color, w=14)
            line((cx + 70, 520), (cx + 120, 680), color=color, w=14)
            line((cx - 95, 535), (cx - 35, 535), w=18)
            line((cx + 70, 520), (cx + 130, 505), w=14)
    elif name == "meeting":
        d.rectangle([470, 90, 810, 330], fill=(190, 220, 240), outline=ink, width=10)
        seated(330, 1, red)
        seated(950, -1, blue)
        table(430, 850, 500)
        for x in (500, 700):
            d.rectangle([x, 488, x + 90, 500], fill=(255, 255, 255), outline=ink, width=3)
    elif name == "desk":
        d.rectangle([760, 100, 1100, 340], fill=(190, 220, 240), outline=ink, width=10)
        table(260, 1020, 500)
        d.ellipse([360, 470, 500, 505], fill=ink)
        line((430, 485), (370, 330), (510, 230), w=18)
        d.polygon([(480, 200), (560, 190), (640, 300), (500, 330)], fill=(214, 140, 40))
        d.rectangle([700, 470, 860, 500], fill=red)
        d.rectangle([715, 444, 850, 470], fill=blue)
    else:
        raise ValueError(name)
    img.save(path, "JPEG", quality=90)


# ---------- audio ----------
async def synth(path: Path, segments: list[tuple[str, str]], sem: asyncio.Semaphore) -> None:
    if path.exists():
        return
    chunks = []
    for i, (speaker, text) in enumerate(segments):
        part = path.with_name(f"{path.stem}.{i}.mp3")
        for_voice = VOICES[speaker]
        await std.synth_mp3(part, text, for_voice, sem)
        chunks.append(part.read_bytes())  # lỗi ngay nếu TTS không tạo được file
    path.write_bytes(b"".join(chunks))
    for i in range(len(segments)):
        path.with_name(f"{path.stem}.{i}.mp3").unlink()


# ---------- SQL ----------
def blocks_with_markers(paragraphs: list[str]) -> list[dict]:
    """{n} -> ô trống, [n] -> vị trí chèn câu."""
    out = []
    for text in paragraphs:
        inlines = []
        for token in re.split(r"(\{\d\}|\[\d\])", text):
            if not token.strip():
                continue
            if token[0] == "{":
                inlines.append({"type": "blank", "blank_key": f"b{token[1]}"})
            elif token[0] == "[":
                inlines.append({"type": "insert", "position": int(token[1])})
            else:
                inlines.append({"type": "text", "text": token})
        out.append({"type": "paragraph", "inlines": inlines})
    return out


def shuffled(options: list[str]) -> tuple[list[str], int]:
    order = options[:]
    rng.shuffle(order)
    return order, order.index(options[0]) + 1


def build(meta: dict, jobs: list) -> str:
    lines = [
        "-- TOEIC Full Test 02, nội dung tự soạn. Sinh bởi scripts/m05/toeic02/gen.py.",
        "BEGIN;",
        "INSERT INTO users (id, email, password_hash, first_name, last_name, display_name, status, email_verified_at) "
        f"VALUES ({q(base.CREATED_BY)}, 'toeic-std-02@masterenglish.local', '!', 'TOEIC', 'Seed 02', 'TOEIC Seed 02', 'ACTIVE', {base.TS}) ON CONFLICT DO NOTHING;",
    ]

    def media(kind: str, source) -> tuple[str, int]:
        n = len(meta) + 1
        mid = base.uid(0x02, n)
        file_id = mid.replace("e5100000-", "e5300000-")
        ext, mime = ("jpg", "image/jpeg") if kind == "IMAGE" else ("mp3", "audio/mpeg")
        path = MEDIA / f"{file_id}.{ext}"
        meta[mid] = {"path": path, "mime": mime, "object_key": f"{PREFIX}/{file_id}.{ext}", "kind": kind}
        jobs.append((kind, path, source))
        return mid, n

    # media phải được tạo trước khi ghi hàng (cần kích thước, checksum)
    p1_opts = [shuffled(s[2]) for s in PART1]
    p1_media = []
    for i, (scene, (opts, _)) in enumerate(zip(PART1, p1_opts)):
        voice = SPEAKERS[i % 4]
        script = [("N", f"Number {i + 1}. Look at the picture marked number {i + 1} in your test book.")]
        script += [(voice, f"{letter}. {text}") for letter, text in zip("ABCD", opts)]
        p1_media.append((media("IMAGE", scene[0])[0], media("AUDIO", script)[0]))

    p2 = []
    for i, (prompt, correct, d1, d2, expl) in enumerate(PART2):
        number = 7 + i
        asker, answerer = SPEAKERS[i % 4], SPEAKERS[(i + 1) % 4]
        opts, pos = shuffled([correct, d1, d2])
        audio, _ = media("AUDIO", [("N", f"Number {number}."), (asker, prompt)]
                         + [(answerer, f"{letter}. {text}") for letter, text in zip("ABC", opts)])
        p2.append((audio, asker, prompt, answerer, opts, pos, expl))

    talks = []
    for group in PART3:
        talks.append((3, "CONVERSATION", group["lines"], group.get("table"), group["questions"]))
    for talk in PART4:
        segs = [(talk["speaker"], s) for s in talk["text"]]
        talks.append((4, "TALK", segs, talk.get("table"), talk["questions"]))
    talk_audio = [media("AUDIO", segs)[0] for _, _, segs, _, _ in talks]

    run_media(meta, jobs)

    for n, (mid, info) in enumerate(meta.items(), 1):
        raw = info["path"].read_bytes()
        image = info["kind"] == "IMAGE"
        info["duration_ms"] = None if image else len(raw) // 6  # edge-tts: 48 kbps
        lines.append(
            "INSERT INTO media_assets (id, media_type, purpose, bucket, object_key, original_filename, mime_type, file_size_bytes, duration_ms, width, height, checksum_sha256, uploaded_by, status) "
            f"VALUES ({q(mid)}, {q(info['kind'])}, 'CONTENT', {q(BUCKET)}, {q(info['object_key'])}, {q(f'toeic02-{n}' + info['path'].suffix)}, {q(info['mime'])}, {len(raw)}, "
            f"{info['duration_ms'] or 'NULL'}, {1280 if image else 'NULL'}, {853 if image else 'NULL'}, {q(hashlib.sha256(raw).hexdigest())}, {q(base.CREATED_BY)}, 'READY') ON CONFLICT DO NOTHING;"
        )

    def material(key, mtype, position, body, media_id=None, after=False):
        m = {"material_key": key, "material_type": mtype, "position": position, "body": body,
             "visibility": "AFTER_SUBMIT" if after else "BEFORE_SUBMIT"}
        if media_id:
            m["media_asset_id"] = media_id
        return m

    def seconds(mid):
        return max(1, round(meta[mid]["duration_ms"] / 1000))

    counts = {"q": 0, "g": 0}
    units: list[tuple[str, str]] = []
    p5_ids: list[str] = []

    def material_row(table_name, owner_column, row_id, owner_id, m):
        role = "TRANSCRIPT" if m["material_type"] == "TRANSCRIPT" else "STIMULUS"
        media_sql = q(m["media_asset_id"]) if "media_asset_id" in m else "NULL"
        lines.append(
            f"INSERT INTO {table_name} (id, {owner_column}, position, document_key, material_type, usage_role, media_id, body) "
            f"VALUES ({q(row_id)}, {q(owner_id)}, {m['position']}, {q(m['material_key'])}, {q(m['material_type'])}, {q(role)}, {media_sql}, {base.sql_json(m['body'])}) ON CONFLICT DO NOTHING;"
        )

    def group(part, gtype, title, mats):
        counts["g"] += 1
        g = counts["g"]
        gid, rev = base.uid(0x20, g), base.uid(0x21, g)
        base.emit_content_header(lines, gid, rev, "QUESTION_GROUP",
                                 {"category": "TOEIC", "part_number": part, "group_type": gtype, "title": title, "materials": mats})
        base.emit_content_publish(lines, gid, rev, [(m["media_asset_id"], "STIMULUS") for m in mats if "media_asset_id" in m])
        lines.append(
            "INSERT INTO question_groups (id, published_revision_id, category, part_number, title, group_type) "
            f"VALUES ({q(gid)}, {q(rev)}, 'TOEIC', {part}, {q(title)}, {q(gtype)}) ON CONFLICT DO NOTHING;"
        )
        for m in mats:
            material_row("group_materials", "group_id", base.gmat_id(g, m["position"]), gid, m)
        units.append(("group_id", gid))
        return gid

    def question(part, options, correct, explanation, *, gid=None, gpos=None, blank=None, kind="STANDARD",
                 insert=None, spoken=None, option_speaker=None, prompt=None, refs=(), evidence=(), mats=()):
        counts["q"] += 1
        n = counts["q"]
        qid, rev = base.uid(0x10, n), base.uid(0x11, n)
        opts = []
        for pos, body in enumerate(options, 1):
            o = {"id": base.opt_id(n, pos), "position": pos, "body": body}
            if option_speaker:
                o["speaker"] = option_speaker
            opts.append(o)
        base.emit_content_header(lines, qid, rev, "QUESTION", {
            "category": "TOEIC", "part_number": part, "question_type_code": "SINGLE_CHOICE", "practice_mode": "STANDARD",
            "difficulty": "MEDIUM", "question_kind": kind, "option_order": "FIXED", "prompt": prompt,
            "prompt_transcript": {"speaker": spoken[0], "text": spoken[1]} if spoken else None,
            "insert_sentence": insert, "blank_key": blank,
            "group": {"group_id": gid, "group_position": gpos} if gid else None,
            "options": opts, "answer_key": {"correctOptionId": base.opt_id(n, correct)}, "explanation": explanation,
            "refs": list(refs), "evidence": list(evidence), "materials": list(mats), "topic_ids": [], "word_sense_ids": []})
        base.emit_content_publish(lines, qid, rev, [(m["media_asset_id"], "STIMULUS") for m in mats if "media_asset_id" in m])

        def v(x):
            return "NULL" if x is None else (str(x) if isinstance(x, int) else q(x))

        lines.append(
            "INSERT INTO questions (id, published_revision_id, category, part_number, group_id, group_position, blank_key, question_kind, insert_sentence, prompt_speaker, prompt_transcript, practice_mode, difficulty, prompt, explanation, option_order, refs, evidence) "
            f"VALUES ({q(qid)}, {q(rev)}, 'TOEIC', {part}, {v(gid)}, {v(gpos)}, {v(blank)}, {q(kind)}, {v(insert)}, {v(spoken and spoken[0])}, {v(spoken and spoken[1])}, 'STANDARD', 'MEDIUM', {v(prompt)}, {q(explanation)}, 'FIXED', {base.sql_json(list(refs))}, {base.sql_json(list(evidence))}) ON CONFLICT DO NOTHING;"
        )
        for pos, body in enumerate(options, 1):
            lines.append(
                "INSERT INTO question_options (id, question_id, position, body, is_correct, speaker) "
                f"VALUES ({q(base.opt_id(n, pos))}, {q(qid)}, {pos}, {q(body)}, {'TRUE' if pos == correct else 'FALSE'}, {v(option_speaker)}) ON CONFLICT DO NOTHING;"
            )
        for m in mats:
            material_row("question_materials", "question_id", base.qmat_id(n, m["position"]), qid, m)
        if gid is None:
            units.append(("question_id", qid))
            if part == 5:
                p5_ids.append(qid)

    for i, ((photo, audio), (opts, pos), scene) in enumerate(zip(p1_media, p1_opts, PART1)):
        question(1, opts, pos, scene[3], option_speaker=SPEAKERS[i % 4], mats=[
            material("photo", "IMAGE", 1, {"alt_text": scene[1]}, photo),
            material("audio", "AUDIO", 2, {"duration_seconds": seconds(audio)}, audio)])
    for audio, asker, prompt, answerer, opts, pos, expl in p2:
        question(2, opts, pos, expl, spoken=(asker, prompt), option_speaker=answerer,
                 mats=[material("audio", "AUDIO", 1, {"duration_seconds": seconds(audio)}, audio)])

    for index, ((part, gtype, segs, tbl, questions), audio) in enumerate(zip(talks, talk_audio), 1):
        mats = [material("audio", "AUDIO", 1, {"duration_seconds": seconds(audio)}, audio)]
        if tbl:
            mats.append(material("graphic", "TABLE", 2, {"title": tbl[0], "headers": tbl[1], "rows": tbl[2]}))
        mats.append(material("transcript", "TRANSCRIPT", len(mats) + 1,
                             {"segments": [{"type": "speech", "speaker": s, "text": t} for s, t in segs]}, after=True))
        label = "Conversation" if part == 3 else "Talk"
        number = index if part == 3 else index - len(PART3)
        gid = group(part, gtype, f"TOEIC 02 - Part {part} {label} {number}", mats)
        for gpos, item in enumerate(questions, 1):
            prompt, options, expl = item[:3]
            kind = item[3] if len(item) > 3 else "STANDARD"
            opts, pos = shuffled(options)
            question(part, opts, pos, expl, gid=gid, gpos=gpos, kind=kind, prompt=prompt,
                     refs=[{"material_key": "graphic"}] if kind == "GRAPHIC" else [],
                     evidence=[{"material_key": "transcript"}])

    for sentence, options, expl in PART5:
        opts, pos = shuffled(options)
        question(5, opts, pos, expl, prompt=sentence)

    for index, text in enumerate(PART6, 1):
        body = {"document_kind": text["kind"], "blocks": blocks_with_markers(text["paragraphs"])}
        for key in ("title", "header"):
            if key in text:
                body[key] = text[key]
        gid = group(6, "TEXT_COMPLETION", f"TOEIC 02 - Part 6 Text {index}", [material("doc1", "RICH_TEXT", 1, body)])
        for gpos, (options, expl) in enumerate(text["blanks"], 1):
            opts, pos = shuffled(options)
            question(6, opts, pos, expl, gid=gid, gpos=gpos, blank=f"b{gpos}",
                     kind="SENTENCE_INSERTION" if options[0].endswith(".") else "STANDARD",
                     refs=[{"material_key": "doc1"}])

    for index, passage in enumerate(PART7, 1):
        mats = []
        for pos, (mtype, body) in enumerate(passage["materials"], 1):
            if passage.get("insert_markers"):
                body = {**body, "blocks": blocks_with_markers([b["inlines"][0]["text"] for b in body["blocks"]])}
            mats.append(material(f"doc{pos}", mtype, pos, body))
        gid = group(7, "PASSAGE", f"TOEIC 02 - Part 7 Passage {index}", mats)
        for gpos, item in enumerate(passage["questions"], 1):
            prompt, options, expl = item[:3]
            kind = item[3] if len(item) > 3 else "STANDARD"
            insert = item[4] if len(item) > 4 else None
            if kind == "INSERTION_POSITION":
                opts, pos = ["[1]", "[2]", "[3]", "[4]"], int(options[0][1])
                refs = [{"material_key": "doc1"}]
            else:
                opts, pos = shuffled(options)
                refs = []
            if kind == "INTENT":
                quoted = re.search(r'"(.+)"', prompt).group(1).rstrip(".")
                anchor = next(m["anchor"] for m in passage["materials"][0][1]["messages"] if quoted in m["text"])
                refs = [{"material_key": "doc1", "anchor": anchor}]
            question(7, opts, pos, expl, gid=gid, gpos=gpos, kind=kind, insert=insert, prompt=prompt,
                     refs=refs, evidence=refs)

    # units theo thứ tự sinh câu: P1..P7
    parts = [len(PART1), len(PART2), len(PART3) + len(PART4), len(PART5), len(PART6) + len(PART7)]
    assert counts["q"] == 200, counts
    assert (len(PART3), len(PART4), len(PART5), len(PART6), len(PART7)) == (13, 10, 30, 4, 15)
    assert len(units) == sum(parts) and len(p5_ids) == 30

    def practice_set(index, title, description, part, limit, items):
        sid, rev = base.uid(0x30, index), base.uid(0x31, index)
        base.emit_content_header(lines, sid, rev, "PRACTICE_SET", {
            "category": "TOEIC", "title": title, "description": description, "difficulty": "MEDIUM", "part_number": part,
            "selection_mode": "FIXED", "selection_config": {}, "time_limit_seconds": limit, "deck_id": None,
            "topic_id": None, "items": [{"position": i, col: target} for i, (col, target) in enumerate(items, 1)]})
        base.emit_content_publish(lines, sid, rev, [])
        lines.append(
            "INSERT INTO practice_sets (id, published_revision_id, category, title, selection_mode, selection_config, part_number, time_limit_seconds, difficulty, description) "
            f"VALUES ({q(sid)}, {q(rev)}, 'TOEIC', {q(title)}, 'FIXED', '{{}}'::jsonb, {part or 'NULL'}, {limit}, 'MEDIUM', {q(description)}) ON CONFLICT DO NOTHING;"
        )
        for i, (col, target) in enumerate(items, 1):
            lines.append(
                f"INSERT INTO set_items (id, set_id, position, {col}) "
                f"VALUES ({q(base.set_item_id(index, i))}, {q(sid)}, {i}, {q(target)}) ON CONFLICT DO NOTHING;"
            )

    practice_set(1, "TOEIC Full Test 02", "Đề tự soạn đủ 200 câu Part 1-7.", None, 7200, units)
    practice_set(2, "TOEIC Part 5 - Bộ 02", "30 câu ngữ pháp và từ vựng tự soạn.", 5, 1200,
                 [("question_id", i) for i in p5_ids])
    lines.append("COMMIT;")
    return ("\n".join(lines) + "\n").replace("e5100000-", "e5300000-")


def run_media(meta: dict, jobs: list) -> None:
    MEDIA.mkdir(parents=True, exist_ok=True)

    async def audio_all():
        sem = asyncio.Semaphore(3)
        await asyncio.gather(*(synth(path, source, sem) for kind, path, source in jobs if kind == "AUDIO"))

    for kind, path, source in jobs:
        if kind == "IMAGE":
            draw_scene(source, path)
    asyncio.run(audio_all())


def main() -> None:
    manifest = OUT / "media.json"
    if "--upload" in sys.argv:
        env = std.load_env(REPO / ".env")
        if env.get("R2_BUCKET") != BUCKET:
            raise SystemExit(f"R2_BUCKET trong .env khác '{BUCKET}' ghi trong SQL. Dừng, không tải gì.")
        std.R2_PREFIX = PREFIX
        meta = json.loads(manifest.read_text(encoding="utf-8"))
        std.upload_to_r2(env, {k: {**v, "path": str(MEDIA / v["file"])} for k, v in meta.items()})
        return
    meta: dict = {}
    sql = build(meta, [])
    (OUT / "toeic02_seed.sql").write_text(sql, encoding="utf-8", newline="\n")
    manifest.write_text(json.dumps({k: {"file": v["path"].name, "mime": v["mime"], "object_key": v["object_key"]}
                                    for k, v in meta.items()}, indent=1), encoding="utf-8")
    print(f"OK: 200 câu, {len(meta)} media -> {OUT}")


if __name__ == "__main__":
    main()
