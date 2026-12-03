# Vuz Tool — Termux Edition (v2.1.0)

Phiên bản Python thuần 100% chuẩn stdlib (`>=3.11`), chạy mượt trên **Termux**, **Pydroid 3**, và **Linux/macOS** mà không cần cài thêm bất kỳ thư viện pip nặng nề nào.

## Cài đặt nhanh trên Termux
```bash
pkg update && pkg install -y python termux-api
bash vuz-tool-termux/setup.sh
vuz
```

## Các chế độ dòng lệnh nhanh (Shortcuts)
- `vuz` — Mở giao diện tương tác Cyber TUI (`Gear + V`)
- `vuz --diag` — Chẩn đoán phần cứng, CPU/RAM/Disk, Pin & Android `getprop`
- `vuz --net <host>` — Kiểm tra DNS, TLS Certificate & Quét cổng TCP bất đồng bộ (`asyncio`)
- `vuz --sec` — Kiểm tra độ mạnh mật khẩu, giải mã JWT, Hash SHA-256 & xóa EXIF ảnh JPEG
- `vuz --dev` — Chạy Plugin đã xác thực SHA-256, định dạng JSON & kiểm tra checksum dự án
- `vuz --ai "<prompt>"` — Trợ lý AI Terminal với **5-Level Risk Guard** (Ollama / Gemini BYOK / OpenAI BYOK)
- `vuz --bridge` — Giao tiếp 2 chiều với **Vuz Tool Android APK** qua `com.termux.RUN_COMMAND`
- `vuz --sync` — Đồng bộ tài khoản, kiểm tra chữ ký Offline **Ed25519**, Anti-Replay HMAC & kiểm tra OTA
