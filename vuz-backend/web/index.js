import {
  apiFetch,
  applyTheme,
  configureApiClient,
  getSavedTheme,
  unlockLocalToken,
} from "./api.js";
import { clearAndAppend, createBrandLogoSvg, el } from "./components/dom.js";
import { showToast } from "./components/toast.js";

function $(id) {
  return document.getElementById(id);
}

$("brandLogo").replaceChildren(createBrandLogoSvg());

const themeBtn = $("btnTheme");
function syncThemeLabel() {
  themeBtn.textContent = getSavedTheme() === "dark" ? "Sáng" : "Tối";
}
applyTheme(getSavedTheme());
syncThemeLabel();
themeBtn.addEventListener("click", () => {
  applyTheme(getSavedTheme() === "dark" ? "light" : "dark");
  syncThemeLabel();
});

$("btnUnlockLocal").addEventListener("click", async () => {
  try {
    await unlockLocalToken($("inLocalToken").value);
    $("localUnlockCard").classList.add("hidden");
    showToast("Đã mở khóa phiên cục bộ!", "ok");
    await loadHub();
  } catch (e) {
    showToast(e.message, "error");
  }
});

async function loadChannelCard(ch) {
  try {
    const ota = await apiFetch(`/api/ota/latest?channel=${encodeURIComponent(ch)}`, {
      skipLocalHandler: true,
    });
    const rel = ota.release;
    if (!rel) {
      return el("div", { class: "item-card" }, el("strong", { text: ch }), el("div", { class: "muted", text: "No release" }));
    }
    const shaText = rel.apk_sha256 ? rel.apk_sha256 : "Pending CI checksum";
    const safeUrl = typeof rel.apk_url === "string" && rel.apk_url.startsWith("https://") ? rel.apk_url : "";
    return el(
      "div",
      { class: "item-card stack-sm" },
      el(
        "div",
        { class: "row-between" },
        el("strong", { text: `${rel.channel} — v${rel.version}` }),
        el("span", {
          class: `badge ${rel.is_paused ? "badge-warn" : "badge-ok"}`,
          text: rel.is_paused ? "PAUSED" : `vc ${rel.version_code || rel.min_version_code}`,
        })
      ),
      el("div", { class: "muted small-text", text: rel.release_notes || "" }),
      el("div", { class: "mono small-text", text: `SHA-256: ${shaText}` }),
      safeUrl
        ? el("a", {
            href: safeUrl,
            target: "_blank",
            rel: "noopener noreferrer",
            class: "btn btn-sm btn-primary",
            text: `Tải APK (${rel.channel})`,
          })
        : null
    );
  } catch {
    return el("div", { class: "item-card muted", text: `${ch}: unavailable` });
  }
}

async function loadHub() {
  try {
    const h = await apiFetch("/api/health", { skipAuthHandler: true });
    $("localUnlockCard").classList.add("hidden");
    $("versionBadge").textContent = `v${h.version} ECOSYSTEM`;
    $("stStatus").textContent = h.ok ? "ONLINE" : "ERR";
    $("stUptime").textContent = `v${h.version} • uptime ${h.uptime_sec}s`;
    $("stPubKey").textContent = h.ed25519_public_key_hex;
    $("stUsers").textContent = String(h.users_count);
    $("stSa").textContent = h.super_admin_initialized
      ? "Single Super Admin Active"
      : "Run CLI init-super-admin on server";

    const cards = await Promise.all(["Stable", "Beta", "Dev"].map(loadChannelCard));
    clearAndAppend($("otaGrid"), ...cards);
  } catch (err) {
    if (err.code === "LOCAL_TOKEN_REQUIRED" || err.code === "LOCAL_TOKEN_EXPIRED") {
      $("localUnlockCard").classList.remove("hidden");
    }
    $("stStatus").textContent = "LOCKED / OFFLINE";
  }
}

configureApiClient({
  onLocalTokenRequired: () => $("localUnlockCard").classList.remove("hidden"),
});

loadHub();
