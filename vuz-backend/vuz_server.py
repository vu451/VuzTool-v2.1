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

        def _dispatch(self, method: str) -> None:
            length = int(self.headers.get("Content-Length", "0") or 0)
            body = self.rfile.read(length) if length > 0 else b""
            client_ip = self.client_address[0] if self.client_address else "127.0.0.1"
            status, resp_headers, resp_bytes = app.handle(
                method, self.path, dict(self.headers.items()), body, client_ip
            )
            self.send_response(status)
            resp_headers.setdefault("Content-Length", str(len(resp_bytes)))
            for k, v in resp_headers.items():
                self.send_header(k, v)
            self.end_headers()
            if method != "HEAD" and resp_bytes:
                self.wfile.write(resp_bytes)

        def do_GET(self) -> None: self._dispatch("GET")
        def do_POST(self) -> None: self._dispatch("POST")
        def do_PUT(self) -> None: self._dispatch("PUT")
        def do_DELETE(self) -> None: self._dispatch("DELETE")
        def do_OPTIONS(self) -> None: self._dispatch("OPTIONS")

        def log_message(self, fmt: str, *args) -> None:
            print(f"[vuz-server] {self.address_string()} - {fmt % args}")

    return Handler


def build_http_server(host: str, port: int, data_dir: Path, require_local_token: bool = False) -> ThreadingHTTPServer:
    app = VuzBackendApp(data_dir, require_local_token=require_local_token)
    return ThreadingHTTPServer((host, port), make_handler(app))


def main() -> None:
    parser = argparse.ArgumentParser(description="Run Vuz Tool Unified Backend")
    parser.add_argument("--host", default=os.environ.get("VUZ_HOST", "127.0.0.1"))
    parser.add_argument("--port", type=int, default=int(os.environ.get("VUZ_PORT", "8787")))
    parser.add_argument("--data-dir", default=os.environ.get("VUZ_DATA_DIR", "data"))
    parser.add_argument(
        "--no-local-token",
        action="store_true",
        help="Disable per-session X-Vuz-Session-Token requirement (not recommended)",
    )
    args = parser.parse_args()

    app = VuzBackendApp(Path(args.data_dir), require_local_token=not args.no_local_token)
    server = ThreadingHTTPServer((args.host, args.port), make_handler(app))
    print(f"Vuz Unified Backend v2.1.0 listening on http://{args.host}:{args.port}")
    print(f"Web User Portal : http://{args.host}:{args.port}/portal")
    print(f"Web Admin Center: http://{args.host}:{args.port}/admin")
    print(f"Ed25519 PubKey  : {app.keyring.ed25519_public_hex}")
    if app.require_local_token:
        print(f"Session Token   : {app.local_session_token}")
        print("Paste Session Token into Vuz Tool > Settings > Kim Vu Server (Termux).")
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        print("\nShutting down...")
        server.server_close()


if __name__ == "__main__":
    main()

