"""Email (IMAP poll + SMTP send) channel adapter using Python stdlib only."""
from __future__ import annotations

import email
import imaplib
import smtplib
import threading
from email.message import EmailMessage
from email.utils import parseaddr
from typing import Any, Dict, List

from ..utils.config import resolve_secret
from ..utils.redact import log, redact
from .base import ChannelAdapter


class EmailAdapter(ChannelAdapter):
    """Bidirectional IMAP/SMTP email channel with TLS enabled by default."""

    name = "email"

    def __init__(self, core: Any, cfg: Dict[str, Any], state: Any, stop_evt: threading.Event) -> None:
        super().__init__(core, cfg.get("email") or {}, state, stop_evt)
        self.imap_host = str(self.cfg.get("imap_host") or "")
        self.imap_port = int(self.cfg.get("imap_port", 993))
        self.smtp_host = str(self.cfg.get("smtp_host") or "")
        self.smtp_port = int(self.cfg.get("smtp_port", 465))
        self.user = str(self.cfg.get("user") or "")
        self.password = str(resolve_secret(self.cfg.get("password", ""), core.vault_getter) or "")
        self.poll_interval = max(15, int(self.cfg.get("poll_interval", 60)))
        core.register_channel("email", self.send)

    def send(self, recipient: str, text: str, subject: str = "VuzBot Notification") -> None:
        if not (self.smtp_host and self.user and self.password):
            raise RuntimeError("Thiếu cấu hình SMTP email")
        msg = EmailMessage()
        msg["From"] = self.user
        msg["To"] = str(recipient)
        msg["Subject"] = subject
        msg.set_content(text)
        if self.smtp_port == 465:
            with smtplib.SMTP_SSL(self.smtp_host, self.smtp_port, timeout=20) as smtp:
                smtp.login(self.user, self.password)
                smtp.send_message(msg)
        else:
            with smtplib.SMTP(self.smtp_host, self.smtp_port, timeout=20) as smtp:
                smtp.starttls()
                smtp.login(self.user, self.password)
                smtp.send_message(msg)

    def poll_once(self) -> List[str]:
        """Fetch unread emails once, route via Core, and reply to owners."""
        if not (self.imap_host and self.user and self.password):
            return []
        processed: List[str] = []
        with imaplib.IMAP4_SSL(self.imap_host, self.imap_port) as imap:
            imap.login(self.user, self.password)
            imap.select("INBOX")
            status, ids = imap.search(None, "UNSEEN")
            if status != "OK" or not ids or not ids[0]:
                return []
            for num in ids[0].split()[:10]:
                st, fetched = imap.fetch(num, "(RFC822)")
                if st != "OK" or not fetched or not isinstance(fetched[0], tuple):
                    continue
                parsed = email.message_from_bytes(fetched[0][1])
                _, sender_addr = parseaddr(str(parsed.get("From") or ""))
                subject = str(parsed.get("Subject") or "").strip()
                body = ""
                if parsed.is_multipart():
                    for part in parsed.walk():
                        if part.get_content_type() == "text/plain":
                            raw = part.get_payload(decode=True) or b""
                            body = raw.decode(part.get_content_charset() or "utf-8", errors="replace")
                            break
                else:
                    raw = parsed.get_payload(decode=True) or b""
                    body = raw.decode(parsed.get_content_charset() or "utf-8", errors="replace")
                text = body.strip() or subject
                if sender_addr and text:
                    reply = self.core.handle("email", sender_addr, text)
                    if reply:
                        self.send(sender_addr, reply, subject=f"Re: {subject or 'VuzBot'}")
                        processed.append(sender_addr)
        return processed

    def run(self) -> None:
        if not (self.imap_host and self.smtp_host and self.user and self.password):
            self.state.adapter(self.name, ok=False, last_error="thiếu cấu hình IMAP/SMTP")
            return
        while not self.stop_evt.is_set():
            try:
                self.poll_once()
                self.state.adapter(self.name, ok=True, last_error="")
            except Exception as exc:
                self.state.adapter(self.name, ok=False, last_error=redact(str(exc))[:120])
                log(f"email poll lỗi: {redact(str(exc))}")
            self.stop_evt.wait(self.poll_interval)
