"""Safe local Termux command runner with allowlist, output caps, concurrency limits, and SSE."""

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
}
ALLOWED_COMMANDS = T0_ALLOWLIST | T1_ALLOWLIST | T2_ALLOWLIST
FORBIDDEN_MARKERS = ("..", "/.ssh", "~/.ssh", "/.gnupg", "~/.gnupg", "termux.properties", "session.token", "/etc/shadow")

MAX_CONCURRENT_JOBS = 2
MAX_OUTPUT_BYTES = 65536
MAX_TIMEOUT_SEC = 60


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
    }


def validate_and_tokenize(command: str) -> Tuple[bool, List[str], str]:
    raw = (command or "").strip()
    if not raw:
        return False, [], "Empty command"
    if any(ch in raw for ch in ("`", ">", "<", ";", "\n")) or "$(" in raw or "${" in raw or "&&" in raw or "||" in raw or "|" in raw:
        return False, [], "Shell metacharacters/chaining not permitted in direct local exec"
    try:
        tokens = shlex.split(raw)
    except ValueError as exc:
        return False, [], f"Invalid shell syntax: {exc}"
    if not tokens:
        return False, [], "Empty command"
    binary = os.path.basename(tokens[0]).lower()
    if binary not in ALLOWED_COMMANDS:
        return False, [], f"Command '{binary}' not in allowlist"
    for tok in tokens:
        low = tok.lower()
        if any(m in low for m in FORBIDDEN_MARKERS):
            return False, [], f"Forbidden path/marker in argument: {tok}"
    if binary in ("python", "python3") and "-c" in tokens[1:]:
        joined = " ".join(tokens).lower()
        if any(bad in joined for bad in ("os.system", "subprocess", "shutil.rmtree", "os.remove", "eval(", "exec(")):
            return False, [], "Dangerous inline Python call blocked"
    return True, tokens, "OK"


class TermuxJob:
    def __init__(self, job_id: str, tokens: List[str], timeout_sec: int, max_bytes: int) -> None:
        self.job_id = job_id
        self.tokens = tokens
        self.timeout_sec = max(1, min(timeout_sec, MAX_TIMEOUT_SEC))
        self.max_bytes = max(1024, min(max_bytes, MAX_OUTPUT_BYTES))
        self.events: "queue.Queue[Optional[Tuple[str, Dict[str, Any]]]]" = queue.Queue()
        self.proc: Optional[subprocess.Popen[str]] = None
        self.stopped = threading.Event()
        self.total_bytes = 0
        self.truncated = False
        self.lock = threading.Lock()


class TermuxJobManager:
    def __init__(self) -> None:
        self._lock = threading.Lock()
        self._jobs: Dict[str, TermuxJob] = {}
        self._active_count = 0

    def start_job(self, command: str, timeout_sec: int = 15, max_bytes: int = MAX_OUTPUT_BYTES) -> Tuple[bool, str, str]:
        ok, tokens, reason = validate_and_tokenize(command)
        if not ok:
            return False, "", reason
        with self._lock:
            if self._active_count >= MAX_CONCURRENT_JOBS:
                return False, "", f"Concurrency limit reached ({MAX_CONCURRENT_JOBS})"
            self._active_count += 1
            job_id = uuid.uuid4().hex[:16]
            job = TermuxJob(job_id, tokens, timeout_sec, max_bytes)
            self._jobs[job_id] = job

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
                    job.events.put((ev_name, {"chunk": line}))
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
                        job.events.put(("stderr", {"chunk": f"\n[Timeout after {job.timeout_sec}s]\n"}))
                    break
                time.sleep(0.05)

            exit_code = job.proc.wait(timeout=1) if job.proc.poll() is not None else 124
            t_out.join(timeout=1)
            t_err.join(timeout=1)
        except Exception as exc:
            job.events.put(("stderr", {"chunk": f"Exec error: {exc}\n"}))
            exit_code = 1
        finally:
            job.events.put(("done", {"exit_code": exit_code, "truncated": job.truncated}))
            job.events.put(None)
            with self._lock:
                self._active_count = max(0, self._active_count - 1)

    def stream_sse(self, job_id: str) -> Optional[Iterable[bytes]]:
        with self._lock:
            job = self._jobs.get(job_id)
        if job is None:
            return None

        def _gen() -> Iterable[bytes]:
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
