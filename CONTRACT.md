# VuzTool Ecosystem Contract (`CONTRACT.md`)

**Contract Version:** `v1` (Bot Core `schema_version = 2`, `VERSION = 2.0.0`)
**Scope:** Giao diện đóng băng giữa **AI #1** (`vuz-tool-termux/`, `vuz-backend/`) và **AI #2** (`app/` Kotlin/Compose).
Chỉ được **MỞ RỘNG tương thích ngược**, KHÔNG sửa/xóa trường cũ.

---

## 1. HTTP Gateway (mặc định bind `127.0.0.1:8790`)

### 1.1 `POST /notify` (đóng băng)
- **Header bắt buộc:** `X-Signature: <hex(HMAC_SHA256(webhook.secret, raw_body))>`
- **Body JSON:**
  ```json
  { "text": "string (bắt buộc)", "ts": 1700000000, "platforms": ["telegram", "zalo"] }
  ```
- **Bảo mật:** `hmac.compare_digest` + chống phát lại `|now - ts| <= webhook.max_skew` (mặc định `300s`).
- **Response `200`:** `{ "ok": true|false, "result": { "<platform>": { "sent": 1, "failed": 0 } } }`
- **Response lỗi:** `400` thiếu trường / JSON sai, `403` sai chữ ký hoặc quá hạn `ts`, `413` body rỗng/>1MB, `429` quá rate limit.

### 1.2 `POST /hook` (đóng băng)
- **Header bắt buộc:** `X-Signature: <hex(HMAC_SHA256(webhook.secret, raw_body))>`
- **Body JSON:** `{ "user": "string", "text": "string", "ts": 1700000000 }`
- **Phân quyền:** Chỉ `user` nằm trong `owner_ids.webhook` (hoặc `owner_ids["*"]`) được ra lệnh; người lạ chỉ dùng được `/id`.
- **Response `200`:** `{ "ok": true, "reply": "string" }`

### 1.3 `GET /healthz` & `GET /metrics` (mở rộng tương thích ngược)
- `GET /healthz` → `{ "ok": true, "version": "2.0.0", "schema_version": 2 }`
- `GET /metrics` → giữ toàn bộ trường cũ (`ok`, `version`, `uptime_sec`, `stats`, `adapters`, `channels`, `ai_model`, `tools_enabled`), **bổ sung** `schema_version` và `ai_usage_today`.

---

## 2. CLI `vuzbot` (đóng băng + mở rộng Phase 1)

Entry point mới (modular): `python3 vuz-tool-termux/vuzbot.py <cmd>` hoặc `python3 -m vuzbot <cmd>`.
Entry point legacy đồng bộ với `app/src/main/assets/vuzbot.py` (`v1.2.0`): `vuz-tool-termux/vuz_termux/vuzbot.py` (giữ nguyên không phá).

| Lệnh | Trạng thái | Ghi chú |
|---|---|---|
| `init` | Đóng băng | Tạo `~/.vuztool/bot/config.json` (`chmod 600`, `schema_version=2`) |
| `doctor [--json]` | Đóng băng + mở rộng | Kiểm tra config, owners, AI, channels, **audit_chain**, **gateway_bind** |
| `start` / `stop` / `run` | Đóng băng | Daemon nền / tiền cảnh với PID file |
| `status --json` | Đóng băng + mở rộng | `{running, pid, version, schema_version, adapters, stats, started}` |
| `notify "<text>"` | Đóng băng | Đẩy thông báo có ký HMAC tới `POST /notify` |
| `console` | Đóng băng | Phiên tương tác local (owner mặc định `console`) |
| `version` | Đóng băng | In số phiên bản |
| `vault set\|get\|list\|delete` | **Mới (Phase 1)** | Két bí mật `~/.vuztool/bot/vault.enc` (scrypt + AES-256-GCM hoặc HMAC-SHA256-CTR fallback, `chmod 600`) |
| `audit verify [--json]` | **Mới (Phase 1)** | Kiểm tra tính toàn vẹn SHA-256 hash-chain của `audit.jsonl` |

---

## 3. Tham chiếu Bí mật & Config Migration (Phase 1)

- Hỗ trợ `@env:NAME`, `@file:/path`, và **`@vault:NAME`** (cần `VUZBOT_VAULT_PASSPHRASE` hoặc nhập tay qua TTY).
- Config v1 (không có `schema_version`) tự động migrate lên `schema_version = 2` và sao lưu `<config>.v1.<timestamp>.bak` (`chmod 600`).
- `deep_merge` đã sửa lỗi ghi đè `tools.commands`: giờ merge từng khóa con; để tắt 1 lệnh mặc định, đặt giá trị là `null`.
- Lưu ý: `ai.providers[]` hỗ trợ `openai_compatible`, `openai`, `anthropic`, `gemini`, `ollama` theo thứ tự `priority` tăng dần kèm retry exponential backoff, SQLite cache và giới hạn token/chi phí ngày.

---

## 4. Cầu nối Termux & Backend v1 Router (Phases 2–9)
- Android App gọi `com.termux.RUN_COMMAND` tới `vuz` CLI với đầu ra `--json` ổn định.
- **Backend (`vuz-backend/vuz_backend/routers/vuzbot_bridge.py`) — mới, tương thích ngược:**
  - `GET /v1/bot/health` → `{ok, api_version, bot_core_version, schema_version, backend_version}`
  - `GET /v1/bot/capabilities` & `GET /api/bot/v2/manifest` → danh sách 7 kênh, 5 AI providers, 13 tính năng cốt lõi, frozen contract
  - `GET /v1/bot/schema` → `schema_version`, `secret_refs`, `default_gateway`, `required_top_keys`
- **Local Web Chat (khi `webchat.enabled=true`):** `GET /chat` (loopback HTML CSP chặt) và `POST /api/chat` (`X-Webchat-Token` nếu đặt).
- **Android App (`VuzBotV2Engine.kt` + `VuzBotV2Panel.kt` trong tab `🤖 Bot`):** đọc trực tiếp `GET /metrics`, sinh `config.json` v2 chỉ dùng `@vault:`, quét Prompt-Injection cục bộ, kiểm tra biểu thức Cron 5 trường.
