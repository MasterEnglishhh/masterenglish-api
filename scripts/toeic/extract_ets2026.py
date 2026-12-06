"""Inventory và trích trang local, giữ nguồn, tọa độ và checkpoint riêng."""

from __future__ import annotations

import argparse
import csv
import hashlib
import io
import json
import os
import re
import subprocess
import tempfile
from concurrent.futures import ProcessPoolExecutor
from importlib.metadata import version
from pathlib import Path


def file_hash(path: Path) -> str:
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def write_json(path: Path, value: object) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    temporary = path.with_suffix(path.suffix + ".part")
    temporary.write_text(json.dumps(value, ensure_ascii=False, indent=2), encoding="utf-8")
    temporary.replace(path)


def validate_audio_ranges(paths: list[Path], test_number: int) -> list[dict]:
    records = []
    covered = set()
    expected_groups = {(q, q) for q in range(1, 32)} | {(q, q + 2) for q in range(32, 101, 3)}
    for path in sorted(paths):
        match = re.fullmatch(r"E26-T(\d{2})-(\d{2,3})(?:-(\d{2,3}))?\.mp3", path.name, re.IGNORECASE)
        if not match or int(match[1]) != test_number:
            raise ValueError(f"audio test/name mismatch: {path.name}")
        start = int(match[2])
        end = int(match[3] or match[2])
        if (start, end) not in expected_groups:
            raise ValueError(f"audio group mismatch: {path.name}")
        questions = list(range(start, end + 1))
        if covered.intersection(questions):
            raise ValueError(f"audio overlap: {path.name}")
        covered.update(questions)
        records.append({"file": str(path), "test": test_number, "questions": questions})
    missing = set(range(1, 101)) - covered
    if missing:
        raise ValueError(f"audio missing questions: {sorted(missing)}")
    return sorted(records, key=lambda record: record["questions"][0])


def checkpoint_key(source_hash: str, page: int, config: dict) -> str:
    if page < 1:
        raise ValueError("page starts at 1")
    encoded = json.dumps([source_hash, page, config], sort_keys=True, separators=(",", ":")).encode("utf-8")
    return hashlib.sha256(encoded).hexdigest()


def parse_tsv(text: str) -> list[dict]:
    words = []
    for row in csv.DictReader(io.StringIO(text), delimiter="\t"):
        if row["level"] != "5" or not row.get("text", "").strip():
            continue
        left, top, width, height = (int(row[key]) for key in ("left", "top", "width", "height"))
        if min(left, top, width, height) < 0:
            raise ValueError("negative OCR box")
        words.append({"text": row["text"], "bbox": [left, top, left + width, top + height],
                      "confidence": float(row["conf"]),
                      "line": [int(row[key]) for key in ("block_num", "par_num", "line_num")]})
    return words


def find_grid_lines(gray):
    import cv2
    import numpy as np

    height, width = gray.shape
    binary = cv2.adaptiveThreshold(gray, 255, cv2.ADAPTIVE_THRESH_MEAN_C, cv2.THRESH_BINARY_INV, 31, 15)
    horizontal = cv2.morphologyEx(binary, cv2.MORPH_OPEN, cv2.getStructuringElement(cv2.MORPH_RECT, (max(25, width // 60), 1)))
    vertical = cv2.morphologyEx(binary, cv2.MORPH_OPEN, cv2.getStructuringElement(cv2.MORPH_RECT, (1, max(25, height // 80))))
    return cv2.morphologyEx(horizontal | vertical, cv2.MORPH_CLOSE, np.ones((5, 5), np.uint8))


def detect_ruled_tables(gray, *, min_cols: int = 1, prefer_inner: bool = False) -> list[dict]:
    import cv2
    import numpy as np

    height, width = gray.shape
    count, labels, stats, _ = cv2.connectedComponentsWithStats(find_grid_lines(gray))
    tables = []
    for component in range(1, count):
        x, y, w, h, _ = stats[component]
        if w < width * 0.15 or h < 60:
            continue
        mask = (labels[y:y+h, x:x+w] == component).astype(np.uint8) * 255
        contours, hierarchy = cv2.findContours(mask, cv2.RETR_TREE, cv2.CHAIN_APPROX_SIMPLE)
        if hierarchy is None:
            continue
        cells = []
        for contour, tree in zip(contours, hierarchy[0]):
            if tree[3] != 0:
                continue
            cx, cy, cw, ch = cv2.boundingRect(contour)
            if cw >= 40 and ch >= 25:
                cells.append([int(x+cx), int(y+cy), int(cw), int(ch)])
        if len(cells) < 2:
            continue
        rows = []
        for cell in sorted(cells, key=lambda box: (box[1], box[0])):
            if not rows or abs(cell[1] - rows[-1][0][1]) > 15:
                rows.append([])
            rows[-1].append(cell)
        sorted_rows = [sorted(row) for row in rows]
        if max(len(row) for row in sorted_rows) < min_cols:
            continue
        if prefer_inner:
            bx0 = min(c[0] for c in cells)
            by0 = min(c[1] for c in cells)
            bx1 = max(c[0] + c[2] for c in cells)
            by1 = max(c[1] + c[3] for c in cells)
            bbox = [bx0, by0, bx1 - bx0, by1 - by0]
        else:
            bbox = [int(x), int(y), int(w), int(h)]
        tables.append({"bbox": bbox, "cells": sorted_rows})

    if prefer_inner:
        return [
            inner for i, inner in enumerate(tables)
            if not any(
                j != i
                and inner["bbox"][0] <= other["bbox"][0]
                and inner["bbox"][1] <= other["bbox"][1]
                and inner["bbox"][0] + inner["bbox"][2] >= other["bbox"][0] + other["bbox"][2]
                and inner["bbox"][1] + inner["bbox"][3] >= other["bbox"][1] + other["bbox"][3]
                for j, other in enumerate(tables)
            )
        ]

    return [
        outer for i, outer in enumerate(tables)
        if not any(
            j != i
            and inner["bbox"][0] <= outer["bbox"][0]
            and inner["bbox"][1] <= outer["bbox"][1]
            and inner["bbox"][0] + inner["bbox"][2] >= outer["bbox"][0] + outer["bbox"][2]
            and inner["bbox"][1] + inner["bbox"][3] >= outer["bbox"][1] + outer["bbox"][3]
            for j, inner in enumerate(tables)
        )
    ]


def extract_native_table_page(job: tuple) -> dict:
    import numpy as np
    import pypdfium2 as pdfium

    source, number, output, source_sha = job
    path = Path(output) / f"page-{number:04}.json"
    signature = checkpoint_key(source_sha, number, {"native_tables": 2, "dpi": 300, "renderer": version("pypdfium2")})
    if path.exists() and json.loads(path.read_text(encoding="utf-8")).get("checkpoint_key") == signature:
        return {"page": number, "cached": True}
    scale = 300 / 72
    with pdfium.PdfDocument(source) as document:
        page = document[number - 1]
        textpage = page.get_textpage()
        bitmap = page.render(scale=scale)
        image = bitmap.to_pil().convert("L")
        tables = detect_ruled_tables(np.array(image))
        height = page.get_size()[1]
        for table in tables:
            table["rows"] = []
            for cells in table["cells"]:
                row = []
                for x, y, w, h in cells:
                    text = textpage.get_text_bounded(x / scale, height - (y+h) / scale, (x+w) / scale, height - y / scale)
                    row.append({"text": text.replace("\r\n", "\n").replace("\r", "\n"),
                                "bbox": [round(x/scale, 2), round(y/scale, 2), round((x+w)/scale, 2), round((y+h)/scale, 2)]})
                table["rows"].append(row)
            del table["cells"]
        image.close()
        bitmap.close()
        textpage.close()
        page.close()
    write_json(path, {"source": Path(source).name, "source_sha256": source_sha, "page": number,
                      "tables": tables, "checkpoint_key": signature})
    return {"page": number, "cached": False, "tables": len(tables)}


def inventory_sources(input_root: Path) -> dict:
    import pypdfium2 as pdfium

    root = input_root.resolve(strict=True)
    files = []
    errors = []
    audio = []
    for path in sorted(root.rglob("*")):
        if not path.is_file() or path.suffix.lower() not in {".pdf", ".mp3", ".heic"}:
            continue
        entry = {"file": path.relative_to(root).as_posix(), "bytes": path.stat().st_size, "sha256": file_hash(path)}
        if path.suffix.lower() == ".pdf":
            with pdfium.PdfDocument(path) as document:
                entry["pages"] = len(document)
        files.append(entry)
    audio_root = root / "AUDIO"
    for test_number in range(1, 11):
        directory = audio_root / f"Test {test_number}"
        try:
            group = validate_audio_ranges(list(directory.glob("*.mp3")), test_number)
            for row in group:
                row["file"] = Path(row["file"]).relative_to(root).as_posix()
            audio.extend(group)
        except ValueError as error:
            errors.append({"test": test_number, "message": str(error)})
    counts = {suffix: sum(Path(row["file"]).suffix.lower() == suffix for row in files) for suffix in (".pdf", ".mp3", ".heic")}
    if counts != {".pdf": 23, ".mp3": 540, ".heic": 10}:
        errors.append({"message": "unexpected source counts", "actual": counts})
    return {"schema_version": 1, "source_root": str(root), "files": files, "audio": audio, "counts": counts, "errors": errors}


def ocr_page(image_path: Path, languages: str = "eng", *, executable: Path, psm: int = 3) -> dict:
    env = {**os.environ, "OMP_THREAD_LIMIT": "1"}
    with tempfile.TemporaryDirectory(prefix="ets-ocr-") as temporary:
        target = Path(temporary) / "page"
        command = [str(executable), str(image_path), str(target), "--tessdata-dir", str(executable.parent / "tessdata"),
                   "-l", languages, "--psm", str(psm), "txt", "tsv"]
        result = subprocess.run(command, capture_output=True, encoding="utf-8", env=env, timeout=180)
        if result.returncode:
            raise RuntimeError(f"Tesseract failed for {image_path.name}: {result.stderr.strip()}")
        tsv = target.with_suffix(".tsv").read_text(encoding="utf-8")
        return {"text": target.with_suffix(".txt").read_text(encoding="utf-8"), "words": parse_tsv(tsv), "raw_tsv": tsv}


def extract_one(job: tuple) -> dict:
    import pypdfium2 as pdfium

    source, number, output, source_sha, config, executable = job
    output = Path(output)
    checkpoint = output / f"page-{number:04}.json"
    signature = checkpoint_key(source_sha, number, config)
    if checkpoint.exists():
        saved = json.loads(checkpoint.read_text(encoding="utf-8"))
        if saved.get("checkpoint_key") == signature:
            return {"page": number, "method": saved["method"], "cached": True}
    with pdfium.PdfDocument(source) as document:
        page = document[number - 1]
        textpage = page.get_textpage()
        native = textpage.get_text_bounded()
        page_width, page_height = page.get_size()
        if len(native.strip()) > 100:
            rectangles = []
            for index in range(textpage.count_rects()):
                left, bottom, right, top = textpage.get_rect(index)
                text = textpage.get_text_bounded(left, bottom, right, top)
                rectangles.append({"text": text, "bbox": [left, page_height - top, right, page_height - bottom]})
            data = {"method": "native", "text": native, "rectangles": rectangles, "width": page_width, "height": page_height}
        else:
            output.mkdir(parents=True, exist_ok=True)
            image_path = output / f"page-{number:04}.png"
            bitmap = page.render(scale=config["dpi"] / 72)
            image = bitmap.to_pil().convert("RGB")
            image.save(image_path)
            width, height = image.size
            image.close()
            bitmap.close()
            data = ocr_page(image_path, config["language"], executable=Path(executable))
            (output / f"page-{number:04}.tsv").write_text(data.pop("raw_tsv"), encoding="utf-8")
            data.update(method="tesseract", width=width, height=height, image=image_path.name)
        textpage.close()
        page.close()
    data.update(source=Path(source).name, source_sha256=source_sha, page=number, engine=config, checkpoint_key=signature)
    write_json(checkpoint, data)
    return {"page": number, "method": data["method"], "cached": False}


def extract_pages(input_pdf: Path, pages: list[int], output_dir: Path, *, executable: Path,
                  dpi: int = 300, languages: str = "eng", workers: int = 2) -> list[dict]:
    import pypdfium2 as pdfium

    source = input_pdf.resolve(strict=True)
    output = output_dir.resolve()
    if output == source.parent or source.parent in output.parents:
        raise ValueError("output must be outside source directory")
    executable = executable.resolve(strict=True)
    result = subprocess.run([str(executable), "--version"], capture_output=True, encoding="utf-8", check=True)
    engine_version = result.stdout.splitlines()[0]
    packs = {lang: file_hash(executable.parent / "tessdata" / f"{lang}.traineddata") for lang in languages.split("+")}
    config = {"engine": engine_version, "renderer": version("pypdfium2"), "extractor": 1,
              "dpi": dpi, "language": languages, "packs": packs, "psm": 3}
    with pdfium.PdfDocument(source) as document:
        total = len(document)
    selected = sorted(set(pages or range(1, total + 1)))
    if not selected or min(selected) < 1 or max(selected) > total:
        raise ValueError(f"page outside 1..{total}")
    if workers not in (1, 2) or dpi not in (200, 300):
        raise ValueError("use 1–2 workers and 200/300 DPI")
    source_sha = file_hash(source)
    jobs = [(str(source), page, str(output), source_sha, config, str(executable)) for page in selected]
    results = []
    with ProcessPoolExecutor(max_workers=workers) as pool:
        for result in pool.map(extract_one, jobs):
            results.append(result)
            print(f"page={result['page']} method={result['method']} cached={result['cached']}", flush=True)
    write_json(output / "manifest.json", {"source": str(source), "source_sha256": source_sha, "engine": config, "pages": results})
    return results


def ocr_cell_image(gray_crop, executable: Path, *, languages: str = "eng") -> str:
    import cv2
    from PIL import Image

    h, w = gray_crop.shape
    cleaned = gray_crop.copy()
    pad_cut = min(4, max(1, min(h, w) // 10))
    cleaned[:pad_cut, :] = 255
    cleaned[-pad_cut:, :] = 255
    cleaned[:, :pad_cut] = 255
    cleaned[:, -pad_cut:] = 255
    bordered = cv2.copyMakeBorder(cleaned, 10, 10, 10, 10, cv2.BORDER_CONSTANT, value=255)
    with tempfile.TemporaryDirectory(prefix="ets-cell-") as tmp:
        img_path = Path(tmp) / "cell.png"
        Image.fromarray(bordered).save(img_path)
        res = ocr_page(img_path, languages, executable=executable, psm=6)
    return " ".join(res["text"].split())


def _find_lc_test_starts(pages_dir: Path) -> list[int]:
    starts = []
    for p in sorted(pages_dir.glob("page-*.json")):
        d = json.loads(p.read_text(encoding="utf-8"))
        if re.search(r"(?i)\bLISTENING TEST\b", d["text"]) and re.search(r"(?i)\bPART\s*1\b", d["text"]):
            starts.append(d["page"])
    if len(starts) != 10:
        raise RuntimeError(f"Expected 10 LC PART 1 starts, got {starts}")
    return starts


def extract_lc_media(pages_dir: Path, out_images_dir: Path, out_json: Path, *, executable: Path) -> dict:
    import cv2
    import numpy as np
    from PIL import Image

    out_images_dir.mkdir(parents=True, exist_ok=True)
    starts = _find_lc_test_starts(pages_dir)
    tests_media = {}

    for t, p0 in enumerate(starts, 1):
        images = {}
        graphics = {}
        # 1. Part 1 photos: 3 pages (p0+1, p0+2, p0+3), 2 photos per page
        q_num = 1
        for offset in (1, 2, 3):
            pg = p0 + offset
            img = cv2.imread(str(pages_dir / f"page-{pg:04}.png"), cv2.IMREAD_GRAYSCALE)
            h, w = img.shape
            mask = (img < 235).astype(np.uint8) * 255
            mask[int(h * 0.86):, :] = 0
            mask[:, int(w * 0.88):] = 0
            mask = cv2.dilate(mask, np.ones((15, 15), np.uint8))
            cnt, _, stats, _ = cv2.connectedComponentsWithStats(mask)
            boxes = []
            for i in range(1, cnt):
                x, y, bw, bh, _ = map(int, stats[i])
                if bw > w * 0.25 and bh > h * 0.18:
                    boxes.append((y, x, bw, bh))
            boxes.sort()
            if len(boxes) != 2:
                raise RuntimeError(f"LC T{t:02} P1 p{pg}: expected 2 photos, got {len(boxes)}")
            for y, x, bw, bh in boxes:
                fname = f"ets2026-t{t:02}-q{q_num:03}.png"
                dest = out_images_dir / fname
                if not dest.exists():
                    crop = cv2.imread(str(pages_dir / f"page-{pg:04}.png"))[max(0, y - 6):min(h, y + bh + 6), max(0, x - 6):min(w, x + bw + 6)]
                    cv2.imwrite(str(dest), crop)
                with Image.open(dest) as im:
                    iw, ih = im.size
                images[str(q_num)] = {"filename": fname, "sha256": file_hash(dest), "bytes": dest.stat().st_size, "width": iw, "height": ih}
                q_num += 1

        # 2. Part 3 & Part 4 graphics (5 per test)
        slots = [(p0 + 7, "R", 62), (p0 + 8, "L", 65), (p0 + 8, "R", 68), (p0 + 11, "L", 95), (p0 + 11, "R", 98)]
        for pg, side, grp_start in slots:
            page_data = json.loads((pages_dir / f"page-{pg:04}.json").read_text(encoding="utf-8"))
            img = cv2.imread(str(pages_dir / f"page-{pg:04}.png"), cv2.IMREAD_GRAYSCALE)
            h, w = img.shape
            x0 = int(w * 0.04) if side == "L" else w // 2
            x1 = w // 2 if side == "L" else int(w * 0.88)
            q_words = [wd for wd in page_data["words"] if re.fullmatch(rf"{grp_start}\.?", wd["text"]) and x0 <= wd["bbox"][0] <= x1]
            y_end = min(int(h * 0.45), (min(wd["bbox"][1] for wd in q_words) - 18) if q_words else int(h * 0.42))
            y_start = int(h * 0.04)
            roi = img[y_start:y_end, x0:x1]
            tbls = detect_ruled_tables(roi)
            if tbls and len(tbls[0]["cells"]) >= 2 and len(tbls[0]["cells"][0]) >= 2:
                rows = []
                for row_cells in tbls[0]["cells"]:
                    rows.append([ocr_cell_image(roi[cy:cy + ch, cx:cx + cw], executable) for cx, cy, cw, ch in row_cells])
                headers = [c or f"Col {i+1}" for i, c in enumerate(rows[0])]
                body_rows = rows[1:]
                if body_rows and all(len(r) == len(headers) for r in body_rows):
                    graphics[str(grp_start)] = {"type": "TABLE", "body": {"headers": headers, "rows": body_rows}}
                    continue
            # Otherwise crop graphic image tightly using ink bounds above first question
            bw_mask = (roi < 225).astype(np.uint8)
            ys, xs = np.where(bw_mask > 0)
            if len(ys) == 0:
                raise RuntimeError(f"LC T{t:02} graphic {grp_start} p{pg} {side}: empty ROI")
            gy0, gy1 = max(0, int(ys.min()) - 8), min(roi.shape[0], int(ys.max()) + 8)
            gx0, gx1 = max(0, int(xs.min()) - 8), min(roi.shape[1], int(xs.max()) + 8)
            fname = f"ets2026-t{t:02}-g{grp_start:03}.png"
            dest = out_images_dir / fname
            if not dest.exists():
                full_bgr = cv2.imread(str(pages_dir / f"page-{pg:04}.png"))
                crop = full_bgr[y_start + gy0:y_start + gy1, x0 + gx0:x0 + gx1]
                cv2.imwrite(str(dest), crop)
            with Image.open(dest) as im:
                iw, ih = im.size
            graphics[str(grp_start)] = {"type": "IMAGE", "filename": fname, "sha256": file_hash(dest), "bytes": dest.stat().st_size, "width": iw, "height": ih}

        tests_media[str(t)] = {"images": images, "graphics": graphics}
        print(f"LC media T{t:02}: images={len(images)}, graphics={len(graphics)}", flush=True)

    write_json(out_json, tests_media)
    return tests_media


_DOC_KIND_MAP = [
    ("e-mail", "EMAIL"), ("email", "EMAIL"), ("letter", "LETTER"), ("memo", "MEMO"),
    ("notice", "NOTICE"), ("sign", "NOTICE"), ("announcement", "ANNOUNCEMENT"),
    ("advertisement", "ADVERTISEMENT"), ("flyer", "ADVERTISEMENT"), ("brochure", "ADVERTISEMENT"), ("coupon", "ADVERTISEMENT"),
    ("article", "ARTICLE"), ("review", "REVIEW"), ("form", "FORM"), ("checklist", "FORM"),
    ("invoice", "INVOICE"), ("receipt", "INVOICE"), ("work order", "INVOICE"), ("price list", "INVOICE"),
    ("web page", "WEB_PAGE"), ("online post", "WEB_PAGE"), ("blog post", "WEB_PAGE"),
    ("schedule", "SCHEDULE"), ("calendar", "SCHEDULE"), ("instructions", "INSTRUCTIONS"), ("directions", "INSTRUCTIONS"),
    ("information", "INFORMATION"), ("product description", "INFORMATION"), ("job description", "INFORMATION"),
    ("job posting", "INFORMATION"), ("policy", "INFORMATION"), ("booklet", "INFORMATION"), ("meeting minutes", "INFORMATION"),
]


def _doc_kind_for(desc: str) -> str:
    low = desc.lower()
    for token, kind in _DOC_KIND_MAP:
        if token in low:
            return kind
    return "OTHER"


def _split_doc_kinds(desc: str) -> list[str]:
    parts = [p.strip() for p in re.split(r",|\band\b", desc) if p.strip()]
    return [_doc_kind_for(p) for p in parts] or [_doc_kind_for(desc)]


def _join_single_col_words(words: list[dict]) -> str:
    if not words:
        return ""
    sorted_words = sorted(words, key=lambda wd: ((wd["bbox"][1] + wd["bbox"][3]) / 2.0, wd["bbox"][0]))
    lines: list[list[dict]] = []
    for wd in sorted_words:
        yc = (wd["bbox"][1] + wd["bbox"][3]) / 2.0
        if not lines or abs(yc - sum((w["bbox"][1] + w["bbox"][3]) / 2.0 for w in lines[-1]) / len(lines[-1])) > 16:
            lines.append([wd])
        else:
            lines[-1].append(wd)
    line_records = []
    for ln in lines:
        ln.sort(key=lambda w: w["bbox"][0])
        y0 = min(w["bbox"][1] for w in ln)
        text = " ".join(w["text"] for w in ln).strip()
        if text:
            line_records.append((y0, text))
    if not line_records:
        return ""
    gaps = [line_records[i + 1][0] - line_records[i][0] for i in range(len(line_records) - 1) if 20 < line_records[i + 1][0] - line_records[i][0] < 120]
    normal_gap = sorted(gaps)[len(gaps) // 2] if gaps else 46
    para_factor = 1.28 if normal_gap >= 75 else 1.42
    out = [line_records[0][1]]
    for i in range(1, len(line_records)):
        dy = line_records[i][0] - line_records[i - 1][0]
        sep = "\n\n" if dy > normal_gap * para_factor else " "
        out.append(sep + line_records[i][1])
    return "".join(out)


def _words_to_paragraphs(words: list[dict], *, split_columns: bool = False) -> str:
    if not words:
        return ""
    if split_columns and len(words) >= 30:
        x0 = min(wd["bbox"][0] for wd in words)
        x1 = max(wd["bbox"][2] for wd in words)
        mid = (x0 + x1) / 2.0
        y0 = min(wd["bbox"][1] for wd in words)
        head_words = [wd for wd in words if wd["bbox"][1] <= y0 + 70 and wd["bbox"][0] < mid < wd["bbox"][2]]
        head_y_end = max((wd["bbox"][3] for wd in head_words), default=y0 - 1)
        head_words = [wd for wd in words if wd["bbox"][1] <= head_y_end + 8] if head_words else []
        body_words = [wd for wd in words if wd["bbox"][1] > head_y_end + 8] if head_words else words
        cross = [wd for wd in body_words if wd["bbox"][0] < mid - 12 and wd["bbox"][2] > mid + 12]
        left = [wd for wd in body_words if (wd["bbox"][0] + wd["bbox"][2]) / 2.0 < mid]
        right = [wd for wd in body_words if (wd["bbox"][0] + wd["bbox"][2]) / 2.0 >= mid]
        if len(cross) <= 2 and len(left) >= 12 and len(right) >= 12:
            ly0, ly1 = min(w["bbox"][1] for w in left), max(w["bbox"][3] for w in left)
            ry0, ry1 = min(w["bbox"][1] for w in right), max(w["bbox"][3] for w in right)
            overlap = min(ly1, ry1) - max(ly0, ry0)
            if overlap > min(ly1 - ly0, ry1 - ry0) * 0.4:
                parts = [_join_single_col_words(wlist) for wlist in (head_words, left, right) if wlist]
                return "\n\n".join(p for p in parts if p)
    return _join_single_col_words(words)


def _find_outer_boxes(gray) -> list[list[int]]:
    import cv2
    import numpy as np

    h, w = gray.shape
    bw = (gray < 210).astype(np.uint8) * 255
    bw = cv2.morphologyEx(bw, cv2.MORPH_CLOSE, np.ones((3, 3), np.uint8))
    cnt, _, stats, _ = cv2.connectedComponentsWithStats(bw)
    cands = []
    for i in range(1, cnt):
        x, y, cw, ch, _ = map(int, stats[i])
        if cw > w * 0.42 and ch > 160 and 150 < y < h - 220:
            cands.append([x, y, cw, ch])
    outer = [
        c for i, c in enumerate(cands)
        if not any(
            j != i and o[0] <= c[0] and o[1] <= c[1]
            and o[0] + o[2] >= c[0] + c[2] and o[1] + o[3] >= c[1] + c[3]
            for j, o in enumerate(cands)
        )
    ]
    return sorted(outer, key=lambda c: (c[1], c[0]))


def _erase_outer_border_cc(gray):
    import cv2
    import numpy as np

    work = gray.copy()
    bh, bw_px = work.shape
    bw = (work < 200).astype(np.uint8)
    cnt, labels, stats, _ = cv2.connectedComponentsWithStats(bw)
    for i in range(1, cnt):
        _, _, cw, ch, _ = map(int, stats[i])
        if cw > bw_px * 0.7 and ch > bh * 0.7:
            work[labels == i] = 255
    work[:8, :] = 255
    work[-8:, :] = 255
    work[:, :8] = 255
    work[:, -8:] = 255
    return work


def _detect_chat_bubbles(gray_box) -> list[tuple[int, int, int, int]]:
    import cv2
    import numpy as np

    bh, bw_px = gray_box.shape
    white = (gray_box > 235).astype(np.uint8) * 255
    white = cv2.morphologyEx(white, cv2.MORPH_CLOSE, np.ones((5, 5), np.uint8))
    cnt, _, stats, _ = cv2.connectedComponentsWithStats(white)
    bubbles = []
    for i in range(1, cnt):
        x, y, cw, ch, area = map(int, stats[i])
        is_full_bg = cw > bw_px * 0.92 and ch > bh * 0.88
        touches_outer_edge = x <= 4 or y <= 4 or (x + cw) >= bw_px - 4 or (y + ch) >= bh - 4
        if not is_full_bg and not touches_outer_edge and cw > bw_px * 0.35 and 35 <= ch < bh * 0.85 and area >= 5000:
            bubbles.append((x, y, cw, ch))
    bubbles.sort(key=lambda b: b[1])
    return bubbles


def _ocr_chat_bubbles(gray_box, executable: Path, *, chat_channel: str = "ONLINE_CHAT") -> str | None:
    import cv2
    from PIL import Image
    from normalize_ets2026 import parse_chat_messages

    bh, bw_px = gray_box.shape
    bubbles = _detect_chat_bubbles(gray_box)
    if len(bubbles) < 2:
        return None
    parts = []
    with tempfile.TemporaryDirectory(prefix="ets-chat-") as tmp:
        tmp_dir = Path(tmp)
        for bi, (bx, by, cw, ch) in enumerate(bubbles):
            crop = gray_box[min(bh, by + 6):max(by + 7, by + ch - 6), min(bw_px, bx + 10):max(bx + 11, bx + cw - 10)]
            if crop.size == 0:
                return None
            crop2 = cv2.resize(crop, None, fx=2, fy=2, interpolation=cv2.INTER_CUBIC)
            p = tmp_dir / f"b{bi}.png"
            Image.fromarray(crop2).save(p)
            ocr_b = ocr_page(p, "eng", executable=executable, psm=6)
            txt = re.sub(r"\s+", " ", ocr_b["text"]).strip()
            if not txt:
                return None
            parsed_b = parse_chat_messages(txt, channel=chat_channel)
            if not parsed_b["messages"]:
                return None
            parts.append(txt)
    joined = "\n\n".join(parts)
    parsed_all = parse_chat_messages(joined, channel=chat_channel)
    if len(parsed_all["messages"]) < len(bubbles):
        return None
    return joined


def _detect_p6_blanks(gray_box) -> list[list[int]]:
    import cv2
    import numpy as np

    h, w = gray_box.shape
    bw = (gray_box < 200).astype(np.uint8)
    cnt, _, stats, _ = cv2.connectedComponentsWithStats(bw)
    dashes = [
        stats[i] for i in range(1, cnt)
        if 3 <= stats[i, 2] <= 60 and 2 <= stats[i, 3] <= 14
        and 15 < stats[i, 0] < w - 15 and 15 < stats[i, 1] < h - 15
    ]
    dashes.sort(key=lambda s: (int(s[0]), int(s[1])))
    clusters = []
    for s in dashes:
        x, y, cw, ch, _ = map(int, s)
        for cl in clusters:
            if abs(y - cl[1]) <= 8 and cl[0] - 8 <= x <= cl[0] + cl[2] + 25:
                new_x0 = min(cl[0], x)
                new_x1 = max(cl[0] + cl[2], x + cw)
                cl[0] = new_x0
                cl[2] = new_x1 - new_x0
                cl[4] += 1
                break
        else:
            clusters.append([x, y, cw, ch, 1])
    blanks = [
        cl for cl in clusters
        if cl[4] >= 4 and 45 <= cl[2] <= 220
        and bw[cl[1] + 6:min(h, cl[1] + 80), max(0, cl[0] - 15):min(w, cl[0] + cl[2] + 15)].sum() > 60
    ]
    return sorted(blanks, key=lambda cl: (round(cl[1] / 35), cl[0]))


def _is_directions_box(box: list[int], words: list[dict]) -> bool:
    bx, by, cw, ch = box
    if by >= 550 or ch >= 600:
        return False
    box_words = [
        wd["text"]
        for wd in words
        if bx <= wd["bbox"][0] <= bx + cw and by <= wd["bbox"][1] <= by + ch
    ]
    head_text = " ".join(box_words[:30]).lower()
    return any("Directions:" in wt for wt in box_words[:20]) and (
        any(wt == "PART" for wt in box_words[:10])
        or "texts that follow" in head_text
        or "you will read" in head_text
    )


def _extract_email_header_from_text(text: str) -> tuple[dict | None, str]:
    header = {}
    rest_lines = []
    in_header = True
    skipped = 0
    split_hdr_re = re.compile(r"(?i)(?<!\S)(?=(?:To|From|Cc|Date|Subject)\s*(?::|\|+))")
    hdr_line_re = re.compile(r"^(To|From|Cc|Date|Subject)\s*(?::\s*(?:[|]+\s*)*|[|]+\s*)(.*)$", re.I)
    for para in text.split("\n\n"):
        lines = []
        for raw_ln in para.splitlines():
            if in_header:
                parts = [p.strip() for p in split_hdr_re.split(raw_ln) if p.strip()]
                lines.extend(parts or [raw_ln])
            else:
                lines.append(raw_ln)
        new_lines = []
        for ln in lines:
            stripped = ln.strip()
            m = hdr_line_re.match(stripped) if in_header else None
            if m:
                val = re.sub(r"\s*[|]+$", "", m[2].strip())
                if val:
                    header[m[1].lower()] = val
            elif in_header and not header and skipped < 2 and len(stripped) < 35 and not re.search(r"[.?!]", stripped):
                skipped += 1
            else:
                in_header = False
                new_lines.append(ln)
        if new_lines:
            rest_lines.append("\n".join(new_lines))
    if len(header) >= 2:
        return header, "\n\n".join(rest_lines)
    return None, text


def _detect_horizontal_table_bands(gray, words: list[dict]) -> dict | None:
    import cv2
    import numpy as np

    if len(words) < 6:
        return None
    h, w = gray.shape
    bw = (gray < 205).astype(np.uint8) * 255
    horiz = cv2.morphologyEx(bw, cv2.MORPH_OPEN, cv2.getStructuringElement(cv2.MORPH_RECT, (max(80, int(w * 0.5)), 1)))
    cnt, _, stats, _ = cv2.connectedComponentsWithStats(horiz)
    ys = sorted(int(stats[i, 1] + stats[i, 3] // 2) for i in range(1, cnt) if stats[i, 2] >= w * 0.5 and 20 < stats[i, 1] < h - 20)
    merged_ys: list[int] = []
    for y in ys:
        if not merged_ys or y - merged_ys[-1] > 18:
            merged_ys.append(y)
    if len(merged_ys) < 3:
        return None
    best = None
    for idx in range(len(merged_ys) - 2):
        r0, r1, r2 = merged_ys[idx], merged_ys[idx + 1], merged_ys[idx + 2]
        hdr_words = [wd for wd in words if r0 < (wd["bbox"][1] + wd["bbox"][3]) / 2.0 < r1]
        body_words = [wd for wd in words if r1 < (wd["bbox"][1] + wd["bbox"][3]) / 2.0 < r2]
        if len(hdr_words) >= 2 and len(body_words) >= 4:
            best = (r0, r1, r2, hdr_words, body_words)
            break
    if not best:
        return None
    r0, r1, r2, hdr_words, body_words = best
    # Infer vertical column intervals via projection gaps across all table words
    all_tbl_words = hdr_words + body_words
    x_occ = np.zeros(w, dtype=np.uint8)
    for wd in all_tbl_words:
        x_occ[max(0, wd["bbox"][0]):min(w, wd["bbox"][2])] = 1
    col_bounds = []
    in_col = False
    start_x = 0
    gap = 0
    for x in range(w):
        if x_occ[x]:
            if not in_col:
                start_x = x
                in_col = True
            gap = 0
        elif in_col:
            gap += 1
            if gap > 45:
                col_bounds.append((start_x, x - gap))
                in_col = False
    if in_col:
        col_bounds.append((start_x, w))
    if len(col_bounds) < 2:
        return None

    def assign_row_cols(row_wds: list[dict]) -> list[str]:
        cols = [[] for _ in col_bounds]
        for wd in sorted(row_wds, key=lambda x: x["bbox"][0]):
            xc = (wd["bbox"][0] + wd["bbox"][2]) / 2.0
            ci = min(range(len(col_bounds)), key=lambda idx: 0 if col_bounds[idx][0] <= xc <= col_bounds[idx][1] else min(abs(xc - col_bounds[idx][0]), abs(xc - col_bounds[idx][1])))
            cols[ci].append(wd["text"])
        return [" ".join(c).strip() for c in cols]

    def group_lines(wds: list[dict]) -> list[list[dict]]:
        lines: list[list[dict]] = []
        for wd in sorted(wds, key=lambda x: ((x["bbox"][1] + x["bbox"][3]) / 2.0, x["bbox"][0])):
            yc = (wd["bbox"][1] + wd["bbox"][3]) / 2.0
            if not lines or abs(yc - sum((x["bbox"][1] + x["bbox"][3]) / 2.0 for x in lines[-1]) / len(lines[-1])) > 22:
                lines.append([wd])
            else:
                lines[-1].append(wd)
        return lines

    headers = [c or f"Col {i+1}" for i, c in enumerate(assign_row_cols(hdr_words))]
    rows = [assign_row_cols(ln) for ln in group_lines(body_words)]
    rows = [r for r in rows if any(r)]
    if len(rows) < 2:
        return None
    title_words = [wd for wd in words if wd["bbox"][3] < r0 - 4]
    result: dict = {"headers": headers, "rows": rows, "y_band": (r0, r2)}
    if title_words and len(title_words) <= 20:
        result["title"] = _join_single_col_words(title_words).replace("\n\n", " / ")
    return result


def _normalize_ruled_table(cells: list[list[list[int]]], rows_txt: list[list[str]]) -> dict | None:
    if sum(1 for row in cells if len(row) >= 2) < 2:
        return None
    first_multi = next(i for i, row in enumerate(cells) if len(row) >= 2)
    title_rows = rows_txt[:first_multi]
    data_cells = cells[first_multi:]
    data_rows = rows_txt[first_multi:]
    if len(data_rows) < 2:
        return None
    ncols = max(len(r) for r in data_rows)
    if ncols < 2:
        return None
    raw_hdr = data_rows[0] + [""] * (ncols - len(data_rows[0]))
    headers = [c or f"Col {i+1}" for i, c in enumerate(raw_hdr)]
    body_rows = [r + [""] * (ncols - len(r)) for r in data_rows[1:]]
    if not body_rows:
        return None
    body: dict = {"headers": headers, "rows": body_rows}
    erase_cells = [c for row in data_cells for c in row]
    if len(title_rows) == 1 and len(title_rows[0]) == 1:
        t_text = title_rows[0][0].strip()
        if t_text and len(t_text) <= 180 and "\n" not in t_text:
            body["title"] = t_text
            erase_cells = [c for row in cells for c in row]
    return {"body": body, "erase_cells": erase_cells}


def _extract_box_materials(gray_box, *, is_p6: bool, default_kind: str, is_chat: bool, chat_channel: str, executable: Path) -> list[dict]:
    import cv2
    from PIL import Image
    from normalize_ets2026 import build_rich_text_body, parse_chat_messages

    work = gray_box.copy()
    bh, bw_px = work.shape
    header: dict | None = None
    tables_out: list[dict] = []

    if not is_p6:
        for tbl in detect_ruled_tables(work, min_cols=2, prefer_inner=True):
            tx, ty, tw, th = tbl["bbox"]
            cells = tbl["cells"]
            if sum(1 for r in cells if len(r) >= 2) < 2:
                continue
            # Ignore scroll-frame containers wrapping a giant pane alongside a narrow scrollbar cell
            if any(
                any(c[2] > bw_px * 0.75 and c[3] > bh * 0.45 for c in row) and any(c[2] < 80 for c in row)
                for row in cells if len(row) >= 2
            ):
                continue
            rows_txt = [[ocr_cell_image(work[cy:cy + ch, cx:cx + cw], executable) for cx, cy, cw, ch in row] for row in cells]
            is_email_hdr = all(len(r) == 2 for r in rows_txt) and sum(
                1 for r in rows_txt if re.match(r"^(to|from|cc|date|subject|attachment)\s*:?$", r[0].strip(), re.I)
            ) >= 2
            if is_email_hdr:
                hdr = {}
                for k, v in rows_txt:
                    kl = re.sub(r"[:\s]+$", "", k.strip().lower())
                    if kl in {"to", "from", "cc", "date", "subject"} and v.strip():
                        parts = [
                            p.strip()
                            for p in re.split(r"(?i)(?<!\S)(?=(?:To|From|Cc|Date|Subject)\s*:)", v.strip())
                            if p.strip()
                        ]
                        first_val = re.sub(r"(?i)^(?:to|from|cc|date|subject)\s*:\s*", "", parts[0]).strip()
                        if first_val:
                            hdr[kl] = first_val
                        for extra in parts[1:]:
                            em = re.match(r"^(To|From|Cc|Date|Subject)\s*:\s*(.+)$", extra, re.I)
                            if em and em[2].strip():
                                hdr[em[1].lower()] = em[2].strip()
                if hdr:
                    header = hdr
                    work[max(0, ty - 2):min(bh, ty + th + 2), max(0, tx - 2):min(bw_px, tx + tw + 2)] = 255
                continue
            norm_tbl = _normalize_ruled_table(cells, rows_txt)
            if norm_tbl:
                tables_out.append({"material_type": "TABLE", "body": norm_tbl["body"], "y": ty})
                for cx, cy, cw, ch in norm_tbl["erase_cells"]:
                    work[max(0, cy - 3):min(bh, cy + ch + 3), max(0, cx - 3):min(bw_px, cx + cw + 3)] = 255

    work = _erase_outer_border_cc(work)
    extra_words = []
    if is_p6:
        blanks = _detect_p6_blanks(work)
        if len(blanks) == 4:
            for idx, (bx, by, blw, _, _) in enumerate(blanks, 1):
                work[max(0, by - 8):min(bh, by + 12), max(0, bx - 4):min(bw_px, bx + blw + 2)] = 255
                work[min(bh, by + 12):min(bh, by + 62), max(0, bx - 6):min(bw_px, bx + blw + 8)] = 255
                extra_words.append({"text": f"{{{{blank:b{idx}}}}}", "bbox": [bx, max(0, by - 14), bx + blw, by + 10]})

    expected_chat_bubbles = _detect_chat_bubbles(gray_box) if (is_chat and not is_p6) else []
    if is_chat and not is_p6:
        bubble_text = _ocr_chat_bubbles(gray_box, executable, chat_channel=chat_channel)
        if bubble_text:
            chat = parse_chat_messages(bubble_text, channel=chat_channel)
            if len(chat["messages"]) >= max(2, len(expected_chat_bubbles)):
                return [{"material_type": "CHAT", "body": chat}]

    with tempfile.TemporaryDirectory(prefix="ets-box-") as tmp:
        p = Path(tmp) / "box.png"
        Image.fromarray(work).save(p)
        ocr = ocr_page(p, "eng", executable=executable, psm=6)
    all_words = ocr["words"] + extra_words
    if not is_p6 and not is_chat and not tables_out and default_kind in {"OTHER", "SCHEDULE", "INVOICE", "FORM"}:
        horiz_tbl = _detect_horizontal_table_bands(work, all_words)
        if horiz_tbl:
            y_band = horiz_tbl.pop("y_band")
            tables_out.append({"material_type": "TABLE", "body": horiz_tbl, "y": y_band[0]})
            all_words = [wd for wd in all_words if wd["bbox"][1] > y_band[1] + 4]
    text = _words_to_paragraphs(all_words)

    if is_chat and not is_p6:
        chat = parse_chat_messages(text, channel=chat_channel)
        if len(expected_chat_bubbles) >= 2 and len(chat["messages"]) < len(expected_chat_bubbles):
            import warnings
            warnings.warn(
                f"Chat completeness mismatch: detected {len(expected_chat_bubbles)} bubbles but parsed {len(chat['messages'])} messages; needs review.",
                RuntimeWarning,
                stacklevel=2,
            )
        if len(chat["messages"]) >= 2:
            return [{"material_type": "CHAT", "body": chat}]

    if not header and default_kind == "EMAIL":
        parsed_hdr, rest = _extract_email_header_from_text(text)
        if parsed_hdr:
            header, text = parsed_hdr, rest

    mats = []
    if text.strip():
        kind = "EMAIL" if header else default_kind
        mats.append({"material_type": "RICH_TEXT", "body": build_rich_text_body(kind, text, header=header)})
    for tbl_item in tables_out:
        mats.append({"material_type": "TABLE", "body": tbl_item["body"]})
    return mats


def _collect_unboxed_y_ranges(boxes: list[list[int]], y_min: int, y_max: int) -> list[tuple[int, int]]:
    gaps = []
    cur_y = y_min
    for _, by, _, ch in sorted(boxes, key=lambda b: b[1]):
        if by - 12 - cur_y >= 100:
            gaps.append((cur_y, by - 12))
        cur_y = max(cur_y, by + ch + 12)
    if y_max - cur_y >= 100:
        gaps.append((cur_y, y_max))
    return gaps


def _extract_rc_test_worker(job: tuple) -> dict:
    import cv2
    from normalize_ets2026 import build_rich_text_body

    t, s_pg, e_pg, pages_dir_str, out_file_str, exe_str = job
    pages_dir = Path(pages_dir_str)
    out_file = Path(out_file_str)
    executable = Path(exe_str)

    if out_file.exists():
        saved = json.loads(out_file.read_text(encoding="utf-8"))
        if saved.get("schema_version") == 1 and len(saved.get("groups", [])) == 19:
            return {"test": t, "groups": 19, "cached": True}

    hdrs = []
    page_cache = {}
    for pg in range(s_pg, e_pg + 1):
        d = json.loads((pages_dir / f"page-{pg:04}.json").read_text(encoding="utf-8"))
        page_cache[pg] = d
        for m in re.finditer(r"(?i)Questions?\s*(\d{3})\s*[-–—]\s*(\d{3})\s*refer\s+to\s+(?:the\s+following\s+)?([^\n.]+)", d["text"]):
            hdrs.append((pg, int(m[1]), int(m[2]), m[3].strip()))
    if len(hdrs) != 19:
        raise RuntimeError(f"RC T{t:02}: expected 19 group headers, got {len(hdrs)}")

    groups_out = []
    for idx, (start_pg, a, z, desc) in enumerate(hdrs):
        if idx + 1 < len(hdrs):
            end_pg = hdrs[idx + 1][0] - 1
        else:
            q_pages = [p for p in range(start_pg, e_pg + 1) if re.search(rf"(?m)(?:^|\s){z}\.", page_cache[p]["text"])]
            end_pg = max(q_pages) if q_pages else e_pg
        part = 6 if a < 147 else 7
        kinds = _split_doc_kinds(desc)
        is_chat = "chat" in desc.lower() or "text message" in desc.lower() or "text-message" in desc.lower()
        chat_channel = "TEXT_MESSAGE" if "text" in desc.lower() else "ONLINE_CHAT"
        raw_mats = []
        kind_idx = 0

        for pg in range(start_pg, end_pg + 1):
            pdata = page_cache[pg]
            if re.search(r"(?i)NO\s+TEST\s+MATERIAL|TEST\s+\d+", pdata["text"]) and len(pdata["words"]) < 30:
                continue
            img = cv2.imread(str(pages_dir / f"page-{pg:04}.png"), cv2.IMREAD_GRAYSCALE)
            h, w = img.shape
            boxes = _find_outer_boxes(img)
            filtered_boxes = [box for box in boxes if not _is_directions_box(box, pdata["words"])]

            hdr_words = [wd for wd in pdata["words"] if "Questions" in wd["text"] and wd["bbox"][1] < h * 0.3]
            dir_bottoms = [b[1] + b[3] for b in boxes if _is_directions_box(b, pdata["words"])]
            y_min = max([int(h * 0.06)] + [wd["bbox"][3] + 12 for wd in hdr_words] + [db + 12 for db in dir_bottoms])
            q_words = [
                wd for wd in pdata["words"]
                if wd["bbox"][1] > y_min
                and any(re.fullmatch(rf"{qn}\.", wd["text"]) for qn in range(a, z + 1))
                and not any(bx <= wd["bbox"][0] <= bx + cw and by <= wd["bbox"][1] <= by + ch for bx, by, cw, ch in filtered_boxes)
            ]
            y_max = (min(wd["bbox"][1] for wd in q_words) - 18) if q_words else int(h * 0.86)

            slices: list[tuple[int, str, object]] = []
            for box in filtered_boxes:
                slices.append((box[1], "box", box))
            for gy0, gy1 in _collect_unboxed_y_ranges(boxes, y_min, y_max):
                slices.append((gy0, "gap", (gy0, gy1)))
            slices.sort(key=lambda item: item[0])

            for _, kind_tag, payload in slices:
                if kind_tag == "box":
                    bx, by, cw, ch = payload
                    dkind = kinds[min(kind_idx, len(kinds) - 1)]
                    mats = _extract_box_materials(
                        img[by:by + ch, bx:bx + cw],
                        is_p6=(part == 6),
                        default_kind=dkind,
                        is_chat=is_chat,
                        chat_channel=chat_channel,
                        executable=executable,
                    )
                    raw_mats.extend(mats)
                    kind_idx += 1
                else:
                    gy0, gy1 = payload
                    stim_words = [wd for wd in pdata["words"] if gy0 <= wd["bbox"][1] <= gy1 and wd["bbox"][0] < w * 0.88]
                    if len(stim_words) < 12:
                        continue
                    text = _words_to_paragraphs(stim_words, split_columns=True)
                    if text.strip() and not re.match(r"^\d{3}\.", text.strip()):
                        dkind = kinds[min(kind_idx, len(kinds) - 1)]
                        raw_mats.append({"material_type": "RICH_TEXT", "body": build_rich_text_body(dkind, text)})
                        kind_idx += 1

        # Merge consecutive CHAT materials across page breaks if split
        merged_mats = []
        for mat in raw_mats:
            if merged_mats and mat["material_type"] == "CHAT" and merged_mats[-1]["material_type"] == "CHAT":
                prev_msgs = merged_mats[-1]["body"]["messages"]
                for m_item in mat["body"]["messages"]:
                    m_copy = dict(m_item)
                    m_copy["anchor"] = f"m{len(prev_msgs) + 1}"
                    prev_msgs.append(m_copy)
            else:
                merged_mats.append(mat)

        final_mats = []
        for pos, mat in enumerate(merged_mats, 1):
            final_mats.append({
                "material_key": f"doc{pos}",
                "material_type": mat["material_type"],
                "visibility": "BEFORE_SUBMIT",
                "position": pos,
                "body": mat["body"],
            })
        groups_out.append({
            "questions": list(range(a, z + 1)),
            "part": part,
            "desc": desc,
            "pages": list(range(start_pg, end_pg + 1)),
            "materials": final_mats,
        })

    write_json(out_file, {"schema_version": 1, "test_number": t, "groups": groups_out})
    return {"test": t, "groups": len(groups_out), "cached": False}


def _find_rc_test_ranges(pages_dir: Path) -> list[tuple[int, int]]:
    starts = []
    ans_page = None
    for p in sorted(pages_dir.glob("page-*.json")):
        d = json.loads(p.read_text(encoding="utf-8"))
        if re.search(r"(?i)\bREADING TEST\b", d["text"]) and re.search(r"(?i)\bPART\s*5\b", d["text"]):
            starts.append(d["page"])
        if ans_page is None and d["page"] > 280 and re.search(r"(?i)\bANSWERS\b", d["text"]):
            ans_page = d["page"]
    if len(starts) != 10:
        raise RuntimeError(f"Expected 10 RC test starts, got {starts}")
    ranges = []
    for i, s in enumerate(starts):
        e = (starts[i + 1] - 1) if i + 1 < len(starts) else (ans_page - 1 if ans_page else 299)
        ranges.append((s, e))
    return ranges


def extract_rc_stimuli(pages_dir: Path, out_dir: Path, *, executable: Path, workers: int = 2) -> list[dict]:
    out_dir.mkdir(parents=True, exist_ok=True)
    ranges = _find_rc_test_ranges(pages_dir)
    jobs = [
        (t, s_pg, e_pg, str(pages_dir), str(out_dir / f"test-{t:02}.json"), str(executable))
        for t, (s_pg, e_pg) in enumerate(ranges, 1)
    ]
    results = []
    with ProcessPoolExecutor(max_workers=workers) as pool:
        for res in pool.map(_extract_rc_test_worker, jobs):
            print(f"RC stimuli T{res['test']:02}: groups={res['groups']} cached={res['cached']}", flush=True)
            results.append(res)
    return results


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)
    inventory = commands.add_parser("inventory")
    inventory.add_argument("source", type=Path)
    inventory.add_argument("--output", type=Path, required=True)
    extract = commands.add_parser("extract")
    extract.add_argument("pdf", type=Path)
    extract.add_argument("--output", type=Path, required=True)
    extract.add_argument("--tesseract", type=Path, required=True)
    extract.add_argument("--pages", type=int, nargs="*", default=[])
    extract.add_argument("--workers", type=int, default=2)
    extract.add_argument("--language", default="eng")
    lc_media = commands.add_parser("lc-media")
    lc_media.add_argument("--pages", type=Path, required=True)
    lc_media.add_argument("--images", type=Path, required=True)
    lc_media.add_argument("--output", type=Path, required=True)
    lc_media.add_argument("--tesseract", type=Path, required=True)
    rc_stimuli = commands.add_parser("rc-stimuli")
    rc_stimuli.add_argument("--pages", type=Path, required=True)
    rc_stimuli.add_argument("--output", type=Path, required=True)
    rc_stimuli.add_argument("--tesseract", type=Path, required=True)
    rc_stimuli.add_argument("--workers", type=int, default=2)
    args = parser.parse_args()
    if args.command == "inventory":
        source = args.source.resolve(strict=True)
        destination = args.output.resolve()
        if destination == source or source in destination.parents:
            parser.error("inventory output must be outside source directory")
        report = inventory_sources(source)
        write_json(destination, report)
        print(json.dumps({"counts": report["counts"], "audio_records": len(report["audio"]), "errors": report["errors"]}))
        if report["errors"]:
            raise SystemExit(1)
    elif args.command == "lc-media":
        extract_lc_media(args.pages, args.images, args.output, executable=args.tesseract.resolve(strict=True))
    elif args.command == "rc-stimuli":
        extract_rc_stimuli(args.pages, args.output, executable=args.tesseract.resolve(strict=True), workers=args.workers)
    else:
        extract_pages(args.pdf, args.pages, args.output, executable=args.tesseract, workers=args.workers, languages=args.language)


if __name__ == "__main__":
    main()
