"""Chặn nhầm môi trường; staging cần opt-in origin HTTPS cụ thể."""

from urllib.parse import urlparse


def validate_target_url(base_url: str, *, staging_origin: str | None = None) -> str:
    parsed = urlparse(base_url.strip())
    if (parsed.scheme not in {"http", "https"} or not parsed.hostname
            or parsed.username is not None or parsed.password is not None
            or parsed.path not in {"", "/"} or parsed.query or parsed.fragment):
        raise ValueError("Target must be an HTTP(S) origin without credentials or a path")
    origin = f"{parsed.scheme}://{parsed.netloc}"
    if parsed.hostname.lower() in {"127.0.0.1", "localhost", "::1"}:
        return origin
    if parsed.scheme != "https" or staging_origin is None or origin != staging_origin.rstrip("/"):
        raise ValueError("Non-local target requires an explicit matching HTTPS staging origin")
    return origin


def bind_import_target(state: dict, origin: str) -> None:
    previous = state.get("target_origin")
    if previous and previous != origin:
        raise ValueError("Import state belongs to another origin; use a separate bundle/state directory")
    local = urlparse(origin).hostname in {"127.0.0.1", "localhost", "::1"}
    if not previous and not local and (state.get("media") or state.get("tests")):
        raise ValueError("Unbound nonempty state cannot be reused for staging; start with fresh state")
    state["target_origin"] = origin
