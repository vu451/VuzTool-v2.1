import {
  apiFetch,
  applyReduceMotion,
  applyTheme,
  configureApiClient,
  getSavedReduceMotion,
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

const motionBtn = $("btnReduceMotion");
function syncMotionLabel() {
  if (motionBtn) {
    motionBtn.textContent = getSavedReduceMotion() ? "Motion: Reduced" : "Motion: Full";
  }
}
applyReduceMotion(getSavedReduceMotion());
syncMotionLabel();
if (motionBtn) {
  motionBtn.addEventListener("click", () => {
    applyReduceMotion(!getSavedReduceMotion());
    syncMotionLabel();
  });
}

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

function formatMb(bytes) {
  const n = Number(bytes || 0);
  if (!n || n <= 0) return "";
  return `${(n / (1024 * 1024)).toFixed(1)} MB`;
}

function buildStableDownloadCard(rel) {
  if (!rel) {
    return el("div", { class: "item-card muted", text: "Chưa có thông tin phát hành Stable." });
  }
  const safeUrl =
    typeof rel.apk_url === "string" &&
    rel.apk_url.startsWith("https://") &&
    !/debug\.apk$/i.test(rel.apk_url)
      ? rel.apk_url
      : "https://github.com/vu451/VuzTool-v2.1/releases/latest";
  const isDirectApk = safeUrl.toLowerCase().endsWith(".apk");
  const fileName = isDirectApk ? safeUrl.split("/").pop() : "app-universal-release.apk";
  const cmdBox = $("shaCmdPreview");
  if (cmdBox) {
    cmdBox.textContent =
      `# Linux / Termux / macOS:\nsha256sum ${fileName}\nshasum -a 256 ${fileName}\n\n# Windows PowerShell:\nGet-FileHash .\\${fileName} -Algorithm SHA256`;
  }
  const sizeLabel = formatMb(rel.size_bytes);
  const shaText = rel.apk_sha256 && rel.apk_sha256 !== "pending-ci-sha256"
    ? rel.apk_sha256
    : "Đang chờ CI Release ký phát hành";
  const signerText = rel.signer_cert_sha256 ? rel.signer_cert_sha256 : "Khớp chứng chỉ Release GitHub";
  const badgeText = rel.is_paused
    ? "TẠM DỪNG"
    : `v${rel.version} • Build ${rel.version_code || rel.min_version_code || 7}${sizeLabel ? ` • ${sizeLabel}` : ""}`;

  return el(
    "div",
    { class: "item-card stack-sm" },
    el(
      "div",
      { class: "row-between" },
      el("strong", { text: `Vz Tool ${rel.version} (Stable Release)` }),
      el("span", {
        class: `badge ${rel.is_paused ? "badge-warn" : "badge-ok"}`,
        text: badgeText,
      })
    ),
    el("div", { class: "muted small-text", text: rel.release_notes || "" }),
    el("div", { class: "mono small-text", text: `SHA-256: ${shaText}` }),
    el("div", { class: "mono small-text", text: `Signer Cert SHA-256: ${signerText}` }),
    el("div", {
      class: "small-text muted",
      text: rel.last_verify_ok ? `URL verified: ${rel.last_verify_detail || "OK"}` : `Min Android: API ${rel.min_sdk || 26} (Android 8.0+)`,
    }),
    el(
      "div",
      { class: "row-wrap" },
      !rel.is_paused
        ? el("a", {
            href: safeUrl,
            target: "_blank",
            rel: "noopener noreferrer",
            class: "btn btn-primary",
            text: isDirectApk ? `Tải ngay ${fileName}` : "Mở trang phát hành chính thức (GitHub Releases)",
          })
        : el("span", { class: "badge badge-warn", text: "Kênh phát hành đang tạm dừng để kiểm tra" })
    )
  );
}

async function loadHub() {
  try {
    const h = await apiFetch("/api/health", { skipAuthHandler: true });
    $("localUnlockCard").classList.add("hidden");
    $("versionBadge").textContent = `v${h.version} ULTRA`;
    $("stStatus").textContent = h.emergency_locked ? "MAINTENANCE LOCK" : h.ok ? "ONLINE" : "ERR";
    $("stUptime").textContent = `v${h.version} • uptime ${h.uptime_sec}s`;
    $("stPubKey").textContent = h.ed25519_public_key_hex;
    $("stUsers").textContent = String(h.users_count);
    $("stSa").textContent = h.super_admin_initialized
      ? "Single Super Admin Active"
      : "Run CLI init-super-admin on server";

    const emergNode = $("emergencyNotice");
    if (emergNode) {
      emergNode.classList.toggle("hidden", !h.emergency_locked);
      if (h.emergency_locked) {
        $("emergencyNoticeDesc").textContent = "Hệ thống đang bật Khóa Khẩn Cấp (chỉ Super Admin được phép thao tác ghi/đăng nhập).";
      }
    }

    const [stableOta, betaOta, ultraCat] = await Promise.all([
      apiFetch("/api/ota/latest?channel=Stable", { skipLocalHandler: true }).catch(() => null),
      apiFetch("/api/ota/latest?channel=Beta", { skipLocalHandler: true }).catch(() => null),
      apiFetch("/api/catalog/ultra200", { skipLocalHandler: true }).catch(() => null),
    ]);
    if (ultraCat && typeof ultraCat.total === "number" && $("catalogCountBadge")) {
      $("catalogCountBadge").textContent = `${ultraCat.total} MODULES READY`;
    }
    clearAndAppend($("otaPrimaryCard"), buildStableDownloadCard(stableOta && stableOta.release));
    const betaRel = betaOta && betaOta.release;
    $("otaOtherChannels").textContent = betaRel && !betaRel.is_paused
      ? `Kênh Beta hiện có: v${betaRel.version} (chỉ dùng kiểm thử nội bộ).`
      : "";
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
