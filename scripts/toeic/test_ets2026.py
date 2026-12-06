"""Fixtures tổng hợp, không chứa nội dung sách hoặc credential."""

import unittest
from pathlib import Path

from extract_ets2026 import checkpoint_key, parse_tsv, validate_audio_ranges


class NativeTableTests(unittest.TestCase):
    def test_ruled_cells_preserve_rows_and_columns(self):
        import numpy as np
        import cv2
        from extract_ets2026 import detect_ruled_tables

        image = np.full((400, 600), 255, dtype=np.uint8)
        for x in (80, 240, 400):
            cv2.line(image, (x, 80), (x, 320), 0, 3)
        for y in (80, 160, 240, 320):
            cv2.line(image, (80, y), (400, y), 0, 3)
        tables = detect_ruled_tables(image)
        self.assertEqual(len(tables), 1)
        self.assertEqual([len(row) for row in tables[0]["cells"]], [2, 2, 2])

    def test_blank_image_does_not_invent_table(self):
        import numpy as np
        from extract_ets2026 import detect_ruled_tables

        self.assertEqual(detect_ruled_tables(np.full((400, 600), 255, dtype=np.uint8)), [])

    def test_single_row_three_cell_table_and_nested_frame_filtering(self):
        import numpy as np
        import cv2
        from extract_ets2026 import detect_ruled_tables

        image = np.full((500, 800), 255, dtype=np.uint8)
        for x in (60, 160, 480, 740):
            cv2.line(image, (x, 40), (x, 140), 0, 3)
        for y in (40, 140):
            cv2.line(image, (60, y), (740, y), 0, 3)
        # Nested inner box inside a full-width passage cell (should not produce a duplicate table)
        cv2.rectangle(image, (60, 180), (740, 440), 0, 3)
        cv2.line(image, (60, 320), (740, 320), 0, 3)
        cv2.line(image, (400, 320), (400, 440), 0, 3)
        cv2.rectangle(image, (220, 210), (580, 260), 0, 3)
        tables = detect_ruled_tables(image)
        self.assertEqual(len(tables), 2)
        self.assertEqual([len(row) for row in tables[0]["cells"]], [3])
        self.assertEqual([len(row) for row in tables[1]["cells"]], [1, 2])

    def test_prefer_inner_keeps_nested_data_table_inside_scroll_frame(self):
        import numpy as np
        import cv2
        from extract_ets2026 import detect_ruled_tables

        image = np.full((520, 800), 255, dtype=np.uint8)
        # Outer window + scrollbar frame enclosing an inner 3x3 ruled data table
        cv2.rectangle(image, (20, 20), (760, 480), 0, 3)
        cv2.line(image, (700, 20), (700, 480), 0, 3)
        cv2.line(image, (700, 80), (760, 80), 0, 3)
        for x in (60, 260, 460, 660):
            cv2.line(image, (x, 120), (x, 420), 0, 3)
        for y in (120, 220, 320, 420):
            cv2.line(image, (60, y), (660, y), 0, 3)

        tables = detect_ruled_tables(image, min_cols=2, prefer_inner=True)
        self.assertEqual(len(tables), 1)
        self.assertEqual([len(row) for row in tables[0]["cells"]], [3, 3, 3])
        self.assertLess(tables[0]["bbox"][2], 650)

    def test_normalize_ruled_table_pads_ragged_rows_and_extracts_title(self):
        from extract_ets2026 import _normalize_ruled_table

        cells = [
            [[10, 10, 600, 40]],
            [[10, 50, 200, 40], [210, 50, 200, 40], [410, 50, 200, 40], [610, 50, 200, 40]],
            [[10, 90, 200, 40], [210, 90, 200, 40], [410, 90, 200, 40], [610, 90, 200, 40]],
            [[10, 130, 400, 40], [410, 130, 400, 40]],
        ]
        rows_txt = [
            ["Invoice #402"],
            ["Item", "Qty", "Unit Price", "Total"],
            ["Desk Lamp", "2", "$25.00", "$50.00"],
            ["Subtotal", "$50.00"],
        ]
        norm = _normalize_ruled_table(cells, rows_txt)
        self.assertEqual(norm["body"]["title"], "Invoice #402")
        self.assertEqual(norm["body"]["headers"], ["Item", "Qty", "Unit Price", "Total"])
        self.assertEqual(norm["body"]["rows"], [
            ["Desk Lamp", "2", "$25.00", "$50.00"],
            ["Subtotal", "$50.00", "", ""],
        ])
        self.assertEqual(len(norm["erase_cells"]), 11)


def native_page(number, rows):
    return {"page": number, "source": "synthetic.pdf", "source_sha256": "aaa", "tables": [{"rows": [[{"text": value, "bbox": [10+i*100, y*80+20, 100+i*100, y*80+90]} for i, value in enumerate(row)] for y, row in enumerate(rows)]}]}


class NormalizationTests(unittest.TestCase):
    def test_answer_below_question_number_is_preserved_as_key(self):
        from normalize_ets2026 import collect_native_questions

        result = collect_native_questions([native_page(1, [["147\nB", "What? (A) One (B) Two (C) Three (D) Four", "Source translation."]])], "rc")
        self.assertEqual(result["questions"][0]["number"], 147)
        self.assertEqual(result["questions"][0]["correct_letter"], "B")

    def test_question_number_with_line_break_before_period_is_recognized(self):
        from normalize_ets2026 import split_numbered

        prefix, pieces = split_numbered("Source dialogue. 68\n. What happened?", {68, 69, 70})
        self.assertEqual(pieces[68].strip(), "What happened?")
        self.assertEqual(prefix, "Source dialogue. ")

    def test_group_option_continuation_stays_with_question_not_transcript(self):
        from normalize_ets2026 import collect_native_questions

        pages = [native_page(1, [["32-34", "32. What? (A) One (B) Two", "32. (D)", "32. Translation part one."]]),
                 native_page(2, [["", "(C) Three (D) Four", "", "Translation continued."]])]
        result = collect_native_questions(pages, "lc")
        self.assertEqual([o["text"] for o in result["questions"][0]["options"]], ["One", "Two", "Three", "Four"])
        self.assertNotIn("Three", result["groups"][0]["transcript"])

    def test_explicit_correct_answer_label_is_read_without_inference(self):
        from normalize_ets2026 import selected_keys

        self.assertEqual(selected_keys("Đáp án đúng: A\nDịch: source text."), {"A"})

    def test_group_keys_accept_period_followed_by_parentheses(self):
        from normalize_ets2026 import collect_native_questions

        source = "32. What? (A) One (B) Two (C) Three (D) Four\n33. Where? (A) Here (B) There (C) Up (D) Down\n34. Why? (A) A1 (B) B1 (C) C1 (D) D1"
        result = collect_native_questions([native_page(1, [["32-34", source, "32. (B)\n33. (A)\n34. (D)", "32. Translation one.\n33. Translation two.\n34. Translation three."]])], "lc")
        self.assertEqual([q["correct_letter"] for q in result["questions"]], ["B", "A", "D"])

    def test_question_continues_on_next_page_without_losing_options_or_explanation(self):
        from normalize_ets2026 import collect_native_questions

        pages = [native_page(1, [["101", "Choose a response. (A) One (B) Two", "Chọn (C). First explanation."]]),
                 native_page(2, [["", "(C) Three (D) Four", "Continued explanation."]])]
        result = collect_native_questions(pages, "rc")
        question = result["questions"][0]
        self.assertEqual([o["text"] for o in question["options"]], ["One", "Two", "Three", "Four"])
        self.assertIn("Continued explanation.", question["explanation"])
        self.assertEqual([p["page"] for p in question["provenance"]], [1, 2])

    def test_conflicting_key_is_flagged_instead_of_picking_first(self):
        from normalize_ets2026 import collect_native_questions

        result = collect_native_questions([native_page(1, [["101", "Pick. (A) One (B) Two (C) Three (D) Four", "Chọn (A). Chọn (B)."]])], "rc")
        self.assertIsNone(result["questions"][0]["correct_letter"])
        self.assertIn("CONFLICTING_KEY", [i["code"] for i in result["issues"]])

    def test_missing_explanation_is_not_invented(self):
        from normalize_ets2026 import collect_native_questions

        result = collect_native_questions([native_page(1, [["101", "Pick. (A) One (B) Two (C) Three (D) Four", ""]])], "rc")
        self.assertEqual(result["questions"][0]["explanation"], "")
        self.assertIn("MISSING_EXPLANATION", [i["code"] for i in result["issues"]])

    def test_part2_source_keeps_spoken_prompt_and_three_responses(self):
        from normalize_ets2026 import collect_native_questions

        result = collect_native_questions([native_page(1, [["7", "Where are we? (A) Here. (B) Tomorrow. (C) Mine.", "A", "Source translation."]])], "lc")
        q = result["questions"][0]
        self.assertEqual(q["source_prompt"], "Where are we?")
        self.assertEqual(q["part"], 2)
        self.assertEqual(len(q["options"]), 3)
        self.assertEqual(q["correct_letter"], "A")

    def test_wrong_part2_option_count_is_error(self):
        from normalize_ets2026 import collect_native_questions

        result = collect_native_questions([native_page(1, [["7", "Where? (A) Here (B) There (C) Away (D) Extra", "A", "Source translation."]])], "lc")
        self.assertIn("OPTION_COUNT", [i["code"] for i in result["issues"]])

    def test_group_transcript_and_question_ranges_are_linked_by_numbers(self):
        from normalize_ets2026 import collect_native_questions

        pages = [native_page(1, [["32-34", "W: Welcome. M: Thank you.", "", "Source transcript translation."]]),
                 native_page(2, [["32-34", "32. What? (A) One (B) Two (C) Three (D) Four\n33. Where? (A) Here (B) There (C) Up (D) Down\n34. Why? (A) A1 (B) B1 (C) C1 (D) D1", "32. B\n33. A\n34. D", "32. Translation one.\n33. Translation two.\n34. Translation three."]])]
        result = collect_native_questions(pages, "lc")
        self.assertEqual([q["number"] for q in result["questions"]], [32, 33, 34])
        self.assertEqual([q["correct_letter"] for q in result["questions"]], ["B", "A", "D"])
        self.assertEqual(result["groups"][0]["transcript"], "W: Welcome. M: Thank you.")
        self.assertEqual(result["groups"][0]["questions"], [32, 33, 34])

    def test_group_questions_on_continuation_page_keep_preceding_group_keys(self):
        from normalize_ets2026 import collect_native_questions

        pages = [native_page(1, [["32-34", "M: Hello.", "32 (B)\n33 (A)\n34 (D)", "Source dialogue translation."]]),
                 native_page(2, [["", "W: Welcome. 32. What? (A) One (B) Two (C) Three (D) Four\n33. Where? (A) Here (B) There (C) Up (D) Down\n34. Why? (A) A1 (B) B1 (C) C1 (D) D1", "", "32. Translation one.\n33. Translation two.\n34. Translation three."]])]
        result = collect_native_questions(pages, "lc")
        self.assertEqual([q["number"] for q in result["questions"]], [32, 33, 34])
        self.assertEqual([q["correct_letter"] for q in result["questions"]], ["B", "A", "D"])
        self.assertIn("W: Welcome.", result["groups"][0]["transcript"])

    def test_two_column_key_table_extracts_number_from_english_cell(self):
        from normalize_ets2026 import collect_native_questions

        result = collect_native_questions([native_page(1, [["147. What is shown? (A) One (B) Two (C) Three (D) Four", "Translation. → Chọn (B)"]])], "rc")
        self.assertEqual(result["questions"][0]["number"], 147)
        self.assertEqual(result["questions"][0]["correct_letter"], "B")

    def test_missing_question_numbers_are_explicit_issues(self):
        from normalize_ets2026 import collect_native_questions

        result = collect_native_questions([], "lc")
        issue = next(i for i in result["issues"] if i["code"] == "MISSING_QUESTIONS")
        self.assertEqual(issue["numbers"], list(range(1, 101)))

    def test_part1_dot_options_are_split(self):
        from normalize_ets2026 import split_options

        prompt, options = split_options("A. First option B. Second option C. Third option D. Fourth option")
        self.assertEqual(prompt, "")
        self.assertEqual([(o["label"], o["text"]) for o in options], [
            ("A", "First option"), ("B", "Second option"), ("C", "Third option"), ("D", "Fourth option")
        ])

    def test_colon_after_chon_and_space_after_number_without_dot(self):
        from normalize_ets2026 import collect_native_questions, selected_keys

        self.assertEqual(selected_keys("Chọn: (B)\nGiải thích."), {"B"})
        pages = [
            native_page(1, [["35-37", "35. Who? (A) One (B) Two (C) Three (D) Four", "35 (D)\n36 (A)\n37 (C)", "35 Ai? (A) Một"]]),
            native_page(2, [["", "36. What? (A) A1 (B) B1 (C) C1 (D) D1\n37. Where? (A) X (B) Y (C) Z", "", "36 Cái gì?\n37. Ở đâu?"]]),
            native_page(3, [["", "(D) W", "", ""]]),
        ]
        result = collect_native_questions(pages, "lc")
        self.assertEqual([q["explanation"] for q in result["questions"]], ["Ai? (A) Một", "Cái gì?", "Ở đâu?"])
        self.assertEqual([o["text"] for o in result["questions"][2]["options"]], ["X", "Y", "Z", "W"])

    def test_lc_continuation_page_translation_with_number_only_in_translation_cell(self):
        from normalize_ets2026 import collect_native_questions

        pages = [
            native_page(1, [["41-43", "M: Talk.\n41. Q1? (A) A1 (B) B1 (C) C1 (D) D1\n42. Q2?", "41 (A)\n42 (B)\n43 (C)", "Nam: Talk.\n41. H1"]]),
            native_page(2, [["", "(A) A2 (B) B2 (C) C2 (D) D2\n43. Q3? (A) A3 (B) B3 (C) C3 (D) D3", "", "42. H2\n43. H3"]]),
        ]
        result = collect_native_questions(pages, "lc")
        self.assertEqual(result["questions"][1]["explanation"], "H2")
        self.assertEqual([o["text"] for o in result["questions"][1]["options"]], ["A2", "B2", "C2", "D2"])

    def test_rc_two_column_continuation_page_without_leading_paren(self):
        from normalize_ets2026 import collect_native_questions

        pages = [
            native_page(1, [["185. What is true? (A) One (B) Two (C) Three", "185. Điều gì đúng?"]]),
            native_page(2, [["workshops. (D) Four", "(D) Bốn"]]),
        ]
        result = collect_native_questions(pages, "rc")
        q = result["questions"][0]
        self.assertEqual([o["text"] for o in q["options"]], ["One", "Two", "Three workshops.", "Four"])
        self.assertIn("(D) Bốn", q["explanation"])

    def test_control_chars_and_email_angles_sanitized_in_plain_text(self):
        from normalize_ets2026 import sanitize_plain_text

        self.assertEqual(sanitize_plain_text("modern\x02looking"), "modern-looking")
        self.assertEqual(
            sanitize_plain_text("Dear customer, 5 1 1 5 2 2 65 415 106 28 96.703316 Thank 3 1 1 6 0 0 66 489 1569 44 -1 you."),
            "Dear customer, Thank you.",
        )
        self.assertEqual(sanitize_plain_text("Order 5 1 1, 20 percent off, code RN49X."), "Order 5 1 1, 20 percent off, code RN49X.")
        self.assertEqual(sanitize_plain_text("Marsha <mzalen@mansfield.com>"), "Marsha (mzalen@mansfield.com)")
        self.assertEqual(
            sanitize_plain_text("Doug <dabruzzo @dzacreative.com> <gtanner@halecitynews.com and < rly"),
            "Doug (dabruzzo@dzacreative.com) (gtanner@halecitynews.com) and ‹ rly",
        )

    def test_independent_body_and_translation_cursor_across_page_break(self):
        from normalize_ets2026 import collect_native_questions

        pages = [
            native_page(1, [["38-40", "M: Hi.\n38. Where?", "38 (C)\n39 (A)\n40 (D)", "M: Chào.\n38. Ở đâu?\n(A) X\n39. Cái gì?"]]),
            native_page(2, [["", "(A) A1 (B) B1 (C) C1 (D) D1\n39. What? (A) A2 (B) B2 (C) C2 (D) D2", "", "(A) Y (B) Z"]]),
        ]
        result = collect_native_questions(pages, "lc")
        self.assertEqual([o["text"] for o in result["questions"][0]["options"]], ["A1", "B1", "C1", "D1"])
        self.assertEqual(result["questions"][1]["source_prompt"], "What?")
        self.assertIn("(A) Y (B) Z", result["questions"][1]["explanation"])

    def test_inline_unpunctuated_number_and_split_digit_and_missing_open_paren(self):
        from normalize_ets2026 import split_numbered, split_options

        _, pieces = split_numbered("32 Câu một? 33 Ngành nào? 6\n8. Tin gì?", {32, 33, 68})
        self.assertIn("Ngành nào?", pieces[33])
        self.assertIn("Tin gì?", pieces[68])
        _, opts = split_options("Where? (A) [1] (B) [2] C) [3] (D) [4]")
        self.assertEqual([(o["label"], o["text"]) for o in opts], [
            ("A", "[1]"), ("B", "[2]"), ("C", "[3]"), ("D", "[4]")
        ])


class FullPipelineAndExportTests(unittest.TestCase):
    def _sample_lc_and_rc(self):
        lc_questions = []
        for n in range(1, 7):
            lc_questions.append({
                "number": n, "part": 1, "source_prompt": "",
                "options": [{"label": l, "text": f"Opt {n}{l}"} for l in "ABCD"],
                "correct_letter": "A", "explanation": f"Giải thích {n}",
                "provenance": [{"source": "LC.pdf", "page": 1, "bbox": [0, 0, 10, 10]}],
            })
        for n in range(7, 32):
            lc_questions.append({
                "number": n, "part": 2, "source_prompt": f"Question {n}?",
                "options": [{"label": l, "text": f"Resp {n}{l}"} for l in "ABC"],
                "correct_letter": "B", "explanation": f"Giải thích {n}",
                "provenance": [{"source": "LC.pdf", "page": 2, "bbox": [0, 0, 10, 10]}],
            })
        lc_groups = []
        for start in range(32, 101, 3):
            part = 3 if start < 71 else 4
            for n in range(start, start + 3):
                lc_questions.append({
                    "number": n, "part": part, "source_prompt": f"Prompt {n}?",
                    "options": [{"label": l, "text": f"Opt {n}{l}"} for l in "ABCD"],
                    "correct_letter": "C", "explanation": f"Giải thích {n}",
                    "provenance": [{"source": "LC.pdf", "page": 5, "bbox": [0, 0, 10, 10]}],
                })
            lc_groups.append({
                "questions": [start, start + 1, start + 2],
                "transcript": "W: Hello.\nM: Hi there.",
                "translation": "W: Xin chào.\nM: Chào.",
                "provenance": [{"source": "LC.pdf", "page": 5, "bbox": [0, 0, 10, 10]}],
            })
        rc_questions = []
        for n in range(101, 131):
            rc_questions.append({
                "number": n, "part": 5, "source_prompt": f"Sentence {n} ------- here.",
                "options": [{"label": l, "text": f"Opt {n}{l}"} for l in "ABCD"],
                "correct_letter": "D", "explanation": f"Giải thích {n}",
                "provenance": [{"source": "RC.pdf", "page": 1, "bbox": [0, 0, 10, 10]}],
            })
        rc_groups = []
        for start in range(131, 147, 4):
            for n in range(start, start + 4):
                rc_questions.append({
                    "number": n, "part": 6, "source_prompt": "",
                    "options": [{"label": l, "text": f"Opt {n}{l}"} for l in "ABCD"],
                    "correct_letter": "A", "explanation": f"Giải thích {n}",
                    "provenance": [{"source": "RC.pdf", "page": 5, "bbox": [0, 0, 10, 10]}],
                })
            rc_groups.append({
                "questions": list(range(start, start + 4)),
                "part": 6,
                "materials": [{
                    "material_key": "doc1", "material_type": "RICH_TEXT",
                    "visibility": "BEFORE_SUBMIT", "position": 1,
                    "body": {"document_kind": "NOTICE", "blocks": [{"type": "paragraph", "inlines": [
                        {"type": "text", "text": "A "}, {"type": "blank", "blank_key": "b1"},
                        {"type": "text", "text": " B "}, {"type": "blank", "blank_key": "b2"},
                        {"type": "text", "text": " C "}, {"type": "blank", "blank_key": "b3"},
                        {"type": "text", "text": " D "}, {"type": "blank", "blank_key": "b4"},
                    ]}]},
                }],
            })
        p7_ranges = [(147,148),(149,150),(151,152),(153,154),(155,157),(158,160),(161,163),(164,167),(168,171),(172,175),(176,180),(181,185),(186,190),(191,195),(196,200)]
        for a, z in p7_ranges:
            for n in range(a, z + 1):
                is_ins = n == 157
                prompt = 'In which of the positions marked [1], [2], [3], and [4] does the following sentence best belong? "Insert this."' if is_ins else f"Q{n}?"
                rc_questions.append({
                    "number": n, "part": 7, "source_prompt": prompt,
                    "options": [{"label": l, "text": f"Opt {n}{l}"} for l in "ABCD"],
                    "correct_letter": "B", "explanation": f"Giải thích {n}",
                    "provenance": [{"source": "RC.pdf", "page": 10, "bbox": [0, 0, 10, 10]}],
                })
            if a == 155:
                mats = [{
                    "material_key": "doc1", "material_type": "RICH_TEXT",
                    "visibility": "BEFORE_SUBMIT", "position": 1,
                    "body": {"document_kind": "ARTICLE", "blocks": [{"type": "paragraph", "inlines": [
                        {"type": "insert", "position": 1}, {"type": "text", "text": " One. "},
                        {"type": "insert", "position": 2}, {"type": "text", "text": " Two. "},
                        {"type": "insert", "position": 3}, {"type": "text", "text": " Three. "},
                        {"type": "insert", "position": 4}, {"type": "text", "text": " Four."},
                    ]}]},
                }]
            elif a == 172:
                mats = [{
                    "material_key": "doc1", "material_type": "CHAT",
                    "visibility": "BEFORE_SUBMIT", "position": 1,
                    "body": {"channel": "ONLINE_CHAT", "messages": [
                        {"anchor": "m1", "author": "Alice", "time": "10:17 A.M.", "text": "Hi"},
                        {"anchor": "m2", "author": "Bob", "time": "10:18 A.M.", "text": "Hello"},
                    ]},
                }]
            elif a == 196:
                mats = [{
                    "material_key": "doc1", "material_type": "TABLE",
                    "visibility": "BEFORE_SUBMIT", "position": 1,
                    "body": {"headers": ["Item", "Cost"], "rows": [["Book", "$10"], ["Pen", "$2"]]},
                }]
            else:
                mats = [{
                    "material_key": "doc1", "material_type": "RICH_TEXT",
                    "visibility": "BEFORE_SUBMIT", "position": 1,
                    "body": {"document_kind": "EMAIL", "blocks": [{"type": "paragraph", "inlines": [{"type": "text", "text": f"Passage {a}-{z}."}]}]},
                }]
            rc_groups.append({"questions": list(range(a, z + 1)), "part": 7, "materials": mats})
        media = {
            "audio": {**{q: f"E26-T01-{q:02}.mp3" for q in range(1, 32)}, **{q: f"E26-T01-{q:02}-{q+2:02}.mp3" for q in range(32, 101, 3)}},
            "images": {q: f"ets2026-t01-q{q:03}.png" for q in range(1, 7)},
            "graphics": {},
        }
        return {"lc": {"questions": lc_questions, "groups": lc_groups}, "rc": {"questions": rc_questions, "groups": rc_groups}}, media

    def test_two_columns_keep_question_order(self):
        from normalize_ets2026 import order_two_column_words

        words = [
            {"text": "102.", "bbox": [350, 100, 380, 120]},
            {"text": "Right", "bbox": [390, 100, 440, 120]},
            {"text": "101.", "bbox": [50, 100, 80, 120]},
            {"text": "Left", "bbox": [90, 100, 140, 120]},
        ]
        ordered = [w["text"] for w in order_two_column_words(words, page_width=600)]
        self.assertEqual(ordered, ["101.", "Left", "102.", "Right"])

    def test_group_continues_on_next_page(self):
        from normalize_ets2026 import collect_native_questions

        pages = [
            native_page(1, [["176. What is shown? (A) One (B) Two", "176. Gì?"]]),
            native_page(2, [["(C) Three (D) Four", "Chọn (B). Giải thích."]]),
        ]
        res = collect_native_questions(pages, "rc")
        self.assertEqual([o["text"] for o in res["questions"][0]["options"]], ["One", "Two", "Three", "Four"])
        self.assertEqual([p["page"] for p in res["questions"][0]["provenance"]], [1, 2])

    def test_table_rows_and_chat_speakers_preserved(self):
        from normalize_ets2026 import export_question_bank, normalize_test, validate_test

        pages, media = self._sample_lc_and_rc()
        test = normalize_test(1, pages, media, {})
        self.assertEqual(validate_test(test), [])
        exported = export_question_bank(test)
        chat_grp = next(i for i in exported["items"] if i["external_key"] == "ets2026-t01-g172")
        self.assertEqual(chat_grp["materials"][0]["material_type"], "CHAT")
        self.assertEqual([m["author"] for m in chat_grp["materials"][0]["body"]["messages"]], ["Alice", "Bob"])
        tbl_grp = next(i for i in exported["items"] if i["external_key"] == "ets2026-t01-g196")
        self.assertEqual(tbl_grp["materials"][0]["material_type"], "TABLE")
        self.assertEqual(tbl_grp["materials"][0]["body"]["rows"], [["Book", "$10"], ["Pen", "$2"]])

    def test_part6_blank_markers_match_children(self):
        from normalize_ets2026 import export_question_bank, normalize_test, validate_test

        pages, media = self._sample_lc_and_rc()
        test = normalize_test(1, pages, media, {})
        self.assertEqual(validate_test(test), [])
        exported = export_question_bank(test)
        p6 = next(i for i in exported["items"] if i["external_key"] == "ets2026-t01-g131")
        self.assertEqual([c["blank_key"] for c in p6["children"]], ["b1", "b2", "b3", "b4"])
        inlines = p6["materials"][0]["body"]["blocks"][0]["inlines"]
        self.assertEqual([x["blank_key"] for x in inlines if x["type"] == "blank"], ["b1", "b2", "b3", "b4"])

    def test_part7_insert_positions_preserved(self):
        from normalize_ets2026 import export_question_bank, normalize_test

        pages, media = self._sample_lc_and_rc()
        test = normalize_test(1, pages, media, {})
        exported = export_question_bank(test)
        g155 = next(i for i in exported["items"] if i["external_key"] == "ets2026-t01-g155")
        ins_child = g155["children"][2]
        self.assertEqual(ins_child["question_kind"], "INSERTION_POSITION")
        self.assertEqual(ins_child["insert_sentence"], "Insert this.")
        self.assertEqual(ins_child["refs"], [{"material_key": "doc1"}])

    def test_conflicting_key_blocks_publication(self):
        from normalize_ets2026 import normalize_test, validate_test

        pages, media = self._sample_lc_and_rc()
        pages["rc"]["questions"][0]["correct_letter"] = None
        pages["rc"]["questions"][0]["key_conflict"] = ["A", "B"]
        issues = validate_test(normalize_test(1, pages, media, {}))
        self.assertTrue(any(i["code"] == "CONFLICTING_KEY" and i["severity"] == "BLOCKING" for i in issues))

    def test_missing_explanation_is_not_invented(self):
        from normalize_ets2026 import normalize_test, validate_test

        pages, media = self._sample_lc_and_rc()
        pages["rc"]["questions"][0]["explanation"] = ""
        test = normalize_test(1, pages, media, {})
        q101 = next(q for q in test["questions"] if q["number"] == 101)
        self.assertEqual(q101["explanation"], "")
        self.assertTrue(any(i["code"] == "MISSING_EXPLANATION" and i["severity"] == "BLOCKING" for i in validate_test(test)))

    def test_wrong_part2_option_count_is_error(self):
        from normalize_ets2026 import normalize_test, validate_test

        pages, media = self._sample_lc_and_rc()
        pages["lc"]["questions"][6]["options"].append({"label": "D", "text": "Extra"})
        issues = validate_test(normalize_test(1, pages, media, {}))
        self.assertTrue(any(i["code"] == "OPTION_COUNT" and i["severity"] == "BLOCKING" for i in issues))

    def test_export_does_not_publish_provenance_or_signed_urls(self):
        from normalize_ets2026 import export_question_bank, normalize_test

        pages, media = self._sample_lc_and_rc()
        test = normalize_test(1, pages, media, {})
        exported = export_question_bank(test)
        raw = str(exported)
        self.assertNotIn("provenance", raw)
        self.assertNotIn("X-Amz-Signature", raw)
        self.assertNotIn("http://", raw)
        self.assertNotIn("https://", raw)

    def test_export_question_bank_preserves_canonical_1_to_200_part_order(self):
        from normalize_ets2026 import export_question_bank, normalize_test

        pages, media = self._sample_lc_and_rc()
        exported = export_question_bank(normalize_test(1, pages, media, {}))
        parts_in_order = [item["part"] for item in exported["items"]]
        self.assertEqual(parts_in_order, sorted(parts_in_order))
        self.assertEqual(sorted(set(parts_in_order)), [1, 2, 3, 4, 5, 6, 7])

    def test_rich_text_and_chat_builders_match_snapshot_schema(self):
        from normalize_ets2026 import build_rich_text_body, parse_chat_messages

        rt = build_rich_text_body(
            "EMAIL",
            "Hello {{blank:b1}}.\n\n[1] First sentence. [2] Second. [3] Third. [4] Fourth.",
            header={"to": "Alice <alice@example.com>", "from": "Bob <bob@example.com>", "subject": "Update"},
        )
        self.assertEqual(rt["header"]["to"], "Alice (alice@example.com)")
        inlines = [x for b in rt["blocks"] for x in b["inlines"]]
        self.assertEqual([x["blank_key"] for x in inlines if x["type"] == "blank"], ["b1"])
        self.assertEqual([x["position"] for x in inlines if x["type"] == "insert"], [1, 2, 3, 4])

        chat = parse_chat_messages(
            "Marlys Barry (10:17 A.M.)\nHello there.\n\nAlexander Kubelski (10:18 pM.)\nYes, thanks!",
            channel="ONLINE_CHAT",
        )
        self.assertEqual(chat["channel"], "ONLINE_CHAT")
        self.assertEqual(len(chat["messages"]), 2)
        self.assertEqual(chat["messages"][1]["time"], "10:18 P.M.")

    def test_parse_chat_messages_supports_brackets_ocr_noise_and_inline_turns(self):
        from normalize_ets2026 import parse_chat_messages

        chat1 = parse_chat_messages(
            "| Priya Begani [9:02 A.M.] Hi, Jared. When is the workshop? "
            "HVAC Customer Service [9:31 A.M.] Let me check. "
            ", * Alexa Balog [4:02 P.M.] Closing the pool now.",
            channel="ONLINE_CHAT",
        )
        self.assertEqual(
            [(m["author"], m["time"], m["text"]) for m in chat1["messages"]],
            [
                ("Priya Begani", "9:02 A.M.", "Hi, Jared. When is the workshop?"),
                ("HVAC Customer Service", "9:31 A.M.", "Let me check."),
                ("Alexa Balog", "4:02 P.M.", "Closing the pool now."),
            ],
        )

        chat2 = parse_chat_messages(
            ", * Alexa Balog (4:02 P.M.) On lifeguard duty. Maxwell Diego (4:03 P.M.) Bad weather?",
            channel="ONLINE_CHAT",
        )
        self.assertEqual([(m["author"], m["time"]) for m in chat2["messages"]], [
            ("Alexa Balog", "4:02 P.M."),
            ("Maxwell Diego", "4:03 P.M."),
        ])

    def test_extract_email_header_handles_ocr_pipe_between_label_and_value(self):
        from extract_ets2026 import _extract_email_header_from_text

        hdr, body = _extract_email_header_from_text(
            "To: | Juanita Pereira <jpereira@bunbunbooks.com>\n"
            "From: | Omar Balaji <obalaji@darbourycompany.com>\n"
            "Date: | May 25\n"
            "Subject: | Re: Inquiry\n\n"
            "Hello, Ms. Pereira."
        )
        self.assertEqual(hdr["to"], "Juanita Pereira <jpereira@bunbunbooks.com>")
        self.assertEqual(hdr["subject"], "Re: Inquiry")
        self.assertEqual(body, "Hello, Ms. Pereira.")

        hdr2, body2 = _extract_email_header_from_text(
            "2 Ei eee\n"
            "To: Dae-Ho Sohn\n"
            "From: Paulina Raskin\n"
            "Date: 22 April\n\n"
            "Dear Dr. Sohn,"
        )
        self.assertEqual(hdr2["to"], "Dae-Ho Sohn")
        self.assertEqual(hdr2["from"], "Paulina Raskin")
        self.assertEqual(body2, "Dear Dr. Sohn,")

        hdr3, body3 = _extract_email_header_from_text(
            "To: | Doug Abruzzo (dabruzzo@dzacreative.com) From: | Ed Vale (evale@saffronmail.com) Date: | March 29 Subject: | Feedback\n\nDear Mr. Abruzzo,"
        )
        self.assertEqual(hdr3, {
            "to": "Doug Abruzzo (dabruzzo@dzacreative.com)",
            "from": "Ed Vale (evale@saffronmail.com)",
            "date": "March 29",
            "subject": "Feedback",
        })
        self.assertEqual(body3, "Dear Mr. Abruzzo,")

    def test_clock_time_json_depth_and_mp3_duration_helpers(self):
        import struct
        from tempfile import TemporaryDirectory
        from normalize_ets2026 import _normalize_clock_time, json_depth, mp3_duration_seconds

        self.assertEqual(_normalize_clock_time("9:02a.m."), "9:02 A.M.")
        self.assertEqual(_normalize_clock_time("10:15  P.M."), "10:15 P.M.")
        self.assertEqual(json_depth({"a": [{"b": [{"c": "x"}]}]}), 5)

        with TemporaryDirectory() as tmp:
            # Minimal valid MPEG-1 Layer 3 128 kbps 44100 Hz CBR frame repeated 100 times (~2.6s -> 3s)
            frame_hdr = bytes([0xFF, 0xFB, 0x90, 0x00]) + bytes(413)
            mp3_path = Path(tmp) / "clip.mp3"
            mp3_path.write_bytes(frame_hdr * 100)
            dur = mp3_duration_seconds(mp3_path)
            self.assertEqual(dur, 3)

    def test_assemble_test_merges_rc_grid_keys_stimuli_and_flags_mismatch(self):
        from normalize_ets2026 import assemble_test

        pages, media = self._sample_lc_and_rc()
        pages["rc"]["questions"][0]["correct_letter"] = None
        grid = {101: "C"}
        rc_stimuli = {
            "groups": [
                {
                    "questions": [131, 132, 133, 134],
                    "part": 6,
                    "title": "Questions 131-134",
                    "materials": [
                        {
                            "material_key": "doc1",
                            "material_type": "RICH_TEXT",
                            "visibility": "BEFORE_SUBMIT",
                            "position": 1,
                            "body": {
                                "document_kind": "NOTICE",
                                "blocks": [
                                    {
                                        "type": "paragraph",
                                        "inlines": [
                                            {"type": "text", "text": "A "},
                                            {"type": "blank", "blank_key": "b1"},
                                            {"type": "blank", "blank_key": "b2"},
                                            {"type": "blank", "blank_key": "b3"},
                                            {"type": "blank", "blank_key": "b4"},
                                        ],
                                    }
                                ],
                            },
                        }
                    ],
                }
            ]
        }
        res = assemble_test(1, pages["lc"], pages["rc"], grid, media, rc_stimuli, {})
        q101 = next(q for q in res["canonical"]["questions"] if q["number"] == 101)
        self.assertEqual(q101["correct_letter"], "C")
        self.assertEqual(res["validation"]["blocking_count"], 0)
        self.assertLessEqual(res["export_depth"], 10)

        # Conflict between draft and grid must block publication
        pages["rc"]["questions"][0]["correct_letter"] = "A"
        conflict_res = assemble_test(1, pages["lc"], pages["rc"], {101: "C"}, media, rc_stimuli, {})
        self.assertTrue(any(i["code"] == "KEY_MISMATCH" for i in conflict_res["validation"]["issues"]))

    def test_assemble_test_preserves_table_correction_headers_and_rows(self):
        from normalize_ets2026 import assemble_test

        pages, media = self._sample_lc_and_rc()
        corrupted_rows = [
            ["9:45 AM.", "“Optical Systems”", "Lecture by Prof. Okada", ""],
            ["10:30 a.m.", "“Quantum Optics”", "Presentation by W. McCabe", ""],
        ]
        clean_rows = [r[:3] for r in corrupted_rows]
        rc_stimuli = {
            "groups": [
                {
                    "questions": [186, 187, 188, 189, 190],
                    "part": 7,
                    "title": "Questions 186-190",
                    "materials": [
                        {
                            "material_key": "doc3",
                            "material_type": "TABLE",
                            "visibility": "BEFORE_SUBMIT",
                            "position": 1,
                            "body": {
                                "title": "Viewing Room Schedule",
                                "headers": ["Event Title Event Description ...", "Time", "- Event Title", "Event Description ;"],
                                "rows": corrupted_rows,
                            },
                        }
                    ],
                }
            ]
        }
        corrections = {
            "groups": [
                {
                    "test": 7,
                    "start": 186,
                    "set": {
                        "materials": [
                            {
                                "material_key": "doc3",
                                "material_type": "TABLE",
                                "visibility": "BEFORE_SUBMIT",
                                "position": 1,
                                "body": {
                                    "title": "Viewing Room Schedule",
                                    "headers": ["Time", "Event Title", "Event Description"],
                                    "rows": clean_rows,
                                },
                            }
                        ]
                    },
                }
            ]
        }
        res = assemble_test(7, pages["lc"], pages["rc"], {}, media, rc_stimuli, corrections)
        self.assertEqual(res["validation"]["blocking_count"], 0)
        g186 = next(x for x in res["export"]["items"] if x.get("external_key") == "ets2026-t07-g186")
        tbl = g186["materials"][0]["body"]
        self.assertEqual(tbl["headers"], ["Time", "Event Title", "Event Description"])
        self.assertEqual(tbl["rows"], clean_rows)
        self.assertTrue(all(len(r) == 3 for r in tbl["rows"]))

    def test_local_t07_g186_correction_preserves_baseline_table(self):
        import json
        from normalize_ets2026 import assemble_test, load_rc_grid_keys

        base = Path(".local/toeic/ets2026")
        if not (base / "corrections.json").exists() or not (base / "exports/test-07.json").exists():
            self.skipTest("Local ETS2026 dataset not present")
        corr = json.loads((base / "corrections.json").read_text(encoding="utf8"))
        exp7 = json.loads((base / "exports/test-07.json").read_text(encoding="utf8"))
        baseline_g186 = next(x for x in exp7["items"] if x.get("external_key") == "ets2026-t07-g186")
        baseline_doc3 = next(m["body"] for m in baseline_g186["materials"] if m["material_key"] == "doc3")

        canon7 = json.loads((base / "canonical/test-07.json").read_text(encoding="utf8"))
        all_items = canon7["questions"] + canon7["groups"]
        media = {
            "audio": {x.get("number", x.get("questions", [None])[0]): x["audio"] for x in all_items if "audio" in x},
            "audio_seconds": {x.get("number", x.get("questions", [None])[0]): x["audio_seconds"] for x in all_items if "audio_seconds" in x},
            "images": {x["number"]: x["image"] for x in canon7["questions"] if "image" in x},
            "graphics": {
                x["questions"][0]: ({"type": "TABLE", "body": x["table"]} if "table" in x else x["image"])
                for x in canon7["groups"]
                if "table" in x or "image" in x
            },
        }
        res = assemble_test(
            7,
            json.loads((base / "key-drafts/lc-07.json").read_text(encoding="utf8")),
            json.loads((base / "key-drafts/rc-07.json").read_text(encoding="utf8")),
            load_rc_grid_keys(base / "keys-original", 7),
            media,
            json.loads((base / "rc-stimuli/test-07.json").read_text(encoding="utf8")),
            corr,
        )
        self.assertEqual(res["validation"]["blocking_count"], 0)
        new_g186 = next(x for x in res["export"]["items"] if x.get("external_key") == "ets2026-t07-g186")
        new_doc3 = next(m["body"] for m in new_g186["materials"] if m["material_key"] == "doc3")
        self.assertEqual(new_doc3["headers"], baseline_doc3["headers"])
        self.assertEqual(new_doc3["rows"], baseline_doc3["rows"])
        self.assertEqual(new_doc3, baseline_doc3)
        self.assertEqual([m["material_key"] for m in new_g186["materials"]], ["doc1", "doc2", "doc3"])


def audio_fixture(test_number=1):
    names = [f"E26-T{test_number:02}-{q:02}.mp3" for q in range(1, 32)]
    names += [f"E26-T{test_number:02}-{q:02}-{q+2:02}.mp3" for q in range(32, 101, 3)]
    return [Path(name) for name in names]


class ExtractionTests(unittest.TestCase):
    def test_audio_ranges_cover_exactly_1_to_100(self):
        result = validate_audio_ranges(audio_fixture(), 1)
        self.assertEqual(len(result), 54)
        self.assertEqual(result[-1]["questions"], [98, 99, 100])

    def test_duplicate_audio_range_is_error(self):
        files = audio_fixture()
        with self.assertRaisesRegex(ValueError, "overlap"):
            validate_audio_ranges(files + [files[0]], 1)

    def test_missing_audio_range_is_error(self):
        with self.assertRaisesRegex(ValueError, "missing"):
            validate_audio_ranges(audio_fixture()[1:], 1)

    def test_audio_test_number_cannot_be_taken_from_sort_order(self):
        with self.assertRaisesRegex(ValueError, "test"):
            validate_audio_ranges(audio_fixture(2), 1)

    def test_wrong_group_boundaries_are_rejected_even_when_coverage_matches(self):
        files = audio_fixture()
        files[31:33] = [Path("E26-T01-32-35.mp3"), Path("E26-T01-36-37.mp3")]
        with self.assertRaisesRegex(ValueError, "group"):
            validate_audio_ranges(files, 1)

    def test_checkpoint_invalidated_when_source_or_engine_changes(self):
        config = {"engine": "test-1", "dpi": 300, "language": "eng"}
        initial = checkpoint_key("aaa", 1, config)
        self.assertEqual(initial, checkpoint_key("aaa", 1, dict(reversed(list(config.items())))))
        self.assertNotEqual(initial, checkpoint_key("bbb", 1, config))
        self.assertNotEqual(initial, checkpoint_key("aaa", 2, config))
        self.assertNotEqual(initial, checkpoint_key("aaa", 1, {**config, "engine": "test-2"}))
        self.assertNotEqual(initial, checkpoint_key("aaa", 1, {**config, "language": "vie"}))

    def test_tsv_keeps_coordinates_confidence_and_low_confidence_words(self):
        tsv = "level\tpage_num\tblock_num\tpar_num\tline_num\tword_num\tleft\ttop\twidth\theight\tconf\ttext\n5\t1\t2\t1\t3\t1\t20\t40\t50\t12\t18.5\tNOT\n"
        words = parse_tsv(tsv)
        self.assertEqual(words[0]["text"], "NOT")
        self.assertEqual(words[0]["bbox"], [20, 40, 70, 52])
        self.assertEqual(words[0]["confidence"], 18.5)

    def test_is_directions_box_detects_part6_and_part7_directions_even_when_tall(self):
        from extract_ets2026 import _is_directions_box

        words = [
            {"text": "PART", "bbox": [300, 260, 380, 290]},
            {"text": "7", "bbox": [390, 260, 410, 290]},
            {"text": "Directions:", "bbox": [430, 260, 580, 290]},
        ]
        self.assertTrue(_is_directions_box([280, 235, 1940, 398], words))
        self.assertFalse(_is_directions_box([289, 782, 1946, 878], [{"text": "Look", "bbox": [310, 800, 370, 830]}]))

    def test_words_to_paragraphs_orders_two_column_unboxed_articles_left_then_right(self):
        from extract_ets2026 import _words_to_paragraphs

        words = []
        # Headline spanning middle x~1200
        words.append({"text": "Local", "bbox": [900, 220, 1020, 255]})
        words.append({"text": "Museum", "bbox": [1040, 220, 1220, 255]})
        words.append({"text": "Opens", "bbox": [1240, 220, 1380, 255]})
        # 20 lines in left column (x=400..1080) and right column (x=1220..1900)
        for row in range(18):
            y = 300 + row * 40
            words.append({"text": f"L{row}a", "bbox": [400, y, 520, y + 25]})
            words.append({"text": f"L{row}b", "bbox": [540, y, 900, y + 25]})
            words.append({"text": f"R{row}a", "bbox": [1250, y, 1450, y + 25]})
            words.append({"text": f"R{row}b", "bbox": [1470, y, 1850, y + 25]})

        text = _words_to_paragraphs(words, split_columns=True)
        self.assertLess(text.index("L17b"), text.index("R0a"))

    def test_words_to_paragraphs_splits_part6_wide_spaced_paragraphs(self):
        from extract_ets2026 import _words_to_paragraphs

        # Part 6 prose has ~91px wrapped-line gap (room for blank numbers) and ~126px paragraph gap
        words = [
            {"text": "Title", "bbox": [60, 85, 200, 115]},
            {"text": "First", "bbox": [60, 210, 140, 240]},
            {"text": "line", "bbox": [150, 210, 220, 240]},
            {"text": "wrapped", "bbox": [60, 301, 180, 331]},
            {"text": "here.", "bbox": [190, 301, 260, 331]},
            {"text": "continued", "bbox": [60, 392, 190, 422]},
            {"text": "prose.", "bbox": [200, 392, 280, 422]},
            {"text": "Next", "bbox": [60, 518, 130, 548]},
            {"text": "paragraph.", "bbox": [140, 518, 280, 548]},
        ]
        text = _words_to_paragraphs(words)
        self.assertEqual(text, "Title\n\nFirst line wrapped here. continued prose.\n\nNext paragraph.")

    def test_collect_unboxed_y_ranges_finds_passages_above_and_below_boxes(self):
        from extract_ets2026 import _collect_unboxed_y_ranges

        self.assertEqual(_collect_unboxed_y_ranges([[372, 1647, 1840, 1083]], 240, 2900), [(240, 1635), (2742, 2900)])
        self.assertEqual(_collect_unboxed_y_ranges([[553, 349, 1495, 722]], 240, 2800), [(1083, 2800)])
        self.assertEqual(_collect_unboxed_y_ranges([], 240, 2000), [(240, 2000)])

    def test_horizontal_ruled_table_detection_finds_band_columns(self):
        import numpy as np
        import cv2
        from extract_ets2026 import _detect_horizontal_table_bands

        img = np.full((500, 1000), 255, dtype=np.uint8)
        for y in (120, 190, 420):
            cv2.line(img, (40, y), (960, y), 0, 3)
        words = [
            {"text": "Feature", "bbox": [80, 140, 200, 170]},
            {"text": "Satisfaction", "bbox": [430, 140, 610, 170]},
            {"text": "Change", "bbox": [760, 140, 880, 170]},
            {"text": "Breakfast", "bbox": [80, 230, 230, 260]},
            {"text": "82%", "bbox": [480, 230, 560, 260]},
            {"text": "+10%", "bbox": [790, 230, 870, 260]},
            {"text": "Room", "bbox": [80, 300, 170, 330]},
            {"text": "91%", "bbox": [480, 300, 560, 330]},
            {"text": "+8%", "bbox": [790, 300, 860, 330]},
        ]
        tbl = _detect_horizontal_table_bands(img, words)
        self.assertIsNotNone(tbl)
        self.assertEqual(tbl["headers"], ["Feature", "Satisfaction", "Change"])
        self.assertEqual(tbl["rows"], [["Breakfast", "82%", "+10%"], ["Room", "91%", "+8%"]])

    def test_erase_outer_border_cc_removes_tilted_frame_keeps_interior(self):
        import numpy as np
        import cv2
        from extract_ets2026 import _erase_outer_border_cc

        img = np.full((300, 500), 255, dtype=np.uint8)
        # Draw a tilted outer frame spanning >70% width & height
        pts = np.array([[10, 12], [490, 4], [486, 288], [6, 294]], dtype=np.int32)
        cv2.polylines(img, [pts], True, 0, 4)
        # Draw interior text block
        cv2.rectangle(img, (120, 120), (200, 150), 0, -1)
        cleaned = _erase_outer_border_cc(img)
        self.assertEqual(int(cleaned[12, 10]), 255)
        self.assertEqual(int(cleaned[135, 160]), 0)

    def test_detect_p6_blanks_clusters_tilted_dashes_across_full_width(self):
        import numpy as np
        import cv2
        from extract_ets2026 import _detect_p6_blanks

        img = np.full((220, 400), 255, dtype=np.uint8)
        # 7 dashes with 1px y tilt (left=100..210) + question number "131." below
        for i in range(7):
            x0 = 100 + i * 16
            y0 = 60 + (i % 2)
            cv2.rectangle(img, (x0, y0), (x0 + 10, y0 + 3), 0, -1)
        cv2.putText(img, "131.", (120, 105), cv2.FONT_HERSHEY_SIMPLEX, 0.7, 0, 2)
        blanks = _detect_p6_blanks(img)
        self.assertEqual(len(blanks), 1)
        self.assertGreaterEqual(blanks[0][2], 100)
        self.assertEqual(blanks[0][4], 7)

    def test_parse_chat_messages_fixes_pronoun_pipe_without_touching_other_pipes(self):
        from normalize_ets2026 import parse_chat_messages

        raw = "Leakhena Seang (11:23 A.M.) | have plenty. Bits of sea glass | collected. Code A|B stays."
        chat = parse_chat_messages(raw, channel="TEXT_MESSAGE")
        self.assertEqual(len(chat["messages"]), 1)
        self.assertEqual(
            chat["messages"][0]["text"],
            "I have plenty. Bits of sea glass I collected. Code A|B stays.",
        )

    def test_chat_bubbles_keeps_short_middle_reply_and_order(self):
        import numpy as np
        import cv2
        from unittest.mock import patch
        from extract_ets2026 import _ocr_chat_bubbles
        from normalize_ets2026 import parse_chat_messages

        img = np.full((600, 800), 170, dtype=np.uint8)
        for y, h in [(20, 100), (170, 60), (280, 110)]:
            cv2.rectangle(img, (80, y), (720, y + h), 255, -1)
        texts = [
            {"text": "Alice (10:00 A.M.) First message."},
            {"text": "Bob (10:01 A.M.) Short reply."},
            {"text": "Alice (10:02 A.M.) Last message."},
        ]
        with patch("extract_ets2026.ocr_page", side_effect=texts):
            extracted = _ocr_chat_bubbles(img, Path("unused"))
        self.assertIsNotNone(extracted)
        chat = parse_chat_messages(extracted)
        self.assertEqual(len(chat["messages"]), 3)
        self.assertEqual([m["author"] for m in chat["messages"]], ["Alice", "Bob", "Alice"])
        self.assertEqual([m["text"] for m in chat["messages"]], ["First message.", "Short reply.", "Last message."])

    def test_chat_bubbles_keeps_long_bubble_over_half_height(self):
        import numpy as np
        import cv2
        from unittest.mock import patch
        from extract_ets2026 import _ocr_chat_bubbles
        from normalize_ets2026 import parse_chat_messages

        img = np.full((600, 800), 170, dtype=np.uint8)
        for y, h in [(20, 65), (120, 340)]:
            cv2.rectangle(img, (80, y), (720, y + h), 255, -1)
        texts = [
            {"text": "Carol (9:00 A.M.) Quick question?"},
            {"text": "Dan (9:05 A.M.) " + ("Long detailed reply. " * 12).strip()},
        ]
        with patch("extract_ets2026.ocr_page", side_effect=texts):
            extracted = _ocr_chat_bubbles(img, Path("unused"))
        self.assertIsNotNone(extracted)
        chat = parse_chat_messages(extracted)
        self.assertEqual(len(chat["messages"]), 2)
        self.assertEqual([m["anchor"] for m in chat["messages"]], ["m1", "m2"])
        self.assertIn("Long detailed reply.", chat["messages"][1]["text"])

    def test_chat_bubbles_falls_back_and_warns_when_one_bubble_fails_ocr(self):
        import warnings
        import numpy as np
        import cv2
        from unittest.mock import patch
        from extract_ets2026 import _extract_box_materials

        img = np.full((600, 800), 170, dtype=np.uint8)
        for y, h in [(20, 100), (170, 60), (280, 110)]:
            cv2.rectangle(img, (80, y), (720, y + h), 255, -1)
        # Bubble 1 succeeds, bubble 2 fails OCR (empty), bubble 3 not trusted; fallback returns only 2 msgs -> warns
        fallback_words = [
            {"text": "Alice", "bbox": [90, 30, 140, 50]},
            {"text": "(10:00", "bbox": [150, 30, 210, 50]},
            {"text": "A.M.)", "bbox": [215, 30, 260, 50]},
            {"text": "First.", "bbox": [90, 60, 150, 80]},
            {"text": "Alice", "bbox": [90, 290, 140, 310]},
            {"text": "(10:02", "bbox": [150, 290, 210, 310]},
            {"text": "A.M.)", "bbox": [215, 290, 260, 310]},
            {"text": "Last.", "bbox": [90, 320, 150, 340]},
        ]
        side_effects = [
            {"text": "Alice (10:00 A.M.) First."},
            {"text": ""},
            {"text": "Alice (10:00 A.M.) First. Alice (10:02 A.M.) Last.", "words": fallback_words},
        ]
        with patch("extract_ets2026.ocr_page", side_effect=side_effects):
            with warnings.catch_warnings(record=True) as caught:
                warnings.simplefilter("always")
                mats = _extract_box_materials(
                    img, is_p6=False, default_kind="OTHER", is_chat=True, chat_channel="TEXT_MESSAGE", executable=Path("unused")
                )
        self.assertTrue(any("Chat completeness mismatch" in str(w.message) for w in caught))
        self.assertEqual(len(mats[0]["body"]["messages"]), 2)


class FakeBackendClient:
    def __init__(self):
        self.calls = []
        self.assets_by_search = {}
        self.asset_details = {}
        self.upload_statuses = {}
        self.dryrun_response = {"id": "job-1", "status": "VALIDATED", "failedRows": 0, "totalRows": 62}
        self.confirm_response = {"jobId": "job-1", "status": "COMPLETED", "failedRows": 0}
        self.content_items = [{"id": "set-1", "contentType": "PRACTICE_SET", "title": "ETS TOEIC 2026 — Test 01", "status": "DRAFT"}]
        self.submit_response = {"success": True, "processed": 62}
        self.publish_response = {"success": True, "processed": 62}
        self.reserve_counter = 0

    def find_media_assets(self, search: str) -> list[dict]:
        self.calls.append(("find_media_assets", search))
        return self.assets_by_search.get(search, [])

    def get_media_asset(self, media_id: str) -> dict:
        self.calls.append(("get_media_asset", media_id))
        return self.asset_details[media_id]

    def get_upload_status(self, req_id: str) -> dict:
        self.calls.append(("get_upload_status", req_id))
        return self.upload_statuses[req_id]

    def reserve_upload(self, file_name: str, declared_size: int, mime_type: str, source_id: str) -> dict:
        self.reserve_counter += 1
        req_id = f"req-{self.reserve_counter}"
        med_id = f"med-{self.reserve_counter}"
        self.calls.append(("reserve_upload", file_name, declared_size, mime_type))
        return {"uploadRequestId": req_id, "mediaId": med_id, "status": "PENDING"}

    def stage_upload_bytes(self, req_id: str, data: bytes, mime_type: str) -> dict:
        self.calls.append(("stage_upload_bytes", req_id, len(data)))
        return {"uploadRequestId": req_id, "status": "STAGED"}

    def complete_upload(self, req_id: str) -> dict:
        self.calls.append(("complete_upload", req_id))
        return {"uploadRequestId": req_id, "status": "READY"}

    def archive_media_asset(self, media_id: str) -> dict:
        self.calls.append(("archive_media_asset", media_id))
        return {"id": media_id, "status": "ARCHIVED"}

    def create_import_job(self, filename: str, content: bytes, request_id: str, namespace: str) -> dict:
        self.calls.append(("create_import_job", filename, request_id, namespace))
        return dict(self.dryrun_response)

    def confirm_import_job(self, job_id: str) -> dict:
        self.calls.append(("confirm_import_job", job_id))
        return dict(self.confirm_response)

    def find_practice_sets(self, search: str) -> list[dict]:
        self.calls.append(("find_practice_sets", search))
        return self.content_items

    def submit_bundle(self, set_id: str) -> dict:
        self.calls.append(("submit_bundle", set_id))
        return dict(self.submit_response)

    def publish_bundle(self, set_id: str) -> dict:
        self.calls.append(("publish_bundle", set_id))
        return dict(self.publish_response)


class ImporterAndVerifierTests(unittest.TestCase):
    def test_imported_ets_sets_have_120_minute_limit(self):
        import json
        from unittest.mock import Mock
        from import_ets2026 import import_test_payload

        for test_number in range(1, 11):
            with self.subTest(test_number=test_number):
                client = FakeBackendClient()
                client.create_import_job = Mock(wraps=client.create_import_job)
                payload = {"schema_version": 1, "items": []}
                import_test_payload(client, test_number, payload, "src-1", {"tests": {}})
                imported = json.loads(client.create_import_job.call_args.args[1])
                self.assertEqual(imported["set"]["time_limit_minutes"], 120)
                self.assertEqual(imported["set"]["title"], f"ETS TOEIC 2026 — Test {test_number:02}")
                self.assertNotIn("set", payload)

    def test_nonlocal_target_rejected(self):
        from import_ets2026 import validate_local_url

        self.assertEqual(validate_local_url("http://127.0.0.1:8080/"), "http://127.0.0.1:8080")
        self.assertEqual(validate_local_url("http://localhost:8080"), "http://localhost:8080")
        for bad in ("https://api.masterenglish.vn", "https://staging.masterenglish.dev", "http://10.0.0.5:8080", "ftp://localhost:8080"):
            with self.assertRaises(ValueError):
                validate_local_url(bad)

    def test_upload_resumes_after_complete(self):
        from tempfile import TemporaryDirectory
        from import_ets2026 import ensure_media_uploaded

        with TemporaryDirectory() as tmp:
            p = Path(tmp) / "clip.mp3"
            p.write_bytes(b"mp3data")
            client = FakeBackendClient()
            client.asset_details["med-old"] = {"id": "med-old", "status": "READY", "checksumSha256": "abc"}
            state = {"media": {"clip.mp3": {"sha256": "abc", "upload_request_id": "req-old", "media_id": "med-old", "status": "COMPLETED"}}, "tests": {}}
            asset = {"filename": "clip.mp3", "path": str(p), "mime_type": "audio/mpeg", "bytes": 7, "sha256": "abc"}
            mid = ensure_media_uploaded(client, asset, "src-1", state)
            self.assertEqual(mid, "med-old")
            self.assertFalse(any(c[0] in {"reserve_upload", "stage_upload_bytes", "complete_upload"} for c in client.calls))

    def test_existing_ready_media_reused_only_when_checksum_matches(self):
        from tempfile import TemporaryDirectory
        from import_ets2026 import ensure_media_uploaded

        with TemporaryDirectory() as tmp:
            p = Path(tmp) / "img.png"
            p.write_bytes(b"pngbytes")
            client = FakeBackendClient()
            client.assets_by_search["img.png"] = [
                {"id": "med-match", "originalFilename": "img.png", "status": "READY", "checksumSha256": "sha-same"}
            ]
            state = {"media": {}, "tests": {}}
            mid = ensure_media_uploaded(client, {"filename": "img.png", "path": str(p), "mime_type": "image/png", "bytes": 8, "sha256": "sha-same"}, "src-1", state)
            self.assertEqual(mid, "med-match")
            self.assertFalse(any(c[0] == "reserve_upload" for c in client.calls))

            # Mismatched checksum archives stale asset and uploads new bytes
            client2 = FakeBackendClient()
            client2.assets_by_search["img.png"] = [
                {"id": "med-stale", "originalFilename": "img.png", "status": "READY", "checksumSha256": "sha-old"}
            ]
            client2.asset_details["med-1"] = {"id": "med-1", "status": "READY", "checksumSha256": "sha-new"}
            mid2 = ensure_media_uploaded(client2, {"filename": "img.png", "path": str(p), "mime_type": "image/png", "bytes": 8, "sha256": "sha-new"}, "src-1", {"media": {}, "tests": {}})
            self.assertEqual(mid2, "med-1")
            self.assertIn(("archive_media_asset", "med-stale"), client2.calls)
            self.assertTrue(any(c[0] == "reserve_upload" for c in client2.calls))

    def test_request_id_not_reused_for_changed_payload(self):
        from import_ets2026 import resolve_import_request_id

        state = {"tests": {"1": {"payload_sha256": "hash-v1", "request_id": "req-v1"}}}
        self.assertEqual(resolve_import_request_id(state, 1, "hash-v1"), "req-v1")
        req_v2 = resolve_import_request_id(state, 1, "hash-v2")
        self.assertNotEqual(req_v2, "req-v1")

    def test_invalid_dryrun_prevents_confirm(self):
        from import_ets2026 import import_test_payload

        client = FakeBackendClient()
        client.dryrun_response = {"id": "job-bad", "status": "FAILED", "failedRows": 2, "totalRows": 62}
        with self.assertRaises(RuntimeError):
            import_test_payload(client, 1, {"schema_version": 1, "items": []}, "src-1", {"media": {}, "tests": {}})
        self.assertFalse(any(c[0] == "confirm_import_job" for c in client.calls))

    def test_unresolved_flags_prevent_publish(self):
        from import_ets2026 import assert_validation_clean

        with self.assertRaises(RuntimeError):
            assert_validation_clean({"tests": [{"test_number": 4, "blocking_count": 1}]}, [4])

    def test_publish_uses_review_workflow(self):
        from import_ets2026 import publish_test_set

        author = FakeBackendClient()
        reviewer = FakeBackendClient()
        set_id = publish_test_set(author, reviewer, 1, {"media": {}, "tests": {}})
        self.assertEqual(set_id, "set-1")
        self.assertIn(("submit_bundle", "set-1"), author.calls)
        self.assertIn(("publish_bundle", "set-1"), reviewer.calls)
        self.assertNotIn(("publish_bundle", "set-1"), [c for c in author.calls])

    def test_publish_failure_keeps_existing_history(self):
        from import_ets2026 import publish_test_set

        author = FakeBackendClient()
        reviewer = FakeBackendClient()
        reviewer.publish_response = {"success": False, "issues": [{"code": "REVIEW_ERROR"}]}
        state = {"media": {}, "tests": {"1": {"set_id": "set-1", "published": True}, "2": {"set_id": "set-1"}}}
        with self.assertRaises(RuntimeError):
            publish_test_set(author, reviewer, 2, state)
        self.assertTrue(state["tests"]["1"]["published"])
        self.assertFalse(state["tests"]["2"].get("published", False))

    def test_expected_score_accounts_for_correct_wrong_unanswered(self):
        from verify_ets2026 import compute_expected_stats

        submitted = {"q1": "A", "q2": "B"}  # q1 right, q2 wrong, q3 unanswered
        key = {"q1": "A", "q2": "C", "q3": "D"}
        stats = compute_expected_stats(submitted, key)
        self.assertEqual(stats, {"total": 3, "answered": 2, "correct": 1, "wrong": 1, "unanswered": 1})

    def test_answer_key_transcript_explanation_hidden_before_submit(self):
        from verify_ets2026 import find_spoiler_leaks

        clean = {
            "status": "IN_PROGRESS",
            "items": [
                {
                    "snapshotId": "s1",
                    "prompt": "What?",
                    "materials": [{"material_type": "AUDIO", "visibility": "BEFORE_SUBMIT"}],
                    "options": [{"id": "o1", "body": "Yes"}],
                }
            ],
        }
        self.assertEqual(find_spoiler_leaks(clean), [])
        leaky = {
            "status": "IN_PROGRESS",
            "items": [
                {
                    "snapshotId": "s1",
                    "explanation": "Leak!",
                    "answerKey": {"correctOptionId": "o1"},
                    "materials": [{"material_type": "TRANSCRIPT", "visibility": "AFTER_SUBMIT", "body": {"segments": []}}],
                }
            ],
        }
        leaks = find_spoiler_leaks(leaky)
        self.assertEqual(len(leaks), 3)

    def test_all_ten_sets_checked(self):
        from verify_ets2026 import check_required_test_numbers

        self.assertEqual(check_required_test_numbers(list(range(1, 11)), range(1, 11)), [])
        self.assertEqual(check_required_test_numbers([1, 2, 4], range(1, 11)), [3, 5, 6, 7, 8, 9, 10])


if __name__ == "__main__":
    unittest.main()
