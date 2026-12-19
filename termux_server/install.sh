#!/data/data/com.termux/files/usr/bin/bash
# Cài VzBot vào ~/.vuz-workstation/bot và tạo lệnh vzbot-* trong $PREFIX/bin
set -e
DEST="$HOME/.vuz-workstation/bot"
BIN="${PREFIX:-/data/data/com.termux/files/usr}/bin"
SRC="$(cd "$(dirname "$0")" && pwd)"

command -v python >/dev/null || { echo "Thiếu python: chạy  pkg install python"; exit 1; }
command -v tmux   >/dev/null || { echo "Thiếu tmux:   chạy  pkg install tmux";   exit 1; }
python - <<'PY' || { echo "Cần Python >= 3.8"; exit 1; }
import sys; sys.exit(0 if sys.version_info >= (3, 8) else 1)
PY

mkdir -p "$DEST"
cp "$SRC/vzbot_server.py" "$DEST/vzbot_server.py"
chmod 700 "$DEST"
if [ ! -f "$DEST/.env" ]; then
  cp "$SRC/.env.example" "$DEST/.env"
  SECRET="$(python -c 'import secrets;print(secrets.token_urlsafe(32))')"
  python "$DEST/vzbot_server.py" setenv LOCAL_API_SECRET "$SECRET" >/dev/null
fi
chmod 600 "$DEST/.env"

mk() { printf '%s\n' "#!/data/data/com.termux/files/usr/bin/bash" "$2" > "$BIN/$1"; chmod 755 "$BIN/$1"; }

mk vzbot-on 'D="$HOME/.vuz-workstation/bot"
if tmux has-session -t vzbot 2>/dev/null; then echo "vzbot đã chạy"; exit 0; fi
command -v termux-wake-lock >/dev/null && termux-wake-lock || true
tmux new-session -d -s vzbot "cd $D && exec python vzbot_server.py >/dev/null 2>&1"
sleep 1; tmux has-session -t vzbot 2>/dev/null && echo "vzbot đã bật" || { echo "bật thất bại, xem vzbot-logs"; exit 1; }'

mk vzbot-off 'D="$HOME/.vuz-workstation/bot"
tmux has-session -t vzbot 2>/dev/null && { tmux send-keys -t vzbot C-c; sleep 1; tmux kill-session -t vzbot 2>/dev/null; }
[ -f "$D/bot.pid" ] && kill "$(cat "$D/bot.pid")" 2>/dev/null || true
command -v termux-wake-unlock >/dev/null && termux-wake-unlock || true
echo "vzbot đã tắt"'

mk vzbot-status 'D="$HOME/.vuz-workstation/bot"
echo "PID: $( [ -f "$D/bot.pid" ] && cat "$D/bot.pid" || echo - )"
echo "tmux: $(tmux has-session -t vzbot 2>/dev/null && echo chạy || echo không)"
PORT="$(python "$D/vzbot_server.py" show-config | sed -n "s/^LOCAL_PORT *= *//p")"
python - "$PORT" <<PY
import sys, urllib.request
try:
    print(urllib.request.urlopen("http://127.0.0.1:%s/health" % sys.argv[1], timeout=3).read().decode())
except Exception as e:
    print("health: không phản hồi (%s)" % type(e).__name__)
PY'

mk vzbot-logs 'tail -n "${1:-50}" "$HOME/.vuz-workstation/bot/bot.log" 2>/dev/null | sed -E "s/[0-9]{6,12}:[A-Za-z0-9_-]{30,}/***/g"'

mk vzbot-config 'exec python "$HOME/.vuz-workstation/bot/vzbot_server.py" "$@"'

echo "Đã cài xong. Các lệnh: vzbot-on | vzbot-off | vzbot-status | vzbot-logs | vzbot-config setenv KEY VALUE"
echo "Điền BOT_TOKEN:  vzbot-config setenv BOT_TOKEN <token>   (hoặc nhập trên tab Bot của app)"
echo "Xem secret:      vzbot-config show-config"
