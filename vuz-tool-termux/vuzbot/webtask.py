"""Safe read-only web task helper for lookup forms (e.g., exam scores)."""
from __future__ import annotations

import html as _html
import http.cookiejar
import re
import urllib.parse
import urllib.request
from typing import Dict, List, Tuple

from . import VERSION
from .utils.http import validate_outbound_url


def is_safe_webtask_url(url: str) -> Tuple[bool, str]:
    """Validate web task URLs, allowing loopback for local offline demos."""
    return validate_outbound_url(url, allow_loopback=True, resolve_dns=True)


def strip_html_lines(raw: str) -> List[str]:
    """Extract clean, deduplicated text lines from HTML markup."""
    s = re.sub(r"(?is)<(script|style|noscript|svg|iframe)[^>]*>.*?</\1>", " ", raw)
    s = re.sub(r"(?s)<!--.*?-->", " ", s)
    s = re.sub(r"(?i)</?(p|div|br|li|tr|h[1-6]|section|article|pre)[^>]*>", "\n", s)
    s = re.sub(r"(?is)<[^>]+>", " ", s)
    s = _html.unescape(s)
    out: List[str] = []
    for ln in s.splitlines():
        clean = re.sub(r"[ \t\r\f]+", " ", ln).strip()
        if len(clean) >= 2 and clean not in out:
            out.append(clean)
    return out


def extract_lookup_params(desc: str) -> Dict[str, str]:
    """Extract ``key=value``, ``sbd``, and ``mssv`` hints from a task description."""
    pairs: Dict[str, str] = {}
    for m in re.finditer(r"([a-zA-Z0-9_]+)\s*[:=]\s*([^\s,;]+)", desc or ""):
        k, v = m.group(1).lower(), m.group(2).strip("\"'")
        if k not in ("http", "https"):
            pairs[k] = v
    if "sbd" not in pairs:
        m = re.search(
            r"(?:sbd|số báo danh|so bao danh|roll)\s*(?:là|=|:|\s)\s*([A-Za-z0-9\-_]{3,24})",
            desc or "",
            re.I,
        )
        if m:
            pairs["sbd"] = m.group(1)
    if "mssv" not in pairs:
        m = re.search(
            r"(?:mssv|mã học sinh|ma hoc sinh|mã sinh viên)\s*(?:là|=|:|\s)\s*([A-Za-z0-9\-_]{3,24})",
            desc or "",
            re.I,
        )
        if m:
            pairs["mssv"] = m.group(1)
    return pairs


def run_webtask_lookup(url: str, desc: str) -> str:
    """Fetch a page, optionally submit a simple lookup form, and summarize matches."""
    ok, clean_url = is_safe_webtask_url(url)
    if not ok:
        return f"⛔ {clean_url}"

    pairs = extract_lookup_params(desc)
    req_headers = {"User-Agent": f"VuzBot/{VERSION}"}
    cj = http.cookiejar.CookieJar()
    opener = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(cj))
    try:
        req = urllib.request.Request(clean_url, headers=req_headers)
        with opener.open(req, timeout=12) as resp:
            page = resp.read(262144).decode("utf-8", errors="replace")
            final_url = resp.geturl()
    except Exception as exc:
        return f"⚠️ Không tải được trang: {exc}"

    if "captcha" in page.lower() or "recaptcha" in page.lower():
        return "⚠️ Trang có CAPTCHA — hãy mở trực tiếp trên trình duyệt để xác minh thủ công."

    fm = re.search(r"(?is)<form\b([^>]*)>(.*?)</form>", page)
    if fm and pairs:
        f_attrs, f_body = fm.group(1), fm.group(2)
        m_act = re.search(r'action\s*=\s*["\']([^"\']*)["\']', f_attrs, re.I)
        m_meth = re.search(r'method\s*=\s*["\']([^"\']*)["\']', f_attrs, re.I)
        action = urllib.parse.urljoin(final_url, m_act.group(1) if m_act else final_url)
        method = (m_meth.group(1) if m_meth else "GET").upper()
        ok_a, clean_action = is_safe_webtask_url(action)
        if not ok_a:
            return f"⛔ Form action bị chặn: {clean_action}"

        fields: Dict[str, str] = {}
        first_text: str | None = None
        for im in re.finditer(r"(?is)<input\b([^>]*)/?>", f_body):
            ia = im.group(1)
            nm = re.search(r'name\s*=\s*["\']([^"\']+)["\']', ia, re.I)
            if not nm:
                continue
            fname = nm.group(1)
            tm = re.search(r'type\s*=\s*["\']([^"\']+)["\']', ia, re.I)
            ftype = (tm.group(1) if tm else "text").lower()
            vm = re.search(r'value\s*=\s*["\']([^"\']*)["\']', ia, re.I)
            fval = vm.group(1) if vm else ""
            if ftype == "hidden":
                fields[fname] = fval
            elif ftype in ("text", "search", "number", "tel") and first_text is None:
                first_text = fname
            for k, v in pairs.items():
                if k in fname.lower() or fname.lower() in k:
                    fields[fname] = v
        if not any(v in fields.values() for v in pairs.values()) and first_text:
            fields[first_text] = next(iter(pairs.values()))

        try:
            if method == "POST":
                data = urllib.parse.urlencode(fields).encode("utf-8")
                req2 = urllib.request.Request(clean_action, data=data, headers=req_headers, method="POST")
            else:
                sep = "&" if "?" in clean_action else "?"
                req2 = urllib.request.Request(
                    clean_action + sep + urllib.parse.urlencode(fields),
                    headers=req_headers,
                )
            with opener.open(req2, timeout=15) as resp2:
                page = resp2.read(262144).decode("utf-8", errors="replace")
        except Exception as exc:
            return f"⚠️ Gửi biểu mẫu thất bại: {exc}"

    if not fm and (
        "script.google.com/macros/" in final_url.lower()
        or "goog.script.init" in page.lower()
        or "sandboxframe" in page.lower()
        or "id=\"root\"" in page.lower()
        or "id=\"__next\"" in page.lower()
    ):
        title_m = re.search(r"(?is)<title[^>]*>(.*?)</title>", page)
        title_txt = _html.unescape(title_m.group(1)).strip() if title_m else final_url
        return (
            f"🌐 Trang '{title_txt}' chạy bằng JavaScript/iframe sandbox (vd: Google Apps Script) "
            "nên HTTP tĩnh chỉ đọc được vỏ trang (0 form).\n"
            "👉 Hãy mở mục '🤖 Bot Trình duyệt (JS Live)' ngay trong app VuzTool để tự điền & lấy kết quả."
        )

    lines = strip_html_lines(page)
    kws = ["điểm", "tổng", "toán", "văn", "anh", "kết quả", "sbd", "score", "result", "total"]
    kws += [v.lower() for v in pairs.values() if len(v) >= 3]
    matched = [ln for ln in lines if any(k in ln.lower() for k in kws)]
    chosen = (matched or lines)[:12]
    body = "🌐 Kết quả Web Task:\n" + "\n".join(f"• {ln}" for ln in chosen)
    from .security.injection import scan_untrusted_text

    scan = scan_untrusted_text("\n".join(lines[:40]))
    if scan.signals:
        body += f"\n\n🛡️ Cảnh báo Prompt-Injection ({scan.level}, score={scan.score}): {', '.join(scan.signals)}"
    return body
