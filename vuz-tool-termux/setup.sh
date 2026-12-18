#!/usr/bin/env bash
set -euo pipefail

SCRIPT_DIR="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
BIN_DIR="${PREFIX:-$HOME/.local}/bin"
mkdir -p "$BIN_DIR" "$HOME/.vuztool"

cat > "$BIN_DIR/vuz" <<EOF
#!/usr/bin/env bash
PYTHONPATH="$SCRIPT_DIR:\${PYTHONPATH:-}" exec python3 -m vuz_termux "\$@"
EOF
chmod +x "$BIN_DIR/vuz"

cat > "$BIN_DIR/vuz-kit" <<EOF
#!/usr/bin/env bash
PYTHONPATH="$SCRIPT_DIR:\${PYTHONPATH:-}" exec python3 -m vuz_termux.vuz_kit "\$@"
EOF
chmod +x "$BIN_DIR/vuz-kit"

cp "$SCRIPT_DIR/vuz_termux/vx.sh" "$BIN_DIR/vx"
chmod +x "$BIN_DIR/vx"

cat > "$BIN_DIR/vuzbot" <<EOF
#!/usr/bin/env bash
PYTHONPATH="$SCRIPT_DIR:\${PYTHONPATH:-}" exec python3 -m vuz_termux.vuzbot "\$@"
EOF
chmod +x "$BIN_DIR/vuzbot"

mkdir -p "$HOME/.ai-kit" "$HOME/.ai-kit/exports" "$HOME/.config/opencode" "$HOME/Desktop"
cat > "$HOME/.ai-kit/kit.sh" <<'VUZ_SH_EOF'
# VUZ AI KIT PRO v3.1 - Thin Shell Shim (zero hardcoded secrets; uses ROUTER_KEY env or 9Router detect)
[ -f "$HOME/.ai-kit/env.sh" ] && source "$HOME/.ai-kit/env.sh"
export USE_BUILTIN_RIPGREP=0

9on() {
  vuz --kit-start
  [ -f "$HOME/.ai-kit/env.sh" ] && source "$HOME/.ai-kit/env.sh"
}

9off() {
  vuz --kit-stop
}

ai() {
  case "${1:-}" in
    off|stop)
      9off
      return
      ;;
    on|start)
      9on
      return
      ;;
    key)
      local _k="${2:-}"
      if [ -z "$_k" ]; then
        read -r -p "Dan API key 9Router (sk-..., de trong = tu do tim): " _k
      fi
      if [ -n "$_k" ]; then
        vuz-kit --set-key "$_k"
      else
        vuz-kit --detect-key
      fi
      [ -f "$HOME/.ai-kit/env.sh" ] && source "$HOME/.ai-kit/env.sh"
      vuz --kit-check
      return
      ;;
    status)
      vuz --kit-check
      vx status
      return
      ;;
    test)
      vuz --kit-test
      return
      ;;
    x11|desktop)
      vx start
      return
      ;;
    dev)
      shift
      vx dev "$@"
      return
      ;;
    code)
      vx code "${2:-}"
      return
      ;;
    doctor)
      vx doctor
      return
      ;;
    claude|gemini|qwen|opencode|codex|agy)
      if ! vuz-kit --has-key; then
        vuz-kit --detect-key >/dev/null 2>&1 || {
          printf "\033[38;2;244;63;94m✖ Chua co ROUTER_KEY (se bi 'Invalid API key'). Chay: ai key\033[0m\n"
          return 1
        }
      fi
      9on >/dev/null 2>&1 || true
      [ -f "$HOME/.ai-kit/env.sh" ] && source "$HOME/.ai-kit/env.sh"
      local cmd="$1"
      shift
      if [ "$cmd" = "gemini" ] || [ "$cmd" = "codex" ]; then
        "$cmd" -m "${DEFAULT_MODEL:-auto-code}" "$@"
      else
        "$cmd" "$@"
      fi
      return
      ;;
  esac

  local act_file
  act_file=$(mktemp)
  vuz-kit --action-file "$act_file"
  [ -f "$HOME/.ai-kit/env.sh" ] && source "$HOME/.ai-kit/env.sh"

  if [ -s "$act_file" ]; then
    local target_dir exec_cmd
    target_dir=$(python3 -c 'import json,sys; d=json.load(open(sys.argv[1])); print(d.get("cd",""))' "$act_file")
    exec_cmd=$(python3 -c 'import json,sys; d=json.load(open(sys.argv[1])); print(d.get("exec",""))' "$act_file")
    if [ -n "$target_dir" ] && [ -d "$target_dir" ]; then
      cd -- "$target_dir" || return
    fi
    if [ -n "$exec_cmd" ]; then
      mapfile -t cli_args < <(python3 -c 'import json,sys; d=json.load(open(sys.argv[1])); print("\n".join(d.get("args",[])))' "$act_file")
      rm -f "$act_file"
      if [ "${#cli_args[@]}" -gt 0 ] && [ -n "${cli_args[0]}" ]; then
        "$exec_cmd" "${cli_args[@]}"
      else
        "$exec_cmd"
      fi
      return
    fi
  fi
  rm -f "$act_file"
}
VUZ_SH_EOF

# Enable Termux external app bridge if running inside Termux
TERMUX_PROPS="$HOME/.termux/termux.properties"
if [ -d "$HOME/.termux" ] || [ -n "${TERMUX_VERSION:-}" ]; then
  mkdir -p "$HOME/.termux"
  if ! grep -q '^allow-external-apps=true' "$TERMUX_PROPS" 2>/dev/null; then
    echo "allow-external-apps=true" >> "$TERMUX_PROPS"
    echo "[Vuz] Enabled allow-external-apps=true in $TERMUX_PROPS"
    command -v termux-reload-settings >/dev/null 2>&1 && termux-reload-settings || true
  fi
fi

VUZ_VER="$(grep -E '^VUZ_VERSION_NAME=' "$SCRIPT_DIR/../gradle.properties" 2>/dev/null | head -n1 | cut -d= -f2 | tr -d '\r ' || true)"
VUZ_VER="${VUZ_VER:-1.1.1}"
echo "[Vuz Tool Termux v${VUZ_VER} / AI Kit Pro v${VUZ_VER}] Installed launchers: $BIN_DIR/vuz, $BIN_DIR/vuz-kit, $BIN_DIR/vx, $BIN_DIR/vuzbot"
echo "Load AI Kit shell shim via: source \"$HOME/.ai-kit/kit.sh\" && ai"
