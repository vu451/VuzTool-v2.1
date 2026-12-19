"""Local loopback Web Chat UI and JSON API mounted on VuzBot Gateway."""
from __future__ import annotations

import hmac
from typing import Any, Dict, List, Mapping, Tuple

from ..utils.config import resolve_secret

WEBCHAT_HTML = """<!DOCTYPE html>
<html lang="vi">
<head>
<meta charset="utf-8">
<meta name="viewport" content="width=device-width,initial-scale=1">
<meta http-equiv="Content-Security-Policy" content="default-src 'self'; script-src 'self' 'unsafe-inline'; style-src 'self' 'unsafe-inline'; connect-src 'self'">
<title>VuzBot Web Chat (Local)</title>
<style>
  :root{--bg:#070B16;--card:#0D1424;--accent:#00E5FF;--text:#E6EEF8;--muted:#94A3B8;--line:#1E293B;}
  *{box-sizing:border-box}body{margin:0;background:var(--bg);color:var(--text);font-family:system-ui,-apple-system,sans-serif;display:flex;flex-direction:column;height:100vh}
  header{padding:12px 16px;background:var(--card);border-bottom:1px solid var(--line);display:flex;justify-content:space-between;align-items:center}
  header strong{color:var(--accent)}header span{color:var(--muted);font-size:12px}
  #log{flex:1;overflow-y:auto;padding:16px;display:flex;flex-direction:column;gap:10px}
  .msg{max-width:85%;padding:10px 14px;border-radius:14px;white-space:pre-wrap;line-height:1.45;font-size:14px;border:1px solid var(--line)}
  .me{align-self:flex-end;background:#132038;border-color:#0EA5E9}
  .bot{align-self:flex-start;background:var(--card)}
  form{display:flex;gap:8px;padding:12px;background:var(--card);border-top:1px solid var(--line)}
  input{flex:1;background:var(--bg);color:var(--text);border:1px solid var(--line);border-radius:10px;padding:10px 12px;font-size:14px}
  button{background:var(--accent);color:#04101A;border:0;border-radius:10px;padding:10px 16px;font-weight:700;cursor:pointer}
</style>
</head>
<body>
<header><strong>VuzBot v2 · Local Web Chat</strong><span>127.0.0.1 loopback</span></header>
<div id="log"><div class="msg bot">Xin chào! Gõ /help để xem toàn bộ lệnh VuzBot v2.</div></div>
<form id="f"><input id="m" placeholder="Nhắn cho VuzBot hoặc gõ /status..." autocomplete="off"><button type="submit">Gửi</button></form>
<script>
const log=document.getElementById('log'),f=document.getElementById('f'),m=document.getElementById('m');
const tok=new URLSearchParams(location.search).get('token')||'';
function add(cls,txt){const d=document.createElement('div');d.className='msg '+cls;d.textContent=txt;log.appendChild(d);log.scrollTop=log.scrollHeight;}
f.addEventListener('submit',async(e)=>{e.preventDefault();const t=m.value.trim();if(!t)return;m.value='';add('me',t);
try{const h={'Content-Type':'application/json'};if(tok)h['X-Webchat-Token']=tok;
const r=await fetch('/api/chat',{method:'POST',headers:h,body:JSON.stringify({text:t,user:'webchat_local'})});
const j=await r.json();add('bot',j.reply||j.error||'(rỗng)');}catch(err){add('bot','Lỗi kết nối gateway local');}});
</script>
</body>
</html>"""


class WebChatHandler:
    """In-memory local web chat helper enforcing optional session token auth."""

    def __init__(self, core: Any, cfg: Dict[str, Any]) -> None:
        self.core = core
        self.cfg = cfg.get("webchat") or {}
        self.history: List[Dict[str, str]] = []
        core.register_channel("webchat", self.send)

    def send(self, _user_id: str, text: str) -> None:
        self.history.append({"role": "assistant", "text": str(text)})
        if len(self.history) > 100:
            self.history = self.history[-100:]

    def _authorized(self, headers: Mapping[str, str]) -> bool:
        expected = str(resolve_secret(self.cfg.get("token", ""), self.core.vault_getter) or "")
        if not expected:
            return True
        got = str(headers.get("X-Webchat-Token") or "")
        return hmac.compare_digest(expected, got)

    def handle_post(self, payload: Dict[str, Any], headers: Mapping[str, str]) -> Tuple[int, Dict[str, Any]]:
        if not self._authorized(headers):
            return 403, {"ok": False, "error": "Sai hoặc thiếu X-Webchat-Token"}
        text = str(payload.get("text") or "").strip()
        if not text:
            return 400, {"ok": False, "error": "Thiếu trường 'text'"}
        user = str(payload.get("user") or "webchat_local")
        reply = self.core.handle("webchat", user, text)
        self.history.append({"role": "user", "text": text})
        self.history.append({"role": "assistant", "text": reply})
        return 200, {"ok": True, "reply": reply}
