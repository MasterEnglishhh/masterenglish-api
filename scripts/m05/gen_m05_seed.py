"""Sinh V1__m05_local_seed.sql (brief T1 §4.6). Chạy: python -B scripts/m05/gen_m05_seed.py [file_ra]."""
import json, re, sys
from pathlib import Path
sys.stdout.reconfigure(encoding="utf-8")
REPO = Path(__file__).resolve().parents[2]
OUT = Path(sys.argv[1]) if len(sys.argv) > 1 else REPO / "src/main/resources/db/seed/m05/V1__m05_local_seed.sql"
BUCKET = "masterenglish-local-seed"

def U(tt, n):
    return f"e5000000-00{tt}-4000-8000-{n:012d}"

USER = U("01", 1)
TS = "TIMESTAMPTZ '2026-11-26 00:00:00+00'"

def lit(s):
    return "'" + s.replace("'", "''") + "'"

def jl(o):
    return lit(json.dumps(o, ensure_ascii=False, separators=(",", ":"))) + "::jsonb"

def nz(v, f=lit):
    return "NULL" if v is None else f(v)

out = []
def ins(table, cols, vals):
    out.append(f"INSERT INTO {table} ({', '.join(cols)}) VALUES ({', '.join(vals)}) ON CONFLICT DO NOTHING;")

def section(title):
    out.append("")
    out.append(f"-- {title}")

def item(item_id, ctype):
    ins("content_items", ["id", "content_type", "created_by"], [lit(item_id), lit(ctype), lit(USER)])

def revision(rev_id, item_id, envelope):
    ins("content_revisions",
        ["id", "content_item_id", "version_no", "schema_version", "snapshot", "status",
         "created_by", "reviewed_by", "reviewed_at", "created_at", "updated_at"],
        [lit(rev_id), lit(item_id), "1", "1", jl(envelope), "'APPROVED'",
         lit(USER), lit(USER), TS, TS, TS])

def media_refs(rev_id, media_ids):
    for m in media_ids:
        out.append(
            f"INSERT INTO revision_media_refs (revision_id, media_id, usage_role) "
            f"SELECT {lit(rev_id)}, {lit(m)}, 'STIMULUS' "
            f"WHERE NOT EXISTS (SELECT 1 FROM content_revisions WHERE id = {lit(rev_id)} AND status = 'PUBLISHED') "
            f"ON CONFLICT DO NOTHING;")

def publish(rev_id, item_id):
    out.append(f"UPDATE content_revisions SET status = 'PUBLISHED', published_at = {TS} "
               f"WHERE id = {lit(rev_id)} AND status = 'APPROVED';")
    out.append(f"UPDATE content_items SET published_revision_id = {lit(rev_id)} "
               f"WHERE id = {lit(item_id)} AND published_revision_id IS NULL;")

# ---------- media (TT=02) ----------
MEDIA = {
    1: ("IMAGE", "image/jpeg", "jpg", None),
    2: ("AUDIO", "audio/mpeg", "mp3", 19000),
    3: ("IMAGE", "image/jpeg", "jpg", None),
    4: ("AUDIO", "audio/mpeg", "mp3", 18000),
    5: ("AUDIO", "audio/mpeg", "mp3", 12000),
    6: ("AUDIO", "audio/mpeg", "mp3", 12000),
    7: ("AUDIO", "audio/mpeg", "mp3", 41000),
    8: ("AUDIO", "audio/mpeg", "mp3", 38000),
    9: ("AUDIO", "audio/mpeg", "mp3", 2000),
}
def mid(m):
    return U("02", m)

# ---------- groups (TT=20) ----------
GROUPS = {
    1: dict(part=3, gtype="CONVERSATION", title="Seed P3 - Training room", mats=[
        dict(key="audio", type="AUDIO", usage="STIMULUS", media=7, body={"duration_seconds": 41}),
        dict(key="graphic", type="TABLE", usage="STIMULUS", media=None, body={
            "title": "Training rooms - Thursday", "headers": ["Room", "Available from"],
            "rows": [["Room A", "9:00 A.M."], ["Room B", "Closed for repair"], ["Room C", "11:00 A.M."], ["Room D", "2:00 P.M."]]}),
        dict(key="transcript", type="TRANSCRIPT", usage="TRANSCRIPT", media=None, body={"segments": [
            {"type": "speech", "speaker": "W-Am", "text": "Daniel, Priya, the projector in Room B stopped working again this morning."},
            {"type": "speech", "speaker": "M-Cn", "text": "That's the third time this month. Should we move Thursday's workshop?"},
            {"type": "speech", "speaker": "W-Br", "text": "Room D is free on Thursday, but only in the afternoon."},
            {"type": "speech", "speaker": "M-Cn", "text": "Then let's start at two thirty. I'll update the invitation."},
            {"type": "pause", "seconds": 8}]}),
    ]),
    2: dict(part=4, gtype="TALK", title="Seed P4 - Factory tour", mats=[
        dict(key="audio", type="AUDIO", usage="STIMULUS", media=8, body={"duration_seconds": 38}),
        dict(key="schedule", type="TABLE", usage="STIMULUS", media=None, body={
            "title": "Factory tour - Friday", "headers": ["Stop", "Time"],
            "rows": [["Reception", "10:00 A.M."], ["Assembly line", "10:20 A.M."], ["Quality lab", "10:50 A.M."], ["Gift shop", "11:20 A.M."]]}),
        dict(key="transcript", type="TRANSCRIPT", usage="TRANSCRIPT", media=None, body={"segments": [
            {"type": "speech", "speaker": "N", "text": "Questions refer to the following talk and schedule."},
            {"type": "speech", "speaker": "W-Br", "text": "Welcome to Norvik Electronics. Before we begin, please note one change to the schedule. The quality lab is being cleaned this morning, so we will visit it last, right after the gift shop. Please keep your visitor badges on at all times."},
            {"type": "pause", "seconds": 8}]}),
    ]),
    3: dict(part=6, gtype="TEXT_COMPLETION", title="Seed P6 - Program order", mats=[
        dict(key="email", type="RICH_TEXT", usage="STIMULUS", media=None, body={
            "document_kind": "EMAIL",
            "header": {"from": "Lena Ortiz (l.ortiz@harbourprint.example)", "to": "Sam Achebe (s.achebe@northfield.example)",
                       "subject": "Your program order", "date": "14 March"},
            "blocks": [
                {"type": "paragraph", "inlines": [{"type": "text", "text": "Thank you for choosing Harbour Print. Your order of 300 conference programs has been "}, {"type": "blank", "blank_key": "b1"}, {"type": "text", "text": " and will ship on Monday."}]},
                {"type": "paragraph", "inlines": [{"type": "text", "text": "Because the cover uses a "}, {"type": "blank", "blank_key": "b2"}, {"type": "text", "text": " paper, please allow one extra day for drying. "}, {"type": "blank", "blank_key": "b3"}]},
                {"type": "paragraph", "inlines": [{"type": "text", "text": "If you need to change the delivery address, reply to this e-mail "}, {"type": "blank", "blank_key": "b4"}, {"type": "text", "text": " Friday."}]}]}),
    ]),
    4: dict(part=7, gtype="PASSAGE", title="Seed P7 - Printer chat", mats=[
        dict(key="chat", type="CHAT", usage="STIMULUS", media=None, body={"channel": "ONLINE_CHAT", "title": "Team chat", "messages": [
            {"anchor": "t0915", "author": "Hana Silva", "time": "9:15 A.M.", "text": "Is the printer on the third floor working again?"},
            {"anchor": "t0917", "author": "Omar Haddad", "time": "9:17 A.M.", "text": "I wouldn't count on it."},
            {"anchor": "t0918", "author": "Hana Silva", "time": "9:18 A.M.", "text": "OK, I'll use the one in the lobby."}]}),
    ]),
    5: dict(part=7, gtype="PASSAGE", title="Seed P7 - Quarterly lunch", mats=[
        dict(key="memo", type="RICH_TEXT", usage="STIMULUS", media=None, body={
            "document_kind": "MEMO",
            "header": {"from": "Office Services", "to": "All staff", "subject": "Quarterly lunch", "date": "2 May"},
            "blocks": [
                {"type": "paragraph", "inlines": [{"type": "text", "text": "Our quarterly staff lunch will be held in the boardroom on Friday. "}, {"type": "insert", "position": 1}, {"type": "text", "text": " Vegetarian options will be available. "}, {"type": "insert", "position": 2}]},
                {"type": "paragraph", "inlines": [{"type": "text", "text": "Please confirm your attendance by Wednesday. "}, {"type": "insert", "position": 3}, {"type": "text", "text": " Late replies cannot be included in the order. "}, {"type": "insert", "position": 4}]}]}),
        dict(key="chat", type="CHAT", usage="STIMULUS", media=None, body={"channel": "TEXT_MESSAGE", "messages": [
            {"anchor": "t1043", "author": "Mara Lindqvist", "time": "10:43 A.M.", "text": "The caterer just called. They can only deliver at noon."},
            {"anchor": "t1047", "author": "Kenji Watanabe", "time": "10:47 A.M.", "text": "That works. I'll ask reception to hold the boardroom."},
            {"anchor": "t1049", "author": "Mara Lindqvist", "time": "10:49 A.M.", "text": "Perfect. I'll update the memo."}]}),
    ]),
}

# ---------- questions (TT=10..13) ----------
PHOTO1 = "Two workers are carrying a long table through an open doorway."
PHOTO2 = "A woman is watering plants on a balcony."
Q = {}
def q(num, **kw):
    kw.setdefault("cat", "TOEIC"); kw.setdefault("part", None); kw.setdefault("group", None)
    kw.setdefault("gpos", None); kw.setdefault("kind", "STANDARD"); kw.setdefault("prompt", None)
    kw.setdefault("ospk", None); kw.setdefault("pspk", None); kw.setdefault("ptrans", None)
    kw.setdefault("insert", None); kw.setdefault("blank", None); kw.setdefault("refs", [])
    kw.setdefault("evid", []); kw.setdefault("mats", []); kw.setdefault("topics", []); kw.setdefault("words", [])
    kw.setdefault("mode", "STANDARD")
    Q[num] = dict(kw, num=num)

q(1, part=1, ospk="M-Au", opts=["They're painting a doorway.", "They're folding some chairs.", "They're carrying a table.", "They're closing a window."], correct=3,
  expl="Only statement C describes two people moving a table.",
  mats=[dict(key="photo", type="IMAGE", usage="STIMULUS", media=1, body={"alt_text": PHOTO1}),
        dict(key="audio", type="AUDIO", usage="STIMULUS", media=2, body={"duration_seconds": 19})])
q(2, part=1, ospk="W-Am", opts=["She's hanging laundry.", "She's watering some plants.", "She's closing a window.", "She's sweeping the floor."], correct=2,
  expl="Only statement B describes a woman watering plants.",
  mats=[dict(key="photo", type="IMAGE", usage="STIMULUS", media=3, body={"alt_text": PHOTO2}),
        dict(key="audio", type="AUDIO", usage="STIMULUS", media=4, body={"duration_seconds": 18})])
q(3, part=2, pspk="W-Br", ptrans="Where should I leave these invoices?", ospk="M-Cn",
  opts=["In the tray on my desk.", "Yes, I paid them yesterday.", "About twenty pages."], correct=1,
  expl="Response A says where the invoices should go.",
  mats=[dict(key="audio", type="AUDIO", usage="STIMULUS", media=5, body={"duration_seconds": 12})])
q(4, part=2, pspk="M-Au", ptrans="Who's leading tomorrow's training session?", ospk="W-Am",
  opts=["In Conference Room 2.", "Ms. Ito from the sales team.", "It starts at nine."], correct=2,
  expl="Response B names the person who leads the session.",
  mats=[dict(key="audio", type="AUDIO", usage="STIMULUS", media=6, body={"duration_seconds": 12})])
q(5, part=3, group=1, gpos=1, prompt="What problem does the woman mention?",
  opts=["A room is too small.", "Some equipment is broken.", "A meeting was canceled.", "A colleague is late."], correct=2,
  expl="The woman says the projector in Room B stopped working.", evid=[{"material_key": "transcript"}])
q(6, part=3, group=1, gpos=2, kind="GRAPHIC", prompt="Look at the graphic. Which room will the workshop most likely use?",
  opts=["Room A", "Room B", "Room C", "Room D"], correct=4,
  expl="Room D is free only in the afternoon and the workshop moves to two thirty.",
  refs=[{"material_key": "graphic"}], evid=[{"material_key": "graphic"}, {"material_key": "transcript"}])
q(7, part=3, group=1, gpos=3, kind="INTENT", prompt='Why does the man say, "That\'s the third time this month"?',
  opts=["To express frustration with a repeated problem.", "To correct a schedule.", "To praise a coworker.", "To request a new projector model."], correct=1,
  expl="The man is annoyed because the same problem has happened again.", evid=[{"material_key": "transcript"}])
q(8, part=4, group=2, gpos=1, prompt="Where most likely are the listeners?",
  opts=["At a train station", "At a factory", "At a hotel", "At a museum"], correct=2,
  expl="The talk describes a factory tour with several stops.")
q(9, part=4, group=2, gpos=2, kind="GRAPHIC", prompt="Look at the graphic. Which stop will be visited last?",
  opts=["Reception", "Assembly line", "Quality lab", "Gift shop"], correct=3,
  expl="The talk says the quality lab will be visited last.", refs=[{"material_key": "schedule"}])
q(10, part=4, group=2, gpos=3, prompt="What are listeners asked to do?",
  opts=["Turn off their phones", "Keep their badges on", "Sign a form", "Wait at reception"], correct=2,
  expl="The speaker asks listeners to keep their visitor badges on.")
q(11, part=5, prompt="The new software will be installed ------- the end of the month.",
  opts=["by", "until", "since", "among"], correct=1, expl="'By' means no later than, which fits a deadline.")
q(12, part=5, prompt="Ms. Park asked the team to submit their reports -------.",
  opts=["prompt", "promptly", "prompted", "prompting"], correct=2,
  expl="An adverb is needed after the verb 'submit', so 'promptly' fits.")
q(13, part=5, prompt="All visitors must ------- at the front desk upon arrival.",
  opts=["registers", "registering", "register", "registered"], correct=3,
  expl="'Must' is followed by the base form of the verb.")
q(14, part=6, group=3, gpos=1, blank="b1", opts=["confirmed", "confirm", "confirming", "confirmation"], correct=1,
  expl="The passive form 'has been confirmed' needs the past participle.", refs=[{"material_key": "email"}])
q(15, part=6, group=3, gpos=2, blank="b2", opts=["gloss", "glossy", "glossily", "glossiness"], correct=2,
  expl="'Glossy' is an adjective and describes the cover paper.", refs=[{"material_key": "email"}])
q(16, part=6, group=3, gpos=3, blank="b3", kind="SENTENCE_INSERTION",
  opts=["Our office is closed on public holidays.", "Thank you for attending the conference.",
        "We apologize for the delay this may cause.", "The invoice was paid in full last week."], correct=3,
  expl="Only the apology fits after the note about the drying delay.", refs=[{"material_key": "email"}])
q(17, part=6, group=3, gpos=4, blank="b4", opts=["before", "during", "between", "among"], correct=1,
  expl="'Before Friday' gives the deadline for replies.", refs=[{"material_key": "email"}])
q(18, part=7, group=4, gpos=1, kind="INTENT",
  prompt='At 9:17 A.M., what does Mr. Haddad mean when he writes, "I wouldn\'t count on it"?',
  opts=["The printer may still not work.", "He has not counted the copies.", "He will repair the printer.", "The lobby is closed."], correct=1,
  expl="Mr. Haddad doubts the printer will work.",
  refs=[{"material_key": "chat", "anchor": "t0917"}], evid=[{"material_key": "chat", "anchor": "t0917"}])
q(19, part=7, group=4, gpos=2, prompt="What will Ms. Silva probably do next?",
  opts=["Call a technician", "Use another printer", "Go home early", "Order paper"], correct=2,
  expl="Ms. Silva says she will use the one in the lobby.", evid=[{"material_key": "chat", "anchor": "t0918"}])
q(20, part=7, group=5, gpos=1, kind="INSERTION_POSITION",
  prompt="In which of the positions marked [1], [2], [3], and [4] does the following sentence best belong?",
  insert="Lunch will be served at noon.", opts=["[1]", "[2]", "[3]", "[4]"], correct=1,
  expl="The sentence about noon follows the first mention of the lunch.", refs=[{"material_key": "memo"}])
q(21, part=7, group=5, gpos=2, kind="INTENT",
  prompt='At 10:47 A.M., what does Mr. Watanabe most likely mean when he writes, "That works"?',
  opts=["He accepts the delivery time.", "He fixed a device.", "He will cancel the lunch.", "He needs a larger room."], correct=1,
  expl="The chat shows he accepts the noon delivery.", refs=[{"material_key": "chat", "anchor": "t1047"}])
q(22, part=7, group=5, gpos=3, kind="NOT_EXCEPT", prompt="What is NOT mentioned in the memo?",
  opts=["The location of the lunch", "Vegetarian options", "A reply deadline", "The price of the meal"], correct=4,
  expl="The memo does not mention the price of the meal.", refs=[{"material_key": "memo"}])
q(23, part=7, group=5, gpos=4, prompt="When must staff confirm attendance?",
  opts=["Monday", "Wednesday", "Friday", "Saturday"], correct=2,
  expl="The memo asks staff to confirm attendance by Wednesday.", evid=[{"material_key": "memo"}])
q(24, part=7, group=5, gpos=5, prompt="Who will update the memo?",
  opts=["Ms. Lindqvist", "Mr. Watanabe", "The caterer", "Reception"], correct=1,
  expl="Ms. Lindqvist writes that she will update the memo.", evid=[{"material_key": "chat", "anchor": "t1049"}])
q(31, cat="VOCABULARY", mode="LISTEN_AND_CHOOSE", opts=["resilient", "reliant", "resident", "relevant"], correct=1,
  expl="'Resilient' means able to recover quickly; the other options sound similar.",
  mats=[dict(key="audio", type="AUDIO", usage="STIMULUS", media=9, body={"duration_seconds": 2})], words=["S1"])
q(32, cat="VOCABULARY", mode="TRANSLATE_EN_VI", prompt="resilient",
  opts=["kiên cường, phục hồi nhanh", "tạm thời", "dễ vỡ", "đắt đỏ"], correct=1,
  expl="'Resilient' means able to recover quickly.", words=["S1"])
q(33, cat="VOCABULARY", prompt="The supply chain proved ------- during the storm.",
  opts=["resilient", "resiliently", "resilience", "resiliency"], correct=1,
  expl="The blank needs an adjective after 'proved'.", words=["S1"])
q(41, cat="GRAMMAR", prompt="The store opens ------- 9 A.M.", opts=["at", "on", "in", "by"], correct=1,
  expl="'At' is used with clock times.", topics=["T1"])
q(42, cat="GRAMMAR", prompt="We met ------- Monday.", opts=["at", "on", "in", "since"], correct=2,
  expl="'On' is used with days of the week.", topics=["T1"])
q(43, cat="GRAMMAR", prompt="She was born ------- 1998.", opts=["at", "on", "in", "for"], correct=3,
  expl="'In' is used with years.", topics=["T1"])

def qid(num):
    return U("10", num)
def qrev(num):
    return U("11", num)
def qopt(num, o):
    return U("12", num * 100 + o)
def qmat(num, pos):
    return U("13", num * 100 + pos)
def gid(g):
    return U("20", g)
def grev(g):
    return U("21", g)
def gmat(g, pos):
    return U("22", g * 100 + pos)
TOPIC = U("50", 1)
TOPIC_REV = U("51", 1)
WORD = U("40", 1)
WORD_REV = U("41", 1)
SENSE = U("42", 1)
SENSE_ID = {"S1": SENSE}
TOPIC_ID = {"T1": TOPIC}
SETS = {
    1: dict(cat="TOEIC", title="Seed TOEIC mixed (P1-P7)", mode="FIXED", config={}, topic=None,
            items=[("q", 1), ("q", 2), ("q", 3), ("q", 4), ("g", 1), ("g", 2), ("q", 11), ("q", 12),
                   ("q", 13), ("g", 3), ("g", 4), ("g", 5)]),
    2: dict(cat="VOCABULARY", title="Seed vocabulary - resilient", mode="FIXED", config={}, topic=None,
            items=[("q", 31), ("q", 32), ("q", 33)]),
    3: dict(cat="GRAMMAR", title="Seed grammar - prepositions of time", mode="DYNAMIC",
            config={"questionCount": 3}, topic=TOPIC, items=[]),
}
def setid(s):
    return U("30", s)
def setrev(s):
    return U("31", s)
def setitem(s, p):
    return U("32", s * 100 + p)

# ---------- SQL ----------
out.append("-- M05 local seed (brief T1 §4.6). Idempotent: every statement is re-runnable. Local/test only.")
out.append("-- Fixed timestamp 2026-11-26 00:00:00+00. No DO blocks, no {{ }} template tokens.")
out.append("-- Answer keys are the in-bold options of the brief; media object keys are content/<uuid>.<ext>.")

section("1. User (no password, no role)")
ins("users", ["id", "email", "password_hash", "first_name", "last_name", "display_name", "status", "email_verified_at"],
    [lit(USER), lit("m05-seed@masterenglish.local"), lit("!"), lit("M05"), lit("Seed"), lit("M05 Seed"), lit("ACTIVE"), TS])

section("2. Media (9 rows)")
for m, (mtype, mime, ext, dur) in MEDIA.items():
    mid_ = mid(m)
    width, height = (1280, 853) if mtype == "IMAGE" else (None, None)
    size = 48000 if mtype == "IMAGE" else 160000
    checksum = "0" * 63 + str(m)
    ins("media_assets",
        ["id", "media_type", "purpose", "bucket", "object_key", "original_filename", "mime_type",
         "file_size_bytes", "duration_ms", "width", "height", "checksum_sha256", "uploaded_by", "status"],
        [lit(mid_), lit(mtype), lit("CONTENT"), lit(BUCKET), lit(f"content/{mid_}.{ext}"),
         lit(f"m05-seed-{m}.{ext}"), lit(mime), str(size), nz(dur, str), nz(width, str), nz(height, str),
         lit(checksum), lit(USER), lit("READY")])

section("3. GRAMMAR_TOPIC T1 (Prepositions of time)")
topic_env = {"schema_version": 1, "content_type": "GRAMMAR_TOPIC", "data": {
    "slug": "m05-seed-prepositions-of-time", "name": "Prepositions of time",
    "description": "Seed topic: at, on and in with times, days and years.", "difficulty": "BASIC", "sort_order": 900}}
item(TOPIC, "GRAMMAR_TOPIC")
revision(TOPIC_REV, TOPIC, topic_env)
publish(TOPIC_REV, TOPIC)
ins("grammar_topics", ["id", "published_revision_id", "slug", "name", "description", "difficulty", "sort_order"],
    [lit(TOPIC), lit(TOPIC_REV), lit("m05-seed-prepositions-of-time"), lit("Prepositions of time"),
     lit("Seed topic: at, on and in with times, days and years."), lit("BASIC"), "900"])

section("4. WORD W01 resilient, sense 01")
word_env = {"schema_version": 1, "content_type": "WORD", "data": {
    "lemma": "resilient", "language_code": "en", "ipa": "/rɪˈzɪliənt/",
    "senses": [{"id": SENSE, "sense_no": 1, "part_of_speech": "ADJECTIVE", "cefr_level": "B2",
                "meaning_vi": "kiên cường, phục hồi nhanh"}]}}
item(WORD, "WORD")
revision(WORD_REV, WORD, word_env)
publish(WORD_REV, WORD)
ins("words", ["id", "published_revision_id", "lemma", "language_code", "ipa"],
    [lit(WORD), lit(WORD_REV), lit("resilient"), lit("en"), lit("/rɪˈzɪliənt/")])
ins("word_senses", ["id", "word_id", "word_revision_id", "sense_no", "part_of_speech", "cefr_level", "meaning_vi"],
    [lit(SENSE), lit(WORD), lit(WORD_REV), "1", lit("ADJECTIVE"), lit("B2"), lit("kiên cường, phục hồi nhanh")])

section("5. QUESTION_GROUP G01-G05 with group_materials")
GROUP_TITLE = {}
for g, spec in GROUPS.items():
    gitem, grv = gid(g), grev(g)
    item(gitem, "QUESTION_GROUP")
    mats_env = []
    for pos, m in enumerate(spec["mats"], start=1):
        vis = "BEFORE_SUBMIT" if m["usage"] == "STIMULUS" else "AFTER_SUBMIT"
        e = {"material_key": m["key"], "material_type": m["type"], "visibility": vis, "position": pos, "body": m["body"]}
        if m["media"]:
            e["media_asset_id"] = mid(m["media"])
        mats_env.append(e)
    env = {"schema_version": 1, "content_type": "QUESTION_GROUP", "data": {
        "category": "TOEIC", "part_number": spec["part"], "group_type": spec["gtype"],
        "title": spec["title"], "materials": mats_env}}
    revision(grv, gitem, env)
    media_refs(grv, [mid(m["media"]) for m in spec["mats"] if m["media"]])
    publish(grv, gitem)
    ins("question_groups", ["id", "published_revision_id", "category", "part_number", "title", "group_type"],
        [lit(gitem), lit(grv), lit("TOEIC"), str(spec["part"]), lit(spec["title"]), lit(spec["gtype"])])
    for pos, m in enumerate(spec["mats"], start=1):
        ins("group_materials",
            ["id", "group_id", "position", "document_key", "material_type", "usage_role", "media_id", "body"],
            [lit(gmat(g, pos)), lit(gitem), str(pos), lit(m["key"]), lit(m["type"]), lit(m["usage"]),
             nz(mid(m["media"]) if m["media"] else None), jl(m["body"])])

section("6. QUESTION (30) with options, materials, topics, words")
for num in sorted(Q):
    d = Q[num]
    qi, qr = qid(num), qrev(num)
    item(qi, "QUESTION")
    group_ref = gid(d["group"]) if d["group"] else None
    options_env, opt_rows = [], []
    for o, text in enumerate(d["opts"], start=1):
        e = {"id": qopt(num, o), "position": o, "body": text}
        if d["ospk"]:
            e["speaker"] = d["ospk"]
        options_env.append(e)
        opt_rows.append((o, text, o == d["correct"]))
    mats_env = []
    for pos, m in enumerate(d["mats"], start=1):
        e = {"material_key": m["key"], "material_type": m["type"], "visibility": "BEFORE_SUBMIT", "position": pos, "body": m["body"]}
        if m["media"]:
            e["media_asset_id"] = mid(m["media"])
        mats_env.append(e)
    prompt_tr = {"speaker": d["pspk"], "text": d["ptrans"]} if d["ptrans"] else None
    if d["cat"] == "GRAMMAR":
        # Active M04 QuestionSnapshotValidator rejects fields outside its 13-key allowlist.
        data_env = {
            "category": d["cat"], "part_number": d["part"], "question_type_code": "SINGLE_CHOICE",
            "practice_mode": d["mode"], "difficulty": "MEDIUM", "prompt": d["prompt"], "group": None,
            "options": options_env, "answer_key": {"correctOptionId": qopt(num, d["correct"])},
            "explanation": d["expl"], "materials": mats_env,
            "topic_ids": [TOPIC_ID[t] for t in d["topics"]], "word_sense_ids": [SENSE_ID[s] for s in d["words"]]}
    else:
        data_env = {
            "category": d["cat"], "part_number": d["part"], "question_type_code": "SINGLE_CHOICE",
            "practice_mode": d["mode"], "difficulty": "MEDIUM", "question_kind": d["kind"] if d["cat"] == "TOEIC" else None,
            "option_order": "FIXED", "prompt": d["prompt"], "prompt_transcript": prompt_tr,
            "insert_sentence": d["insert"], "blank_key": d["blank"],
            "group": {"group_id": group_ref, "group_position": d["gpos"]} if group_ref else None,
            "options": options_env, "answer_key": {"correctOptionId": qopt(num, d["correct"])},
            "explanation": d["expl"], "refs": d["refs"], "evidence": d["evid"], "materials": mats_env,
            "topic_ids": [TOPIC_ID[t] for t in d["topics"]], "word_sense_ids": [SENSE_ID[s] for s in d["words"]]}
    env = {"schema_version": 1, "content_type": "QUESTION", "data": data_env}
    revision(qr, qi, env)
    media_refs(qr, [mid(m["media"]) for m in d["mats"] if m["media"]])
    publish(qr, qi)
    ins("questions",
        ["id", "published_revision_id", "category", "part_number", "group_id", "group_position", "blank_key",
         "question_kind", "insert_sentence", "prompt_speaker", "prompt_transcript", "practice_mode", "difficulty",
         "prompt", "explanation", "option_order", "refs", "evidence"],
        [lit(qi), lit(qr), lit(d["cat"]), nz(d["part"], str), nz(group_ref), nz(d["gpos"], str), nz(d["blank"]),
         nz(d["kind"] if d["cat"] == "TOEIC" else None), nz(d["insert"]), nz(d["pspk"]), nz(d["ptrans"]),
         lit(d["mode"]), lit("MEDIUM"), nz(d["prompt"]), lit(d["expl"]), lit("FIXED"),
         jl(d["refs"]), jl(d["evid"])])
    for o, text, ok in opt_rows:
        ins("question_options", ["id", "question_id", "position", "body", "is_correct", "speaker"],
            [lit(qopt(num, o)), lit(qi), str(o), lit(text), "TRUE" if ok else "FALSE", nz(d["ospk"])])
    for pos, m in enumerate(d["mats"], start=1):
        ins("question_materials",
            ["id", "question_id", "position", "document_key", "material_type", "usage_role", "media_id", "body"],
            [lit(qmat(num, pos)), lit(qi), str(pos), lit(m["key"]), lit(m["type"]), lit(m["usage"]),
             lit(mid(m["media"])), jl(m["body"])])
    for t in d["topics"]:
        ins("question_topics", ["question_id", "topic_id"], [lit(qi), lit(TOPIC_ID[t])])
    for s in d["words"]:
        ins("question_words", ["question_id", "word_sense_id"], [lit(qi), lit(SENSE_ID[s])])

section("7. PRACTICE_SET S01-S03 with set_items")
for s, spec in SETS.items():
    si, sr = setid(s), setrev(s)
    item(si, "PRACTICE_SET")
    items_env = []
    for p, (kind, ref) in enumerate(spec["items"], start=1):
        e = {"position": p}
        e["question_id" if kind == "q" else "group_id"] = qid(ref) if kind == "q" else gid(ref)
        items_env.append(e)
    env = {"schema_version": 1, "content_type": "PRACTICE_SET", "data": {
        "category": spec["cat"], "title": spec["title"], "part_number": None, "selection_mode": spec["mode"],
        "selection_config": spec["config"], "time_limit_seconds": None, "deck_id": None,
        "topic_id": spec["topic"], "items": items_env}}
    revision(sr, si, env)
    publish(sr, si)
    ins("practice_sets",
        ["id", "published_revision_id", "category", "title", "selection_mode", "selection_config", "topic_id", "part_number"],
        [lit(si), lit(sr), lit(spec["cat"]), lit(spec["title"]), lit(spec["mode"]), jl(spec["config"]),
         nz(spec["topic"]), "NULL"])
    for p, (kind, ref) in enumerate(spec["items"], start=1):
        cols = ["id", "set_id", "position", "question_id", "group_id"]
        qv = lit(qid(ref)) if kind == "q" else "NULL"
        gv = lit(gid(ref)) if kind == "g" else "NULL"
        ins("set_items", cols, [lit(setitem(s, p)), lit(si), str(p), qv, gv])

open(OUT, "w", encoding="utf-8", newline="\n").write("\n".join(out) + "\n")
print("statements:", len(out), "questions:", len(Q), "groups:", len(GROUPS), "sets:", len(SETS))
