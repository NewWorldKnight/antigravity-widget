#!/usr/bin/env python3
"""
Minimal, zero-dependency Python 3 HTTP bridge for the Antigravity Android Widget.

Serves:
  GET /status  -> JSON payload matching the widget contract
  GET /healthz -> Simple liveness JSON

Supports optional Bearer authentication via --token or ANTIGRAVITY_BRIDGE_TOKEN.
Inspects `agy remote-control status` and active local `agy --remote-control` sessions
with graceful fallbacks if the CLI is absent or its output format varies.
"""

from __future__ import annotations

import argparse
import datetime as dt
import hmac
import json
import os
import re
import shutil
import socket
import subprocess
import threading
import time
from http import HTTPStatus
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from typing import Any

URL_RE = re.compile(r"https?://[^\s'\"<>]+", re.IGNORECASE)
QUOTA_RE = re.compile(r"quota[^0-9]{0,20}(\d{1,3})\s*%", re.IGNORECASE)
ACTIVE_RUNS_RE = re.compile(r"(?:active[_\s-]*runs?|running)\s*[:=]\s*(\d+)", re.IGNORECASE)
NEEDS_ATTN_RE = re.compile(
    r"(?:needs[_\s-]*attention|needs[_\s-]*you|pending[_\s-]*approvals?)\s*[:=]\s*(\d+)",
    re.IGNORECASE,
)


def utc_now_iso() -> str:
    return dt.datetime.now(dt.timezone.utc).replace(microsecond=0).isoformat().replace("+00:00", "Z")


def safe_int(value: Any, default: int = 0) -> int:
    try:
        return int(value)
    except (TypeError, ValueError):
        return default


def safe_optional_pct(value: Any) -> int | None:
    if value is None:
        return None
    try:
        pct = int(float(value))
        return max(0, min(100, pct))
    except (TypeError, ValueError):
        return None


def slugify(text: str) -> str:
    cleaned = re.sub(r"[^a-zA-Z0-9_-]+", "-", text.strip().lower()).strip("-")
    return cleaned or "instance"


def run_command(cmd: list[str], timeout_sec: float = 4.0) -> tuple[int, str, str]:
    try:
        proc = subprocess.run(
            cmd,
            capture_output=True,
            text=True,
            timeout=timeout_sec,
            check=False,
        )
        return proc.returncode, proc.stdout or "", proc.stderr or ""
    except (FileNotFoundError, subprocess.TimeoutExpired, OSError) as exc:
        return -1, "", str(exc)


def parse_json_status(raw: str, default_name: str, default_url: str) -> list[dict[str, Any]] | None:
    text = raw.strip()
    if not text or (not text.startswith("{") and not text.startswith("[")):
        return None
    try:
        payload = json.loads(text)
    except json.JSONDecodeError:
        return None

    items: list[Any]
    if isinstance(payload, list):
        items = payload
    elif isinstance(payload, dict):
        if isinstance(payload.get("instances"), list):
            items = payload["instances"]
        elif isinstance(payload.get("sessions"), list):
            items = payload["sessions"]
        else:
            items = [payload]
    else:
        return None

    normalized: list[dict[str, Any]] = []
    for idx, item in enumerate(items):
        if not isinstance(item, dict):
            continue
        name = str(item.get("name") or item.get("label") or default_name).strip() or default_name
        inst_id = str(item.get("id") or item.get("session_id") or f"{slugify(name)}-{idx + 1}")
        state_str = str(item.get("status") or item.get("state") or "").lower()
        if "online" in item:
            online = bool(item["online"])
        elif "connected" in item:
            online = bool(item["connected"])
        elif state_str:
            online = state_str in {"online", "running", "active", "connected", "ready", "ok"}
        else:
            online = True

        remote_url = str(
            item.get("remote_url") or item.get("url") or item.get("remoteUrl") or default_url
        ).strip()
        active_runs = max(0, safe_int(item.get("active_runs", item.get("running", 0)), 0))
        needs_attention = max(
            0,
            safe_int(
                item.get("needs_attention", item.get("needs_you", item.get("pending", 0))), 0
            ),
        )
        quota = safe_optional_pct(
            item.get("quota_remaining_pct", item.get("quota_pct", item.get("quota")))
        )

        entry: dict[str, Any] = {
            "id": inst_id,
            "name": name,
            "online": online,
            "active_runs": active_runs,
            "needs_attention": needs_attention,
            "remote_url": remote_url,
        }
        if quota is not None:
            entry["quota_remaining_pct"] = quota
        normalized.append(entry)

    return normalized or None


def parse_text_status(
    returncode: int,
    stdout: str,
    stderr: str,
    default_name: str,
    default_url: str,
) -> dict[str, Any]:
    combined = f"{stdout}\n{stderr}".strip()
    lower = combined.lower()

    urls = URL_RE.findall(combined)
    remote_url = urls[0].rstrip(".,);]") if urls else default_url

    quota_match = QUOTA_RE.search(combined)
    quota = safe_optional_pct(quota_match.group(1)) if quota_match else None

    active_match = ACTIVE_RUNS_RE.search(combined)
    active_runs = safe_int(active_match.group(1), 0) if active_match else 0

    needs_match = NEEDS_ATTN_RE.search(combined)
    needs_attention = safe_int(needs_match.group(1), 0) if needs_match else 0

    offline_markers = ("offline", "stopped", "inactive", "not running", "disconnected")
    online_markers = ("online", "running", "connected", "active", "listening")

    if returncode == 0:
        if any(m in lower for m in offline_markers) and not any(m in lower for m in online_markers):
            online = False
        else:
            online = True
    else:
        online = False

    entry: dict[str, Any] = {
        "id": f"{slugify(default_name)}-daemon",
        "name": default_name,
        "online": online,
        "active_runs": max(0, active_runs),
        "needs_attention": max(0, needs_attention),
        "remote_url": remote_url,
    }
    if quota is not None:
        entry["quota_remaining_pct"] = quota
    return entry


def discover_local_remote_control_sessions(
    host_name: str,
    default_url: str,
    existing_ids: set[str],
) -> list[dict[str, Any]]:
    """
    Scans local user processes for concurrent `agy --remote-control` invocations
    so multiple concurrent sessions on the same host surface automatically.
    """
    rc, stdout, _ = run_command(["ps", "-eo", "pid=,args="], timeout_sec=2.0)
    if rc != 0 or not stdout:
        return []

    sessions: list[dict[str, Any]] = []
    my_pid = os.getpid()

    for line in stdout.splitlines():
        parts = line.strip().split(None, 1)
        if len(parts) != 2:
            continue
        pid_str, cmdline = parts
        pid = safe_int(pid_str, -1)
        if pid <= 0 or pid == my_pid:
            continue

        # Match `agy ... --remote-control` (excluding `agy remote-control status` probes).
        tokens = cmdline.split()
        if not tokens:
            continue
        exe = os.path.basename(tokens[0])
        if exe != "agy":
            continue
        if "--remote-control" not in tokens and "remote-control" not in tokens:
            continue
        if "status" in tokens:
            continue

        sess_id = f"{slugify(host_name)}-pid-{pid}"
        if sess_id in existing_ids:
            continue

        label_suffix = None
        for idx, tok in enumerate(tokens):
            if tok in ("--name", "--session", "--workspace", "-C") and idx + 1 < len(tokens):
                label_suffix = os.path.basename(tokens[idx + 1].rstrip("/"))
                break

        display_name = f"{host_name} ({label_suffix})" if label_suffix else f"{host_name} #{pid}"
        url_matches = URL_RE.findall(cmdline)
        remote_url = url_matches[0] if url_matches else default_url

        sessions.append(
            {
                "id": sess_id,
                "name": display_name,
                "online": True,
                "active_runs": 1,
                "needs_attention": 0,
                "remote_url": remote_url,
            }
        )

    return sessions


class StatusCollector:
    def __init__(
        self,
        agy_bin: str,
        instance_name: str,
        default_remote_url: str,
        cache_ttl_sec: float = 5.0,
        extra_instances_json: str = "",
    ) -> None:
        self.agy_bin = agy_bin
        self.instance_name = instance_name
        self.default_remote_url = default_remote_url
        self.cache_ttl_sec = max(0.0, cache_ttl_sec)
        self.extra_instances_json = extra_instances_json
        self._lock = threading.Lock()
        self._cached_at = 0.0
        self._cached_payload: dict[str, Any] | None = None

    def get_status(self, force: bool = False) -> dict[str, Any]:
        now = time.monotonic()
        with self._lock:
            if (
                not force
                and self._cached_payload is not None
                and (now - self._cached_at) < self.cache_ttl_sec
            ):
                return self._cached_payload

        payload = self._collect_uncached()
        with self._lock:
            self._cached_payload = payload
            self._cached_at = time.monotonic()
        return payload

    def _collect_uncached(self) -> dict[str, Any]:
        instances: list[dict[str, Any]] = []
        agy_path = shutil.which(self.agy_bin) if self.agy_bin else None

        if agy_path:
            # Prefer JSON output if supported by the installed agy CLI, then fall back cleanly.
            rc, stdout, stderr = run_command([agy_path, "remote-control", "status", "--json"])
            parsed = parse_json_status(stdout, self.instance_name, self.default_remote_url)
            if parsed is None:
                rc, stdout, stderr = run_command([agy_path, "remote-control", "status"])
                parsed = parse_json_status(stdout, self.instance_name, self.default_remote_url)
            if parsed is not None:
                instances.extend(parsed)
            else:
                instances.append(
                    parse_text_status(
                        rc, stdout, stderr, self.instance_name, self.default_remote_url
                    )
                )
        else:
            instances.append(
                {
                    "id": f"{slugify(self.instance_name)}-daemon",
                    "name": self.instance_name,
                    "online": False,
                    "active_runs": 0,
                    "needs_attention": 0,
                    "remote_url": self.default_remote_url,
                }
            )

        existing_ids = {str(item.get("id", "")) for item in instances}
        instances.extend(
            discover_local_remote_control_sessions(
                self.instance_name, self.default_remote_url, existing_ids
            )
        )

        # Optional static/external instances appended from ANTIGRAVITY_EXTRA_INSTANCES_JSON
        if self.extra_instances_json.strip():
            try:
                extra = json.loads(self.extra_instances_json)
                if isinstance(extra, list):
                    for item in extra:
                        if isinstance(item, dict) and item.get("id"):
                            instances.append(item)
            except json.JSONDecodeError:
                pass

        return {
            "updated_at": utc_now_iso(),
            "instances": instances,
        }


def make_handler(collector: StatusCollector, bearer_token: str) -> type[BaseHTTPRequestHandler]:
    expected_token = bearer_token.strip()

    class BridgeHandler(BaseHTTPRequestHandler):
        def _send_json(self, status_code: int, payload: dict[str, Any]) -> None:
            encoded = json.dumps(payload, indent=2).encode("utf-8")
            self.send_response(status_code)
            self.send_header("Content-Type", "application/json; charset=utf-8")
            self.send_header("Content-Length", str(len(encoded)))
            self.send_header("Cache-Control", "no-store")
            self.end_headers()
            self.wfile.write(encoded)

        def _is_authorized(self) -> bool:
            if not expected_token:
                return True
            header = self.headers.get("Authorization", "")
            prefix = "Bearer "
            if not header.startswith(prefix):
                return False
            provided = header[len(prefix) :].strip()
            return hmac.compare_digest(provided, expected_token)

        def do_GET(self) -> None:  # noqa: N802
            path = self.path.split("?", 1)[0].rstrip("/") or "/"

            if path == "/healthz":
                self._send_json(HTTPStatus.OK, {"ok": True, "updated_at": utc_now_iso()})
                return

            if path not in ("/", "/status"):
                self._send_json(HTTPStatus.NOT_FOUND, {"error": "not_found"})
                return

            if not self._is_authorized():
                self.send_response(HTTPStatus.UNAUTHORIZED)
                self.send_header("WWW-Authenticate", 'Bearer realm="antigravity-bridge"')
                self.send_header("Content-Type", "application/json; charset=utf-8")
                body = b'{"error":"unauthorized"}'
                self.send_header("Content-Length", str(len(body)))
                self.end_headers()
                self.wfile.write(body)
                return

            force = "refresh=1" in self.path
            payload = collector.get_status(force=force)
            self._send_json(HTTPStatus.OK, payload)

        def log_message(self, format: str, *args: Any) -> None:  # noqa: A002
            timestamp = utc_now_iso()
            print(f"[{timestamp}] {self.address_string()} - {format % args}", flush=True)

    return BridgeHandler


def main() -> None:
    default_host_name = socket.gethostname().split(".")[0] or "Antigravity"

    parser = argparse.ArgumentParser(
        description="Zero-dependency HTTP status bridge for the Antigravity Android Widget."
    )
    parser.add_argument(
        "--bind",
        default=os.environ.get("ANTIGRAVITY_BRIDGE_BIND", "127.0.0.1"),
        help="Address to bind (default: 127.0.0.1; use your Tailscale IP or 0.0.0.0 for LAN).",
    )
    parser.add_argument(
        "--port",
        type=int,
        default=safe_int(os.environ.get("ANTIGRAVITY_BRIDGE_PORT"), 8765),
        help="TCP port to listen on (default: 8765).",
    )
    parser.add_argument(
        "--token",
        default=os.environ.get("ANTIGRAVITY_BRIDGE_TOKEN", ""),
        help="Optional Bearer token required in Authorization header.",
    )
    parser.add_argument(
        "--name",
        default=os.environ.get("ANTIGRAVITY_INSTANCE_NAME", default_host_name),
        help="Primary display name for this host.",
    )
    parser.add_argument(
        "--remote-url",
        default=os.environ.get("ANTIGRAVITY_REMOTE_URL", ""),
        help="Fallback remote_url when the CLI does not output one.",
    )
    parser.add_argument(
        "--agy-bin",
        default=os.environ.get("ANTIGRAVITY_AGY_BIN", "agy"),
        help="Path or binary name of the agy CLI (default: agy).",
    )
    parser.add_argument(
        "--cache-ttl",
        type=float,
        default=float(os.environ.get("ANTIGRAVITY_BRIDGE_CACHE_TTL", "5")),
        help="Cache TTL in seconds between CLI status checks (default: 5).",
    )
    args = parser.parse_args()

    collector = StatusCollector(
        agy_bin=args.agy_bin,
        instance_name=args.name,
        default_remote_url=args.remote_url,
        cache_ttl_sec=args.cache_ttl,
        extra_instances_json=os.environ.get("ANTIGRAVITY_EXTRA_INSTANCES_JSON", ""),
    )

    server = ThreadingHTTPServer(
        (args.bind, args.port),
        make_handler(collector, args.token),
    )
    auth_mode = "Bearer token enabled" if args.token.strip() else "no auth token"
    print(
        f"Antigravity bridge listening on http://{args.bind}:{args.port}/status "
        f"(host={args.name}, {auth_mode})",
        flush=True,
    )
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        server.server_close()


if __name__ == "__main__":
    main()
