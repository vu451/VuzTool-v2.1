"""Standalone multi-threaded HTTP runner for Vuz Tool Unified Backend."""

from __future__ import annotations

import argparse
import os
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

from vuz_backend.app import VuzBackendApp


def make_handler(app: VuzBackendApp):
    class Handler(BaseHTTPRequestHandler):
        protocol_version = "HTTP/1.1"
        server_version = "VuzServer"
        sys_version = ""

        def version_string(self) -> str:
            return "VuzServer"

        def _dispatch(self, method: str) -> None:
            client_ip = self.client_address[0] if self.client_address else "127.0.0.1"
            if method == "GET" and (
                self.path.startswith("/api/termux/exec/stream")
                or (self.path.startswith("/api/jobs/") and self.path.split("?", 1)[0].endswith("/events"))
            ):
                self._handle_termux_sse(client_ip)
                return
            raw_len = self.headers.get("Content-Length", "0") or "0"
            try:
                length = int(raw_len)
            except ValueError:
                self.send_error(400, "Invalid Content-Length")
                return
            if length < 0:
                self.send_error(400, "Negative Content-Length")
                return
            if length > 1_048_576:
                self.send_error(413, "Payload too large (max 1 MiB)")
                return
            body = self.rfile.read(length) if length > 0 else b""
            status, resp_headers, resp_bytes = app.handle(
                method, self.path, dict(self.headers.items()), body, client_ip
            )
            self.send_response(status)
            resp_headers.setdefault("Content-Length", str(len(resp_bytes)))
            for k, v in resp_headers.items():
                if k == "X-Extra-Set-Cookie":
                    self.send_header("Set-Cookie", v)
                else:
                    self.send_header(k, v)
            self.end_headers()
            if method != "HEAD" and resp_bytes:
                self.wfile.write(resp_bytes)

        def _handle_termux_sse(self, client_ip: str) -> None:
            from urllib.parse import parse_qs, urlparse
            from vuz_backend.app import HttpError

            parsed = urlparse(self.path)
            norm = {k.lower(): v for k, v in self.headers.items()}
            try:
                app._require_local_bridge_security(norm, "GET", parsed.path, b"", client_ip)
            except HttpError as he:
                self.send_error(he.status, he.message)
                return
            qs = parse_qs(parsed.query)
            job_id = (qs.get("job_id") or [""])[0]
            if not job_id and parsed.path.startswith("/api/jobs/") and parsed.path.endswith("/events"):
                parts = [p for p in parsed.path.strip("/").split("/") if p]
                if len(parts) == 4:
                    job_id = parts[2]
            gen = app.termux_jobs.stream_sse(job_id)
            if gen is None:
                self.send_error(404, "Job not found")
                return
            self.send_response(200)
            self.send_header("Content-Type", "text/event-stream; charset=utf-8")
            self.send_header("Cache-Control", "no-store")
            self.send_header("Connection", "close")
            self.end_headers()
            try:
                for chunk in gen:
                    self.wfile.write(chunk)
                    self.wfile.flush()
            except (BrokenPipeError, ConnectionResetError):
                app.termux_jobs.stop_job(job_id)

        def do_GET(self) -> None: self._dispatch("GET")
        def do_HEAD(self) -> None: self._dispatch("HEAD")
        def do_POST(self) -> None: self._dispatch("POST")
        def do_PUT(self) -> None: self._dispatch("PUT")
        def do_DELETE(self) -> None: self._dispatch("DELETE")
        def do_OPTIONS(self) -> None: self._dispatch("OPTIONS")

        def log_message(self, fmt: str, *args) -> None:
            print(f"[vuz-server] {self.address_string()} - {fmt % args}")

    return Handler


def _validate_loopback_host(host: str) -> str:
    norm = (host or "").strip().lower()
    if norm not in ("127.0.0.1", "::1", "localhost"):
        raise ValueError(f"Only loopback bind hosts (127.0.0.1, ::1, localhost) are permitted, got {host!r}")
    return host


def build_http_server(
    host: str,
    port: int,
    data_dir: Path,
    require_local_token: bool = False,
    app_instance: VuzBackendApp | None = None,
) -> ThreadingHTTPServer:
    _validate_loopback_host(host)
    app = app_instance or VuzBackendApp(data_dir, require_local_token=require_local_token)
    return ThreadingHTTPServer((host, port), make_handler(app))


def main() -> None:
    parser = argparse.ArgumentParser(description="Run Vuz Tool Unified Backend")
    parser.add_argument("--host", default=os.environ.get("VUZ_HOST", "127.0.0.1"))
    parser.add_argument("--port", type=int, default=int(os.environ.get("VUZ_PORT", "8787")))
    parser.add_argument("--data-dir", default=os.environ.get("VUZ_DATA_DIR", "data"))
    parser.add_argument(
        "--mode",
        choices=("all", "user", "admin"),
        default=os.environ.get("VUZ_SERVER_MODE", "all"),
        help="Run 'user' (hides all admin routes/assets), 'admin' (isolated admin only), or 'all'",
    )
    parser.add_argument(
        "--admin-path",
        default=os.environ.get("VUZ_ADMIN_PATH", "/admin"),
        help="Custom private path prefix for Admin UI (e.g. /ops-private-9x)",
    )
    parser.add_argument(
        "--no-local-token",
        action="store_true",
        help="Disable per-session X-Vuz-Session-Token requirement (not recommended)",
    )
    args = parser.parse_args()

    _validate_loopback_host(args.host)
    from vuz_backend import __version__
    app = VuzBackendApp(
        Path(args.data_dir),
        require_local_token=not args.no_local_token,
        mode=args.mode,
        admin_path=args.admin_path,
    )
    server = ThreadingHTTPServer((args.host, args.port), make_handler(app))
    print(f"Vuz Backend v{__version__} [{app.server_mode}] listening on http://{args.host}:{args.port}")
    if app.server_mode in ("user", "all"):
        print(f"Web User Portal : http://{args.host}:{args.port}/portal")
    if app.server_mode in ("admin", "all"):
        print(f"Web Admin Center: http://{args.host}:{args.port}{app.admin_path}")
    print(f"Ed25519 PubKey  : {app.keyring.ed25519_public_hex}")
    if app.require_local_token:
        print(f"Session Token   : {app.local_session_token}")
        print("Paste Session Token into Vz Tool > Settings > Vz Tool Server (Termux).")
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        print("\nShutting down...")
        server.server_close()


if __name__ == "__main__":
    main()

