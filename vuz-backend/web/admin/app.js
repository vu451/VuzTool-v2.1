import {
  apiFetch,
  applyReduceMotion,
  applyTheme,
  configureApiClient,
  getSavedReduceMotion,
  getSavedTheme,
  unlockLocalToken,
} from "../api.js";
import {
  buildEmptyState,
  buildErrorState,
  buildPagination,
  buildSkeleton,
  clearAndAppend,
  createBrandLogoSvg,
  el,
  svgEl,
} from "../components/dom.js";
import { showConfirmModal } from "../components/modal.js";
import { showToast } from "../components/toast.js";
import { getLang, setLang, t } from "./i18n.js";
import { getAllowedTabs, hasAnyPerm, navigateToTab, resolveRouteTab } from "./router.js";

const ALL_PERMS = [
  "payments.confirm",
  "plugins.manage",
  "campaigns.manage",
  "monitoring.view",
  "users.manage",
  "licenses.manage",
  "codes.manage",
  "ota.manage",
  "audit.view",
  "config.manage",
  "flags.manage",
  "ai.manage",
];

const ADMIN_SIDEBAR_KEY = "vuz_admin_sidebar_collapsed";
const TAB_KEYWORDS = {
  overview: "kpi stats telemetry 2fa setup emergency lock host 401 runtime",
  config: "remote config ed25519 ai policy feature flags kill switch promote rollback",
  users: "users accounts delegated admin role preset operator viewer license 2-device",
  payments: "vietqr momo payment codes pricing plan",
  plugins: "plugin store catalog vuzpkg ota manifest abuse report",
  audit: "backup json restore audit hash chain csv",
};

const state = {
  user: null,
  activeTab: "overview",
  configEnv: "production",
  usersQuery: { page: 1, q: "", role: "", status: "", sort: "desc" },
  paymentsQuery: { page: 1, q: "", method: "ALL", status: "ALL" },
  pluginsQuery: { q: "", status: "ALL" },
  auditQuery: { page: 1, q: "", severity: "" },
  auditVerify: null,
  sidebarCollapsed: localStorage.getItem(ADMIN_SIDEBAR_KEY) === "1",
  rolePresets: null,
};

function $(id) {
  return document.getElementById(id);
}

function setThemeToggleLabel() {
  const cur = getSavedTheme();
  const btn = $("btnTheme");
  if (btn) btn.textContent = cur === "dark" ? t("themeLight") : t("themeDark");
}

function setMotionToggleLabel() {
  const btn = $("btnReduceMotion");
  if (btn) btn.textContent = getSavedReduceMotion() ? "Motion: Reduced" : "Motion: Full";
}

function syncEmergencyBanner(setupInfo) {
  const banner = $("emergencyLockBanner");
  const reasonNode = $("emergencyBannerReason");
  if (!banner) return;
  const locked = Boolean(setupInfo && setupInfo.emergency_locked);
  banner.classList.toggle("hidden", !locked);
  if (locked && reasonNode) {
    reasonNode.textContent = setupInfo.emergency_reason || t("emergencyLockDesc");
  }
}

function setLangToggleLabel() {
  const btn = $("btnLang");
  if (btn) btn.textContent = getLang() === "vi" ? "EN" : "VI";
}

function applyStaticLabels() {
  const map = {
    brandText: "brandTitle",
    navHomeLink: "navHome",
    navPortalLink: "navPortal",
    btnLogout: "logout",
    unlockHeading: "unlockTitle",
    unlockDescText: "unlockDesc",
    btnUnlockLocal: "unlockBtn",
    loginHeading: "loginTitle",
    loginDescText: "loginDesc",
    btnAdLogin: "signIn",
    btnRefreshTab: "refresh",
  };
  for (const [id, key] of Object.entries(map)) {
    const node = $(id);
    if (node) node.textContent = t(key);
  }
  const inpTok = $("inLocalToken");
  if (inpTok) inpTok.placeholder = t("unlockPlaceholder");
  const adUser = $("adUser");
  if (adUser) adUser.placeholder = t("username");
  const adPass = $("adPass");
  if (adPass) adPass.placeholder = t("password");
  const adTotp = $("adTotp");
  if (adTotp) adTotp.placeholder = t("totpPlaceholder");
  const qs = $("adminQuickSearch");
  if (qs) qs.placeholder = t("quickSearchPh");
  setThemeToggleLabel();
  setMotionToggleLabel();
  setLangToggleLabel();
}

function showViewMode(mode) {
  // mode: "unlock" | "login" | "app"
  $("localUnlockCard").classList.toggle("hidden", mode !== "unlock");
  $("adminLogin").classList.toggle("hidden", mode !== "login");
  $("adminApp").classList.toggle("hidden", mode !== "app");
  $("btnLogout").classList.toggle("hidden", mode !== "app");
}

function renderNavigation() {
  const allowed = getAllowedTabs(state.user);
  const desktopTabs = $("desktopTabs");
  const mobileNav = $("mobileBottomNav");
  const sidebar = $("desktopSidebar");
  if (sidebar) sidebar.classList.toggle("collapsed", state.sidebarCollapsed);

  const q = ($("adminQuickSearch")?.value || "").trim().toLowerCase();
  const filteredTabs = q
    ? allowed.filter((tab) => {
        const hay = `${t(tab.labelKey)} ${tab.id} ${TAB_KEYWORDS[tab.id] || ""}`.toLowerCase();
        return hay.includes(q);
      })
    : allowed;

  const deskButtons = filteredTabs.map((tab) =>
    el(
      "button",
      {
        type: "button",
        class: `sidebar-btn${state.activeTab === tab.id ? " active" : ""}`,
        dataset: { tab: tab.id },
        onClick: () => selectTab(tab.id),
      },
      el("span", { class: "sidebar-label", text: t(tab.labelKey) })
    )
  );
  deskButtons.push(
    el(
      "button",
      {
        type: "button",
        id: "btnRefreshTab",
        class: "sidebar-btn",
        onClick: () => renderActiveTab(true),
      },
      el("span", { class: "sidebar-label", text: `↻ ${t("refresh")}` })
    )
  );
  clearAndAppend(desktopTabs, deskButtons);

  const jumpChipsWrap = $("adminJumpChips");
  if (jumpChipsWrap) {
    const chips = filteredTabs.map((tab) =>
      el("button", {
        type: "button",
        class: `chip${state.activeTab === tab.id ? " active" : ""}`,
        text: t(tab.labelKey),
        onClick: () => selectTab(tab.id),
      })
    );
    clearAndAppend(jumpChipsWrap, chips);
  }

  const mobButtons = allowed.map((tab) =>
    el("button", {
      type: "button",
      class: `bottom-nav-btn${state.activeTab === tab.id ? " active" : ""}`,
      text: t(tab.labelKey),
      dataset: { tab: tab.id },
      onClick: () => selectTab(tab.id),
    })
  );
  clearAndAppend(mobileNav, mobButtons);
}

function selectTab(tabId, skipHash = false) {
  const allowed = getAllowedTabs(state.user);
  if (!allowed.some((x) => x.id === tabId)) {
    tabId = allowed.length ? allowed[0].id : null;
  }
  if (!tabId) return;
  state.activeTab = tabId;
  if (!skipHash) navigateToTab(tabId);
  renderNavigation();
  renderActiveTab(true);
}

async function renderActiveTab(showLoader = true) {
  const container = $("tabOutlet");
  if (!state.user) return;
  if (showLoader) {
    clearAndAppend(container, buildSkeleton(5));
  }
  try {
    if (state.activeTab === "overview") await renderOverview(container);
    else if (state.activeTab === "config") await renderConfig(container);
    else if (state.activeTab === "users") await renderUsers(container);
    else if (state.activeTab === "payments") await renderPayments(container);
    else if (state.activeTab === "plugins") await renderPlugins(container);
    else if (state.activeTab === "audit") await renderAudit(container);
  } catch (err) {
    clearAndAppend(
      container,
      buildErrorState(err?.message || "Failed to load", () => renderActiveTab(true), t("retry"))
    );
  }
}

// ==================== OVERVIEW TAB ====================
function triggerTextDownload(filename, content, mimeType) {
  const blob = new Blob([content], { type: mimeType });
  const url = URL.createObjectURL(blob);
  const a = el("a", { href: url, download: filename });
  a.click();
  URL.revokeObjectURL(url);
}

async function renderOverview(container) {
  const [ov, aiHealth, hostMetrics, srvDiag] = await Promise.all([
    apiFetch("/api/admin/overview"),
    apiFetch("/api/admin/metrics/ai-health").catch(() => null),
    apiFetch("/api/system/host-metrics").catch(() => null),
    apiFetch("/api/admin/server-diagnostics").catch(() => null),
  ]);
  const s = ov.stats || {};
  const kpis = [
    { label: t("kpiUsers"), val: s.users ?? 0, tab: "users", onClick: () => selectTab("users") },
    {
      label: t("kpiPro"),
      val: s.active_licenses ?? 0,
      tab: "users",
      onClick: () => {
        state.usersQuery.page = 1;
        selectTab("users");
      },
    },
    {
      label: t("kpiPendingPay"),
      val: s.pending_payments ?? 0,
      tab: "payments",
      onClick: () => {
        state.paymentsQuery.status = "PENDING";
        state.paymentsQuery.page = 1;
        selectTab("payments");
      },
    },
    {
      label: t("kpiPendingPlugins"),
      val: s.pending_plugins ?? 0,
      tab: "plugins",
      onClick: () => {
        state.pluginsQuery.status = "PENDING";
        selectTab("plugins");
      },
    },
    {
      label: t("kpiOpenReports"),
      val: s.open_reports ?? 0,
      tab: "plugins",
      onClick: () => selectTab("plugins"),
    },
    {
      label: t("kpiAlerts"),
      val: s.alerts ?? 0,
      tab: "audit",
      onClick: () => {
        state.auditQuery.severity = "ALERT";
        state.auditQuery.page = 1;
        selectTab("audit");
      },
    },
  ];

  const kpiCards = kpis.map((k) =>
    el(
      "button",
      { type: "button", class: "card kpi-card", onClick: k.onClick },
      el("div", { class: "muted small-text", text: k.label }),
      el("div", { class: "stat-num", text: String(k.val) })
    )
  );

  // Build SVG bar chart safely with SVG DOM
  const bars = [
    ["Users", Number(s.users || 0)],
    ["Pro", Number(s.active_licenses || 0)],
    ["PayQueue", Number(s.pending_payments || 0)],
    ["Plugins", Number(s.plugins || 0)],
    ["PendingPl", Number(s.pending_plugins || 0)],
    ["Alerts", Number(s.alerts || 0)],
  ];
  const maxVal = Math.max(1, ...bars.map((x) => x[1]));
  const defs = svgEl(
    "defs",
    {},
    svgEl(
      "linearGradient",
      { id: "vuzBarGrad", x1: "0", y1: "0", x2: "0", y2: "1" },
      svgEl("stop", { offset: "0%", "stop-color": "#69a7ff" }),
      svgEl("stop", { offset: "100%", "stop-color": "#a78bfa" })
    )
  );
  const svgNodes = [defs];
  bars.forEach(([lbl, val], idx) => {
    const h = Math.max(8, Math.round((val / maxVal) * 84));
    const x = 22 + idx * 95;
    svgNodes.push(
      svgEl("rect", { x: String(x), y: String(100 - h), width: "52", height: String(h), rx: "6", fill: "url(#vuzBarGrad)" }),
      svgEl("text", { x: String(x + 26), y: "120", fill: "#93a3bc", "font-size": "11", "text-anchor": "middle" }, `${lbl} (${val})`)
    );
  });
  const chartSvg = svgEl("svg", { class: "svg-chart", viewBox: "0 0 600 132", role: "img", "aria-label": t("telemetryChart") }, ...svgNodes);

  // 2FA panel
  const inp2fa = el("input", { type: "text", inputmode: "numeric", maxlength: "6", class: "inline-input", placeholder: t("code2faPlaceholder") });
  const totpOut = el("pre", { class: "pre-box mono hidden" });
  const btnSetup2fa = el("button", {
    type: "button",
    class: "btn btn-violet",
    text: t("setup2fa"),
    onClick: async () => {
      try {
        const r = await apiFetch("/api/admin/2fa/setup", { method: "POST", body: "{}" });
        totpOut.textContent = `Secret: ${r.secret}\nURI: ${r.otpauth_uri}`;
        totpOut.classList.remove("hidden");
        showToast(t("setup2fa"), "ok");
      } catch (e) {
        showToast(e.message, "error");
      }
    },
  });
  const btnEnable2fa = el("button", {
    type: "button",
    class: "btn btn-primary",
    text: t("enable2fa"),
    onClick: async () => {
      try {
        await apiFetch("/api/admin/2fa/enable", { method: "POST", body: JSON.stringify({ totp_code: inp2fa.value.trim() }) });
        showToast("2FA ON", "ok");
        await refreshSessionAndTab();
      } catch (e) {
        showToast(e.message, "error");
      }
    },
  });
  const btnDisable2fa = el("button", {
    type: "button",
    class: "btn btn-danger",
    text: t("disable2fa"),
    onClick: async () => {
      try {
        await apiFetch("/api/admin/2fa/disable", { method: "POST", body: JSON.stringify({ totp_code: inp2fa.value.trim() }) });
        showToast("2FA OFF", "info");
        await refreshSessionAndTab();
      } catch (e) {
        showToast(e.message, "error");
      }
    },
  });

  const aiCard = aiHealth
    ? el(
        "div",
        { class: "card stack-sm" },
        el("h3", { class: "section-title", text: t("aiHealthTitle") }),
        el(
          "div",
          { class: "row-wrap" },
          el("span", {
            class: `badge ${aiHealth.ai_policy?.ai_enabled ? "badge-ok" : "badge-alert"}`,
            text: `AI: ${aiHealth.ai_policy?.ai_enabled ? "ON" : "OFF"} (${aiHealth.ai_policy?.default_ai_model || "gemini-3.5-flash-lite"})`,
          }),
          el("span", {
            class: "badge badge-ok",
            text: `Jobs Active: ${aiHealth.termux_jobs?.active_jobs ?? 0} / Total: ${aiHealth.termux_jobs?.total_jobs_buffered ?? 0}`,
          }),
          el("span", {
            class: "badge",
            text: `24h Bridge Starts: ${aiHealth.last_24h?.bridge_jobs_started ?? 0} | Blocked: ${aiHealth.last_24h?.policy_blocked ?? 0}`,
          })
        )
      )
    : el("div", { class: "hidden" });

  const setupInfo = ov.setup || {};
  const isHttpsOrigin = window.location.protocol === "https:" || window.location.hostname === "127.0.0.1" || window.location.hostname === "localhost";
  const canOtaCheck = hasAnyPerm(state.user, ["ota.manage"]);
  const setupRows = [
    [t("setupSuperAdmin"), Boolean(setupInfo.has_super_admin), setupInfo.has_super_admin ? "OK" : "MISSING"],
    [t("setupTotp"), Boolean(setupInfo.actor_totp_enabled), setupInfo.actor_totp_enabled ? "2FA ON" : "2FA OFF"],
    [t("setupHttps"), isHttpsOrigin, window.location.protocol.replace(":", "").toUpperCase()],
    [t("setupBackup"), Number(setupInfo.last_backup_at || 0) > 0, setupInfo.last_backup_at ? new Date(setupInfo.last_backup_at).toLocaleDateString() : "NONE"],
    [
      t("setupOta"),
      Boolean(setupInfo.ota_sha256_valid && !setupInfo.ota_paused && setupInfo.ota_verify_ok),
      `${setupInfo.ota_version || "—"} • ${setupInfo.ota_verify_ok ? "VERIFIED" : "UNVERIFIED"}`,
    ],
  ];
  const setupVerifyStatus = el("div", {
    class: "muted small-text",
    text: setupInfo.ota_verify_detail ? `OTA: ${setupInfo.ota_verify_detail}` : "",
  });
  const btnVerifyOtaSetup = el("button", {
    type: "button",
    class: "btn btn-primary",
    disabled: !canOtaCheck,
    text: t("verifyOtaUrlBtn"),
    onClick: async () => {
      try {
        const res = await apiFetch("/api/admin/ota/verify-url", {
          method: "POST",
          body: JSON.stringify({ channel: "Stable" }),
        });
        setupVerifyStatus.textContent = res.detail || (res.ok ? "OK" : "FAILED");
        showToast(res.ok ? "OTA URL Verified" : res.detail || "Verify failed", res.ok ? "ok" : "error");
        await renderActiveTab(false);
      } catch (e) {
        showToast(e.message, "error");
      }
    },
  });
  const btnRecheckSetup = el("button", {
    type: "button",
    class: "btn",
    text: t("recheckSetupBtn"),
    onClick: () => renderActiveTab(true),
  });
  const firstSetupCard = el(
    "div",
    { class: "card stack-sm", id: "firstTimeSetupCard" },
    el("h3", { class: "section-title", text: t("firstTimeSetupTitle") }),
    el("p", { class: "muted small-text", text: t("firstTimeSetupDesc") }),
    el(
      "div",
      { class: "row-wrap" },
      ...setupRows.map(([lbl, ok, val]) =>
        el("span", {
          class: `badge ${ok ? "badge-ok" : "badge-alert"}`,
          text: `${ok ? "✔" : "⚠"} ${lbl}: ${val}`,
        })
      )
    ),
    setupVerifyStatus,
    el("div", { class: "row-wrap" }, btnVerifyOtaSetup, btnRecheckSetup)
  );

  const diagOut = el("pre", { class: "pre-box mono hidden" });
  const btnRunAuthDiag = el("button", {
    type: "button",
    class: "btn btn-primary",
    text: t("runAuthDiagBtn"),
    onClick: async () => {
      diagOut.textContent = t("diagChecking");
      diagOut.classList.remove("hidden");
      try {
        const res = await apiFetch("/api/diagnostics/auth");
        diagOut.textContent = JSON.stringify(res, null, 2);
        showToast(res.diagnosis_code || "OK", res.token_valid ? "ok" : "info");
      } catch (e) {
        diagOut.textContent = e.message;
        showToast(e.message, "error");
      }
    },
  });
  const hm = hostMetrics || {};
  const mem = hm.memory || {};
  const dsk = hm.disk || {};
  const runtimeBadges = [];
  if (hm.runtimes) {
    for (const [rtName, rtInfo] of Object.entries(hm.runtimes)) {
      runtimeBadges.push(
        el("span", {
          class: `badge ${rtInfo.available ? "badge-ok" : ""}`,
          text: `${rtName}: ${rtInfo.available ? "READY" : "N/A"}`,
        })
      );
    }
  }
  const hostBadges = hostMetrics
    ? [
        el("span", { class: "badge badge-ok", text: `Host: ${hm.hostname || "localhost"} (${hm.platform || "OS"})` }),
        el("span", {
          class: "badge",
          text: `CPU: ${hm.cpu_count || 1} cores • Load ${Array.isArray(hm.load_avg) ? hm.load_avg.join("/") : "n/a"}`,
        }),
        el("span", {
          class: "badge",
          text: mem.total_mb ? `RAM: ${mem.used_mb ?? Math.round((mem.total_mb - (mem.available_mb || 0)) * 10) / 10}/${mem.total_mb} MB` : "RAM: N/A",
        }),
        el("span", {
          class: "badge",
          text: dsk.total_gb ? `Disk Free: ${dsk.free_gb}/${dsk.total_gb} GB` : "Disk: N/A",
        }),
        el("span", {
          class: `badge ${Array.isArray(hm.listening_ports) && hm.listening_ports.length > 0 ? "badge-ok" : ""}`,
          text: `Ports: ${Array.isArray(hm.listening_ports) && hm.listening_ports.length > 0 ? hm.listening_ports.join(", ") : "8787"}`,
        }),
        ...runtimeBadges,
      ]
    : [];
  const hostAndDiagCard = el(
    "div",
    { class: "card stack-sm", id: "hostAndDiagCard" },
    el("h3", { class: "section-title", text: t("hostMetricsTitle") }),
    el("div", { class: "row-wrap" }, ...hostBadges),
    el("div", { class: "row-wrap" }, btnRunAuthDiag),
    diagOut
  );

  const sd = srvDiag || {};
  const portBadges = Array.isArray(sd.ports)
    ? sd.ports.map((p) =>
        el("span", {
          class: `badge ${p.listening ? "badge-ok" : ""}`,
          text: `:${p.port} ${p.service} • ${p.listening ? "LISTENING" : "IDLE"}`,
        })
      )
    : [];
  const tableBadges = sd.table_counts
    ? Object.entries(sd.table_counts).map(([tbl, cnt]) =>
        el("span", { class: "badge", text: `${tbl}: ${cnt}` })
      )
    : [];
  const recentErrNodes = Array.isArray(sd.recent_errors) && sd.recent_errors.length
    ? sd.recent_errors.slice(0, 12).map((er) =>
        el(
          "div",
          { class: "item-card row-between" },
          el(
            "div",
            {},
            el("strong", { class: "mono small-text", text: `${er.action} • ${er.actor || "system"}` }),
            el("div", { class: "muted small-text", text: `${er.target || ""} ${er.details ? `— ${er.details}` : ""}` })
          ),
          el("span", {
            class: `badge ${er.severity === "ALERT" ? "badge-alert" : "badge-warn"}`,
            text: er.severity || "WARN",
          })
        )
      )
    : [el("div", { class: "muted small-text", text: t("noErrorsFound") })];

  const buildReportPayload = () => ({
    generated_at_iso: new Date().toISOString(),
    actor: state.user?.username || "admin",
    role: state.user?.role || "admin",
    overview_stats: s,
    setup_checks: setupInfo,
    server_diagnostics: sd,
    ai_health: aiHealth,
  });

  const btnExportRepJson = el("button", {
    type: "button",
    class: "btn btn-sm btn-primary",
    text: t("exportReportJsonBtn"),
    onClick: () => {
      const payload = buildReportPayload();
      triggerTextDownload("vuz_admin_security_report.json", JSON.stringify(payload, null, 2), "application/json");
      showToast("Exported Security Report JSON", "ok");
    },
  });
  const btnExportRepMd = el("button", {
    type: "button",
    class: "btn btn-sm btn-violet",
    text: t("exportReportMdBtn"),
    onClick: () => {
      const payload = buildReportPayload();
      const portsMd = (sd.ports || []).map((p) => `- :${p.port} (${p.service}): ${p.listening ? "LISTENING" : "IDLE"}`).join("\n");
      const errsMd = (sd.recent_errors || []).slice(0, 12).map((e) => `- [${e.severity}] ${e.action} (${e.actor}) -> ${e.target}: ${e.details}`).join("\n") || "- None";
      const md = [
        "# Vuz Tool Admin Security & Server Diagnostics Report",
        `- Generated: ${payload.generated_at_iso}`,
        `- Operator: ${payload.actor} (${payload.role})`,
        `- Users: ${s.users ?? 0} | Active Pro: ${s.active_licenses ?? 0} | Alerts: ${s.alerts ?? 0}`,
        `- DB Size: ${sd.db_size_kb ?? 0} KB | Uptime: ${sd.uptime_sec ?? 0}s`,
        "",
        "## Local Service Ports",
        portsMd || "- Unavailable",
        "",
        "## Recent WARN / ALERT Events",
        errsMd,
      ].join("\n");
      triggerTextDownload("vuz_admin_security_report.md", md, "text/markdown");
      showToast("Exported Security Report Markdown", "ok");
    },
  });

  const serverDiagCard = srvDiag
    ? el(
        "div",
        { class: "card stack-sm", id: "serverDiagCard" },
        el(
          "div",
          { class: "row-between" },
          el("h3", { class: "section-title", text: t("serverDiagTitle") }),
          el("span", { class: "badge badge-ok", text: `DB ${sd.db_size_kb ?? 0} KB • Up ${sd.uptime_sec ?? 0}s` })
        ),
        el("p", { class: "muted small-text", text: t("serverDiagDesc") }),
        el("div", { class: "muted small-text strong", text: t("portsMonitorTitle") }),
        el("div", { class: "row-wrap" }, ...portBadges),
        el("div", { class: "muted small-text strong", text: t("tableCountsTitle") }),
        el("div", { class: "row-wrap" }, ...tableBadges),
        el("div", { class: "muted small-text strong", text: t("errorStreamTitle") }),
        el("div", { class: "stack-sm" }, ...recentErrNodes),
        el("div", { class: "row-wrap" }, btnExportRepJson, btnExportRepMd)
      )
    : el("div", { class: "hidden" });

  syncEmergencyBanner(setupInfo);
  const emergLocked = Boolean(setupInfo.emergency_locked);
  const emergReasonIn = el("input", {
    type: "text",
    value: setupInfo.emergency_reason || "",
    placeholder: t("emergencyReasonPh"),
  });
  const emergencyCard =
    state.user.role === "super_admin"
      ? el(
          "div",
          { class: `card stack-sm ${emergLocked ? "banner-alert" : ""}`, id: "emergencyLockCard" },
          el(
            "div",
            { class: "row-between" },
            el("h3", { class: "section-title", text: t("emergencyLockTitle") }),
            el("span", { class: `badge ${emergLocked ? "badge-alert" : "badge-ok"}`, text: emergLocked ? "LOCKED" : "NORMAL" })
          ),
          el("p", { class: "muted small-text", text: t("emergencyLockDesc") }),
          el("div", { class: "row-wrap" }, emergReasonIn, el("button", {
            type: "button",
            class: `btn ${emergLocked ? "btn-primary" : "btn-danger"}`,
            text: emergLocked ? t("emergencyLockBtnOff") : t("emergencyLockBtnOn"),
            onClick: () =>
              showConfirmModal({
                title: emergLocked ? t("emergencyLockBtnOff") : t("emergencyLockBtnOn"),
                body: t("emergencyLockDesc"),
                danger: !emergLocked,
                onConfirm: async () => {
                  const r = await apiFetch("/api/admin/emergency-lock", {
                    method: "POST",
                    body: JSON.stringify({ locked: !emergLocked, reason: emergReasonIn.value.trim() || "Manual lock" }),
                  });
                  showToast(r.locked ? "Emergency Lock ON" : "Emergency Lock OFF", r.locked ? "error" : "ok");
                  await renderActiveTab(false);
                },
              }),
          }))
        )
      : el("div", { class: "hidden" });

  clearAndAppend(
    container,
    el(
      "div",
      { class: "stack-md" },
      el("div", { class: "kpi-grid" }, ...kpiCards),
      emergencyCard,
      firstSetupCard,
      serverDiagCard,
      hostAndDiagCard,
      aiCard,
      el("div", { class: "card" }, el("h3", { class: "section-title", text: t("telemetryChart") }), chartSvg),
      el(
        "div",
        { class: "card stack-sm" },
        el(
          "div",
          { class: "row-between" },
          el("h3", { class: "section-title", text: t("twoFaTitle") }),
          el("span", {
            class: `badge ${state.user.totp_enabled ? "badge-ok" : "badge-alert"}`,
            text: state.user.totp_enabled ? "2FA ON" : "2FA OFF",
          })
        ),
        el("p", { class: "muted small-text", text: t("twoFaDesc") }),
        el("div", { class: "row-wrap" }, btnSetup2fa, inp2fa, btnEnable2fa, btnDisable2fa),
        totpOut
      )
    )
  );
}

// ==================== CONFIG & FLAGS TAB ====================
async function renderConfig(container) {
  const res = await apiFetch(`/api/admin/config?env=${encodeURIComponent(state.configEnv)}`);
  const c = res.config || {};
  const canConfig = hasAnyPerm(state.user, ["config.manage"]);
  const canFlags = hasAnyPerm(state.user, ["flags.manage"]);

  const envSelect = el(
    "select",
    {
      class: "inline-input",
      onChange: (ev) => {
        state.configEnv = ev.target.value;
        renderActiveTab(true);
      },
    },
    el("option", { value: "production", text: "production", selected: state.configEnv === "production" }),
    el("option", { value: "staging", text: "staging", selected: state.configEnv === "staging" })
  );

  const btnPromote = el("button", {
    type: "button",
    class: "btn btn-primary",
    disabled: !canConfig,
    text: t("promoteBtn"),
    onClick: () =>
      showConfirmModal({
        title: t("confirmPromoteTitle"),
        body: "Staging config and flags will overwrite production immediately.",
        confirmText: t("promoteBtn"),
        onConfirm: async () => {
          const r = await apiFetch("/api/admin/config/promote", { method: "POST", body: "{}" });
          state.configEnv = "production";
          showToast(`Production v${r.config_version}`, "ok");
          await renderActiveTab(false);
        },
      }),
  });

  const chkDev = el("input", { type: "checkbox", checked: Boolean(c.global_developer_mode_allowed) });
  const chkAi = el("input", { type: "checkbox", checked: Boolean(c.ai_enabled) });
  const inModel = el("input", { type: "text", value: c.default_ai_model || "gemini-3.5-flash-lite" });
  const inQuota = el("input", { type: "number", value: String(c.free_ai_daily_quota ?? 20), min: "0", max: "5000" });
  const inKw = el("textarea", { rows: "2", text: (c.blocked_keywords || []).join(", ") });
  inKw.value = (c.blocked_keywords || []).join(", ");
  const inMaint = el("input", { type: "text", value: c.maintenance_message || "", placeholder: t("maintPlaceholder") });
  const inNote = el("input", { type: "text", placeholder: t("notePlaceholder") });

  const btnSaveCfg = el("button", {
    type: "button",
    class: "btn btn-violet",
    disabled: !canConfig,
    text: t("saveConfig"),
    onClick: async () => {
      try {
        const r = await apiFetch("/api/admin/config", {
          method: "POST",
          body: JSON.stringify({
            env: state.configEnv,
            developer_mode_allowed: chkDev.checked,
            ai_enabled: chkAi.checked,
            default_ai_model: inModel.value.trim(),
            free_ai_daily_quota: Number(inQuota.value || 20),
            blocked_keywords: inKw.value,
            maintenance_message: inMaint.value.trim(),
            note: inNote.value.trim() || "Web Admin update",
          }),
        });
        showToast(`Config v${r.config_version} (${r.env})`, "ok");
        await renderActiveTab(false);
      } catch (e) {
        showToast(e.message, "error");
      }
    },
  });

  // Flags form + table
  const flKey = el("input", { type: "text", placeholder: "flag_key (e.g. ai_assistant)" });
  const flTarget = el(
    "select",
    {},
    ["all", "free", "pro", "direct", "store"].map((opt) => el("option", { value: opt, text: opt }))
  );
  const flMinVc = el("input", { type: "number", value: "1", min: "1", placeholder: "min_version_code" });
  const flPct = el("input", { type: "number", value: "100", min: "0", max: "100", placeholder: "rollout_pct" });
  const flRegion = el("input", { type: "text", value: "ALL", placeholder: "region" });
  const flDesc = el("input", { type: "text", placeholder: "Description" });
  const flEnabled = el("input", { type: "checkbox", checked: true });
  const flKill = el("input", { type: "checkbox", checked: false });

  const btnSaveFlag = el("button", {
    type: "button",
    class: "btn btn-primary",
    disabled: !canFlags,
    text: t("saveFlag"),
    onClick: async () => {
      try {
        await apiFetch("/api/admin/flags", {
          method: "POST",
          body: JSON.stringify({
            env: state.configEnv,
            flag_key: flKey.value.trim().toLowerCase(),
            enabled: flEnabled.checked,
            kill_switch: flKill.checked,
            min_version_code: Number(flMinVc.value || 1),
            rollout_pct: Number(flPct.value ?? 100),
            target: flTarget.value,
            region: flRegion.value.trim() || "ALL",
            description: flDesc.value.trim(),
          }),
        });
        showToast("Flag saved", "ok");
        await renderActiveTab(false);
      } catch (e) {
        showToast(e.message, "error");
      }
    },
  });

  const flagsObj = c.feature_flags || {};
  const flagRows = Object.entries(flagsObj).map(([k, fl]) =>
    el(
      "tr",
      {},
      el("td", { "data-label": "Flag", class: "mono", text: k }),
      el(
        "td",
        { "data-label": "State" },
        el("span", {
          class: `badge ${fl.kill_switch ? "badge-alert" : fl.enabled ? "badge-ok" : ""}`,
          text: fl.kill_switch ? "KILLED" : fl.enabled ? "ON" : "OFF",
        })
      ),
      el("td", { "data-label": "Rollout", text: `${fl.rollout_pct}% (v${fl.min_version_code}+)` }),
      el(
        "td",
        { "data-label": "Action" },
        el(
          "div",
          { class: "row-wrap" },
          el("button", {
            type: "button",
            class: "btn btn-sm",
            text: "Edit",
            onClick: () => {
              flKey.value = k;
              flEnabled.checked = Boolean(fl.enabled);
              flKill.checked = Boolean(fl.kill_switch);
              flMinVc.value = String(fl.min_version_code || 1);
              flPct.value = String(fl.rollout_pct ?? 100);
              flTarget.value = fl.target || "all";
              flRegion.value = fl.region || "ALL";
              flDesc.value = fl.description || "";
            },
          }),
          el("button", {
            type: "button",
            class: "btn btn-sm btn-danger",
            disabled: !canFlags,
            text: fl.kill_switch ? "Unkill" : "Kill",
            onClick: () =>
              showConfirmModal({
                title: fl.kill_switch ? `Unkill ${k}?` : `Kill Switch ${k}?`,
                body: `Feature flag "${k}" in ${state.configEnv}.`,
                danger: !fl.kill_switch,
                onConfirm: async () => {
                  await apiFetch("/api/admin/flags", {
                    method: "POST",
                    body: JSON.stringify({
                      env: state.configEnv,
                      flag_key: k,
                      enabled: fl.enabled,
                      kill_switch: !fl.kill_switch,
                      min_version_code: fl.min_version_code,
                      rollout_pct: fl.rollout_pct,
                      target: fl.target,
                      region: fl.region,
                      description: fl.description || "",
                    }),
                  });
                  showToast("Flag updated", "ok");
                  await renderActiveTab(false);
                },
              }),
          })
        )
      )
    )
  );

  // Per-user dev overrides & rollback history
  const devUserIn = el("input", { type: "text", placeholder: t("username"), class: "inline-input" });
  const devAllowSel = el(
    "select",
    { class: "inline-input" },
    el("option", { value: "true", text: "Allowed" }),
    el("option", { value: "false", text: "Blocked" })
  );
  const btnDevOv = el("button", {
    type: "button",
    class: "btn btn-violet",
    disabled: !canConfig,
    text: t("apply"),
    onClick: async () => {
      try {
        await apiFetch("/api/admin/dev-mode/user", {
          method: "POST",
          body: JSON.stringify({ username: devUserIn.value.trim(), dev_allowed: devAllowSel.value === "true" }),
        });
        showToast("Dev override saved", "ok");
        await renderActiveTab(false);
      } catch (e) {
        showToast(e.message, "error");
      }
    },
  });

  const histRows = (res.history || []).map((h) =>
    el(
      "tr",
      {},
      el("td", { "data-label": "Ver", class: "mono", text: `v${h.config_version}` }),
      el("td", { "data-label": "By", text: h.created_by }),
      el("td", { "data-label": "Note", text: h.note || "" }),
      el(
        "td",
        { "data-label": "Action" },
        el("button", {
          type: "button",
          class: "btn btn-sm btn-violet",
          disabled: !canConfig,
          text: "Rollback",
          onClick: () =>
            showConfirmModal({
              title: t("confirmRollbackTitle"),
              body: `Restore ${state.configEnv} to v${h.config_version}?`,
              danger: true,
              onConfirm: async () => {
                const r = await apiFetch("/api/admin/config/rollback", {
                  method: "POST",
                  body: JSON.stringify({ env: state.configEnv, history_id: h.id }),
                });
                showToast(`Rollback -> v${r.config_version}`, "ok");
                await renderActiveTab(false);
              },
            }),
        })
      )
    )
  );

  clearAndAppend(
    container,
    el(
      "div",
      { class: "stack-md" },
      el(
        "div",
        { class: "card stack-sm" },
        el(
          "div",
          { class: "row-between" },
          el(
            "div",
            {},
            el("h3", { class: "section-title", text: t("remoteConfigTitle") }),
            el("div", { class: "muted small-text", text: `Env: ${c.env || state.configEnv} • v${c.config_version || 1}` })
          ),
          el("div", { class: "row-wrap" }, envSelect, btnPromote)
        ),
        el(
          "div",
          { class: "grid" },
          el("label", { class: "check-label" }, chkDev, el("span", { text: t("devAllowedGlobal") })),
          el("label", { class: "check-label" }, chkAi, el("span", { text: t("aiEnabled") })),
          el("div", {}, el("label", { class: "field-label", text: t("aiModelLabel") }), inModel),
          el("div", {}, el("label", { class: "field-label", text: t("aiQuotaLabel") }), inQuota)
        ),
        el("div", {}, el("label", { class: "field-label", text: t("blockedKwLabel") }), inKw),
        el("div", { class: "grid" }, inMaint, inNote),
        el("div", {}, btnSaveCfg)
      ),
      el(
        "div",
        { class: "grid" },
        el(
          "div",
          { class: "card stack-sm" },
          el("h3", { class: "section-title", text: t("flagsTitle") }),
          el("div", { class: "grid" }, flKey, flTarget, flMinVc, flPct, flRegion, flDesc),
          el(
            "div",
            { class: "row-wrap" },
            el("label", { class: "check-label" }, flEnabled, el("span", { text: "Enabled" })),
            el("label", { class: "check-label" }, flKill, el("span", { text: "Kill Switch" }))
          ),
          btnSaveFlag,
          flagRows.length
            ? el(
                "div",
                { class: "table-wrap" },
                el(
                  "table",
                  { class: "table-cards" },
                  el("thead", {}, el("tr", {}, el("th", { text: "Flag" }), el("th", { text: "State" }), el("th", { text: "Rollout" }), el("th", { text: "Action" }))),
                  el("tbody", {}, ...flagRows)
                )
              )
            : buildEmptyState(t("emptyFlags"))
        ),
        el(
          "div",
          { class: "card stack-sm" },
          el("h3", { class: "section-title", text: t("devOvTitle") }),
          el("div", { class: "row-wrap" }, devUserIn, devAllowSel, btnDevOv),
          el("h4", { class: "sub-title", text: t("configHistTitle") }),
          histRows.length
            ? el(
                "div",
                { class: "table-wrap" },
                el(
                  "table",
                  { class: "table-cards" },
                  el("thead", {}, el("tr", {}, el("th", { text: "Ver" }), el("th", { text: "By" }), el("th", { text: "Note" }), el("th", { text: "Action" }))),
                  el("tbody", {}, ...histRows)
                )
              )
            : buildEmptyState(t("emptyHistory"))
        )
      )
    )
  );
}

// ==================== USERS TAB ====================
async function renderUsers(container) {
  const q = state.usersQuery;
  const params = new URLSearchParams({
    page: String(q.page),
    page_size: "20",
    sort: q.sort,
  });
  if (q.q) params.set("q", q.q);
  if (q.role) params.set("role", q.role);
  if (q.status) params.set("status", q.status);

  const canManageUsers = hasAnyPerm(state.user, ["users.manage"]);
  const canManageLic = hasAnyPerm(state.user, ["licenses.manage"]);

  const res = canManageUsers ? await apiFetch(`/api/admin/users?${params.toString()}`) : { users: [], pagination: null };
  const blocks = [];

  if (state.user.role === "super_admin") {
    if (!state.rolePresets) {
      const rp = await apiFetch("/api/admin/role-presets").catch(() => null);
      state.rolePresets = (rp && rp.presets) || {
        admin: ALL_PERMS,
        operator: ["monitoring.view", "payments.confirm", "plugins.manage", "campaigns.manage", "users.manage"],
        viewer: ["monitoring.view", "audit.view"],
      };
    }
    const newAdUser = el("input", { type: "text", placeholder: "Admin username" });
    const newAdPass = el("input", { type: "password", placeholder: "Password (>= 8 chars)" });
    const permInputs = ALL_PERMS.map((p) => {
      const cb = el("input", { type: "checkbox", value: p });
      return { p, cb, label: el("label", { class: "check-label" }, cb, el("span", { class: "small-text", text: p })) };
    });
    const presetSel = el(
      "select",
      {
        onChange: (ev) => {
          const k = ev.target.value;
          if (k !== "custom" && state.rolePresets && state.rolePresets[k]) {
            const set = new Set(state.rolePresets[k]);
            permInputs.forEach((x) => {
              x.cb.checked = set.has(x.p);
            });
          }
        },
      },
      el("option", { value: "custom", text: "Custom" }),
      el("option", { value: "operator", text: "Operator (Support & Moderation)" }),
      el("option", { value: "viewer", text: "Viewer (Read-Only Telemetry & Audit)" }),
      el("option", { value: "admin", text: "Full Delegated Admin" })
    );
    const btnCreateAd = el("button", {
      type: "button",
      class: "btn btn-violet",
      text: t("createAdminBtn"),
      onClick: async () => {
        const perms = permInputs.filter((x) => x.cb.checked).map((x) => x.p);
        try {
          await apiFetch("/api/admin/admins", {
            method: "POST",
            body: JSON.stringify({
              username: newAdUser.value.trim(),
              password: newAdPass.value,
              preset: presetSel.value,
              permissions: perms,
            }),
          });
          showToast("Created Delegated Admin", "ok");
          await renderActiveTab(false);
        } catch (e) {
          showToast(e.message, "error");
        }
      },
    });
    blocks.push(
      el(
        "div",
        { class: "card stack-sm" },
        el("h3", { class: "section-title", text: t("createAdminTitle") }),
        el("div", { class: "grid" }, newAdUser, newAdPass, el("div", {}, el("label", { class: "field-label", text: t("rolePresetLabel") }), presetSel)),
        el("div", { class: "row-wrap" }, ...permInputs.map((x) => x.label)),
        el("div", {}, btnCreateAd)
      )
    );
  }

  const searchIn = el("input", { type: "search", value: q.q, placeholder: t("searchUsersPlaceholder") });
  const roleSel = el(
    "select",
    {
      onChange: (ev) => {
        q.role = ev.target.value;
        q.page = 1;
        renderActiveTab(true);
      },
    },
    el("option", { value: "", text: t("allRoles"), selected: q.role === "" }),
    el("option", { value: "user", text: "user", selected: q.role === "user" }),
    el("option", { value: "admin", text: "admin", selected: q.role === "admin" }),
    el("option", { value: "super_admin", text: "super_admin", selected: q.role === "super_admin" })
  );
  const statusSel = el(
    "select",
    {
      onChange: (ev) => {
        q.status = ev.target.value;
        q.page = 1;
        renderActiveTab(true);
      },
    },
    el("option", { value: "", text: t("allStatus"), selected: q.status === "" }),
    el("option", { value: "active", text: "ACTIVE", selected: q.status === "active" }),
    el("option", { value: "locked", text: "LOCKED", selected: q.status === "locked" })
  );
  const btnSearch = el("button", {
    type: "button",
    class: "btn btn-primary",
    text: "Tìm",
    onClick: () => {
      q.q = searchIn.value.trim();
      q.page = 1;
      renderActiveTab(true);
    },
  });
  searchIn.addEventListener("keydown", (ev) => {
    if (ev.key === "Enter") btnSearch.click();
  });

  const userRows = (res.users || []).map((u) => {
    const plan = u.plan_code || "FREE";
    const isPaid = plan !== "FREE";
    const expStr = u.license_expires_at ? new Date(Number(u.license_expires_at)).toLocaleDateString("vi-VN") : plan === "LIFETIME" ? "Lifetime" : "-";
    const actionNodes =
      u.role !== "super_admin"
        ? el(
            "div",
            { class: "row-wrap" },
            canManageLic
              ? [
                  el("button", {
                    type: "button",
                    class: "btn btn-sm btn-primary",
                    text: "+Pro 30d",
                    onClick: async () => {
                      await apiFetch(`/api/admin/users/${u.id}/grant-plan`, {
                        method: "POST",
                        body: JSON.stringify({ plan_code: "MONTHLY" }),
                      });
                      showToast(`${u.username} -> MONTHLY`, "ok");
                      await renderActiveTab(false);
                    },
                  }),
                  el("button", {
                    type: "button",
                    class: "btn btn-sm btn-violet",
                    text: "+Pro 1y",
                    onClick: async () => {
                      await apiFetch(`/api/admin/users/${u.id}/grant-plan`, {
                        method: "POST",
                        body: JSON.stringify({ plan_code: "YEARLY" }),
                      });
                      showToast(`${u.username} -> YEARLY`, "ok");
                      await renderActiveTab(false);
                    },
                  }),
                  isPaid
                    ? el("button", {
                        type: "button",
                        class: "btn btn-sm btn-danger",
                        text: "Free",
                        onClick: () =>
                          showConfirmModal({
                            title: t("confirmDowngradeTitle"),
                            body: `${u.username}: ${plan} -> FREE`,
                            danger: true,
                            onConfirm: async () => {
                              await apiFetch(`/api/admin/users/${u.id}/grant-plan`, {
                                method: "POST",
                                body: JSON.stringify({ plan_code: "FREE" }),
                              });
                              showToast(`${u.username} -> FREE`, "ok");
                              await renderActiveTab(false);
                            },
                          }),
                      })
                    : null,
                  el("button", {
                    type: "button",
                    class: "btn btn-sm",
                    text: "Reset 2-Dev",
                    onClick: () =>
                      showConfirmModal({
                        title: t("confirmResetDevTitle"),
                        body: `${u.username} (${u.transfer_count || 0}/2 devices)`,
                        onConfirm: async () => {
                          await apiFetch(`/api/admin/users/${u.id}/reset-devices`, { method: "POST", body: "{}" });
                          showToast("Reset 2-Dev OK", "ok");
                          await renderActiveTab(false);
                        },
                      }),
                  }),
                ]
              : null,
            canManageUsers
              ? el("button", {
                  type: "button",
                  class: `btn btn-sm ${u.is_locked ? "" : "btn-danger"}`,
                  text: u.is_locked ? "Unlock" : "Lock",
                  onClick: () =>
                    showConfirmModal({
                      title: t("confirmLockTitle"),
                      body: `${u.username}: ${u.is_locked ? "Unlock" : "Lock"}`,
                      consequences: t("confirmLockBody"),
                      danger: !u.is_locked,
                      onConfirm: async () => {
                        await apiFetch(`/api/admin/users/${u.id}/lock`, {
                          method: "POST",
                          body: JSON.stringify({ locked: !u.is_locked }),
                        });
                        showToast("Updated lock state", "ok");
                        await renderActiveTab(false);
                      },
                    }),
                })
              : null
          )
        : el("span", { class: "muted", text: "Root" });

    return el(
      "tr",
      {},
      el(
        "td",
        { "data-label": "User" },
        el("strong", { text: u.username }),
        u.permissions && u.permissions.length ? el("div", { class: "mono muted small-text", text: u.permissions.join(", ") }) : null
      ),
      el("td", { "data-label": "Role", text: u.role }),
      el(
        "td",
        { "data-label": "Plan" },
        el("span", { class: `badge ${isPaid ? "badge-ok" : ""}`, text: plan }),
        el("div", { class: "muted small-text", text: `${expStr} • ${u.transfer_count || 0}/2 dev` })
      ),
      el(
        "td",
        { "data-label": "Status" },
        el("span", { class: `badge ${u.is_locked ? "badge-alert" : "badge-ok"}`, text: u.is_locked ? "LOCKED" : "ACTIVE" })
      ),
      el("td", { "data-label": "Action" }, actionNodes)
    );
  });

  blocks.push(
    el(
      "div",
      { class: "card stack-sm" },
      el("h3", { class: "section-title", text: t("usersTitle") }),
      el("div", { class: "filter-bar" }, searchIn, roleSel, statusSel, btnSearch),
      userRows.length
        ? el(
            "div",
            { class: "table-wrap" },
            el(
              "table",
              { class: "table-cards" },
              el("thead", {}, el("tr", {}, el("th", { text: "User" }), el("th", { text: "Role" }), el("th", { text: "Plan" }), el("th", { text: "Status" }), el("th", { text: "Action" }))),
              el("tbody", {}, ...userRows)
            )
          )
        : buildEmptyState(t("emptyUsers")),
      buildPagination(
        res.pagination,
        (nextPage) => {
          q.page = nextPage;
          renderActiveTab(true);
        },
        { prev: t("prevPage"), next: t("nextPage") }
      )
    )
  );

  clearAndAppend(container, el("div", { class: "stack-md" }, ...blocks));
}

// ==================== PAYMENTS & PRICING TAB ====================
async function renderPayments(container) {
  const q = state.paymentsQuery;
  const canPay = hasAnyPerm(state.user, ["payments.confirm"]);
  const canCodes = hasAnyPerm(state.user, ["codes.manage"]);
  const canLic = hasAnyPerm(state.user, ["licenses.manage"]);

  const params = new URLSearchParams({ page: String(q.page), page_size: "20" });
  if (q.method !== "ALL") params.set("method", q.method);
  if (q.status !== "ALL") params.set("status", q.status);
  if (q.q) params.set("q", q.q);

  const paysRes = canPay ? await apiFetch(`/api/admin/payments?${params.toString()}`) : { payments: [], pagination: null };
  const blocks = [];

  // Code generator + Plan editor row
  const codePlan = el("select", {}, el("option", { value: "MONTHLY", text: "MONTHLY" }), el("option", { value: "YEARLY", text: "YEARLY" }));
  const codeDays = el("input", { type: "number", value: "30", min: "1" });
  const genOut = el("pre", { class: "pre-box mono hidden" });
  const btnGenCode = el("button", {
    type: "button",
    class: "btn btn-primary",
    disabled: !canCodes,
    text: t("genCodeBtn"),
    onClick: async () => {
      try {
        const r = await apiFetch("/api/admin/codes/generate", {
          method: "POST",
          body: JSON.stringify({ plan_code: codePlan.value, duration_days: Number(codeDays.value || 30) }),
        });
        genOut.textContent = (r.codes || []).join("\n");
        genOut.classList.remove("hidden");
        showToast("Generated code", "ok");
      } catch (e) {
        showToast(e.message, "error");
      }
    },
  });

  const planSel = el(
    "select",
    {},
    el("option", { value: "MONTHLY", text: "MONTHLY" }),
    el("option", { value: "YEARLY", text: "YEARLY" }),
    el("option", { value: "FREE", text: "FREE" })
  );
  const planPrice = el("input", { type: "number", value: "79000", min: "0" });
  const planDays = el("input", { type: "number", value: "30", min: "0" });
  const planPromo = el("input", { type: "text", value: "2 devices • 7d Offline Grace" });
  const btnSavePlan = el("button", {
    type: "button",
    class: "btn btn-violet",
    disabled: !canLic,
    text: t("savePlanBtn"),
    onClick: async () => {
      try {
        await apiFetch("/api/admin/plans", {
          method: "POST",
          body: JSON.stringify({
            code: planSel.value,
            price_vnd: Number(planPrice.value || 0),
            duration_days: Number(planDays.value || 30),
            promo_text: planPromo.value,
            max_device_transfers: 2,
            offline_grace_hours: 168,
          }),
        });
        showToast("Plan pricing updated", "ok");
      } catch (e) {
        showToast(e.message, "error");
      }
    },
  });

  blocks.push(
    el(
      "div",
      { class: "grid" },
      el("div", { class: "card stack-sm" }, el("h3", { class: "section-title", text: t("genCodeTitle") }), codePlan, codeDays, btnGenCode, genOut),
      el("div", { class: "card stack-sm" }, el("h3", { class: "section-title", text: t("pricingTitle") }), planSel, planPrice, planDays, planPromo, btnSavePlan)
    )
  );

  // Payment queue
  const searchPay = el("input", { type: "search", value: q.q, placeholder: t("searchPayPlaceholder") });
  const methodSel = el(
    "select",
    {
      onChange: (ev) => {
        q.method = ev.target.value;
        q.page = 1;
        renderActiveTab(true);
      },
    },
    el("option", { value: "ALL", text: t("allMethods"), selected: q.method === "ALL" }),
    el("option", { value: "BANK_TRANSFER", text: "VietQR Bank", selected: q.method === "BANK_TRANSFER" }),
    el("option", { value: "MOMO", text: "Momo", selected: q.method === "MOMO" }),
    el("option", { value: "LINK_CAMPAIGN", text: "Link Campaign", selected: q.method === "LINK_CAMPAIGN" })
  );
  const statusSel = el(
    "select",
    {
      onChange: (ev) => {
        q.status = ev.target.value;
        q.page = 1;
        renderActiveTab(true);
      },
    },
    el("option", { value: "ALL", text: t("allStatus"), selected: q.status === "ALL" }),
    el("option", { value: "PENDING", text: "PENDING", selected: q.status === "PENDING" }),
    el("option", { value: "APPROVED", text: "APPROVED", selected: q.status === "APPROVED" }),
    el("option", { value: "REJECTED", text: "REJECTED", selected: q.status === "REJECTED" })
  );
  const btnSearchPay = el("button", {
    type: "button",
    class: "btn btn-primary",
    text: "Tìm",
    onClick: () => {
      q.q = searchPay.value.trim();
      q.page = 1;
      renderActiveTab(true);
    },
  });

  const payRows = (paysRes.payments || []).map((p) =>
    el(
      "tr",
      {},
      el("td", { "data-label": "Ref", class: "mono", text: p.transfer_ref }),
      el(
        "td",
        { "data-label": "Method" },
        el("div", { text: p.method }),
        el("div", { class: "muted small-text", text: `${Number(p.amount_vnd || 0).toLocaleString("vi-VN")}đ` })
      ),
      el("td", { "data-label": "User", text: p.username }),
      el("td", { "data-label": "Plan", text: p.plan_code }),
      el(
        "td",
        { "data-label": "Status" },
        el("span", {
          class: `badge ${p.status === "APPROVED" ? "badge-ok" : p.status === "REJECTED" ? "badge-alert" : "badge-warn"}`,
          text: p.status,
        })
      ),
      el(
        "td",
        { "data-label": "Action" },
        p.status === "PENDING"
          ? el(
              "div",
              { class: "row-wrap" },
              el("button", {
                type: "button",
                class: "btn btn-sm btn-primary",
                text: "Duyệt",
                onClick: () =>
                  showConfirmModal({
                    title: t("confirmPayApproveTitle"),
                    body: `${p.transfer_ref} • ${p.username} -> ${p.plan_code}`,
                    onConfirm: async () => {
                      await apiFetch(`/api/admin/payments/${p.id}/resolve`, {
                        method: "POST",
                        body: JSON.stringify({ approve: true }),
                      });
                      showToast("Payment approved!", "ok");
                      await renderActiveTab(false);
                    },
                  }),
              }),
              el("button", {
                type: "button",
                class: "btn btn-sm btn-danger",
                text: "Hủy",
                onClick: () =>
                  showConfirmModal({
                    title: t("confirmPayRejectTitle"),
                    body: `${p.transfer_ref} • ${p.username}`,
                    danger: true,
                    onConfirm: async () => {
                      await apiFetch(`/api/admin/payments/${p.id}/resolve`, {
                        method: "POST",
                        body: JSON.stringify({ approve: false }),
                      });
                      showToast("Payment rejected", "info");
                      await renderActiveTab(false);
                    },
                  }),
              })
            )
          : el("span", { class: "muted", text: "-" })
      )
    )
  );

  blocks.push(
    el(
      "div",
      { class: "card stack-sm" },
      el("h3", { class: "section-title", text: t("payQueueTitle") }),
      el("div", { class: "filter-bar" }, searchPay, methodSel, statusSel, btnSearchPay),
      payRows.length
        ? el(
            "div",
            { class: "table-wrap" },
            el(
              "table",
              { class: "table-cards" },
              el("thead", {}, el("tr", {}, el("th", { text: "Ref" }), el("th", { text: "Method" }), el("th", { text: "User" }), el("th", { text: "Plan" }), el("th", { text: "Status" }), el("th", { text: "Action" }))),
              el("tbody", {}, ...payRows)
            )
          )
        : buildEmptyState(t("emptyPayments")),
      buildPagination(
        paysRes.pagination,
        (nextPage) => {
          q.page = nextPage;
          renderActiveTab(true);
        },
        { prev: t("prevPage"), next: t("nextPage") }
      )
    )
  );

  clearAndAppend(container, el("div", { class: "stack-md" }, ...blocks));
}

// ==================== PLUGINS, COMMUNITY QUEUE, REPORTS & OTA TAB ====================
async function renderPlugins(container) {
  const canPlugins = hasAnyPerm(state.user, ["plugins.manage"]);
  const canOta = hasAnyPerm(state.user, ["ota.manage"]);
  const pq = state.pluginsQuery;

  const qParams = new URLSearchParams({ status: pq.status });
  if (pq.q) qParams.set("q", pq.q);

  const queueRes = canPlugins ? await apiFetch(`/api/admin/plugins/queue?${qParams.toString()}`) : { plugins: [], reports: [] };

  // Publish official plugin form
  const plId = el("input", { type: "text", placeholder: "Plugin ID (e.g. dev_inspector)" });
  const plName = el("input", { type: "text", placeholder: "Plugin Name" });
  const plType = el(
    "select",
    {},
    el("option", { value: "DECLARATIVE", text: "DECLARATIVE" }),
    el("option", { value: "VUZPKG", text: "VUZPKG" }),
    el("option", { value: "WEBAPP", text: "WEBAPP (HTTPS)" }),
    el("option", { value: "THEME", text: "THEME" })
  );
  const plUrl = el("input", { type: "url", placeholder: "https://..." });
  const btnPubPl = el("button", {
    type: "button",
    class: "btn btn-violet",
    disabled: !canPlugins,
    text: t("publishPluginBtn"),
    onClick: async () => {
      try {
        await apiFetch("/api/admin/plugins/publish", {
          method: "POST",
          body: JSON.stringify({ id: plId.value.trim(), name: plName.value.trim(), plugin_type: plType.value, download_url: plUrl.value.trim() }),
        });
        showToast("Plugin published", "ok");
        await renderActiveTab(false);
      } catch (e) {
        showToast(e.message, "error");
      }
    },
  });

  // OTA panel
  const otaCh = el("select", {}, el("option", { value: "Stable", text: "Stable" }), el("option", { value: "Beta", text: "Beta" }), el("option", { value: "Dev", text: "Dev" }));
  const otaVer = el("input", { type: "text", value: "1.1.1", placeholder: "Version" });
  const otaVc = el("input", { type: "number", value: "7", min: "1", placeholder: "version_code" });
  const otaMinVc = el("input", { type: "number", value: "7", min: "1", placeholder: "min_version_code" });
  const otaPct = el("input", { type: "number", value: "100", min: "0", max: "100", placeholder: "rollout_pct" });
  const otaMand = el("input", { type: "checkbox" });
  const otaNotes = el("input", { type: "text", value: "VZ TOOL ULTRA v1.1.1", placeholder: "Release Notes" });
  const btnPubOta = el("button", {
    type: "button",
    class: "btn btn-primary",
    disabled: !canOta,
    text: t("publishOtaBtn"),
    onClick: async () => {
      try {
        await apiFetch("/api/admin/ota/publish", {
          method: "POST",
          body: JSON.stringify({
            channel: otaCh.value,
            version: otaVer.value.trim(),
            version_code: Number(otaVc.value || 1),
            min_version_code: Number(otaMinVc.value || 1),
            rollout_pct: Number(otaPct.value ?? 100),
            is_mandatory: otaMand.checked,
            release_notes: otaNotes.value,
          }),
        });
        showToast("OTA published", "ok");
      } catch (e) {
        showToast(e.message, "error");
      }
    },
  });
  const btnRevokeOta = el("button", {
    type: "button",
    class: "btn btn-danger",
    disabled: !canOta,
    text: t("revokeOtaBtn"),
    onClick: () =>
      showConfirmModal({
        title: t("confirmOtaRevokeTitle"),
        body: `Channel: ${otaCh.value}`,
        danger: true,
        onConfirm: async () => {
          await apiFetch("/api/admin/ota/revoke", { method: "POST", body: JSON.stringify({ channel: otaCh.value, paused: true }) });
          showToast("OTA paused", "info");
        },
      }),
  });
  const btnResumeOta = el("button", {
    type: "button",
    class: "btn",
    disabled: !canOta,
    text: t("resumeOtaBtn"),
    onClick: async () => {
      try {
        await apiFetch("/api/admin/ota/revoke", { method: "POST", body: JSON.stringify({ channel: otaCh.value, paused: false }) });
        showToast("OTA resumed", "ok");
      } catch (e) {
        showToast(e.message, "error");
      }
    },
  });
  const otaManifestInput = el("textarea", {
    rows: "3",
    placeholder: '{"versionName":"1.1.1","versionCode":7,"apkUrl":"https://...","sha256":"..."}',
  });
  const btnImportManifest = el("button", {
    type: "button",
    class: "btn btn-violet",
    disabled: !canOta,
    text: t("importManifestBtn"),
    onClick: async () => {
      try {
        const parsed = JSON.parse(otaManifestInput.value.trim() || "{}");
        if (!parsed.channel) parsed.channel = otaCh.value;
        await apiFetch("/api/admin/ota/import-manifest", {
          method: "POST",
          body: JSON.stringify(parsed),
        });
        showToast("Manifest imported", "ok");
      } catch (e) {
        showToast(e.message, "error");
      }
    },
  });
  const btnVerifyOtaUrl = el("button", {
    type: "button",
    class: "btn",
    disabled: !canOta,
    text: t("verifyOtaUrlBtn"),
    onClick: async () => {
      try {
        const res = await apiFetch("/api/admin/ota/verify-url", {
          method: "POST",
          body: JSON.stringify({ channel: otaCh.value }),
        });
        showToast(res.detail || (res.ok ? "OTA verified" : "OTA check failed"), res.ok ? "ok" : "error");
      } catch (e) {
        showToast(e.message, "error");
      }
    },
  });

  // Plugin review queue filter + items
  const plSearch = el("input", { type: "search", value: pq.q, placeholder: "Search plugin id, name, author..." });
  const plStatusSel = el(
    "select",
    {
      onChange: (ev) => {
        pq.status = ev.target.value;
        renderActiveTab(true);
      },
    },
    ["ALL", "PENDING", "APPROVED", "REJECTED", "REVOKED"].map((st) => el("option", { value: st, text: st, selected: pq.status === st }))
  );
  const btnPlFind = el("button", {
    type: "button",
    class: "btn btn-primary",
    text: "Lọc",
    onClick: () => {
      pq.q = plSearch.value.trim();
      renderActiveTab(true);
    },
  });

  const pluginCards = (queueRes.plugins || []).map((pl) =>
    el(
      "div",
      { class: "item-card stack-sm" },
      el(
        "div",
        { class: "row-between" },
        el(
          "div",
          {},
          el("strong", { text: `${pl.name} (${pl.id})` }),
          el("div", { class: "muted small-text", text: `v${pl.version} • by ${pl.author} • ${pl.license_type || "MIT"}` })
        ),
        el(
          "div",
          { class: "row-wrap" },
          el("span", { class: "badge", text: pl.trust_level || (pl.is_trusted ? "OFFICIAL" : "UNVERIFIED") }),
          el("span", {
            class: `badge ${pl.status === "APPROVED" ? "badge-ok" : pl.status === "PENDING" ? "badge-warn" : "badge-alert"}`,
            text: pl.status || (pl.is_revoked ? "REVOKED" : pl.is_trusted ? "APPROVED" : "PENDING"),
          })
        )
      ),
      el("div", { class: "mono muted small-text", text: `sha256: ${(pl.sha256 || "").slice(0, 24)}...` }),
      pl.rejection_reason ? el("div", { class: "small-text muted", text: `Note: ${pl.rejection_reason}` }) : null,
      el(
        "div",
        { class: "row-wrap" },
        pl.status !== "APPROVED" && !pl.is_revoked
          ? el("button", {
              type: "button",
              class: "btn btn-sm btn-primary",
              text: "Approve",
              onClick: async () => {
                await apiFetch(`/api/admin/plugins/${encodeURIComponent(pl.id)}/review`, {
                  method: "POST",
                  body: JSON.stringify({ approve: true }),
                });
                showToast(`Approved ${pl.id}`, "ok");
                await renderActiveTab(false);
              },
            })
          : null,
        pl.status === "PENDING"
          ? el("button", {
              type: "button",
              class: "btn btn-sm btn-danger",
              text: "Reject",
              onClick: () =>
                showConfirmModal({
                  title: `Reject ${pl.id}?`,
                  body: "Provide a clear rejection reason for the author.",
                  danger: true,
                  inputLabel: "Reason",
                  inputPlaceholder: "e.g. Missing license or dangerous shell call",
                  inputRequired: true,
                  onConfirm: async (reason) => {
                    await apiFetch(`/api/admin/plugins/${encodeURIComponent(pl.id)}/review`, {
                      method: "POST",
                      body: JSON.stringify({ approve: false, reason }),
                    });
                    showToast(`Rejected ${pl.id}`, "info");
                    await renderActiveTab(false);
                  },
                }),
            })
          : null,
        el("button", {
          type: "button",
          class: `btn btn-sm ${pl.is_revoked ? "" : "btn-danger"}`,
          text: pl.is_revoked ? "Restore" : "Kill Switch",
          onClick: () =>
            showConfirmModal({
              title: t("confirmRevokePluginTitle"),
              body: `${pl.id} -> ${pl.is_revoked ? "Restore" : "Revoke"}`,
              danger: !pl.is_revoked,
              onConfirm: async () => {
                await apiFetch(`/api/admin/plugins/${encodeURIComponent(pl.id)}/revoke`, {
                  method: "POST",
                  body: JSON.stringify({ revoked: !pl.is_revoked }),
                });
                showToast("Updated plugin kill switch", "ok");
                await renderActiveTab(false);
              },
            }),
        })
      )
    )
  );

  // Abuse reports queue
  const reportRows = (queueRes.reports || []).map((rep) =>
    el(
      "tr",
      {},
      el("td", { "data-label": "Plugin", class: "mono", text: rep.plugin_id }),
      el("td", { "data-label": "Reporter", text: rep.reporter_username }),
      el("td", { "data-label": "Reason", text: `${rep.reason}${rep.details ? ` — ${rep.details}` : ""}` }),
      el(
        "td",
        { "data-label": "Status" },
        el("span", { class: `badge ${rep.status === "OPEN" ? "badge-alert" : "badge-ok"}`, text: rep.status })
      ),
      el(
        "td",
        { "data-label": "Action" },
        rep.status === "OPEN"
          ? el(
              "div",
              { class: "row-wrap" },
              el("button", {
                type: "button",
                class: "btn btn-sm btn-danger",
                text: "Takedown",
                onClick: () =>
                  showConfirmModal({
                    title: t("confirmTakedownTitle"),
                    body: `Revoke plugin ${rep.plugin_id} immediately.`,
                    danger: true,
                    onConfirm: async () => {
                      await apiFetch(`/api/admin/reports/${rep.id}/resolve`, {
                        method: "POST",
                        body: JSON.stringify({ action: "takedown" }),
                      });
                      showToast("Plugin taken down", "ok");
                      await renderActiveTab(false);
                    },
                  }),
              }),
              el("button", {
                type: "button",
                class: "btn btn-sm btn-danger",
                text: "Takedown & Ban",
                onClick: () =>
                  showConfirmModal({
                    title: t("confirmBanTitle"),
                    body: `Revoke ${rep.plugin_id} and ban author from publishing.`,
                    danger: true,
                    onConfirm: async () => {
                      await apiFetch(`/api/admin/reports/${rep.id}/resolve`, {
                        method: "POST",
                        body: JSON.stringify({ action: "takedown_ban_author" }),
                      });
                      showToast("Plugin taken down & author banned", "ok");
                      await renderActiveTab(false);
                    },
                  }),
              }),
              el("button", {
                type: "button",
                class: "btn btn-sm",
                text: "Dismiss",
                onClick: async () => {
                  await apiFetch(`/api/admin/reports/${rep.id}/resolve`, {
                    method: "POST",
                    body: JSON.stringify({ action: "dismiss" }),
                  });
                  showToast("Report dismissed", "info");
                  await renderActiveTab(false);
                },
              })
            )
          : el("span", { class: "muted", text: rep.resolved_by || "-" })
      )
    )
  );

  clearAndAppend(
    container,
    el(
      "div",
      { class: "stack-md" },
      el(
        "div",
        { class: "grid" },
        el("div", { class: "card stack-sm" }, el("h3", { class: "section-title", text: t("pluginPublishTitle") }), plId, plName, plType, plUrl, btnPubPl),
        el(
          "div",
          { class: "card stack-sm" },
          el("h3", { class: "section-title", text: t("otaTitle") }),
          otaCh,
          el("div", { class: "grid" }, otaVer, otaVc, otaMinVc, otaPct),
          el("label", { class: "check-label" }, otaMand, el("span", { text: "is_mandatory" })),
          otaNotes,
          el("div", { class: "row-wrap" }, btnPubOta, btnVerifyOtaUrl, btnRevokeOta, btnResumeOta),
          otaManifestInput,
          btnImportManifest
        )
      ),
      el(
        "div",
        { class: "card stack-sm" },
        el("h3", { class: "section-title", text: t("communityQueueTitle") }),
        el("div", { class: "filter-bar" }, plSearch, plStatusSel, btnPlFind),
        pluginCards.length ? el("div", { class: "grid" }, ...pluginCards) : buildEmptyState(t("emptyPlugins"))
      ),
      el(
        "div",
        { class: "card stack-sm" },
        el("h3", { class: "section-title", text: t("reportsTitle") }),
        reportRows.length
          ? el(
              "div",
              { class: "table-wrap" },
              el(
                "table",
                { class: "table-cards" },
                el("thead", {}, el("tr", {}, el("th", { text: "Plugin" }), el("th", { text: "Reporter" }), el("th", { text: "Reason" }), el("th", { text: "Status" }), el("th", { text: "Action" }))),
                el("tbody", {}, ...reportRows)
              )
            )
          : buildEmptyState(t("emptyReports"))
      )
    )
  );
}

// ==================== AUDIT LOG & BACKUP TAB ====================
async function renderAudit(container) {
  const q = state.auditQuery;
  const params = new URLSearchParams({ page: String(q.page), page_size: "30" });
  if (q.severity) params.set("severity", q.severity);
  if (q.q) params.set("q", q.q);

  const aud = await apiFetch(`/api/admin/audit?${params.toString()}`);
  const backupOut = el("pre", { class: "pre-box mono hidden" });
  const verifyBadge = el("span", {
    class: `badge ${
      state.auditVerify ? (state.auditVerify.valid ? "badge-ok" : "badge-alert") : ""
    }`,
    text: state.auditVerify
      ? state.auditVerify.valid
        ? `CHAIN VALID (${state.auditVerify.checked} entries)`
        : `TAMPERED #${state.auditVerify.broken_at_id}`
      : "NOT VERIFIED",
  });

  const btnVerify = el("button", {
    type: "button",
    class: "btn btn-primary",
    text: t("verifyChain"),
    onClick: async () => {
      try {
        const res = await apiFetch("/api/admin/audit/verify");
        state.auditVerify = res;
        showToast(res.valid ? `Hash chain verified (${res.checked})` : `Tamper at id=${res.broken_at_id}`, res.valid ? "ok" : "error");
        await renderActiveTab(false);
      } catch (e) {
        showToast(e.message, "error");
      }
    },
  });

  const btnCsv = el("button", {
    type: "button",
    class: "btn btn-violet",
    text: t("exportCsv"),
    onClick: async () => {
      try {
        const res = await fetch("/api/admin/audit/export", { credentials: "same-origin" });
        if (!res.ok) throw new Error("Export failed");
        const blob = await res.blob();
        const url = URL.createObjectURL(blob);
        const a = el("a", { href: url, download: "vuz_audit_logs.csv" });
        a.click();
        URL.revokeObjectURL(url);
        showToast("Downloaded CSV", "ok");
      } catch (e) {
        showToast(e.message, "error");
      }
    },
  });

  const btnBackup =
    state.user.role === "super_admin"
      ? el("button", {
          type: "button",
          class: "btn",
          text: t("downloadBackup"),
          onClick: async () => {
            try {
              const r = await apiFetch("/api/admin/backup");
              backupOut.textContent = JSON.stringify(r.backup, null, 2);
              backupOut.classList.remove("hidden");
            } catch (e) {
              showToast(e.message, "error");
            }
          },
        })
      : null;

  const restoreJsonIn = el("textarea", { rows: "3", class: "mono", placeholder: "{\"plans\":[],\"campaigns\":[],\"remote_config_state\":[],\"feature_flags\":[]}" });
  const restoreFileIn = el("input", {
    type: "file",
    accept: ".json,application/json",
    onChange: async (ev) => {
      const f = ev.target.files && ev.target.files[0];
      if (!f) return;
      restoreJsonIn.value = await f.text();
    },
  });
  const btnRestore =
    state.user.role === "super_admin"
      ? el("button", {
          type: "button",
          class: "btn btn-danger",
          text: t("restoreBtn"),
          onClick: () => {
            let parsed;
            try {
              parsed = JSON.parse(restoreJsonIn.value);
            } catch {
              showToast("JSON Backup không hợp lệ", "error");
              return;
            }
            showConfirmModal({
              title: t("confirmRestoreTitle"),
              body: t("restoreDesc"),
              danger: true,
              onConfirm: async () => {
                const res = await apiFetch("/api/admin/backup/restore", {
                  method: "POST",
                  body: JSON.stringify(parsed),
                });
                showToast(`Restored: ${JSON.stringify(res.restored || {})}`, "ok");
                await renderActiveTab(false);
              },
            });
          },
        })
      : null;

  const searchIn = el("input", { type: "search", value: q.q, placeholder: t("searchAuditPlaceholder") });
  const sevSel = el(
    "select",
    {
      onChange: (ev) => {
        q.severity = ev.target.value;
        q.page = 1;
        renderActiveTab(true);
      },
    },
    el("option", { value: "", text: t("allStatus"), selected: q.severity === "" }),
    el("option", { value: "INFO", text: "INFO", selected: q.severity === "INFO" }),
    el("option", { value: "WARN", text: "WARN", selected: q.severity === "WARN" }),
    el("option", { value: "ALERT", text: "ALERT", selected: q.severity === "ALERT" })
  );
  const btnFind = el("button", {
    type: "button",
    class: "btn btn-primary",
    text: "Tìm",
    onClick: () => {
      q.q = searchIn.value.trim();
      q.page = 1;
      renderActiveTab(true);
    },
  });

  const rows = (aud.logs || []).map((l) =>
    el(
      "tr",
      {},
      el("td", { "data-label": "Actor", text: l.actor }),
      el("td", { "data-label": "Action", class: "mono", text: l.action }),
      el("td", { "data-label": "Target", text: l.target }),
      el("td", { "data-label": "Details", text: l.details }),
      el(
        "td",
        { "data-label": "Severity" },
        el("span", {
          class: `badge ${l.severity === "ALERT" ? "badge-alert" : l.severity === "WARN" ? "badge-warn" : "badge-ok"}`,
          text: l.severity,
        })
      )
    )
  );

  clearAndAppend(
    container,
    el(
      "div",
      { class: "stack-md" },
      el(
        "div",
        { class: "card stack-sm" },
        el("div", { class: "row-between" }, el("h3", { class: "section-title", text: t("backupTitle") }), verifyBadge),
        el("div", { class: "row-wrap" }, btnVerify, btnCsv, btnBackup),
        backupOut
      ),
      state.user.role === "super_admin"
        ? el(
            "div",
            { class: "card stack-sm" },
            el("h3", { class: "section-title", text: t("restoreTitle") }),
            el("p", { class: "muted small-text", text: t("restoreDesc") }),
            restoreFileIn,
            restoreJsonIn,
            el("div", {}, btnRestore)
          )
        : null,
      el(
        "div",
        { class: "card stack-sm" },
        el("h3", { class: "section-title", text: t("auditTitle") }),
        el("div", { class: "filter-bar" }, searchIn, sevSel, btnFind),
        rows.length
          ? el(
              "div",
              { class: "table-wrap" },
              el(
                "table",
                { class: "table-cards" },
                el("thead", {}, el("tr", {}, el("th", { text: "Actor" }), el("th", { text: "Action" }), el("th", { text: "Target" }), el("th", { text: "Details" }), el("th", { text: "Severity" }))),
                el("tbody", {}, ...rows)
              )
            )
          : buildEmptyState(t("emptyAudit")),
        buildPagination(
          aud.pagination,
          (nextPage) => {
            q.page = nextPage;
            renderActiveTab(true);
          },
          { prev: t("prevPage"), next: t("nextPage") }
        )
      )
    )
  );
}

// ==================== AUTH & BOOTSTRAP ====================
async function refreshSessionAndTab() {
  try {
    const me = await apiFetch("/api/me", { skipAuthHandler: true });
    if (me.user.role !== "admin" && me.user.role !== "super_admin") {
      throw new Error("Admin role required");
    }
    state.user = me.user;
    $("roleBadge").textContent = me.user.role.toUpperCase();
    const allowed = getAllowedTabs(state.user);
    state.activeTab = resolveRouteTab(allowed) || "overview";
    showViewMode("app");
    renderNavigation();
    await renderActiveTab(true);
  } catch (err) {
    if (err.code === "LOCAL_TOKEN_REQUIRED" || err.code === "LOCAL_TOKEN_EXPIRED") {
      showViewMode("unlock");
    } else {
      state.user = null;
      showViewMode("login");
    }
  }
}

function wireStaticEvents() {
  $("brandLogo").replaceChildren(createBrandLogoSvg());

  $("btnTheme").addEventListener("click", () => {
    const next = getSavedTheme() === "dark" ? "light" : "dark";
    applyTheme(next);
    setThemeToggleLabel();
  });

  if ($("btnReduceMotion")) {
    $("btnReduceMotion").addEventListener("click", () => {
      applyReduceMotion(!getSavedReduceMotion());
      setMotionToggleLabel();
    });
  }

  if ($("btnToggleAdminSidebar")) {
    $("btnToggleAdminSidebar").addEventListener("click", () => {
      state.sidebarCollapsed = !state.sidebarCollapsed;
      localStorage.setItem(ADMIN_SIDEBAR_KEY, state.sidebarCollapsed ? "1" : "0");
      renderNavigation();
    });
  }

  if ($("adminQuickSearch")) {
    $("adminQuickSearch").addEventListener("input", () => {
      if (state.user) renderNavigation();
    });
  }

  $("btnLang").addEventListener("click", () => {
    const next = getLang() === "vi" ? "en" : "vi";
    setLang(next);
    applyStaticLabels();
    if (state.user) {
      renderNavigation();
      renderActiveTab(false);
    }
  });

  $("btnUnlockLocal").addEventListener("click", async () => {
    const btn = $("btnUnlockLocal");
    btn.disabled = true;
    try {
      await unlockLocalToken($("inLocalToken").value);
      showToast(t("unlockSuccess"), "ok");
      await refreshSessionAndTab();
    } catch (e) {
      showToast(e.message, "error");
    } finally {
      btn.disabled = false;
    }
  });

  $("btnAdLogin").addEventListener("click", async () => {
    const btn = $("btnAdLogin");
    btn.disabled = true;
    try {
      await apiFetch("/api/auth/login", {
        method: "POST",
        skipAuthHandler: true,
        body: JSON.stringify({
          username: $("adUser").value.trim(),
          password: $("adPass").value,
          totp_code: $("adTotp").value.trim(),
          device_id: "ADMIN-WEB",
        }),
      });
      await refreshSessionAndTab();
    } catch (e) {
      if (e.code === "TOTP_REQUIRED" || e.code === "INVALID_TOTP") {
        $("totpWrap").classList.remove("hidden");
        $("adTotp").focus();
      }
      showToast(e.message, "error");
    } finally {
      btn.disabled = false;
    }
  });

  $("btnLogout").addEventListener("click", async () => {
    try {
      await apiFetch("/api/auth/logout", { method: "POST", body: "{}", skipAuthHandler: true });
    } catch {
      // Ignore logout network error when clearing UI session
    }
    state.user = null;
    $("roleBadge").textContent = "AUTH";
    showViewMode("login");
  });

  window.addEventListener("hashchange", () => {
    if (!state.user) return;
    const allowed = getAllowedTabs(state.user);
    const next = resolveRouteTab(allowed);
    if (next && next !== state.activeTab) {
      selectTab(next, true);
    }
  });
}

configureApiClient({
  onUnauthorized: () => {
    state.user = null;
    showViewMode("login");
  },
  onLocalTokenRequired: () => {
    showViewMode("unlock");
  },
});

applyTheme(getSavedTheme());
applyReduceMotion(getSavedReduceMotion());
applyStaticLabels();
wireStaticEvents();
refreshSessionAndTab();
