"""Chuẩn hóa có provenance; mục thiếu/xung đột thành lỗi, không tự đoán."""

from __future__ import annotations

import argparse
import hashlib
import json
import math
import re
import struct
import sys
from pathlib import Path

from extract_ets2026 import file_hash, write_json


def sanitize_plain_text(text: str) -> str:
    # Tesseract TSV has ten integer columns followed by confidence, before the word.
    cleaned = re.sub(r"\b[1-5](?:\s+\d+){9}\s+(?:-1|\d+\.\d+)(?![\d.])\s*", "", text)
    cleaned = cleaned.replace("\x02", "-")
    cleaned = re.sub(r"[\x00-\x08\x0B\x0C\x0E-\x1F\x7F]", "", cleaned)
    cleaned = re.sub(r"<([A-Za-z0-9._+-]+)\s*@\s*([A-Za-z0-9.-]+)>?", r"(\1@\2)", cleaned)
    return re.sub(r"<(?=\s*/?\s*[a-zA-Z!])", "‹", cleaned)


def plain(text: str) -> str:
    return " ".join(sanitize_plain_text(text).split())


def part_for(number: int) -> int:
    if not 1 <= number <= 200:
        raise ValueError("question number outside 1..200")
    return next(part for part, end in enumerate((6, 31, 70, 100, 130, 146, 200), 1) if number <= end)


def split_options(text: str) -> tuple[str, list[dict]]:
    matches = list(re.finditer(r"(?:\(([ABCD])\)|(?<=\s)([ABCD])\))\s*", text))
    if not matches:
        matches = list(re.finditer(r"(?:^|(?<=\s))([ABCD])\.\s+", text))
    if not matches:
        return plain(text), []
    prompt = plain(text[:matches[0].start()])
    options = []
    for index, match in enumerate(matches):
        end = matches[index+1].start() if index+1 < len(matches) else len(text)
        label = match[1] or match[2]
        options.append({"label": label, "text": plain(text[match.end():end])})
    return prompt, options


def selected_keys(text: str) -> set[str]:
    keys = set(re.findall(r"(?i)\bchọn\s*(?:đáp án\s*)?[:：]?\s*\(?([A-D])\)?\b", text))
    keys.update(re.findall(r"(?i)đáp án đúng\s*[:：]?\s*\(?([A-D])\)?\b", text))
    first = re.match(r"^\s*\(?([A-D])\)?(?:[.\n\r]|\s*$)", text)
    if first:
        keys.add(first[1])
    return {key.upper() for key in keys}


def split_numbered(text: str, allowed: set[int]) -> tuple[str, dict[int, str]]:
    caps = "A-ZĐÀÁẢÃẠĂẮẰẲẴẶÂẤẦẨẪẬÈÉẺẼẸÊẾỀỂỄỆÌÍỈĨỊÒÓỎÕỌÔỐỒỔỖỘƠỚỜỞỠỢÙÚỦŨỤƯỨỪỬỮỰỲÝỶỸỴ"
    pattern = (
        rf"(?<![\d\w])(\d{{1,3}})\s*[.:](?=\s|[A-Z])\s*"
        rf"|(?:^|(?<=[.?!)]\s))(\d{{1,3}})\s+(?=[{caps}])"
        rf"|(?<![\d\w])(\d)\s+(\d)\s*[.:]\s*"
    )
    matches = []
    for match in re.finditer(pattern, text, re.MULTILINE):
        if match[1] is not None:
            num = int(match[1])
        elif match[2] is not None:
            num = int(match[2])
        else:
            num = int(match[3] + match[4])
        if num in allowed:
            matches.append((num, match))
    if not matches:
        return text, {}
    pieces = {}
    for index, (number, match) in enumerate(matches):
        end = matches[index+1][1].start() if index+1 < len(matches) else len(text)
        pieces[number] = pieces.get(number, "") + "\n" + text[match.end():end]
    return text[:matches[0][1].start()], pieces


def collect_native_questions(pages: list[dict], section: str) -> dict:
    if section not in {"lc", "rc"}:
        raise ValueError("section must be lc/rc")
    count = 4 if section == "lc" else 3
    questions = {}
    groups = {}
    issues = []
    previous = None
    prev_body = None
    prev_trans = None
    columns = None
    active_group = None

    def append_question(number, body, key_text, explanation, provenance):
        nonlocal previous
        if number not in questions:
            questions[number] = {"number": number, "part": part_for(number), "body": "", "key_text": "",
                                 "explanation": "", "provenance": []}
        question = questions[number]
        question["body"] += "\n" + body
        question["key_text"] += "\n" + key_text
        question["explanation"] += "\n" + explanation
        question["provenance"].append(provenance)
        previous = number

    for page in sorted(pages, key=lambda item: item["page"]):
        for table in page["tables"]:
            candidates = [row for row in table["rows"] if len(row) == count and (re.fullmatch(r"\s*\d{1,3}[.:]?\s*", row[0]["text"]) or row[0]["text"].strip() == "STT")]
            if candidates:
                columns = [(cell["bbox"][0], cell["bbox"][2]) for cell in candidates[0]]
            for raw_row in table["rows"]:
                if len(raw_row) == 1:
                    previous = None
                    continue
                two_column = section == "rc" and len(raw_row) == 2
                inline_number = re.match(r"^\s*(\d{3})[.:]\s*", raw_row[0]["text"]) if two_column else None
                if inline_number:
                    row = [{"text": inline_number[1]}, {"text": raw_row[0]["text"][inline_number.end():]}, raw_row[1]]
                elif two_column and previous and (raw_row[0]["text"].strip() or raw_row[1]["text"].strip()):
                    row = [{"text": ""}, raw_row[0], raw_row[1]]
                elif len(raw_row) == count:
                    row = raw_row
                elif columns:
                    row = [{"text": "", "bbox": [left, 0, right, 0]} for left, right in columns]
                    for cell in raw_row:
                        left, _, right, _ = cell["bbox"]
                        owners = [i for i, (a, b) in enumerate(columns) if min(b, right) - max(a, left) > min(b-a, right-left) * 0.7]
                        if len(owners) == 1:
                            row[owners[0]]["text"] += "\n" + cell["text"]
                else:
                    continue
                label, body = (row[i]["text"].strip() for i in (0, 1))
                provenance = {"source": page["source"], "sha256": page["source_sha256"], "page": page["page"],
                              "bbox": [min(c["bbox"][0] for c in raw_row), min(c["bbox"][1] for c in raw_row),
                                       max(c["bbox"][2] for c in raw_row), max(c["bbox"][3] for c in raw_row)]}
                if label == "STT":
                    continue
                if section == "rc":
                    explanation = row[2]["text"].strip()
                    match = re.fullmatch(r"(\d{3})[.:]?(?:\s+([ABCD]))?", label)
                    number = int(match[1]) if match else None
                    if number and 101 <= number <= 200:
                        append_question(number, body, ((match[2] or "") + "\n" + explanation), explanation, provenance)
                    elif not label and previous and (body or explanation):
                        append_question(previous, body, explanation, explanation, provenance)
                else:
                    key_text, translation = row[2]["text"].strip(), row[3]["text"].strip()
                    single = re.fullmatch(r"(\d{1,2})[.:]?", label)
                    grouped = re.fullmatch(r"(\d{2,3})\s*[-–]\s*(\d{2,3})", label)
                    if single and 1 <= int(single[1]) <= 31:
                        append_question(int(single[1]), body, key_text, translation, provenance)
                    elif grouped or (not label and active_group is not None):
                        start, end = (int(grouped[1]), int(grouped[2])) if grouped else (active_group, active_group+2)
                        if start < 32 or end > 100 or end-start != 2:
                            issues.append({"code": "GROUP_RANGE", "source": provenance, "label": label})
                            continue
                        if grouped:
                            prev_body = None
                            prev_trans = None
                        active_group = start
                        group = groups.setdefault(start, {"questions": list(range(start, end+1)), "transcript": "", "translation": "", "provenance": [], "key_text": ""})
                        group["key_text"] += "\n" + key_text
                        prefix, bodies = split_numbered(body, set(group["questions"]))
                        translated_prefix, translations = split_numbered(translation, set(group["questions"]))
                        if prev_body in group["questions"] and prefix.strip():
                            append_question(prev_body, prefix, "", "", provenance)
                            prefix = ""
                        if prev_trans in group["questions"] and translated_prefix.strip():
                            append_question(prev_trans, "", "", translated_prefix, provenance)
                            translated_prefix = ""
                        group["transcript"] += "\n" + prefix
                        group["translation"] += "\n" + translated_prefix
                        group["provenance"].append(provenance)
                        keys = {int(n): key for n, key in re.findall(r"(\d{2,3})\s*[.:]?\s*\(?([ABCD])\)?\b", group["key_text"])}
                        for number in sorted(bodies.keys() | translations.keys()):
                            body_part = bodies.get(number, "")
                            trans_part = translations.get(number, "")
                            append_question(number, body_part, keys.get(number, ""), trans_part, provenance)
                            if number in bodies:
                                prev_body = number
                            if number in translations:
                                prev_trans = number
                    elif not label and previous and previous <= 31 and (body or translation):
                        append_question(previous, body, key_text, translation, provenance)
    for number, question in sorted(questions.items()):
        prompt, options = split_options(question.pop("body"))
        keys = selected_keys(question.pop("key_text").strip())
        question.update(source_prompt=prompt, options=options, correct_letter=next(iter(keys)) if len(keys) == 1 else None,
                        explanation=question["explanation"].strip())
        expected = 3 if question["part"] == 2 else 4
        if len(options) != expected or [o["label"] for o in options] != list("ABCD"[:expected]) or any(not o["text"] for o in options):
            issues.append({"code": "OPTION_COUNT", "question": number, "labels": [o["label"] for o in options]})
        if len(keys) != 1:
            issues.append({"code": "CONFLICTING_KEY" if keys else "MISSING_KEY", "question": number, "keys": sorted(keys)})
        if not question["explanation"]:
            issues.append({"code": "MISSING_EXPLANATION", "question": number})
    for group in groups.values():
        group["transcript"] = group["transcript"].strip()
        group["translation"] = group["translation"].strip()
        del group["key_text"]
    expected_numbers = set(range(1, 101) if section == "lc" else range(101, 201))
    missing = sorted(expected_numbers - questions.keys())
    if missing:
        issues.append({"code": "MISSING_QUESTIONS", "numbers": missing})
    return {"questions": list(sorted(questions.values(), key=lambda q: q["number"])), "groups": list(groups.values()), "issues": issues}


def order_two_column_words(words: list[dict], page_width: float) -> list[dict]:
    mid = page_width / 2.0
    left = [w for w in words if (w["bbox"][0] + w["bbox"][2]) / 2.0 < mid]
    right = [w for w in words if (w["bbox"][0] + w["bbox"][2]) / 2.0 >= mid]
    sort_key = lambda w: (round(w["bbox"][1] / 12), w["bbox"][0])
    return sorted(left, key=sort_key) + sorted(right, key=sort_key)


def _normalize_speaker_label(raw: str, accents: dict[str, str] | None = None) -> str:
    label = raw.strip()
    if re.fullmatch(r"(?:N|[MW]-(?:Am|Br|Cn|Au))", label):
        return label
    if accents and label in accents:
        return accents[label]
    if label.startswith("W"):
        return "W-Br" if label == "W2" else "W-Am"
    if label.startswith("M"):
        return "M-Cn" if label == "M2" else "M-Am"
    return "N"


def parse_transcript_segments(text: str, accents: dict[str, str] | None = None) -> list[dict]:
    cleaned = sanitize_plain_text(text).strip()
    cleaned = re.sub(r"^(?:[MW]-(?:Am|Br|Cn|Au)(?:\s*/\s*[MW]-(?:Am|Br|Cn|Au))*)\s*", "", cleaned)
    # Match speaker turn markers like W:, M:, W1:, M2:, or W / M before a capital or quote or question num
    pattern = re.compile(r"(?:^|(?<=\s))([MW][12]?)\s*(?::\s*|\s+(?=[A-Z\"\'\d]))")
    matches = list(pattern.finditer(cleaned))
    if not matches:
        content = plain(cleaned)
        return [{"speaker": _normalize_speaker_label("M", accents), "text": content}] if content else []
    segments = []
    for idx, m in enumerate(matches):
        end = matches[idx + 1].start() if idx + 1 < len(matches) else len(cleaned)
        body = plain(cleaned[m.end():end])
        if body:
            segments.append({"speaker": _normalize_speaker_label(m[1], accents), "text": body})
    return segments


def _extract_insert_sentence(prompt: str) -> tuple[str, str]:
    clean_prompt = plain(prompt)
    m = re.search(r'"([^"]{5,1000})"\s*$', clean_prompt)
    if not m:
        m = re.search(r"“([^”]{5,1000})”\s*$", clean_prompt)
    if m:
        return clean_prompt, plain(m[1])
    return clean_prompt, ""


def _apply_corrections(test_number: int, questions: dict[int, dict], groups: dict[int, dict], corrections: dict) -> None:
    for entry in corrections.get("questions", []):
        if entry.get("test") != test_number:
            continue
        q = questions.get(entry["number"])
        if q is None:
            continue
        for field, val in entry.get("set", {}).items():
            q[field] = val
    for entry in corrections.get("groups", []):
        if entry.get("test") != test_number:
            continue
        g = groups.get(entry["start"])
        if g is None:
            continue
        for field, val in entry.get("set", {}).items():
            g[field] = val


def normalize_test(test_number: int, pages: dict, media: dict, corrections: dict) -> dict:
    lc_data = pages["lc"]
    rc_data = pages["rc"]
    questions = {}
    for raw_q in lc_data["questions"] + rc_data["questions"]:
        q = dict(raw_q)
        q["source_prompt"] = sanitize_plain_text(q.get("source_prompt", ""))
        q["explanation"] = sanitize_plain_text(q.get("explanation", ""))
        q["options"] = [{"label": o["label"], "text": sanitize_plain_text(o["text"])} for o in q.get("options", [])]
        questions[q["number"]] = q

    groups = {}
    for raw_g in lc_data.get("groups", []):
        g = dict(raw_g)
        g["part"] = 3 if g["questions"][0] < 71 else 4
        groups[g["questions"][0]] = g
    def _sanitize_tree(val: object) -> object:
        if isinstance(val, str):
            return sanitize_plain_text(val)
        if isinstance(val, list):
            return [_sanitize_tree(x) for x in val]
        if isinstance(val, dict):
            return {k: _sanitize_tree(v) for k, v in val.items()}
        return val

    for raw_g in rc_data.get("groups", []):
        g = dict(raw_g)
        if "materials" in g:
            g["materials"] = _sanitize_tree(g["materials"])
        groups[g["questions"][0]] = g

    _apply_corrections(test_number, questions, groups, corrections or {})
    for g in groups.values():
        if "materials" in g:
            g["materials"] = _sanitize_tree(g["materials"])

    audio_map = media.get("audio", {})
    image_map = media.get("images", {})
    graphic_map = media.get("graphics", {})

    for num, q in questions.items():
        q["external_key"] = f"ets2026-t{test_number:02}-q{num:03}"
        if num in audio_map:
            q["audio"] = audio_map[num]
        if num in image_map:
            q["image"] = image_map[num]

    for start, g in groups.items():
        g["external_key"] = f"ets2026-t{test_number:02}-g{start:03}"
        if start in audio_map:
            g["audio"] = audio_map[start]
        if start in graphic_map:
            gfx = graphic_map[start]
            if isinstance(gfx, dict) and gfx.get("type") == "TABLE":
                g["table"] = gfx["body"]
            else:
                g["image"] = gfx

    return {
        "schema_version": 1,
        "test_number": test_number,
        "questions": [questions[n] for n in sorted(questions)],
        "groups": [groups[k] for k in sorted(groups)],
    }


def _has_unsafe_text(value: object) -> bool:
    if isinstance(value, str):
        if re.search(r"</?[a-zA-Z][a-zA-Z0-9-]*(?:[\s/][^>]*)?>|<!--|<!doctype", value, re.I):
            return True
        if re.search(r"<\s*[a-zA-Z]", value):
            return True
        if re.search(r"[\x00-\x08\x0B\x0C\x0E-\x1F\x7F]", value):
            return True
        return False
    if isinstance(value, list):
        return any(_has_unsafe_text(v) for v in value)
    if isinstance(value, dict):
        return any(_has_unsafe_text(v) for v in value.values())
    return False


def validate_test(test: dict) -> list[dict]:
    issues = []

    def add(code: str, field: str, source: object = None, severity: str = "BLOCKING") -> None:
        issues.append({"code": code, "field": field, "source": source, "severity": severity})

    q_map = {q["number"]: q for q in test.get("questions", [])}
    missing = sorted(set(range(1, 201)) - q_map.keys())
    if missing:
        add("MISSING_QUESTIONS", "questions", {"missing": missing})

    part_counts = {1: 6, 2: 25, 3: 39, 4: 30, 5: 30, 6: 16, 7: 54}
    for part, expected_count in part_counts.items():
        actual = sum(1 for q in q_map.values() if q.get("part") == part)
        if actual != expected_count:
            add("PART_COUNT", f"part.{part}", {"expected": expected_count, "actual": actual})

    for num, q in sorted(q_map.items()):
        prov = q.get("provenance", [])
        expected_opts = 3 if q.get("part") == 2 else 4
        opts = q.get("options", [])
        if len(opts) != expected_opts or [o.get("label") for o in opts] != list("ABCD"[:expected_opts]) or any(not o.get("text") for o in opts):
            add("OPTION_COUNT", f"questions.{num}.options", prov)
        if q.get("key_conflict"):
            add("CONFLICTING_KEY", f"questions.{num}.correct_letter", prov)
        elif q.get("correct_letter") not in set("ABCD"[:expected_opts]):
            add("MISSING_KEY", f"questions.{num}.correct_letter", prov)
        if not q.get("explanation", "").strip():
            add("MISSING_EXPLANATION", f"questions.{num}.explanation", prov)
        if q.get("part") == 1:
            if not q.get("image"):
                add("MISSING_IMAGE", f"questions.{num}.image", prov)
            if not q.get("audio"):
                add("MISSING_AUDIO", f"questions.{num}.audio", prov)
        if q.get("part") == 2:
            if not q.get("audio"):
                add("MISSING_AUDIO", f"questions.{num}.audio", prov)
            if not q.get("source_prompt", "").strip():
                add("MISSING_PROMPT_TRANSCRIPT", f"questions.{num}.source_prompt", prov)
        if _has_unsafe_text(q.get("source_prompt", "")) or _has_unsafe_text(q.get("explanation", "")) or _has_unsafe_text(opts):
            add("UNSAFE_TEXT", f"questions.{num}", prov)

    for g in test.get("groups", []):
        part = g["part"]
        qnums = g["questions"]
        field = f"groups.{qnums[0]}"
        if part in (3, 4):
            if not g.get("audio"):
                add("MISSING_AUDIO", f"{field}.audio", g.get("provenance"))
            segs = parse_transcript_segments(g.get("transcript", ""), g.get("accents"))
            if not segs:
                add("MISSING_TRANSCRIPT", f"{field}.transcript", g.get("provenance"))
            elif part == 3:
                speakers = {s["speaker"] for s in segs if s["speaker"].startswith(("M-", "W-"))}
                if len(speakers) not in (2, 3):
                    add("INVALID_SPEAKER_COUNT", f"{field}.transcript", {"speakers": sorted(speakers)})
        if part in (6, 7):
            mats = g.get("materials", [])
            if not mats:
                add("MISSING_MATERIALS", f"{field}.materials")
            blanks = []
            inserts = []
            for m in mats:
                if _has_unsafe_text(m.get("body")):
                    add("UNSAFE_TEXT", f"{field}.materials.{m.get('material_key')}")
                mtype = m.get("material_type")
                body = m.get("body", {})
                if mtype == "TABLE":
                    headers = body.get("headers", [])
                    rows = body.get("rows", [])
                    if not headers or not rows or any(len(r) != len(headers) for r in rows):
                        add("INVALID_TABLE", f"{field}.materials.{m.get('material_key')}")
                elif mtype == "CHAT":
                    msgs = body.get("messages", [])
                    if len(msgs) < 2 or any(not m_item.get("author") or not m_item.get("text") for m_item in msgs):
                        add("INVALID_CHAT", f"{field}.materials.{m.get('material_key')}")
                elif mtype == "RICH_TEXT":
                    for blk in body.get("blocks", []):
                        for inl in blk.get("inlines", []):
                            if inl.get("type") == "blank":
                                blanks.append(inl.get("blank_key"))
                            elif inl.get("type") == "insert":
                                inserts.append(inl.get("position"))
            if part == 6 and (len(blanks) != 4 or set(blanks) != {"b1", "b2", "b3", "b4"}):
                add("INVALID_PART6_BLANKS", f"{field}.materials", {"blanks": blanks})
            if any("[1]" in q_map.get(n, {}).get("source_prompt", "") or "positions marked" in q_map.get(n, {}).get("source_prompt", "").lower() for n in qnums):
                if len(inserts) != 4 or set(inserts) != {1, 2, 3, 4}:
                    add("INVALID_PART7_INSERTS", f"{field}.materials", {"inserts": inserts})
    return issues


def export_question_bank(test: dict) -> dict:
    q_map = {q["number"]: q for q in test["questions"]}
    grouped_nums = {n for g in test["groups"] for n in g["questions"]}
    items = []

    def child_payload(
        q: dict,
        part: int,
        blank_key: str | None = None,
        insert_doc_key: str | None = None,
        *,
        has_graphic: bool = False,
    ) -> dict:
        prompt_text = plain(q.get("source_prompt", ""))
        item = {
            "options": [plain(o["text"]) for o in q["options"]],
            "correct": q["correct_letter"],
            "explanation": sanitize_plain_text(q["explanation"]).strip(),
        }
        if part == 6:
            item["blank_key"] = blank_key
        else:
            is_insert = part == 7 and ("[1]" in prompt_text or "positions marked" in prompt_text.lower())
            if is_insert:
                full_p, sent = _extract_insert_sentence(prompt_text)
                item["prompt"] = full_p
                item["question_kind"] = "INSERTION_POSITION"
                item["insert_sentence"] = sent or full_p
                if insert_doc_key:
                    item["refs"] = [{"material_key": insert_doc_key}]
            else:
                item["prompt"] = prompt_text
                if part in (3, 4) and has_graphic and "graphic" in prompt_text.lower():
                    item["question_kind"] = "GRAPHIC"
                elif part == 7 and re.search(r"\b(NOT|EXCEPT)\b", prompt_text):
                    item["question_kind"] = "NOT_EXCEPT"
        return item

    ordered_entries: list[tuple[int, dict]] = []

    # Standalone questions (Part 1, 2, 5)
    for num in sorted(q_map):
        if num in grouped_nums:
            continue
        q = q_map[num]
        part = q["part"]
        if part == 1:
            speaker = _normalize_speaker_label(q.get("speaker", "W-Am"), q.get("accents"))
            item = {
                "external_key": q["external_key"],
                "part": 1,
                "audio": q["audio"],
                "image": q["image"],
                "image_alt": q.get("image_alt") or f"TOEIC Test {test['test_number']} Question {num}",
                "options": [{"text": plain(o["text"]), "speaker": speaker} for o in q["options"]],
                "correct": q["correct_letter"],
                "explanation": sanitize_plain_text(q["explanation"]).strip(),
            }
            if q.get("audio_seconds"):
                item["audio_seconds"] = int(q["audio_seconds"])
            ordered_entries.append((num, item))
        elif part == 2:
            accents = q.get("accents") or {}
            q_spk = _normalize_speaker_label(q.get("prompt_speaker", "W-Am"), accents)
            o_spk = _normalize_speaker_label(q.get("option_speaker", "M-Cn"), accents)
            item = {
                "external_key": q["external_key"],
                "part": 2,
                "audio": q["audio"],
                "question": {"speaker": q_spk, "text": plain(q["source_prompt"])},
                "options": [{"text": plain(o["text"]), "speaker": o_spk} for o in q["options"]],
                "correct": q["correct_letter"],
                "explanation": sanitize_plain_text(q["explanation"]).strip(),
            }
            if q.get("audio_seconds"):
                item["audio_seconds"] = int(q["audio_seconds"])
            ordered_entries.append((num, item))
        else:
            ordered_entries.append((num, {
                "external_key": q["external_key"],
                "part": 5,
                "prompt": plain(q["source_prompt"]),
                "options": [plain(o["text"]) for o in q["options"]],
                "correct": q["correct_letter"],
                "explanation": sanitize_plain_text(q["explanation"]).strip(),
            }))

    # Groups (Part 3, 4, 6, 7)
    for g in test["groups"]:
        part = g["part"]
        qnums = g["questions"]
        if part in (3, 4):
            segs = parse_transcript_segments(g.get("transcript", ""), g.get("accents"))
            has_graphic = bool(g.get("table") or g.get("image"))
            grp = {
                "external_key": g["external_key"],
                "part": part,
                "title": f"Questions {qnums[0]}-{qnums[-1]}",
                "audio": g["audio"],
                "transcript": segs,
                "children": [child_payload(q_map[n], part, has_graphic=has_graphic) for n in qnums],
            }
            if g.get("audio_seconds"):
                grp["audio_seconds"] = int(g["audio_seconds"])
            if g.get("table"):
                grp["table"] = g["table"]
            elif g.get("image"):
                grp["image"] = g["image"]
                grp["image_alt"] = g.get("image_alt") or f"TOEIC Test {test['test_number']} Graphic {qnums[0]}-{qnums[-1]}"
            ordered_entries.append((qnums[0], grp))
        else:
            mats = g["materials"]
            insert_doc_key = None
            for m in mats:
                if m.get("material_type") == "RICH_TEXT":
                    for blk in m.get("body", {}).get("blocks", []):
                        if any(inl.get("type") == "insert" for inl in blk.get("inlines", [])):
                            insert_doc_key = m["material_key"]
                            break
            first_doc_key = mats[0]["material_key"] if mats else None
            children = []
            for idx, n in enumerate(qnums, 1):
                ch = child_payload(
                    q_map[n],
                    part,
                    blank_key=f"b{idx}" if part == 6 else None,
                    insert_doc_key=insert_doc_key,
                )
                if "refs" not in ch and first_doc_key:
                    ch["refs"] = [{"material_key": first_doc_key}]
                children.append(ch)
            ordered_entries.append((qnums[0], {
                "external_key": g["external_key"],
                "part": part,
                "title": g.get("title") or f"Questions {qnums[0]}-{qnums[-1]}",
                "materials": mats,
                "children": children,
            }))

    ordered_entries.sort(key=lambda pair: pair[0])
    return {"schema_version": 1, "items": [entry for _, entry in ordered_entries]}


def _text_to_inlines(paragraph: str, *, allow_inserts: bool = True) -> list[dict]:
    token_re = re.compile(r"\{\{blank:(b[1-9])\}\}" + (r"|\[([1-4])\]" if allow_inserts else ""))
    inlines = []
    pos = 0
    for m in token_re.finditer(paragraph):
        if m.start() > pos:
            chunk = plain(paragraph[pos:m.start()])
            if chunk:
                inlines.append({"type": "text", "text": chunk})
        if m.group(1):
            inlines.append({"type": "blank", "blank_key": m.group(1)})
        elif m.lastindex and m.lastindex >= 2 and m.group(2):
            inlines.append({"type": "insert", "position": int(m.group(2))})
        pos = m.end()
    if pos < len(paragraph):
        chunk = plain(paragraph[pos:])
        if chunk:
            inlines.append({"type": "text", "text": chunk})
    return inlines


def build_rich_text_body(
    document_kind: str,
    text: str,
    *,
    title: str | None = None,
    header: dict | None = None,
    allow_inserts: bool | None = None,
) -> dict:
    cleaned = sanitize_plain_text(text).strip()
    if allow_inserts is None:
        allow_inserts = all(f"[{k}]" in cleaned for k in (1, 2, 3, 4))
    blocks = []
    for para in re.split(r"\n\s*\n", cleaned):
        if not para.strip():
            continue
        inlines = _text_to_inlines(para, allow_inserts=allow_inserts)
        if inlines:
            blocks.append({"type": "paragraph", "inlines": inlines})
    if not blocks:
        blocks.append({"type": "paragraph", "inlines": [{"type": "text", "text": plain(cleaned) or "Document text."}]})
    body: dict = {"document_kind": document_kind, "blocks": blocks}
    if title and plain(title):
        body["title"] = plain(title)[:200]
    if header:
        clean_header = {}
        for k in ("from", "to", "cc", "subject", "date"):
            v = header.get(k)
            if v and plain(str(v)):
                clean_header[k] = plain(str(v))[:100 if k == "date" else 300]
        if clean_header:
            body["header"] = clean_header
    return body


def _normalize_clock_time(raw: str) -> str:
    val = re.sub(r"(?i)\s*a\.?\s*m\.?", " A.M.", plain(raw))
    val = re.sub(r"(?i)\s*p\.?\s*m\.?", " P.M.", val)
    return plain(val)


def _fix_chat_pronoun_i(text: str) -> str:
    # Fix OCR pipe '|' misread for standalone English pronoun 'I' in chat prose only
    verb_pat = (
        r"(?:have|had|has|am|was|were|will|would|can|could|shall|should|may|might|must|"
        r"do|did|don't|didn't|won't|can't|collected|think|know|see|want|need|like|love|"
        r"hope|mean|feel|got|get|went|go|came|come|made|make|took|take|found|find|saw|"
        r"told|tell|asked|ask|heard|hear|called|call|sent|send|wrote|write|read|met|"
        r"meet|left|leave|worked|work|lived|live|stayed|stay|started|start|tried|try|"
        r"used|use|bought|buy|brought|bring|also|just|still|already|really|actually|"
        r"recently|often|always|never|usually)"
    )
    out = re.sub(rf"(?:(?<=^)|(?<=\s))\|(?=\s+{verb_pat}\b)", "I", text)
    out = re.sub(r"(?:(?<=^)|(?<=\s))\|(?='(?:m|ve|ll|d)\b)", "I", out)
    return out


def parse_chat_messages(text: str, *, channel: str = "ONLINE_CHAT", title: str | None = None) -> dict:
    cleaned = sanitize_plain_text(text).strip()
    tok = r"(?:[A-Z]\.|[A-Z][A-Za-zÀ-ỹ0-9'’&-]*)"
    time_pat = r"((?:0?[1-9]|1[0-2]):[0-5][0-9]\s*(?:[AaPp]\.?[Mm]\.?)|(?:[01]?[0-9]|2[0-3]):[0-5][0-9])"
    hdr_re = re.compile(
        rf"(?:^|(?<=\s)|(?<=[\.\?!\"”\)\]]))\s*(?:[|,*•_+~]+\s*)*({tok}(?:\s+{tok}){{0,4}})\s*[\(\[]{time_pat}[\)\]]"
    )
    matches = list(hdr_re.finditer(cleaned))
    messages = []
    for idx, m in enumerate(matches, 1):
        end = matches[idx].start() if idx < len(matches) else len(cleaned)
        msg_text = _fix_chat_pronoun_i(plain(cleaned[m.end():end]))
        author = plain(m[1])[:100]
        if author and msg_text:
            messages.append({
                "anchor": f"m{idx}",
                "author": author,
                "time": _normalize_clock_time(m[2]),
                "text": msg_text[:2000],
            })
    result: dict = {"channel": channel, "messages": messages}
    if title and plain(title):
        result["title"] = plain(title)[:200]
    return result


def json_depth(node: object) -> int:
    if isinstance(node, dict):
        return 1 + max((json_depth(v) for v in node.values()), default=0)
    if isinstance(node, list):
        return 1 + max((json_depth(v) for v in node), default=0)
    return 0


def mp3_duration_seconds(path: Path) -> int:
    data = path.read_bytes()
    pos = 0
    if len(data) >= 10 and data[:3] == b"ID3":
        tag_size = (
            ((data[6] & 0x7F) << 21)
            | ((data[7] & 0x7F) << 14)
            | ((data[8] & 0x7F) << 7)
            | (data[9] & 0x7F)
        )
        pos = min(len(data), 10 + tag_size)

    kbps_v1 = (0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 0)
    kbps_v2 = (0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160, 0)
    sr_v1 = (44100, 48000, 32000, 0)

    total_samples = 0
    first_sr = 0
    n = len(data)
    while pos + 4 <= n:
        b0, b1, b2, b3 = data[pos], data[pos + 1], data[pos + 2], data[pos + 3]
        if b0 != 0xFF or (b1 & 0xE0) != 0xE0:
            pos += 1
            continue
        ver = (b1 >> 3) & 0x03
        layer = (b1 >> 1) & 0x03
        br_idx = (b2 >> 4) & 0x0F
        sr_idx = (b2 >> 2) & 0x03
        pad = (b2 >> 1) & 0x01
        if ver == 1 or layer != 1 or br_idx in (0, 15) or sr_idx == 3:
            pos += 1
            continue
        base_sr = sr_v1[sr_idx]
        sr = base_sr if ver == 3 else (base_sr // 2 if ver == 2 else base_sr // 4)
        kbps = kbps_v1[br_idx] if ver == 3 else kbps_v2[br_idx]
        spf = 1152 if ver == 3 else 576
        frame_len = ((144000 if ver == 3 else 72000) * kbps // sr) + pad
        if frame_len < 4 or pos + frame_len > n:
            break
        if first_sr == 0:
            first_sr = sr
            mono = ((b3 >> 6) & 0x03) == 3
            xing_off = pos + (21 if (ver == 3 and mono) else (36 if ver == 3 else (13 if mono else 21)))
            if xing_off + 12 <= pos + frame_len and data[xing_off:xing_off + 4] in (b"Xing", b"Info"):
                flags = struct.unpack(">I", data[xing_off + 4:xing_off + 8])[0]
                if flags & 1:
                    frame_cnt = struct.unpack(">I", data[xing_off + 8:xing_off + 12])[0]
                    return max(1, math.ceil((frame_cnt * spf) / sr))
        total_samples += spf
        pos += frame_len
    if first_sr > 0 and total_samples > 0:
        return max(1, math.ceil(total_samples / first_sr))
    return max(1, math.ceil((len(data) * 8) / 128000))


def load_rc_grid_keys(keys_dir: Path, test_number: int) -> dict[int, str]:
    grid_path = keys_dir / f"test-{test_number:02}-grid.json"
    if not grid_path.exists():
        return {}
    grid = json.loads(grid_path.read_text(encoding="utf-8"))
    return {
        int(e["number"]): e["letter"]
        for e in grid.get("entries", [])
        if e.get("letter") in {"A", "B", "C", "D"}
    }


def assemble_test(
    test_number: int,
    lc_draft: dict,
    rc_draft: dict,
    rc_grid_keys: dict[int, str],
    media: dict,
    rc_stimuli: dict | None,
    corrections: dict | None,
) -> dict:
    rc_copy = json.loads(json.dumps(rc_draft))
    rc_q_corrections = {
        int(c["number"]): c.get("set", {})
        for c in (corrections or {}).get("questions", [])
        if c.get("test") == test_number
    }

    extra_issues = []
    for q in rc_copy.get("questions", []):
        num = q["number"]
        draft_key = q.get("correct_letter")
        grid_key = rc_grid_keys.get(num)
        override = rc_q_corrections.get(num, {})
        if "correct_letter" in override:
            q["correct_letter"] = override["correct_letter"]
        elif draft_key and grid_key and draft_key != grid_key:
            q["key_conflict"] = [draft_key, grid_key]
            q["correct_letter"] = None
            extra_issues.append({
                "code": "KEY_MISMATCH",
                "field": f"questions.{num}.correct_letter",
                "source": {"draft": draft_key, "grid": grid_key},
                "severity": "BLOCKING",
            })
        elif not draft_key and grid_key:
            q["correct_letter"] = grid_key

    if rc_stimuli:
        rc_copy["groups"] = json.loads(json.dumps(rc_stimuli.get("groups", [])))

    audio_secs = media.get("audio_seconds", {})
    canonical = normalize_test(test_number, {"lc": lc_draft, "rc": rc_copy}, media, corrections or {})
    for q in canonical["questions"]:
        if q["number"] in audio_secs:
            q["audio_seconds"] = int(audio_secs[q["number"]])
    for g in canonical["groups"]:
        start = g["questions"][0]
        if start in audio_secs:
            g["audio_seconds"] = int(audio_secs[start])

    issues = validate_test(canonical) + extra_issues
    exported = export_question_bank(canonical)
    depth = json_depth(exported)
    if depth > 10:
        issues.append({
            "code": "JSON_DEPTH_EXCEEDED",
            "field": "export",
            "source": {"depth": depth},
            "severity": "BLOCKING",
        })

    blocking = [i for i in issues if i.get("severity") == "BLOCKING"]
    return {
        "canonical": canonical,
        "export": exported,
        "export_depth": depth,
        "validation": {
            "test_number": test_number,
            "question_count": len(canonical["questions"]),
            "group_count": len(canonical["groups"]),
            "issue_count": len(issues),
            "blocking_count": len(blocking),
            "issues": issues,
        },
    }


def assemble_all(base_dir: Path) -> dict:
    inv = json.loads((base_dir / "inventory.json").read_text(encoding="utf-8"))
    source_root = Path(inv["source_root"])
    lc_media = json.loads((base_dir / "lc-media.json").read_text(encoding="utf-8"))
    corr_path = base_dir / "corrections.json"
    corrections = json.loads(corr_path.read_text(encoding="utf-8")) if corr_path.exists() else {}

    media_assets: list[dict] = []
    audio_by_test: dict[int, dict[int, str]] = {t: {} for t in range(1, 11)}
    audio_secs_by_test: dict[int, dict[int, int]] = {t: {} for t in range(1, 11)}
    for entry in inv.get("audio", []):
        t = int(entry["test"])
        qs = [int(n) for n in entry["questions"]]
        fpath = source_root / entry["file"]
        fname = fpath.name
        secs = mp3_duration_seconds(fpath)
        audio_by_test[t][qs[0]] = fname
        audio_secs_by_test[t][qs[0]] = secs
        media_assets.append({
            "kind": "AUDIO",
            "test": t,
            "questions": qs,
            "filename": fname,
            "path": str(fpath),
            "mime_type": "audio/mpeg",
            "bytes": fpath.stat().st_size,
            "sha256": file_hash(fpath),
            "duration_seconds": secs,
        })

    validations = []
    for t in range(1, 11):
        lc_draft = json.loads((base_dir / f"key-drafts/lc-{t:02}.json").read_text(encoding="utf-8"))
        rc_draft = json.loads((base_dir / f"key-drafts/rc-{t:02}.json").read_text(encoding="utf-8"))
        rc_grid = load_rc_grid_keys(base_dir / "keys-original", t)
        rc_stim = json.loads((base_dir / f"rc-stimuli/test-{t:02}.json").read_text(encoding="utf-8"))

        t_lc = lc_media[str(t)]
        images = {}
        for k, meta in t_lc.get("images", {}).items():
            images[int(k)] = meta["filename"]
            fpath = base_dir / "media/images" / meta["filename"]
            media_assets.append({
                "kind": "IMAGE",
                "test": t,
                "questions": [int(k)],
                "filename": meta["filename"],
                "path": str(fpath),
                "mime_type": "image/png",
                "bytes": meta["bytes"],
                "sha256": meta["sha256"],
                "width": meta.get("width"),
                "height": meta.get("height"),
            })
        graphics = {}
        for k, gfx in t_lc.get("graphics", {}).items():
            if gfx.get("type") == "TABLE":
                graphics[int(k)] = gfx
            else:
                graphics[int(k)] = gfx["filename"]
                fpath = base_dir / "media/images" / gfx["filename"]
                media_assets.append({
                    "kind": "IMAGE",
                    "test": t,
                    "questions": [int(k), int(k) + 1, int(k) + 2],
                    "filename": gfx["filename"],
                    "path": str(fpath),
                    "mime_type": "image/png",
                    "bytes": gfx["bytes"],
                    "sha256": gfx["sha256"],
                    "width": gfx.get("width"),
                    "height": gfx.get("height"),
                })

        media = {
            "audio": audio_by_test[t],
            "audio_seconds": audio_secs_by_test[t],
            "images": images,
            "graphics": graphics,
        }
        res = assemble_test(t, lc_draft, rc_draft, rc_grid, media, rc_stim, corrections)
        write_json(base_dir / f"canonical/test-{t:02}.json", res["canonical"])
        write_json(base_dir / f"exports/test-{t:02}.json", res["export"])
        v = dict(res["validation"])
        v["export_depth"] = res["export_depth"]
        v["export_sha256"] = hashlib.sha256(
            json.dumps(res["export"], ensure_ascii=False, sort_keys=True).encode("utf-8")
        ).hexdigest()
        validations.append(v)

    summary = {
        "schema_version": 1,
        "tests": validations,
        "total_questions": sum(v["question_count"] for v in validations),
        "total_blocking": sum(v["blocking_count"] for v in validations),
    }
    write_json(base_dir / "validation.json", summary)
    write_json(base_dir / "media-manifest.json", {"schema_version": 1, "count": len(media_assets), "assets": media_assets})
    return summary


def main() -> None:
    if len(sys.argv) > 1 and sys.argv[1] == "assemble":
        parser = argparse.ArgumentParser(description="Assemble canonical ETS 2026 datasets and exports")
        parser.add_argument("assemble")
        parser.add_argument("--base", type=Path, required=True)
        args = parser.parse_args()
        summary = assemble_all(args.base)
        print(json.dumps({
            "tests": len(summary["tests"]),
            "total_questions": summary["total_questions"],
            "total_blocking": summary["total_blocking"],
        }))
        if summary["total_blocking"]:
            raise SystemExit(1)
        return

    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--input", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    summary = []
    for directory in sorted(args.input.iterdir()):
        if not re.fullmatch(r"(?:lc|rc)-\d{2}", directory.name):
            continue
        pages = [json.loads(path.read_text(encoding="utf-8")) for path in sorted(directory.glob("page-*.json"))]
        data = collect_native_questions(pages, directory.name[:2])
        write_json(args.output / f"{directory.name}.json", data)
        summary.append({"source": directory.name, "questions": len(data["questions"]), "groups": len(data["groups"]), "issues": len(data["issues"])})
    write_json(args.output / "summary.json", summary)
    print(json.dumps(summary))


if __name__ == "__main__":
    main()
