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
VUZ_VER="${VUZ_VER:-3.0.0}"
echo "[Vuz Tool Termux v${VUZ_VER}] Installed launcher at: $BIN_DIR/vuz"
echo "Run 'vuz' for interactive Cyber TUI or 'vuz --diag' for quick diagnostics."
