"""Kiểm thử end-to-end các bộ đề ETS 2026 đã xuất bản trên môi trường local."""

from __future__ import annotations

import argparse
import http.client
import json
import os
import socket
import ssl
import time
import uuid
from pathlib import Path
from urllib.parse import urlparse

import requests
from ets_target import validate_target_url


def validate_local_url(base_url: str) -> str:
    return validate_target_url(base_url)


def assert_complete_review(results: dict) -> None:
    questions = results.get("questions") or []
    if len(questions) != 200 or {q.get("displayNumber") for q in questions} != set(range(1, 201)):
        raise RuntimeError("Results must contain exactly 200 distinct TOEIC questions")
    groups = [g for g in results.get("groups", []) if g.get("partNumber") in (3, 4)]
    if len(groups) != 23:
        raise RuntimeError("Results must contain all 23 Listening transcript groups")


def compute_expected_stats(submitted_letters: dict[str, str], answer_key_letters: dict[str, str]) -> dict[str, int]:
    total = len(answer_key_letters)
    answered = 0
    correct = 0
    wrong = 0
    for qid, expected in answer_key_letters.items():
        chosen = submitted_letters.get(qid)
        if chosen is None:
            continue
        answered += 1
        if chosen == expected:
            correct += 1
        else:
            wrong += 1
    return {
        "total": total,
        "answered": answered,
        "correct": correct,
        "wrong": wrong,
        "unanswered": total - answered,
    }


def find_spoiler_leaks(attempt_view: dict) -> list[str]:
    leaks = []
    if attempt_view.get("status") != "IN_PROGRESS":
        return leaks
    if attempt_view.get("score") is not None or attempt_view.get("correctCount") is not None:
        leaks.append("root:score")
    items = attempt_view.get("questions") or attempt_view.get("items") or []
    for item in items:
        key_id = item.get("snapshotId") or item.get("id") or "item"
        if item.get("explanation") is not None or item.get("review") is not None:
            leaks.append(f"{key_id}:explanation")
        if item.get("answerKey") is not None or item.get("correctOptionId") is not None:
            leaks.append(f"{key_id}:answerKey")
        for mat in item.get("materials") or []:
            mtype = mat.get("materialType") or mat.get("material_type")
            if mat.get("visibility") == "AFTER_SUBMIT" or mtype == "TRANSCRIPT":
                leaks.append(f"{key_id}:material:{mtype}")
    for grp in attempt_view.get("groups") or []:
        gid = grp.get("groupSnapshotId") or grp.get("id") or "group"
        if grp.get("reviewMaterials"):
            leaks.append(f"{gid}:reviewMaterials")
        for mat in grp.get("materials") or []:
            mtype = mat.get("materialType") or mat.get("material_type")
            if mat.get("visibility") == "AFTER_SUBMIT" or mtype == "TRANSCRIPT":
                leaks.append(f"{gid}:material:{mtype}")
    return leaks


def check_required_test_numbers(verified_tests: list[int], expected_tests: range | list[int]) -> list[int]:
    present = set(verified_tests)
    return [t for t in expected_tests if t not in present]


def _load_accounts_env(path: Path) -> dict[str, str]:
    values: dict[str, str] = {}
    if path.exists():
        for raw in path.read_text(encoding="utf-8").splitlines():
            line = raw.strip()
            if line and not line.startswith("#") and "=" in line:
                k, v = line.split("=", 1)
                values[k.strip()] = v.strip()
    return values


class LearnerApiClient:
    def __init__(self, base_url: str, *, timeout: int = 30, staging_origin: str | None = None) -> None:
        self.base_url = validate_target_url(base_url, staging_origin=staging_origin)
        self.timeout = timeout
        self.session = requests.Session()

    def _headers(self) -> dict[str, str]:
        xsrf = self.session.cookies.get("XSRF-TOKEN")
        return {"X-XSRF-TOKEN": xsrf} if xsrf else {}

    def login(self, email: str, password: str) -> None:
        self.session.get(f"{self.base_url}/api/v1/auth/me", timeout=self.timeout)
        res = self.session.post(
            f"{self.base_url}/api/v1/auth/login",
            json={"email": email, "password": password},
            headers=self._headers(),
            timeout=self.timeout,
        )
        res.raise_for_status()

    def list_published_practice_sets(self) -> list[dict]:
        res = self.session.get(
            f"{self.base_url}/api/v1/practice-sets",
            params={"category": "TOEIC", "size": 50},
            timeout=self.timeout,
        )
        res.raise_for_status()
        data = res.json()
        return data.get("items", data.get("content", [])) if isinstance(data, dict) else data

    def start_attempt(self, set_id: str, idempotency_key: str) -> tuple[int, dict]:
        res = self.session.post(
            f"{self.base_url}/api/v1/attempts",
            json={"source": {"type": "PRACTICE_SET", "practiceSetId": set_id}},
            headers={**self._headers(), "Idempotency-Key": idempotency_key},
            timeout=self.timeout,
        )
        res.raise_for_status()
        return res.status_code, res.json()

    def get_attempt(self, attempt_id: str) -> dict:
        res = self.session.get(f"{self.base_url}/api/v1/attempts/{attempt_id}", timeout=self.timeout)
        res.raise_for_status()
        return res.json()

    def save_answer(
        self, attempt_id: str, snapshot_id: str, selected_option_id: str | None, expected_version: int, idempotency_key: str
    ) -> requests.Response:
        for _ in range(3):
            res = self.session.put(
                f"{self.base_url}/api/v1/attempts/{attempt_id}/answers/{snapshot_id}",
                json={"selectedOptionId": selected_option_id, "expectedVersion": expected_version},
                headers={**self._headers(), "Idempotency-Key": idempotency_key},
                timeout=self.timeout,
            )
            if res.status_code != 429:
                return res
            delay = min(65, max(1, int(res.headers.get("Retry-After", "10"))))
            time.sleep(delay)
        return res

    def close_open_attempts(self) -> int:
        res = self.session.get(f"{self.base_url}/api/v1/attempts", params={"size": 20}, timeout=self.timeout)
        res.raise_for_status()
        data = res.json()
        items = data.get("items", []) if isinstance(data, dict) else data
        closed = 0
        for item in items:
            if item.get("status") == "IN_PROGRESS":
                self.submit_attempt(item["id"])
                closed += 1
        return closed

    def submit_attempt(self, attempt_id: str) -> dict:
        res = self.session.post(
            f"{self.base_url}/api/v1/attempts/{attempt_id}/submit",
            headers=self._headers(),
            timeout=self.timeout,
        )
        res.raise_for_status()
        return res.json()

    def get_results(self, attempt_id: str) -> dict:
        res = self.session.get(f"{self.base_url}/api/v1/attempts/{attempt_id}/results", timeout=self.timeout)
        res.raise_for_status()
        return res.json()

    def check_media_playback(self, media_url: str, *, origin: str) -> dict:
        full_url = f"{self.base_url}{media_url}" if media_url.startswith("/") else media_url
        res = self.session.get(full_url, allow_redirects=False, timeout=self.timeout)
        if res.status_code not in (302, 200):
            raise RuntimeError(f"Unexpected media endpoint status {res.status_code} for {media_url}")
        target_url = res.headers.get("Location") if res.status_code == 302 else None
        if not target_url:
            raise RuntimeError("Media endpoint must redirect to a signed storage URL for Range/CORS verification")
        ca_path = Path(".local/minio/tls/server/CAs/local-ca.crt")
        parsed = urlparse(target_url)
        host = parsed.hostname or ""
        port = parsed.port or (443 if parsed.scheme == "https" else 80)
        req_path = f"{parsed.path}?{parsed.query}" if parsed.query else parsed.path
        req_headers = {"Origin": origin, "Range": "bytes=0-1023", "Host": parsed.netloc}
        if parsed.scheme == "https" and host.endswith(".localhost"):
            # Windows WinSock lacks RFC 6761 *.localhost DNS; connect to loopback while preserving TLS SNI & Host
            ctx = ssl.create_default_context(cafile=str(ca_path) if ca_path.exists() else None)
            raw_sock = socket.create_connection(("127.0.0.1", port), timeout=self.timeout)
            tls_sock = ctx.wrap_socket(raw_sock, server_hostname=host)
            conn = http.client.HTTPSConnection(host, port=port, timeout=self.timeout)
            conn.sock = tls_sock
            try:
                conn.request("GET", req_path, headers=req_headers)
                resp = conn.getresponse()
                body = resp.read()
                status_code = resp.status
                cors_origin = resp.getheader("Access-Control-Allow-Origin")
                accept_ranges = resp.getheader("Accept-Ranges")
                content_range = resp.getheader("Content-Range")
            finally:
                conn.close()
        else:
            probe = requests.get(target_url, headers=req_headers, timeout=self.timeout, verify=True)
            status_code = probe.status_code
            cors_origin = probe.headers.get("Access-Control-Allow-Origin")
            accept_ranges = probe.headers.get("Accept-Ranges")
            content_range = probe.headers.get("Content-Range")
            body = probe.content
        if status_code != 206 or accept_ranges != "bytes" or not content_range or not content_range.startswith("bytes 0-"):
            raise RuntimeError(f"Media GET/Range failed ({status_code}) for {media_url}")
        if cors_origin not in {origin, "*"}:
            raise RuntimeError("Media response does not allow the requested frontend origin")
        return {
            "status": status_code,
            "cors_origin": cors_origin,
            "accept_ranges": accept_ranges,
            "bytes": len(body),
        }


def verify_single_test(
    client: LearnerApiClient,
    canonical_test: dict,
    set_summary: dict,
    *,
    origin: str = "http://127.0.0.1:3000",
) -> dict:
    set_id = set_summary["id"]
    idem = str(uuid.uuid4())
    status1, started = client.start_attempt(set_id, idem)
    attempt_id = started["id"]

    # Replay same Idempotency-Key returns same attemptId
    _, replayed = client.start_attempt(set_id, idem)
    if replayed["id"] != attempt_id:
        raise RuntimeError(f"Attempt replay returned different id: {replayed['id']} != {attempt_id}")

    leaks = find_spoiler_leaks(started)
    if leaks:
        raise RuntimeError(f"Spoiler leak before submit: {leaks[:5]}")

    questions = started.get("questions") or []
    groups = started.get("groups") or []
    canonical_by_num = {q["number"]: q for q in canonical_test["questions"]}
    if len(questions) != 200:
        raise RuntimeError(f"Expected 200 attempt questions, got {len(questions)}")

    # Verify media playback (Part 1 image & audio + Part 3 group audio)
    media_checks = []
    for mat in (questions[0].get("materials") or []) + (groups[0].get("materials") or []):
        murl = mat.get("mediaUrl")
        if murl:
            media_checks.append(client.check_media_playback(murl, origin=origin))

    # Exercise correct, wrong, unanswered, idempotent replay, unselect, and 409 VERSION_CONFLICT
    submitted_letters: dict[str, str] = {}
    expected_key_letters: dict[str, str] = {}
    raw_saved = started.get("savedAnswers") or {}
    if isinstance(raw_saved, dict):
        saved_map = {k: (v.get("version", 0) if isinstance(v, dict) else 0) for k, v in raw_saved.items()}
    else:
        saved_map = {s["snapshotId"]: s.get("version", 0) for s in raw_saved}
    seen_parts: dict[int, int] = {}
    submitted_letters: dict[str, str] = {}
    expected_key_letters: dict[str, str] = {}
    for q_item in questions:
        num = q_item.get("displayNumber") or q_item.get("ordinal")
        canon = canonical_by_num.get(num)
        snap_id = q_item["snapshotId"]
        expected_key_letters[snap_id] = canon["correct_letter"]
        part = q_item.get("partNumber") or canon["part"]
        slot = seen_parts.get(part, 0)
        seen_parts[part] = slot + 1
        opts = q_item.get("options") or []
        ver = saved_map.get(snap_id, 0)
        if slot == 0:
            opt = next(o for o in opts if o.get("label") == canon["correct_letter"])
            opt_id = opt["optionId"]
            save_key = str(uuid.uuid4())
            r1 = client.save_answer(attempt_id, snap_id, opt_id, ver, save_key)
            if r1.status_code != 200:
                raise RuntimeError(f"Save answer failed ({r1.status_code}): {r1.text}")
            if part == 1:
                r_replay = client.save_answer(attempt_id, snap_id, opt_id, ver, save_key)
                if r_replay.status_code != 200:
                    raise RuntimeError(f"Save replay failed ({r_replay.status_code}): {r_replay.text}")
                r_stale = client.save_answer(attempt_id, snap_id, opt_id, ver, str(uuid.uuid4()))
                if r_stale.status_code != 409:
                    raise RuntimeError(f"Expected 409 VERSION_CONFLICT on stale version, got {r_stale.status_code}")
            submitted_letters[snap_id] = canon["correct_letter"]
        elif slot == 1:
            wrong_letter = "B" if canon["correct_letter"] != "B" else "A"
            opt = next(o for o in opts if o.get("label") == wrong_letter)
            r1 = client.save_answer(attempt_id, snap_id, opt["optionId"], ver, str(uuid.uuid4()))
            if r1.status_code != 200:
                raise RuntimeError(f"Save wrong answer failed ({r1.status_code}): {r1.text}")
            submitted_letters[snap_id] = wrong_letter

    resumed = client.get_attempt(attempt_id)
    if resumed.get("id") != attempt_id or len(resumed.get("savedAnswers") or []) == 0:
        raise RuntimeError("Resume check failed or savedAnswers missing")

    submit_res = client.submit_attempt(attempt_id)
    results = client.get_results(attempt_id)
    res_stats = results.get("result") or {}

    expected = compute_expected_stats(submitted_letters, expected_key_letters)
    actual_correct = res_stats.get("correctCount")
    actual_wrong = res_stats.get("wrongCount")
    actual_unans = res_stats.get("unansweredCount")
    if (actual_correct, actual_wrong, actual_unans) != (expected["correct"], expected["wrong"], expected["unanswered"]):
        raise RuntimeError(f"Score mismatch: actual=({actual_correct},{actual_wrong},{actual_unans}) expected={expected}")

    result_items = results.get("questions") or []
    assert_complete_review(results)
    missing_expl = sum(1 for r in result_items if not (r.get("review") or {}).get("explanation", "").strip())
    if missing_expl:
        raise RuntimeError(f"Results missing explanations on {missing_expl} questions")

    lc_groups = [g for g in (results.get("groups") or []) if g.get("partNumber") in (3, 4)]
    missing_tr = sum(
        1 for g in lc_groups
        if not any(m.get("materialType") == "TRANSCRIPT" for m in (g.get("reviewMaterials") or []))
    )
    if missing_tr:
        raise RuntimeError(f"Results missing TRANSCRIPT reviewMaterials on {missing_tr} LC groups")

    return {
        "test_number": canonical_test["test_number"],
        "set_id": set_id,
        "attempt_id": attempt_id,
        "start_status": status1,
        "expected": expected,
        "actual_result": {k: res_stats.get(k) for k in ("totalCount", "correctCount", "wrongCount", "unansweredCount", "accuracyPercent")},
        "media_checks": media_checks,
        "lc_transcript_groups": len(lc_groups),
        "resumed_saved_count": len(resumed.get("savedAnswers") or []),
    }


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base-url", default="http://127.0.0.1:8080")
    parser.add_argument("--staging-origin", help="Opt-in exact HTTPS origin of the shared staging frontend/API proxy")
    parser.add_argument("--base-dir", type=Path, default=Path(".local/toeic/ets2026"))
    parser.add_argument("--accounts-env", type=Path, default=Path(".local/accounts.env"))
    parser.add_argument("--tests", type=int, nargs="*", default=[1])
    parser.add_argument("--output", type=Path, default=Path(".local/toeic/ets2026/verify-report.json"))
    args = parser.parse_args()

    creds = _load_accounts_env(args.accounts_env)
    email = os.environ.get("ETS_VERIFY_EMAIL") or creds.get("LEARNER_EMAIL") or creds.get("ADMIN_EMAIL", "")
    password = os.environ.get("ETS_VERIFY_PASSWORD") or creds.get("LEARNER_PASSWORD") or creds.get("ADMIN_PASSWORD", "")
    if not email or not password:
        raise SystemExit("Missing local credentials in env or .local/accounts.env")

    client = LearnerApiClient(args.staging_origin or args.base_url, staging_origin=args.staging_origin)
    client.login(email, password)
    pub_sets = client.list_published_practice_sets()

    reports = []
    for t in args.tests:
        canon = json.loads((args.base_dir / f"canonical/test-{t:02}.json").read_text(encoding="utf-8"))
        title = f"ETS TOEIC 2026 — Test {t:02}"
        match = next((s for s in pub_sets if s.get("title") == title), None)
        if not match:
            raise RuntimeError(f"Published practice set not found: {title}")
        rep = verify_single_test(client, canon, match, origin=args.staging_origin or "http://127.0.0.1:3000")
        reports.append(rep)
        print(f"Verified T{t:02}: score={rep['actual_result']} expected={rep['expected']} media={len(rep['media_checks'])} transcripts={rep['lc_transcript_groups']}")

    missing = check_required_test_numbers([r["test_number"] for r in reports], args.tests)
    if missing:
        raise RuntimeError(f"Missing verified tests: {missing}")

    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps({"reports": reports}, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")


if __name__ == "__main__":
    main()
