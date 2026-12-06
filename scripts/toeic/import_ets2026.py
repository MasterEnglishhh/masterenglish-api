"""Import media, ngân hàng câu hỏi và xuất bản bộ đề ETS 2026 lên môi trường local."""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import time
import uuid
from pathlib import Path

import requests
from ets_target import bind_import_target, validate_target_url


def validate_local_url(base_url: str) -> str:
    return validate_target_url(base_url)


def _load_accounts_env(path: Path) -> dict[str, str]:
    values: dict[str, str] = {}
    if path.exists():
        for raw in path.read_text(encoding="utf-8").splitlines():
            line = raw.strip()
            if line and not line.startswith("#") and "=" in line:
                k, v = line.split("=", 1)
                values[k.strip()] = v.strip()
    return values


def _save_state(path: Path | None, state: dict) -> None:
    if path is None:
        return
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(state, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")


def assert_validation_clean(validation_report: dict, tests: list[int]) -> None:
    by_test = {int(t["test_number"]): t for t in validation_report.get("tests", [])}
    for t in tests:
        entry = by_test.get(t)
        if not entry:
            raise RuntimeError(f"Missing validation entry for test {t}")
        if int(entry.get("blocking_count", 0)) > 0:
            raise RuntimeError(f"Test {t} has {entry['blocking_count']} blocking validation issue(s); refusing publish")


def resolve_import_request_id(state: dict, test_number: int, payload_sha256: str) -> str:
    t_key = str(test_number)
    saved = state.setdefault("tests", {}).setdefault(t_key, {})
    if saved.get("payload_sha256") == payload_sha256 and saved.get("request_id"):
        return saved["request_id"]
    req_id = str(uuid.uuid4())
    saved["payload_sha256"] = payload_sha256
    saved["request_id"] = req_id
    saved.pop("job_id", None)
    saved.pop("status", None)
    return req_id


class AdminApiClient:
    def __init__(self, base_url: str, *, timeout: int = 60, staging_origin: str | None = None) -> None:
        self.base_url = validate_target_url(base_url, staging_origin=staging_origin)
        self.timeout = timeout
        self.session = requests.Session()

    def _xsrf(self) -> dict[str, str]:
        token = self.session.cookies.get("XSRF-TOKEN")
        return {"X-XSRF-TOKEN": token} if token else {}

    def _raise_with_body(self, res: requests.Response) -> None:
        if not res.ok:
            raise RuntimeError(f"HTTP {res.status_code} {res.request.method} {res.url}: {res.text[:1000]}")

    def login(self, email: str, password: str) -> None:
        self.session.get(f"{self.base_url}/api/v1/auth/me", timeout=self.timeout)
        res = self.session.post(
            f"{self.base_url}/api/v1/auth/login",
            json={"email": email, "password": password},
            headers=self._xsrf(),
            timeout=self.timeout,
        )
        self._raise_with_body(res)

    def find_or_create_source(self, name: str) -> str:
        res = self.session.get(
            f"{self.base_url}/api/v1/admin/content/sources",
            params={"search": name, "size": 20},
            timeout=self.timeout,
        )
        res.raise_for_status()
        data = res.json()
        items = data.get("items", data.get("content", [])) if isinstance(data, dict) else data
        payload = {
            "title": name,
            "sourceType": "EXTERNAL",
            "author": "ETS",
            "licenseCode": "INTERNAL_LOCAL",
            "attribution": "ETS TOEIC 2026 Local Test Dataset",
            "permissionNote": "Local development test import only.",
        }
        for src in items:
            if src.get("name") == name or src.get("title") == name:
                if not src.get("attribution") or src.get("status") != "ACTIVE":
                    upd = self.session.put(
                        f"{self.base_url}/api/v1/admin/content/sources/{src['id']}",
                        json={**payload, "status": "ACTIVE"},
                        headers=self._xsrf(),
                        timeout=self.timeout,
                    )
                    self._raise_with_body(upd)
                return str(src["id"])
        created = self.session.post(
            f"{self.base_url}/api/v1/admin/content/sources",
            json=payload,
            headers=self._xsrf(),
            timeout=self.timeout,
        )
        self._raise_with_body(created)
        return str(created.json()["id"])

    def find_media_assets(self, search: str) -> list[dict]:
        res = self.session.get(
            f"{self.base_url}/api/v1/admin/media/assets",
            params={"search": search, "size": 20},
            timeout=self.timeout,
        )
        res.raise_for_status()
        data = res.json()
        return data.get("items", data.get("content", [])) if isinstance(data, dict) else data

    def get_media_asset(self, media_id: str) -> dict:
        res = self.session.get(f"{self.base_url}/api/v1/admin/media/assets/{media_id}", timeout=self.timeout)
        res.raise_for_status()
        return res.json()

    def reserve_upload(self, file_name: str, declared_size: int, mime_type: str, source_id: str) -> dict:
        res = self.session.post(
            f"{self.base_url}/api/v1/admin/media/upload-requests",
            json={
                "fileName": file_name,
                "declaredSizeBytes": declared_size,
                "mimeType": mime_type,
                "sourceId": source_id,
            },
            headers=self._xsrf(),
            timeout=self.timeout,
        )
        self._raise_with_body(res)
        return res.json()

    def stage_upload_bytes(self, req_id: str, data: bytes, mime_type: str) -> dict:
        res = self.session.put(
            f"{self.base_url}/api/v1/admin/media/upload-requests/{req_id}/bytes",
            data=data,
            headers={**self._xsrf(), "Content-Type": mime_type},
            timeout=self.timeout,
        )
        self._raise_with_body(res)
        return res.json()

    def complete_upload(self, req_id: str) -> dict:
        res = self.session.post(
            f"{self.base_url}/api/v1/admin/media/upload-requests/{req_id}/complete",
            params={"sync": "true"},
            headers=self._xsrf(),
            timeout=self.timeout,
        )
        self._raise_with_body(res)
        return res.json()

    def archive_media_asset(self, media_id: str) -> dict:
        res = self.session.post(
            f"{self.base_url}/api/v1/admin/media/assets/{media_id}/archive",
            headers=self._xsrf(),
            timeout=self.timeout,
        )
        self._raise_with_body(res)
        return res.json()

    def create_import_job(self, filename: str, content: bytes, request_id: str, namespace: str) -> dict:
        res = self.session.post(
            f"{self.base_url}/api/v1/admin/import/jobs",
            files={"file": (filename, content, "application/json")},
            data={"module": "QUESTION_BANK", "requestId": request_id, "namespace": namespace},
            headers=self._xsrf(),
            timeout=self.timeout,
        )
        self._raise_with_body(res)
        return res.json()

    def get_import_job_rows(self, job_id: str, *, status: str = "INVALID") -> list[dict]:
        res = self.session.get(
            f"{self.base_url}/api/v1/admin/import/jobs/{job_id}/rows",
            params={"status": status, "size": 50},
            timeout=self.timeout,
        )
        self._raise_with_body(res)
        data = res.json()
        return data.get("items", data.get("content", [])) if isinstance(data, dict) else data

    def confirm_import_job(self, job_id: str) -> dict:
        res = self.session.post(
            f"{self.base_url}/api/v1/admin/import/jobs/{job_id}/confirm",
            headers=self._xsrf(),
            timeout=120,
        )
        self._raise_with_body(res)
        return res.json()

    def find_practice_sets(self, search: str) -> list[dict]:
        res = self.session.get(
            f"{self.base_url}/api/v1/admin/content/items",
            params={"contentType": "PRACTICE_SET", "search": search, "size": 50},
            timeout=self.timeout,
        )
        res.raise_for_status()
        data = res.json()
        return data.get("items", data.get("content", [])) if isinstance(data, dict) else data

    def submit_bundle(self, set_id: str) -> dict:
        res = self.session.post(
            f"{self.base_url}/api/v1/admin/content/practice-sets/{set_id}/bundle/submit",
            headers=self._xsrf(),
            timeout=120,
        )
        self._raise_with_body(res)
        return res.json()

    def publish_bundle(self, set_id: str) -> dict:
        res = self.session.post(
            f"{self.base_url}/api/v1/admin/content/practice-sets/{set_id}/bundle/publish",
            headers=self._xsrf(),
            timeout=120,
        )
        self._raise_with_body(res)
        return res.json()


def _wait_media_ready(client, media_id: str, *, max_polls: int = 20, sleep_sec: float = 0.5) -> dict:
    for _ in range(max_polls):
        asset = client.get_media_asset(media_id)
        status = asset.get("status")
        if status == "READY":
            return asset
        if status in {"FAILED", "REJECTED"}:
            raise RuntimeError(f"Media {media_id} verification failed: {asset}")
        time.sleep(sleep_sec)
    raise RuntimeError(f"Timed out waiting for media {media_id} READY")


def ensure_media_uploaded(
    client, asset: dict, source_id: str, state: dict, *, state_path: Path | None = None
) -> str:
    fname = asset["filename"]
    sha = asset["sha256"]
    media_state = state.setdefault("media", {})
    saved = media_state.get(fname, {})

    if saved.get("sha256") == sha and saved.get("status") == "READY" and saved.get("media_id"):
        return saved["media_id"]

    # Resume polling cleanly if /complete was already invoked before script stopped
    if saved.get("sha256") == sha and saved.get("status") in {"COMPLETED", "VERIFYING"} and saved.get("media_id"):
        ready = _wait_media_ready(client, saved["media_id"])
        media_state[fname] = {**saved, "status": "READY"}
        _save_state(state_path, state)
        return ready["id"]

    # Check server-side READY media: reuse ONLY when checksum matches
    for existing in client.find_media_assets(fname):
        if existing.get("originalFilename") != fname:
            continue
        if existing.get("status") == "READY" and existing.get("checksumSha256") == sha:
            media_state[fname] = {"sha256": sha, "media_id": existing["id"], "status": "READY"}
            _save_state(state_path, state)
            return existing["id"]
        if existing.get("status") in {"READY", "PENDING", "STAGED", "VERIFYING"}:
            client.archive_media_asset(existing["id"])

    fpath = Path(asset["path"])
    raw = fpath.read_bytes()
    reserved = client.reserve_upload(fname, len(raw), asset["mime_type"], source_id)
    req_id = reserved["uploadRequestId"]
    media_id = reserved["mediaId"]
    media_state[fname] = {"sha256": sha, "upload_request_id": req_id, "media_id": media_id, "status": "RESERVED"}
    _save_state(state_path, state)

    client.stage_upload_bytes(req_id, raw, asset["mime_type"])
    media_state[fname]["status"] = "STAGED"
    _save_state(state_path, state)

    comp = client.complete_upload(req_id)
    if comp.get("status") == "READY":
        media_state[fname]["status"] = "READY"
        _save_state(state_path, state)
        return media_id

    media_state[fname]["status"] = "COMPLETED"
    _save_state(state_path, state)
    _wait_media_ready(client, media_id)
    media_state[fname]["status"] = "READY"
    _save_state(state_path, state)
    return media_id


def import_test_payload(
    client, test_number: int, payload: dict, source_id: str, state: dict, *, state_path: Path | None = None
) -> dict:
    def resolve(value):
        if isinstance(value, list):
            return [resolve(item) for item in value]
        if not isinstance(value, dict):
            return value
        resolved = {key: resolve(item) for key, item in value.items()}
        reference = resolved.get("media_asset_id")
        if isinstance(reference, str) and reference.startswith("file:"):
            media = state.get("media", {}).get(reference[5:], {})
            if media.get("status") != "READY" or not media.get("media_id"):
                raise ValueError("Material media file must be uploaded and READY before import")
            resolved["media_asset_id"] = media["media_id"]
        return resolved

    enriched = resolve(payload)
    enriched["source_id"] = source_id
    enriched["namespace"] = f"ets2026-test-{test_number:02}"
    enriched["set"] = {"title": f"ETS TOEIC 2026 — Test {test_number:02}", "time_limit_minutes": 120}
    raw = json.dumps(enriched, ensure_ascii=False, sort_keys=True).encode("utf-8")
    payload_sha = hashlib.sha256(raw).hexdigest()
    t_key = str(test_number)
    saved_before = state.get("tests", {}).get(t_key, {})
    if saved_before.get("payload_sha256") == payload_sha and saved_before.get("status") in {"IMPORTED", "COMPLETED"}:
        return {"jobId": saved_before.get("job_id"), "status": "COMPLETED", "resumed": True}
    req_id = resolve_import_request_id(state, test_number, payload_sha)
    _save_state(state_path, state)

    job = client.create_import_job(f"ets2026-test-{test_number:02}.json", raw, req_id, enriched["namespace"])
    job_id = job["id"]
    state["tests"][str(test_number)]["job_id"] = job_id
    state["tests"][str(test_number)]["status"] = job.get("status")
    _save_state(state_path, state)

    if int(job.get("failedRows", 0)) > 0 or job.get("status") == "FAILED":
        bad_rows = client.get_import_job_rows(job_id) if hasattr(client, "get_import_job_rows") else []
        raise RuntimeError(f"Dry-run failed for test {test_number} (job={job_id}, failedRows={job.get('failedRows')}): {bad_rows[:5]}")

    confirmed = client.confirm_import_job(job_id)
    if confirmed.get("status") != "COMPLETED" or int(confirmed.get("failedRows", 0)) > 0:
        raise RuntimeError(f"Confirm failed for test {test_number}: {confirmed}")
    state["tests"][str(test_number)]["status"] = "IMPORTED"
    _save_state(state_path, state)
    return confirmed


def publish_test_set(
    author_client, reviewer_client, test_number: int, state: dict, *, state_path: Path | None = None
) -> str:
    t_key = str(test_number)
    t_state = state.setdefault("tests", {}).setdefault(t_key, {})
    title = f"ETS TOEIC 2026 — Test {test_number:02}"
    set_id = t_state.get("set_id")
    if not set_id:
        for item in author_client.find_practice_sets(title):
            if item.get("title") == title:
                set_id = item["id"]
                break
    if not set_id:
        raise RuntimeError(f"Practice set not found after import: {title}")
    t_state["set_id"] = set_id
    _save_state(state_path, state)

    sub = author_client.submit_bundle(set_id)
    if not sub.get("success", True):
        raise RuntimeError(f"Bundle submit failed for test {test_number}: {sub}")

    pub = reviewer_client.publish_bundle(set_id)
    if not pub.get("success", False):
        raise RuntimeError(f"Bundle publish failed for test {test_number}: {pub}")

    t_state["published"] = True
    _save_state(state_path, state)
    return set_id


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base-url", default="http://127.0.0.1:8080")
    parser.add_argument("--staging-origin", help="Opt-in exact HTTPS origin for the shared staging API/proxy")
    parser.add_argument("--base-dir", type=Path, default=Path(".local/toeic/ets2026"))
    parser.add_argument("--accounts-env", type=Path, default=Path(".local/accounts.env"))
    parser.add_argument("--tests", type=int, nargs="*", default=[1])
    parser.add_argument("--source-name", default="ETS TOEIC 2026")
    args = parser.parse_args()

    validation = json.loads((args.base_dir / "validation.json").read_text(encoding="utf-8"))
    assert_validation_clean(validation, args.tests)

    manifest = json.loads((args.base_dir / "media-manifest.json").read_text(encoding="utf-8"))
    creds = _load_accounts_env(args.accounts_env)
    author_email = os.environ.get("ETS_ADMIN_EMAIL") or creds.get("ADMIN_EMAIL", "")
    author_pw = os.environ.get("ETS_ADMIN_PASSWORD") or creds.get("ADMIN_PASSWORD", "")
    rev_email = os.environ.get("ETS_REVIEWER_EMAIL") or author_email
    rev_pw = os.environ.get("ETS_REVIEWER_PASSWORD") or author_pw
    if not author_email or not author_pw:
        raise SystemExit("Missing local admin credentials in env or .local/accounts.env")

    base_url = args.staging_origin or args.base_url
    author = AdminApiClient(base_url, staging_origin=args.staging_origin)
    state_path = args.base_dir / "import-state.json"
    state = json.loads(state_path.read_text(encoding="utf-8")) if state_path.exists() else {"media": {}, "tests": {}}
    bind_import_target(state, author.base_url)
    _save_state(state_path, state)
    author.login(author_email, author_pw)
    reviewer = author if rev_email == author_email else AdminApiClient(base_url, staging_origin=args.staging_origin)
    if reviewer is not author:
        reviewer.login(rev_email, rev_pw)

    source_id = author.find_or_create_source(args.source_name)

    wanted = set(args.tests)
    assets = [a for a in manifest["assets"] if int(a["test"]) in wanted]
    print(f"Uploading/verifying {len(assets)} media files for tests {sorted(wanted)}...")
    for idx, asset in enumerate(assets, 1):
        ensure_media_uploaded(author, asset, source_id, state, state_path=state_path)
        if idx % 20 == 0 or idx == len(assets):
            print(f"  media {idx}/{len(assets)} ready", flush=True)

    for t in args.tests:
        title = f"ETS TOEIC 2026 — Test {t:02}"
        existing_sets = [s for s in author.find_practice_sets(title) if s.get("title") == title]
        if existing_sets:
            t_state = state.setdefault("tests", {}).setdefault(str(t), {})
            t_state["set_id"] = existing_sets[0]["id"]
            t_state["status"] = "IMPORTED"
            _save_state(state_path, state)
            if existing_sets[0].get("status") == "PUBLISHED":
                t_state["published"] = True
                _save_state(state_path, state)
                print(f"Test {t:02} already published (set_id={t_state['set_id']})", flush=True)
                continue
        else:
            payload = json.loads((args.base_dir / f"exports/test-{t:02}.json").read_text(encoding="utf-8"))
            import_test_payload(author, t, payload, source_id, state, state_path=state_path)
        set_id = publish_test_set(author, reviewer, t, state, state_path=state_path)
        print(f"Test {t:02} imported & published cleanly (set_id={set_id})", flush=True)


if __name__ == "__main__":
    main()
