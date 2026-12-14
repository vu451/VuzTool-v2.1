#!/usr/bin/env bash
# vx - Controller for Termux:X11 Desktop (XFCE), VS Code (code-server), VNC, GPU, Diagnostics
export XDG_RUNTIME_DIR="${TMPDIR:-${PREFIX:-/tmp}/tmp}"
CONF="$HOME/.ai-kit/x11.conf"
CODE_PORT=8080
CODE_URL="http://127.0.0.1:${CODE_PORT}"
C='\033[38;2;0;245;255m'; G='\033[38;2;16;185;129m'; R='\033[38;2;244;63;94m'; A='\033[38;2;245;158;11m'; Z='\033[0m'

GPU=off
DPI=120
if [ -f "$CONF" ]; then
  # shellcheck disable=SC1090
  . "$CONF"
fi

save_conf() {
  mkdir -p "$(dirname "$CONF")"
  printf 'GPU=%s\nDPI=%s\n' "$GPU" "$DPI" > "$CONF"
}

gpu_env() {
  case "$GPU" in
    virgl) echo "GALLIUM_DRIVER=virpipe MESA_GL_VERSION_OVERRIDE=4.0" ;;
    zink)  echo "MESA_NO_ERROR=1 MESA_GL_VERSION_OVERRIDE=4.3COMPAT MESA_GLES_VERSION_OVERRIDE=3.2 GALLIUM_DRIVER=zink ZINK_DESCRIPTORS=lazy" ;;
    *)     echo "" ;;
  esac
}

x11_running() {
  pgrep -f "termux.x11" >/dev/null 2>&1 && pgrep -f xfce4-session >/dev/null 2>&1
}

clean_locks() {
  local tmp_base="${TMPDIR:-${PREFIX:-/tmp}/tmp}"
  rm -f "$tmp_base/.X0-lock" "$tmp_base/.X11-unix/X0" 2>/dev/null || true
}

x11_stop() {
  pkill -f xfce4-session 2>/dev/null || true
  pkill -f "termux.x11" 2>/dev/null || true
  pkill -f virgl_test_server 2>/dev/null || true
  command -v pulseaudio >/dev/null 2>&1 && pulseaudio --kill 2>/dev/null || true
  clean_locks
  [ "${1:-}" = "quiet" ] || echo -e "${G}✔ Da tat X11.${Z}"
}

x11_start() {
  command -v termux-x11 >/dev/null 2>&1 || { echo -e "${R}Chua cai termux-x11-nightly${Z} (pkg install x11-repo termux-x11-nightly)"; exit 1; }
  command -v xfce4-session >/dev/null 2>&1 || { echo -e "${R}Chua cai xfce4${Z} (pkg install xfce4)"; exit 1; }
  command -v termux-wake-lock >/dev/null 2>&1 && termux-wake-lock 2>/dev/null || true
  x11_stop quiet
  if command -v pulseaudio >/dev/null 2>&1; then
    pulseaudio --start --exit-idle-time=-1 \
      --load="module-native-protocol-tcp auth-ip-acl=127.0.0.1 auth-anonymous=1" 2>/dev/null || true
  fi
  if [ "$GPU" = "virgl" ]; then
    if command -v virgl_test_server_android >/dev/null 2>&1; then
      virgl_test_server_android >/dev/null 2>&1 &
    else
      echo -e "${A}Thieu virglrenderer-android -> chay GPU=off${Z}"
      GPU=off
    fi
  fi
  termux-x11 :0 -dpi "$DPI" >/dev/null 2>&1 &
  sleep 2
  am start --user 0 -n com.termux.x11/com.termux.x11.MainActivity >/dev/null 2>&1 || true
  sleep 1
  if [ -f "$HOME/.ai-kit/env.sh" ]; then
    # shellcheck disable=SC1091
    . "$HOME/.ai-kit/env.sh"
  fi
  # shellcheck disable=SC2046
  env DISPLAY=:0 PULSE_SERVER=127.0.0.1 $(gpu_env) dbus-launch --exit-with-session xfce4-session >/dev/null 2>&1 &
  echo -e "${G}✔ Da bat XFCE${Z} (GPU=${GPU}, DPI=${DPI}). Mo app ${C}Termux:X11${Z} neu chua hien."
}

open_term() {
  local dir="${1:-$HOME}"
  x11_running || { echo -e "${R}X11 chua chay. Chay: vx start${Z}"; return 1; }
  DISPLAY=:0 xfce4-terminal --working-directory="$dir" \
    -e "bash -ic 'ai claude; exec bash'" >/dev/null 2>&1 &
  echo -e "${G}✔ Da mo terminal Claude trong X11.${Z}"
}

code_start() {
  command -v code-server >/dev/null 2>&1 || { echo -e "${R}Chua cai code-server${Z} (pkg install tur-repo code-server)"; exit 1; }
  local dir="${1:-$PWD}"
  if ! tmux has-session -t code 2>/dev/null; then
    command -v termux-wake-lock >/dev/null 2>&1 && termux-wake-lock 2>/dev/null || true
    if [ -f "$HOME/.ai-kit/env.sh" ]; then
      # shellcheck disable=SC1091
      . "$HOME/.ai-kit/env.sh"
    fi
    tmux new-session -d -s code "code-server --bind-addr 127.0.0.1:${CODE_PORT} --auth none '${dir}'"
    sleep 3
  fi
  if x11_running && command -v firefox >/dev/null 2>&1; then
    DISPLAY=:0 firefox --new-window "$CODE_URL" >/dev/null 2>&1 &
    echo -e "${G}✔ VS Code${Z} dang mo trong Firefox (X11): ${C}${CODE_URL}${Z}"
  else
    echo -e "${G}✔ VS Code dang chay:${Z} ${C}${CODE_URL}${Z} (mo bang Chrome tren dien thoai)"
  fi
}

code_stop() {
  tmux kill-session -t code 2>/dev/null || true
  echo -e "${G}✔ Da tat code-server.${Z}"
}

vnc_ip() {
  ip -4 addr show wlan0 2>/dev/null | awk '/inet /{print $2}' | cut -d/ -f1 | head -1
}

vnc_start() {
  command -v vncserver >/dev/null 2>&1 || { echo -e "${R}Chua cai tigervnc${Z} (pkg install tigervnc)"; exit 1; }
  mkdir -p "$HOME/.vnc"
  cat > "$HOME/.vnc/xstartup" <<'XS'
#!/usr/bin/env bash
export PULSE_SERVER=127.0.0.1
exec dbus-launch --exit-with-session xfce4-session
XS
  chmod +x "$HOME/.vnc/xstartup"
  [ -f "$HOME/.vnc/passwd" ] || { echo "Dat mat khau VNC (6-8 ky tu):"; vncpasswd; }
  command -v termux-wake-lock >/dev/null 2>&1 && termux-wake-lock 2>/dev/null || true
  vncserver -kill :1 >/dev/null 2>&1 || true
  vncserver :1 -geometry 1600x900 -depth 24 -localhost no
  local ip
  ip="$(vnc_ip)"
  echo -e "${G}✔ VNC dang chay.${Z} Ket noi tu may tinh: ${C}${ip:-<IP-wifi-dien-thoai>}:5901${Z}"
  echo "(Cung mang Wi-Fi. Dung RealVNC / TigerVNC / Remmina)"
}

vnc_stop() {
  vncserver -kill :1 >/dev/null 2>&1 || true
  echo -e "${G}✔ Da tat VNC.${Z}"
}

fix_claude() {
  pkg install -y proot-distro || exit 1
  proot-distro list 2>/dev/null | grep -q "debian.*installed" || proot-distro install debian || exit 1
  proot-distro login debian -- bash -lc \
    'apt-get update && apt-get install -y curl ca-certificates git ripgrep nodejs npm && npm install -g @anthropic-ai/claude-code' || exit 1
  rm -f "$PREFIX/bin/claude"
  cat > "$PREFIX/bin/claude" <<'WR'
#!/usr/bin/env bash
exec proot-distro login debian --shared-tmp --bind "$HOME:$HOME" -- \
  bash -lc 'source "$1/.ai-kit/env.sh" 2>/dev/null; cd "$2" || exit 1; shift 2; exec claude "$@"' _ "$HOME" "$PWD" "$@"
WR
  chmod +x "$PREFIX/bin/claude"
  echo -e "${G}✔ Da cai Claude Code trong Debian. Lenh 'claude' gio chay qua proot.${Z}"
}

fix_x11() {
  x11_stop quiet
  pkill -f dbus-daemon 2>/dev/null || true
  clean_locks
  echo -e "${G}✔ Da reset X11 (xoa lock, dung dbus/pulse cu).${Z} Chay lai: vx start"
}

install_apps() {
  for p in mousepad xfce4-taskmanager xfce4-screenshooter ristretto xfce4-whiskermenu-plugin chromium; do
    echo -e "${C}pkg: $p${Z}"
    pkg install -y "$p" || echo -e "${A}bo qua $p${Z}"
  done
}

status() {
  local vnc_on="tat"
  if (exec 3<>/dev/tcp/127.0.0.1/5901) 2>/dev/null; then
    vnc_on="${G}chay${Z}"
  fi
  echo -e "X11: $(x11_running && echo "${G}chay${Z}" || echo "tat") | GPU=${GPU} DPI=${DPI}"
  echo -e "VS Code: $(tmux has-session -t code 2>/dev/null && echo "${G}chay ($CODE_URL)${Z}" || echo tat)"
  echo -e "VNC: ${vnc_on}"
}

doctor() {
  echo -e "${C}== VUZ DOCTOR (v3.1) ==${Z}"
  for c in python3 node npm git tmux rg termux-x11 xfce4-session firefox code-server vncserver virgl_test_server_android 9router claude opencode gemini qwen codex; do
    if command -v "$c" >/dev/null 2>&1; then
      echo -e "  ${G}OK     ${Z}$c"
    else
      echo -e "  ${R}THIEU  ${Z}$c"
    fi
  done
  echo -n "  claude --version : "
  (timeout 15 claude --version 2>&1 | head -1) || echo "loi"
  status
  vuz --kit-check 2>/dev/null || echo -e "  ${A}9Router/key chua san sang -> ai key${Z}"
  echo -e "${C}Goi y:${Z} thieu app Termux:X11 -> github.com/termux/termux-x11/releases"
  echo "       claude loi -> vx fix-claude | key loi -> ai key | X11 den man hinh -> vx fix"
  echo "       Invalid API key -> ai test | extension VS Code loi -> vx ext"
}

ext_cmd() {
  command -v code-server >/dev/null 2>&1 || { echo -e "${R}Chua cai code-server${Z}"; exit 1; }
  local sub="${1:-help}"
  shift 2>/dev/null || true
  case "$sub" in
    install)
      [ $# -gt 0 ] || { echo "Dung: vx ext install <nha-xuat-ban.ten>  (vd: esbenp.prettier-vscode)"; exit 1; }
      local id out
      for id in "$@"; do
        echo -e "${C}→ $id${Z}"
        if out=$(code-server --install-extension "$id" 2>&1); then
          echo -e "${G}✔ $id${Z}"
        else
          echo "$out" | tail -3
          echo -e "${A}✖ Khong cai duoc $id.${Z}"
        fi
      done
      echo "Tai lai trang VS Code (F5) de thay extension moi."
      ;;
    vsix)
      local src="${1:-}" f
      [ -n "$src" ] || { echo "Dung: vx ext vsix <duong-dan-file.vsix | https://link.vsix>"; exit 1; }
      mkdir -p "$HOME/.ai-kit/vsix"
      case "$src" in
        https://*) f="$HOME/.ai-kit/vsix/$(basename "${src%%\?*}")"; curl -fL "$src" -o "$f" || { echo -e "${R}Tai that bai${Z}"; exit 1; } ;;
        *) f="$HOME/.ai-kit/vsix/$(basename "$src")"; cp "$src" "$f" || { echo -e "${R}Khong thay file $src${Z}"; exit 1; } ;;
      esac
      code-server --install-extension "$f" && echo -e "${G}✔ Da cai tu file. Tai lai trang VS Code.${Z}"
      ;;
    remove)  code-server --uninstall-extension "${1:-}" ;;
    list)    code-server --list-extensions --show-versions ;;
    recommended)
      for id in anthropic.claude-code esbenp.prettier-vscode dbaeumer.vscode-eslint eamodio.gitlens PKief.material-icon-theme redhat.vscode-yaml ms-python.python; do
        ext_cmd install "$id"
      done
      ;;
    *)
      cat <<'H2'
vx ext install <id...>   Cai tu Open VSX (vd: esbenp.prettier-vscode)
vx ext vsix <file|link>  Cai tu file .vsix (https:// hoac duong dan file)
vx ext recommended       Cai bo extension thong dung
vx ext list | remove <id>
Luu y: Copilot, Pylance, Remote-SSH... chi co tren Microsoft Marketplace.
H2
      ;;
  esac
}

help() {
cat <<'H'
vx start          Bat desktop XFCE tren Termux:X11
vx stop           Tat desktop
vx dev [dir]      XFCE + VS Code + terminal Claude (1 lenh)
vx code [dir]     VS Code (code-server) -> http://127.0.0.1:8080
vx code stop      Tat VS Code
vx term [dir]     Mo terminal Claude trong X11
vx run <app...>   Chay app GUI bat ky tren X11 (co GPU env)
vx gpu off|virgl|zink   Doi che do GPU (ap dung lan start sau)
vx dpi <so>       Doi DPI (vd 96, 120, 160)
vx vnc [stop]     VNC cho may tinh
vx fix            Sua loi X11 (khoa/lock, man hinh den)
vx apps           Cai them app (mousepad, chromium...)
vx status         Xem trang thai
vx ext ...        Cai extension VS Code (go 'vx ext' xem huong dan)
vx doctor         Kiem tra cai dat
vx fix-claude     Cai Claude Code qua Debian proot
H
}

case "${1:-help}" in
  start|on)   x11_start ;;
  stop|off)   x11_stop ;;
  dev)        x11_running || { x11_start; sleep 4; }; code_start "${2:-$PWD}"; open_term "${2:-$PWD}" ;;
  code)       [ "${2:-}" = "stop" ] && code_stop || code_start "${2:-$PWD}" ;;
  term)       open_term "${2:-$HOME}" ;;
  run)        shift; [ $# -gt 0 ] || { help; exit 1; }
              # shellcheck disable=SC2046
              env DISPLAY=:0 PULSE_SERVER=127.0.0.1 $(gpu_env) "$@" >/dev/null 2>&1 & ;;
  gpu)        case "${2:-}" in off|virgl|zink) GPU="$2"; save_conf; echo -e "${G}✔ GPU=${GPU}${Z} (ap dung khi 'vx start' lan sau)";; *) echo "GPU hien tai: $GPU (off|virgl|zink)";; esac ;;
  dpi)        if [ -n "${2:-}" ] && [ "$2" -gt 40 ] 2>/dev/null; then DPI="$2"; save_conf; echo -e "${G}✔ DPI=${DPI}${Z} (ap dung khi 'vx start' lan sau)"; else echo "DPI hien tai: $DPI"; fi ;;
  vnc)        [ "${2:-}" = "stop" ] && vnc_stop || vnc_start ;;
  fix)        fix_x11 ;;
  apps)       install_apps ;;
  status)     status ;;
  doctor)     doctor ;;
  ext)        shift; ext_cmd "$@" ;;
  fix-claude) fix_claude ;;
  *)          help ;;
esac
