#!/usr/bin/env python3
"""Deterministic Full Test (200 TOEIC questions, 42 groups, 775 options, 62 media) seed generator."""

from __future__ import annotations

import argparse
import json
from pathlib import Path

CREATED_BY = "e5100000-0001-4000-8000-000000000001"
BUCKET = "masterenglish-bench-seed"
TS = "TIMESTAMPTZ '2026-11-26 00:00:00+00'"
SPEAKERS = ["M-Au", "W-Am", "M-Cn", "W-Br"]


def uid(tt: int, n: int) -> str:
    return f"e5100000-00{tt:02x}-4000-8000-{n:012x}"


def sql_str(s: str) -> str:
    return "'" + s.replace("'", "''") + "'"


def sql_json(obj: object) -> str:
    return sql_str(json.dumps(obj, ensure_ascii=False, separators=(",", ":"))) + "::jsonb"


def opt_id(q_idx: int, pos: int) -> str:
    return uid(0x12, q_idx * 10 + pos)


def gmat_id(g_idx: int, pos: int) -> str:
    return uid(0x22, g_idx * 10 + pos)


def qmat_id(q_idx: int, pos: int) -> str:
    return uid(0x13, q_idx * 10 + pos)


def set_item_id(set_idx: int, pos: int) -> str:
    return uid(0x32, set_idx * 1000 + pos)


def emit_content_header(lines: list[str], item_id: str, rev_id: str, ctype: str, data: dict) -> None:
    env = {"schema_version": 1, "content_type": ctype, "data": data}
    lines.append(
        f"INSERT INTO content_items (id, content_type, created_by) VALUES ({sql_str(item_id)}, {sql_str(ctype)}, {sql_str(CREATED_BY)}) ON CONFLICT DO NOTHING;"
    )
    lines.append(
        f"INSERT INTO content_revisions (id, content_item_id, version_no, schema_version, snapshot, status, created_by, reviewed_by, reviewed_at, created_at, updated_at) "
        f"VALUES ({sql_str(rev_id)}, {sql_str(item_id)}, 1, 1, {sql_json(env)}, 'APPROVED', {sql_str(CREATED_BY)}, {sql_str(CREATED_BY)}, {TS}, {TS}, {TS}) ON CONFLICT DO NOTHING;"
    )


def emit_content_publish(lines: list[str], item_id: str, rev_id: str, media_refs: list[tuple[str, str]]) -> None:
    for media_id, role in media_refs:
        lines.append(
            f"INSERT INTO revision_media_refs (revision_id, media_id, usage_role) SELECT {sql_str(rev_id)}, {sql_str(media_id)}, {sql_str(role)} "
            f"WHERE NOT EXISTS (SELECT 1 FROM content_revisions WHERE id = {sql_str(rev_id)} AND status = 'PUBLISHED') ON CONFLICT DO NOTHING;"
        )
    lines.append(
        f"UPDATE content_revisions SET status = 'PUBLISHED', published_at = {TS} WHERE id = {sql_str(rev_id)} AND status = 'APPROVED';"
    )
    lines.append(
        f"UPDATE content_items SET published_revision_id = {sql_str(rev_id)} WHERE id = {sql_str(item_id)} AND published_revision_id IS NULL;"
    )


def build_sql() -> str:
    lines: list[str] = [
        "-- M05 Full Test benchmark & integration fixture (T7 §4.3).",
        "-- Generated deterministically by scripts/benchmark/m05_fulltest_seed.py.",
        "-- Counts: 200 questions, 42 groups, 775 options, 62 media, BENCH-FULL (200q), BENCH-P5 (30q).",
        "",
        f"INSERT INTO users (id, email, password_hash, first_name, last_name, display_name, status, email_verified_at) "
        f"VALUES ({sql_str(CREATED_BY)}, 'bench-seed@masterenglish.local', '!', 'Bench', 'Seed', 'Bench Seed', 'ACTIVE', {TS}) ON CONFLICT DO NOTHING;",
        "",
        "-- 1. Media assets (62 rows)",
    ]

    media_counter = 0

    def add_media(media_type: str, duration_ms: int | None = None) -> str:
        nonlocal media_counter
        media_counter += 1
        mid = uid(0x02, media_counter)
        sha = f"{media_counter:064x}"
        if media_type == "IMAGE":
            ext, mime, size, w, h, dur = "jpg", "image/jpeg", 48000, 1280, 853, "NULL"
        else:
            ext, mime, size, w, h, dur = "mp3", "audio/mpeg", 160000, "NULL", "NULL", str(duration_ms or 18000)
        obj_key = f"content/bench/{mid}.{ext}"
        fname = f"bench-seed-{media_counter}.{ext}"
        lines.append(
            f"INSERT INTO media_assets (id, media_type, purpose, bucket, object_key, original_filename, mime_type, file_size_bytes, duration_ms, width, height, checksum_sha256, uploaded_by, status) "
            f"VALUES ({sql_str(mid)}, {sql_str(media_type)}, 'CONTENT', {sql_str(BUCKET)}, {sql_str(obj_key)}, {sql_str(fname)}, {sql_str(mime)}, {size}, {dur}, {w}, {h}, {sql_str(sha)}, {sql_str(CREATED_BY)}, 'READY') ON CONFLICT DO NOTHING;"
        )
        return mid

    p1_photos = [add_media("IMAGE") for _ in range(6)]
    p1_audios = [add_media("AUDIO", 18000) for _ in range(6)]
    p2_audios = [add_media("AUDIO", 12000) for _ in range(25)]
    p3_audios = [add_media("AUDIO", 40000) for _ in range(13)]
    p4_audios = [add_media("AUDIO", 38000) for _ in range(10)]
    p4_graphics = [add_media("IMAGE") for _ in range(2)]
    assert media_counter == 62

    lines.append("")
    lines.append("-- 2. QUESTION_GROUP (42 groups)")

    group_specs: list[tuple[int, int, str, int, list[dict], list[tuple[str, str]]]] = []

    # Part 3: 13 groups (1..13), 3 with graphic TABLE
    for i in range(13):
        g_idx = i + 1
        audio_mid = p3_audios[i]
        mats: list[dict] = [
            {
                "material_key": "audio",
                "material_type": "AUDIO",
                "visibility": "BEFORE_SUBMIT",
                "position": 1,
                "body": {"duration_seconds": 40},
                "media_asset_id": audio_mid,
            }
        ]
        pos = 2
        if i < 3:
            mats.append(
                {
                    "material_key": "graphic",
                    "material_type": "TABLE",
                    "visibility": "BEFORE_SUBMIT",
                    "position": pos,
                    "body": {
                        "title": f"Schedule P3-{g_idx}",
                        "headers": ["Item", "Time"],
                        "rows": [["Session A", "9:00 A.M."], ["Session B", "2:00 P.M."]],
                    },
                }
            )
            pos += 1
        mats.append(
            {
                "material_key": "transcript",
                "material_type": "TRANSCRIPT",
                "visibility": "AFTER_SUBMIT",
                "position": pos,
                "body": {
                    "segments": [
                        {
                            "type": "speech",
                            "speaker": "W-Am",
                            "text": f"Conversation {g_idx} line one about the schedule.",
                        },
                        {
                            "type": "speech",
                            "speaker": "M-Cn",
                            "text": f"Conversation {g_idx} line two confirming room B.",
                        },
                    ]
                },
            }
        )
        group_specs.append((g_idx, 3, "CONVERSATION", 3, mats, [(audio_mid, "STIMULUS")]))

    # Part 4: 10 groups (14..23), 2 with graphic IMAGE
    for i in range(10):
        g_idx = 14 + i
        audio_mid = p4_audios[i]
        mats = [
            {
                "material_key": "audio",
                "material_type": "AUDIO",
                "visibility": "BEFORE_SUBMIT",
                "position": 1,
                "body": {"duration_seconds": 38},
                "media_asset_id": audio_mid,
            }
        ]
        refs = [(audio_mid, "STIMULUS")]
        pos = 2
        if i < 2:
            img_mid = p4_graphics[i]
            mats.append(
                {
                    "material_key": "graphic",
                    "material_type": "IMAGE",
                    "visibility": "BEFORE_SUBMIT",
                    "position": pos,
                    "body": {"alt_text": f"Diagram for Part 4 talk {g_idx}"},
                    "media_asset_id": img_mid,
                }
            )
            refs.append((img_mid, "STIMULUS"))
            pos += 1
        mats.append(
            {
                "material_key": "transcript",
                "material_type": "TRANSCRIPT",
                "visibility": "AFTER_SUBMIT",
                "position": pos,
                "body": {
                    "segments": [
                        {
                            "type": "speech",
                            "speaker": "N",
                            "text": f"Talk {g_idx} introduction.",
                        },
                        {
                            "type": "speech",
                            "speaker": "W-Br",
                            "text": f"Welcome to bench talk {g_idx} facility briefing.",
                        },
                    ]
                },
            }
        )
        group_specs.append((g_idx, 4, "TALK", 3, mats, refs))

    # Part 6: 4 groups (24..27), 4 questions each
    for i in range(4):
        g_idx = 24 + i
        mats = [
            {
                "material_key": "email",
                "material_type": "RICH_TEXT",
                "visibility": "BEFORE_SUBMIT",
                "position": 1,
                "body": {
                    "document_kind": "EMAIL",
                    "header": {
                        "from": f"office{g_idx}@example.test",
                        "to": "staff@example.test",
                        "subject": f"Notice {g_idx}",
                        "date": "10 June",
                    },
                    "blocks": [
                        {
                            "type": "paragraph",
                            "inlines": [
                                {"type": "text", "text": f"Document {g_idx} part one "},
                                {"type": "blank", "blank_key": "b1"},
                                {"type": "text", "text": " is ready. We expect "},
                                {"type": "blank", "blank_key": "b2"},
                                {"type": "text", "text": " approval soon. "},
                                {"type": "blank", "blank_key": "b3"},
                                {"type": "text", "text": " Please send updates "},
                                {"type": "blank", "blank_key": "b4"},
                                {"type": "text", "text": " noon."},
                            ],
                        }
                    ],
                },
            }
        ]
        group_specs.append((g_idx, 6, "TEXT_COMPLETION", 4, mats, []))

    # Part 7: 15 groups (28..42) totaling 54 questions:
    # 10 single (9 x 3 + 1 x 2 = 29), 3 double (3 x 5 = 15), 2 triple (2 x 5 = 10) => 29+15+10 = 54
    p7_counts = [3] * 9 + [2] + [5] * 3 + [5] * 2
    assert len(p7_counts) == 15 and sum(p7_counts) == 54
    for i, qcount in enumerate(p7_counts):
        g_idx = 28 + i
        if i == 0:
            mats = [
                {
                    "material_key": "chat",
                    "material_type": "CHAT",
                    "visibility": "BEFORE_SUBMIT",
                    "position": 1,
                    "body": {
                        "channel": "ONLINE_CHAT",
                        "title": "Bench P7 Team Chat 1",
                        "messages": [
                            {"anchor": "t0915", "author": "Hana Silva", "time": "9:15 A.M.", "text": "The lobby printer is free."},
                            {"anchor": "t0917", "author": "Omar Haddad", "time": "9:17 A.M.", "text": "Great, I will use it now."},
                        ],
                    },
                }
            ]
        elif i == 1:
            mats = [
                {
                    "material_key": "memo",
                    "material_type": "RICH_TEXT",
                    "visibility": "BEFORE_SUBMIT",
                    "position": 1,
                    "body": {
                        "document_kind": "MEMO",
                        "header": {"from": "Admin", "to": "All Staff", "subject": "Update", "date": "12 May"},
                        "blocks": [
                            {
                                "type": "paragraph",
                                "inlines": [
                                    {"type": "text", "text": "First paragraph sentence. "},
                                    {"type": "insert", "position": 1},
                                    {"type": "text", "text": " Second sentence. "},
                                    {"type": "insert", "position": 2},
                                    {"type": "text", "text": " Third sentence. "},
                                    {"type": "insert", "position": 3},
                                    {"type": "text", "text": " Final sentence. "},
                                    {"type": "insert", "position": 4},
                                ],
                            }
                        ],
                    },
                }
            ]
        elif i < 10:
            mats = [
                {
                    "material_key": "passage",
                    "material_type": "RICH_TEXT",
                    "visibility": "BEFORE_SUBMIT",
                    "position": 1,
                    "body": {
                        "document_kind": "ARTICLE",
                        "title": f"Article {g_idx}",
                        "blocks": [{"type": "paragraph", "inlines": [{"type": "text", "text": f"Passage content for single group {g_idx}."}]}],
                    },
                }
            ]
        elif i == 10:
            # double with CHAT (#2 CHAT)
            mats = [
                {
                    "material_key": "doc1",
                    "material_type": "RICH_TEXT",
                    "visibility": "BEFORE_SUBMIT",
                    "position": 1,
                    "body": {
                        "document_kind": "EMAIL",
                        "header": {"from": "a@example.test", "to": "b@example.test", "subject": "Order", "date": "1 June"},
                        "blocks": [{"type": "paragraph", "inlines": [{"type": "text", "text": "Please inspect order 44."}]}],
                    },
                },
                {
                    "material_key": "chat",
                    "material_type": "CHAT",
                    "visibility": "BEFORE_SUBMIT",
                    "position": 2,
                    "body": {
                        "channel": "TEXT_MESSAGE",
                        "title": "Bench P7 Team Chat 2",
                        "messages": [
                            {"anchor": "t1010", "author": "Lee", "time": "10:10 A.M.", "text": "Order 44 arrived."},
                            {"anchor": "t1012", "author": "Kim", "time": "10:12 A.M.", "text": "Thanks for checking."},
                        ],
                    },
                },
            ]
        elif i == 11:
            # double with TABLE (#1 TABLE in P7)
            mats = [
                {
                    "material_key": "doc1",
                    "material_type": "RICH_TEXT",
                    "visibility": "BEFORE_SUBMIT",
                    "position": 1,
                    "body": {
                        "document_kind": "MEMO",
                        "header": {"from": "ops@example.test", "to": "team@example.test", "subject": "Rates", "date": "2 June"},
                        "blocks": [{"type": "paragraph", "inlines": [{"type": "text", "text": "Updated service tiers follow below."}]}],
                    },
                },
                {
                    "material_key": "table1",
                    "material_type": "TABLE",
                    "visibility": "BEFORE_SUBMIT",
                    "position": 2,
                    "body": {
                        "title": "Service Rates",
                        "headers": ["Plan", "Fee"],
                        "rows": [["Basic", "$10"], ["Pro", "$25"]],
                    },
                },
            ]
        elif i == 12:
            mats = [
                {
                    "material_key": "doc1",
                    "material_type": "RICH_TEXT",
                    "visibility": "BEFORE_SUBMIT",
                    "position": 1,
                    "body": {"document_kind": "NOTICE", "title": f"Double {g_idx} A", "blocks": [{"type": "paragraph", "inlines": [{"type": "text", "text": f"Doc 1 of {g_idx}."}]}]},
                },
                {
                    "material_key": "doc2",
                    "material_type": "RICH_TEXT",
                    "visibility": "BEFORE_SUBMIT",
                    "position": 2,
                    "body": {"document_kind": "LETTER", "title": f"Double {g_idx} B", "blocks": [{"type": "paragraph", "inlines": [{"type": "text", "text": f"Doc 2 of {g_idx}."}]}]},
                },
            ]
        else:
            mats = [
                {
                    "material_key": f"doc{k}",
                    "material_type": "RICH_TEXT",
                    "visibility": "BEFORE_SUBMIT",
                    "position": k,
                    "body": {"document_kind": "ARTICLE", "title": f"Triple {g_idx} #{k}", "blocks": [{"type": "paragraph", "inlines": [{"type": "text", "text": f"Triple passage {g_idx} doc {k}."}]}]},
                }
                for k in (1, 2, 3)
            ]
        group_specs.append((g_idx, 7, "PASSAGE", qcount, mats, []))

    assert len(group_specs) == 42

    for g_idx, part, gtype, _, mats, refs in group_specs:
        gid = uid(0x20, g_idx)
        grev = uid(0x21, g_idx)
        title = f"Bench P{part} Group {g_idx}"
        gdata = {
            "category": "TOEIC",
            "part_number": part,
            "group_type": gtype,
            "title": title,
            "materials": mats,
        }
        emit_content_header(lines, gid, grev, "QUESTION_GROUP", gdata)
        emit_content_publish(lines, gid, grev, refs)
        lines.append(
            f"INSERT INTO question_groups (id, published_revision_id, category, part_number, title, group_type) "
            f"VALUES ({sql_str(gid)}, {sql_str(grev)}, 'TOEIC', {part}, {sql_str(title)}, {sql_str(gtype)}) ON CONFLICT DO NOTHING;"
        )
        for m in mats:
            role = "TRANSCRIPT" if m["material_type"] == "TRANSCRIPT" else ("EXPLANATION" if m["visibility"] == "AFTER_SUBMIT" else "STIMULUS")
            mid_sql = sql_str(m["media_asset_id"]) if "media_asset_id" in m else "NULL"
            lines.append(
                f"INSERT INTO group_materials (id, group_id, position, document_key, material_type, usage_role, media_id, body) "
                f"VALUES ({sql_str(gmat_id(g_idx, m['position']))}, {sql_str(gid)}, {m['position']}, {sql_str(m['material_key'])}, {sql_str(m['material_type'])}, {sql_str(role)}, {mid_sql}, {sql_json(m['body'])}) ON CONFLICT DO NOTHING;"
            )

    lines.append("")
    lines.append("-- 3. QUESTIONS (200 rows) + options (775) + question_materials")

    q_idx = 0
    total_options = 0
    bench_full_units: list[tuple[str, str]] = []  # ("question"|"group", uuid)
    bench_p5_qids: list[str] = []

    def emit_question(
        part: int,
        group_id: str | None,
        group_pos: int | None,
        blank_key: str | None,
        qkind: str,
        insert_sentence: str | None,
        prompt_speaker: str | None,
        prompt_transcript: str | None,
        prompt: str | None,
        opt_bodies: list[str],
        opt_speaker: str | None,
        correct_pos: int,
        explanation: str,
        refs: list[dict],
        evidence: list[dict],
        qmats: list[dict],
        rev_media_refs: list[tuple[str, str]],
    ) -> str:
        nonlocal q_idx, total_options
        q_idx += 1
        qid = uid(0x10, q_idx)
        qrev = uid(0x11, q_idx)
        options_json = []
        correct_opt_uuid = opt_id(q_idx, correct_pos)
        for pos, body in enumerate(opt_bodies, start=1):
            o = {"id": opt_id(q_idx, pos), "position": pos, "body": body}
            if opt_speaker is not None:
                o["speaker"] = opt_speaker
            options_json.append(o)
        total_options += len(options_json)
        qdata = {
            "category": "TOEIC",
            "part_number": part,
            "question_type_code": "SINGLE_CHOICE",
            "practice_mode": "STANDARD",
            "difficulty": "MEDIUM",
            "question_kind": qkind,
            "option_order": "FIXED",
            "prompt": prompt,
            "prompt_transcript": (
                {"speaker": prompt_speaker, "text": prompt_transcript}
                if prompt_speaker is not None
                else None
            ),
            "insert_sentence": insert_sentence,
            "blank_key": blank_key,
            "group": (
                {"group_id": group_id, "group_position": group_pos}
                if group_id is not None
                else None
            ),
            "options": options_json,
            "answer_key": {"correctOptionId": correct_opt_uuid},
            "explanation": explanation,
            "refs": refs,
            "evidence": evidence,
            "materials": qmats,
            "topic_ids": [],
            "word_sense_ids": [],
        }
        emit_content_header(lines, qid, qrev, "QUESTION", qdata)
        emit_content_publish(lines, qid, qrev, rev_media_refs)

        gid_sql = sql_str(group_id) if group_id is not None else "NULL"
        gpos_sql = str(group_pos) if group_pos is not None else "NULL"
        bk_sql = sql_str(blank_key) if blank_key is not None else "NULL"
        ins_sql = sql_str(insert_sentence) if insert_sentence is not None else "NULL"
        psp_sql = sql_str(prompt_speaker) if prompt_speaker is not None else "NULL"
        ptr_sql = sql_str(prompt_transcript) if prompt_transcript is not None else "NULL"
        prm_sql = sql_str(prompt) if prompt is not None else "NULL"

        lines.append(
            f"INSERT INTO questions (id, published_revision_id, category, part_number, group_id, group_position, blank_key, question_kind, insert_sentence, prompt_speaker, prompt_transcript, practice_mode, difficulty, prompt, explanation, option_order, refs, evidence) "
            f"VALUES ({sql_str(qid)}, {sql_str(qrev)}, 'TOEIC', {part}, {gid_sql}, {gpos_sql}, {bk_sql}, {sql_str(qkind)}, {ins_sql}, {psp_sql}, {ptr_sql}, 'STANDARD', 'MEDIUM', {prm_sql}, {sql_str(explanation)}, 'FIXED', {sql_json(refs)}, {sql_json(evidence)}) ON CONFLICT DO NOTHING;"
        )
        osp_sql = sql_str(opt_speaker) if opt_speaker is not None else "NULL"
        for pos, body in enumerate(opt_bodies, start=1):
            is_c = "TRUE" if pos == correct_pos else "FALSE"
            lines.append(
                f"INSERT INTO question_options (id, question_id, position, body, is_correct, speaker) "
                f"VALUES ({sql_str(opt_id(q_idx, pos))}, {sql_str(qid)}, {pos}, {sql_str(body)}, {is_c}, {osp_sql}) ON CONFLICT DO NOTHING;"
            )
        for qm in qmats:
            role = "EXPLANATION" if qm["visibility"] == "AFTER_SUBMIT" else "STIMULUS"
            mid_sql = sql_str(qm["media_asset_id"]) if "media_asset_id" in qm else "NULL"
            lines.append(
                f"INSERT INTO question_materials (id, question_id, position, document_key, material_type, usage_role, media_id, body) "
                f"VALUES ({sql_str(qmat_id(q_idx, qm['position']))}, {sql_str(qid)}, {qm['position']}, {sql_str(qm['material_key'])}, {sql_str(qm['material_type'])}, {sql_str(role)}, {mid_sql}, {sql_json(qm['body'])}) ON CONFLICT DO NOTHING;"
            )
        return qid

    # Part 1: 6 standalone questions
    for i in range(6):
        img_id = p1_photos[i]
        aud_id = p1_audios[i]
        spk = SPEAKERS[i % len(SPEAKERS)]
        qid = emit_question(
            1, None, None, None, "STANDARD", None, None, None, None,
            [f"P1-{i+1} option A text.", f"P1-{i+1} option B text.", f"P1-{i+1} option C correct.", f"P1-{i+1} option D text."],
            spk, 3, f"Bench Part 1 question {i+1} explanation.", [], [],
            [
                {"material_key": "photo", "material_type": "IMAGE", "visibility": "BEFORE_SUBMIT", "position": 1, "body": {"alt_text": f"Photo {i+1}"}, "media_asset_id": img_id},
                {"material_key": "audio", "material_type": "AUDIO", "visibility": "BEFORE_SUBMIT", "position": 2, "body": {"duration_seconds": 18}, "media_asset_id": aud_id},
            ],
            [(img_id, "STIMULUS"), (aud_id, "STIMULUS")],
        )
        bench_full_units.append(("question", qid))

    # Part 2: 25 standalone questions
    for i in range(25):
        aud_id = p2_audios[i]
        qid = emit_question(
            2, None, None, None, "STANDARD", None, "W-Br", f"Bench Part 2 spoken prompt {i+1}?", None,
            [f"P2-{i+1} response A.", f"P2-{i+1} response B.", f"P2-{i+1} response C."],
            "M-Cn", (i % 3) + 1, f"Bench Part 2 question {i+1} explanation.", [], [],
            [{"material_key": "audio", "material_type": "AUDIO", "visibility": "BEFORE_SUBMIT", "position": 1, "body": {"duration_seconds": 12}, "media_asset_id": aud_id}],
            [(aud_id, "STIMULUS")],
        )
        bench_full_units.append(("question", qid))

    # Grouped Part 3 (g=1..13) & Part 4 (g=14..23)
    for g_idx, part, _, qcount, mats, _ in group_specs:
        gid = uid(0x20, g_idx)
        bench_full_units.append(("group", gid))
        if part == 3:
            has_graphic = any(m["material_key"] == "graphic" for m in mats)
            for pos in range(1, qcount + 1):
                qkind = "GRAPHIC" if (has_graphic and pos == 2) else "STANDARD"
                refs = [{"material_key": "graphic"}] if qkind == "GRAPHIC" else []
                emit_question(
                    3, gid, pos, None, qkind, None, None, None,
                    f"Part 3 group {g_idx} question {pos}?",
                    [f"P3 g{g_idx}q{pos} A", f"P3 g{g_idx}q{pos} B", f"P3 g{g_idx}q{pos} C", f"P3 g{g_idx}q{pos} D"],
                    None, 2, f"Bench P3 group {g_idx} q{pos} explanation.", refs, [{"material_key": "transcript"}], [], [],
                )
        elif part == 4:
            has_graphic = any(m["material_key"] == "graphic" for m in mats)
            for pos in range(1, qcount + 1):
                qkind = "GRAPHIC" if (has_graphic and pos == 2) else "STANDARD"
                refs = [{"material_key": "graphic"}] if qkind == "GRAPHIC" else []
                emit_question(
                    4, gid, pos, None, qkind, None, None, None,
                    f"Part 4 group {g_idx} question {pos}?",
                    [f"P4 g{g_idx}q{pos} A", f"P4 g{g_idx}q{pos} B", f"P4 g{g_idx}q{pos} C", f"P4 g{g_idx}q{pos} D"],
                    None, 1, f"Bench P4 group {g_idx} q{pos} explanation.", refs, [{"material_key": "transcript"}], [], [],
                )
        elif part == 5:
            pass
        elif part == 6:
            for pos in range(1, qcount + 1):
                bk = f"b{pos}"
                qkind = "SENTENCE_INSERTION" if pos == 3 else "STANDARD"
                emit_question(
                    6, gid, pos, bk, qkind, None, None, None,
                    None if pos != 3 else None,
                    [f"wordA_{pos}", f"wordB_{pos}", f"wordC_{pos}", f"wordD_{pos}"],
                    None, 1, f"Bench P6 group {g_idx} blank {bk} explanation.", [{"material_key": "email"}], [], [], [],
                )
        elif part == 7:
            for pos in range(1, qcount + 1):
                if g_idx == 29 and pos == 1:
                    emit_question(
                        7, gid, pos, None, "INSERTION_POSITION", "This update applies immediately.", None, None,
                        "In which position [1], [2], [3], or [4] does the sentence best fit?",
                        ["[1]", "[2]", "[3]", "[4]"],
                        None, 1, f"Bench P7 group {g_idx} insertion explanation.", [{"material_key": "memo"}], [], [], [],
                    )
                else:
                    emit_question(
                        7, gid, pos, None, "STANDARD", None, None, None,
                        f"Part 7 group {g_idx} question {pos}?",
                        [f"P7 g{g_idx}q{pos} A", f"P7 g{g_idx}q{pos} B", f"P7 g{g_idx}q{pos} C", f"P7 g{g_idx}q{pos} D"],
                        None, ((pos - 1) % 4) + 1, f"Bench P7 group {g_idx} q{pos} explanation.", [], [], [], [],
                    )

    #Wait: preserve TOEIC unit ordering Part 1 -> Part 2 -> Part 3 -> Part 4 -> Part 5 -> Part 6 -> Part 7!
    # Reorder bench_full_units by placing Part 5 between Part 4 and Part 6!
    # Above loop emitted groups 1..42 into bench_full_units in order P3, P4, P6, P7.
    # Let's emit Part 5 now and build ordered units cleanly.
    p5_start_insert_idx = 6 + 25 + 13 + 10  # after P1, P2, P3, P4
    for i in range(30):
        qid = emit_question(
            5, None, None, None, "STANDARD", None, None, None,
            f"Bench Part 5 question {i+1}: All items must be checked ------- shipment.",
            ["before", "because", "while", "among"],
            None, 1, f"Bench Part 5 question {i+1} explanation.", [], [], [], [],
        )
        bench_p5_qids.append(qid)
        bench_full_units.insert(p5_start_insert_idx + i, ("question", qid))

    assert q_idx == 200
    assert total_options == 775
    assert len(bench_full_units) == 103

    lines.append("")
    lines.append("-- 4. PRACTICE_SET BENCH-FULL (200q, 103 items) and BENCH-P5 (30q)")

    full_set_id = uid(0x30, 1)
    full_rev_id = uid(0x31, 1)
    full_items = [
        {"position": idx + 1, ("group_id" if kind == "group" else "question_id"): target}
        for idx, (kind, target) in enumerate(bench_full_units)
    ]
    emit_content_header(
        lines,
        full_set_id,
        full_rev_id,
        "PRACTICE_SET",
        {
            "category": "TOEIC",
            "title": "BENCH-FULL TOEIC 200",
            "description": "Full 200-question TOEIC benchmark fixture across Parts 1-7.",
            "difficulty": "MEDIUM",
            "part_number": None,
            "selection_mode": "FIXED",
            "selection_config": {},
            "time_limit_seconds": 7200,
            "deck_id": None,
            "topic_id": None,
            "items": full_items,
        },
    )
    emit_content_publish(lines, full_set_id, full_rev_id, [])
    lines.append(
        f"INSERT INTO practice_sets (id, published_revision_id, category, title, selection_mode, selection_config, part_number, time_limit_seconds, difficulty, description) "
        f"VALUES ({sql_str(full_set_id)}, {sql_str(full_rev_id)}, 'TOEIC', 'BENCH-FULL TOEIC 200', 'FIXED', '{{}}'::jsonb, NULL, 7200, 'MEDIUM', 'Full 200-question TOEIC benchmark fixture across Parts 1-7.') ON CONFLICT DO NOTHING;"
    )
    for idx, (kind, target) in enumerate(bench_full_units, start=1):
        qid_sql = sql_str(target) if kind == "question" else "NULL"
        gid_sql = sql_str(target) if kind == "group" else "NULL"
        lines.append(
            f"INSERT INTO set_items (id, set_id, position, question_id, group_id) VALUES ({sql_str(set_item_id(1, idx))}, {sql_str(full_set_id)}, {idx}, {qid_sql}, {gid_sql}) ON CONFLICT DO NOTHING;"
        )

    p5_set_id = uid(0x30, 2)
    p5_rev_id = uid(0x31, 2)
    p5_items = [{"position": idx + 1, "question_id": qid} for idx, qid in enumerate(bench_p5_qids)]
    emit_content_header(
        lines,
        p5_set_id,
        p5_rev_id,
        "PRACTICE_SET",
        {
            "category": "TOEIC",
            "title": "BENCH-P5 TOEIC Part 5",
            "description": "30-question TOEIC Part 5 benchmark fixture.",
            "difficulty": "MEDIUM",
            "part_number": 5,
            "selection_mode": "FIXED",
            "selection_config": {},
            "time_limit_seconds": 1200,
            "deck_id": None,
            "topic_id": None,
            "items": p5_items,
        },
    )
    emit_content_publish(lines, p5_set_id, p5_rev_id, [])
    lines.append(
        f"INSERT INTO practice_sets (id, published_revision_id, category, title, selection_mode, selection_config, part_number, time_limit_seconds, difficulty, description) "
        f"VALUES ({sql_str(p5_set_id)}, {sql_str(p5_rev_id)}, 'TOEIC', 'BENCH-P5 TOEIC Part 5', 'FIXED', '{{}}'::jsonb, 5, 1200, 'MEDIUM', '30-question TOEIC Part 5 benchmark fixture.') ON CONFLICT DO NOTHING;"
    )
    for idx, qid in enumerate(bench_p5_qids, start=1):
        lines.append(
            f"INSERT INTO set_items (id, set_id, position, question_id, group_id) VALUES ({sql_str(set_item_id(2, idx))}, {sql_str(p5_set_id)}, {idx}, {sql_str(qid)}, NULL) ON CONFLICT DO NOTHING;"
        )

    return "\n".join(lines) + "\n"


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--out", type=Path, required=False)
    args = parser.parse_args()
    sql = build_sql()
    if args.out is not None:
        args.out.parent.mkdir(parents=True, exist_ok=True)
        args.out.write_text(sql, encoding="utf-8", newline="\n")
    else:
        print(sql, end="")


if __name__ == "__main__":
    main()
