"""Safe local Termux command runner with allowlist, output caps, concurrency limits, replayable SSE & Job metadata."""

from __future__ import annotations

import json
import os
import queue
import shlex
import shutil
import subprocess
import sys
import threading
import time
import uuid
from pathlib import Path
from typing import Any, Dict, Iterable, List, Optional, Tuple


T0_ALLOWLIST = {
    "ls", "cat", "head", "tail", "grep", "egrep", "fgrep", "wc", "sort", "uniq",
    "pwd", "whoami", "id", "uname", "uptime", "date", "df", "free", "ps",
    "ping", "dig", "nslookup", "traceroute", "tracepath", "ip", "ss", "netstat",
    "echo", "printf", "which", "vuz", "getprop",
}
T1_ALLOWLIST = {"mkdir", "touch", "cp", "mv", "tee"}
T2_ALLOWLIST = {
    "pkg", "apt", "pip", "pip3", "python", "python3", "git", "curl", "wget",
    "nmap", "openssl", "tar", "unzip", "zip", "chmod", "chown",
    "termux-x11", "termux-reload-settings", "startxfce4", "xfce4-session",
    "startlxqt", "vncserver", "code-server", "dbus-launch",
    "node", "npm", "clang",
    # Vuz AI Kit Pro + Agent CLIs (T2 explicit approval required)
    "9router", "vuz-kit", "claude", "opencode", "gemini", "qwen", "codex", "agy",
}
ALLOWED_COMMANDS = T0_ALLOWLIST | T1_ALLOWLIST | T2_ALLOWLIST
FORBIDDEN_MARKERS = ("..", "/.ssh", "~/.ssh", "/.gnupg", "~/.gnupg", "termux.properties", "session.token", "/etc/shadow")

MAX_CONCURRENT_JOBS = 2
MAX_OUTPUT_BYTES = 65536
MAX_TIMEOUT_SEC = 60
MAX_STORED_JOBS = 40
MAX_REPLAY_EVENTS = 400


def inspect_termux_doctor() -> Dict[str, Any]:
    props_path = Path.home() / ".termux" / "termux.properties"
    allow_external = False
    if props_path.exists():
        try:
            for line in props_path.read_text(encoding="utf-8", errors="ignore").splitlines():
                stripped = line.strip()
                if stripped.startswith("#"):
                    continue
                if stripped.replace(" ", "") == "allow-external-apps=true":
                    allow_external = True
                    break
        except OSError:
            pass
    return {
        "ok": True,
        "allow_external_apps": allow_external,
        "python_version": sys.version.split()[0],
        "vuz_cli_found": shutil.which("vuz") is not None,
        "vuz_kit_found": shutil.which("vuz-kit") is not None,
        "router_9_found": shutil.which("9router") is not None,
    }


def _pre_normalize(raw: str) -> str:
    import re
    import urllib.parse

    cur = raw
    for _ in range(3):
        dec = urllib.parse.unquote(cur)
        if dec == cur:
            break
        cur = dec
    cur = re.sub(
        r"\\x([0-9a-fA-F]{2})",
        lambda m: chr(int(m.group(1), 16)),
        cur,
    )
    return cur


def _has_invisible_or_ctrl(raw: str) -> bool:
    for ch in raw:
        o = ord(ch)
        if o == 0 or (o < 32 and ch not in ("\n", "\r", "\t")):
            return True
        if ch in ("\u200b", "\u200c", "\u200d", "\u200e", "\u200f", "\ufeff") or 0x202A <= o <= 0x202E or 0x2066 <= o <= 0x2069:
            return True
    return False


def validate_and_tokenize(command: str) -> Tuple[bool, List[str], str]:
    import re

    raw = (command or "").strip()
    if not raw:
        return False, [], "Empty command"
    if _has_invisible_or_ctrl(raw):
        return False, [], "Invisible/Bidi/null control characters blocked"

    norm = _pre_normalize(raw)
    for candidate in (raw, norm):
        if any(ch in candidate for ch in ("`", ">", "<", ";", "\n")) or "$(" in candidate or "${" in candidate or "&&" in candidate or "||" in candidate or "|" in candidate:
            return False, [], "Shell metacharacters/chaining not permitted in direct local exec"
        if re.search(r"\$[A-Za-z_{]", candidate):
            return False, [], "Environment variable expansion not permitted in local exec"

    try:
        tokens = shlex.split(norm if norm != raw else raw)
    except ValueError as exc:
        return False, [], f"Invalid shell syntax: {exc}"
    if not tokens:
        return False, [], "Empty command"
    binary = os.path.basename(tokens[0]).lower()
    if binary not in ALLOWED_COMMANDS:
        return False, [], f"Command '{binary}' not in allowlist"
    for tok in tokens:
        low = tok.replace("\\", "/").lower()
        if any(m in low for m in FORBIDDEN_MARKERS) or "id_rsa" in low or "id_ed25519" in low or "/etc/passwd" in low:
            return False, [], f"Forbidden path/marker in argument: {tok}"
    if binary in ("python", "python3") and "-c" in tokens[1:]:
        joined = " ".join(tokens).lower()
        if any(bad in joined for bad in ("os.system", "subprocess", "shutil.rmtree", "os.remove", "__import__", "eval(", "exec(")):
            return False, [], "Dangerous inline Python call blocked"
    return True, tokens, "OK"


class TermuxJob:
    def __init__(self, job_id: str, command: str, tokens: List[str], timeout_sec: int, max_bytes: int, kind: str = "command") -> None:
        self.job_id = job_id
        self.command = command
        self.kind = kind if kind in ("command", "kit", "pty") else "command"
        self.tokens = tokens
        self.timeout_sec = max(1, min(timeout_sec, MAX_TIMEOUT_SEC))
        self.max_bytes = max(1024, min(max_bytes, MAX_OUTPUT_BYTES))
        self.events: "queue.Queue[Optional[Tuple[str, Dict[str, Any]]]]" = queue.Queue()
        self.event_log: List[Tuple[str, Dict[str, Any]]] = []
        self.done_event = threading.Event()
        self.proc: Optional[subprocess.Popen[str]] = None
        self.stopped = threading.Event()
        self.total_bytes = 0
        self.truncated = False
        self.status = "running"
        self.exit_code: Optional[int] = None
        self.created_at_ms = int(time.time() * 1000)
        self.finished_at_ms: Optional[int] = None
        self.lock = threading.Lock()

    def record_event(self, ev_name: str, data: Dict[str, Any]) -> None:
        with self.lock:
            if len(self.event_log) < MAX_REPLAY_EVENTS or ev_name == "done":
                self.event_log.append((ev_name, data))
            self.events.put((ev_name, data))

    def to_summary(self) -> Dict[str, Any]:
        with self.lock:
            return {
                "job_id": self.job_id,
                "command": self.command[:200],
                "kind": self.kind,
                "status": self.status,
                "exit_code": self.exit_code,
                "truncated": self.truncated,
                "total_bytes": self.total_bytes,
                "created_at_ms": self.created_at_ms,
                "finished_at_ms": self.finished_at_ms,
            }


class TermuxJobManager:
    def __init__(self) -> None:
        self._lock = threading.Lock()
        self._jobs: Dict[str, TermuxJob] = {}
        self._job_order: List[str] = []
        self._active_count = 0

    def start_job(
        self,
        command: str,
        timeout_sec: int = 15,
        max_bytes: int = MAX_OUTPUT_BYTES,
        kind: str = "command",
    ) -> Tuple[bool, str, str]:
        ok, tokens, reason = validate_and_tokenize(command)
        if not ok:
            return False, "", reason
        with self._lock:
            if self._active_count >= MAX_CONCURRENT_JOBS:
                return False, "", f"Concurrency limit reached ({MAX_CONCURRENT_JOBS})"
            self._active_count += 1
            job_id = uuid.uuid4().hex[:16]
            job = TermuxJob(job_id, command.strip(), tokens, timeout_sec, max_bytes, kind=kind)
            self._jobs[job_id] = job
            self._job_order.append(job_id)
            while len(self._job_order) > MAX_STORED_JOBS:
                old_id = self._job_order.pop(0)
                old = self._jobs.get(old_id)
                if old and old.status != "running":
                    self._jobs.pop(old_id, None)

        threading.Thread(target=self._run_job, args=(job,), daemon=True).start()
        return True, job_id, "Started"

    def _run_job(self, job: TermuxJob) -> None:
        exit_code = -1
        try:
            job.proc = subprocess.Popen(
                job.tokens,
                stdout=subprocess.PIPE,
                stderr=subprocess.PIPE,
                text=True,
                shell=False,
            )

            def _pump(stream: Any, ev_name: str) -> None:
                if stream is None:
                    return
                for line in iter(stream.readline, ""):
                    if job.stopped.is_set():
                        break
                    b_len = len(line.encode("utf-8", errors="ignore"))
                    with job.lock:
                        if job.total_bytes >= job.max_bytes:
                            job.truncated = True
                            break
                        job.total_bytes += b_len
                    job.record_event(ev_name, {"chunk": line})
                stream.close()

            t_out = threading.Thread(target=_pump, args=(job.proc.stdout, "stdout"), daemon=True)
            t_err = threading.Thread(target=_pump, args=(job.proc.stderr, "stderr"), daemon=True)
            t_out.start()
            t_err.start()

            deadline = time.monotonic() + job.timeout_sec
            while job.proc.poll() is None:
                if job.stopped.is_set() or time.monotonic() > deadline:
                    job.proc.kill()
                    if not job.stopped.is_set():
                        job.record_event("stderr", {"chunk": f"\n[Timeout after {job.timeout_sec}s]\n"})
                    break
                time.sleep(0.05)

            exit_code = job.proc.wait(timeout=1) if job.proc.poll() is not None else 124
            t_out.join(timeout=1)
            t_err.join(timeout=1)
        except Exception as exc:
            job.record_event("stderr", {"chunk": f"Exec error: {exc}\n"})
            exit_code = 1
        finally:
            with job.lock:
                job.exit_code = exit_code
                job.finished_at_ms = int(time.time() * 1000)
                if job.stopped.is_set():
                    job.status = "stopped"
                elif exit_code == 0:
                    job.status = "completed"
                else:
                    job.status = "failed"
            job.record_event("done", {"exit_code": exit_code, "truncated": job.truncated, "status": job.status})
            job.done_event.set()
            job.events.put(None)
            with self._lock:
                self._active_count = max(0, self._active_count - 1)

    def get_job(self, job_id: str) -> Optional[Dict[str, Any]]:
        with self._lock:
            job = self._jobs.get(job_id)
        return job.to_summary() if job is not None else None

    def list_jobs(self, limit: int = 25) -> List[Dict[str, Any]]:
        with self._lock:
            ids = list(reversed(self._job_order[-limit:]))
            jobs = [self._jobs[jid] for jid in ids if jid in self._jobs]
        return [j.to_summary() for j in jobs]

    def metrics_snapshot(self) -> Dict[str, Any]:
        with self._lock:
            all_jobs = list(self._jobs.values())
            active = self._active_count
        counts = {"running": 0, "completed": 0, "failed": 0, "stopped": 0}
        for j in all_jobs:
            counts[j.status] = counts.get(j.status, 0) + 1
        return {
            "active_jobs": active,
            "total_jobs_buffered": len(all_jobs),
            "by_status": counts,
        }

    def stream_sse(self, job_id: str) -> Optional[Iterable[bytes]]:
        with self._lock:
            job = self._jobs.get(job_id)
        if job is None:
            return None

        def _gen() -> Iterable[bytes]:
            if job.done_event.is_set():
                with job.lock:
                    snapshot = list(job.event_log)
                for ev, data in snapshot:
                    yield f"event: {ev}\ndata: {json.dumps(data)}\n\n".encode("utf-8")
                return
            while True:
                item = job.events.get()
                if item is None:
                    break
                ev, data = item
                yield f"event: {ev}\ndata: {json.dumps(data)}\n\n".encode("utf-8")

        return _gen()

    def stop_job(self, job_id: str) -> bool:
        with self._lock:
            job = self._jobs.get(job_id)
        if job is None:
            return False
        job.stopped.set()
        if job.proc is not None and job.proc.poll() is None:
            job.proc.terminate()
        return True
