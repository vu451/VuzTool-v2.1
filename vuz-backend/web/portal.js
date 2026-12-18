import {
  apiFetch,
  applyReduceMotion,
  applyTheme,
  configureApiClient,
  getSavedReduceMotion,
  getSavedTheme,
  unlockLocalToken,
} from "./api.js";
import {
  buildEmptyState,
  clearAndAppend,
  createBrandLogoSvg,
  el,
} from "./components/dom.js";
import { showConfirmModal } from "./components/modal.js";
import { showToast } from "./components/toast.js";

function $(id) {
  return document.getElementById(id);
}

const SECTIONS = [
  { id: "overview", containerId: "secOverview", icon: "◈", label: "Tổng quan & License", shortLabel: "Tổng quan", keywords: "account license ed25519 payment plugin campaign" },
  { id: "catalog200", containerId: "secCatalog200", icon: "✦", label: "200+ ULTRA", shortLabel: "200+ Lab", keywords: "200 catalog features a b c d e f g h i j web dev security android termux" },
  { id: "webdev", containerId: "secWebDev", icon: "🛡", label: "Web Dev & DNS", shortLabel: "Web/DNS", keywords: "web inspect dns lookup tls header csp hsts json xml base64 regex uuid entropy timestamp url jwt sha256" },
  { id: "linkskeys", containerId: "secLinksKeys", icon: "🔗", label: "Links & API Keys", shortLabel: "Links", keywords: "link shortener redirect csv json api key scoped" },
  { id: "watchtower", containerId: "secWatchtower", icon: "📡", label: "Social Watchtower", shortLabel: "Watch", keywords: "rss atom youtube reddit github watchtower feed export markdown" },
  { id: "loadtest", containerId: "secLoadTest", icon: "⚡", label: "Load Tester", shortLabel: "Load", keywords: "load test staging echo circuit breaker rps latency" },
  { id: "diag", containerId: "secDiag", icon: "🩺", label: "Termux & 401", shortLabel: "Termux", keywords: "auth 401 host metrics runtime docker tmux proot qemu termux bridge" },
];

const FAV_STORAGE_KEY = "vuz_portal_favs";
const RECENT_STORAGE_KEY = "vuz_portal_recents";
const SIDEBAR_STORAGE_KEY = "vuz_portal_sidebar_collapsed";

const state = {
  activeSection: "overview",
  favorites: [],
  recents: [],
  sidebarCollapsed: localStorage.getItem(SIDEBAR_STORAGE_KEY) === "1",
  loadTestRunning: false,
  loadTestAbort: null,
  watchtowerFilter: "",
  ultraCatalog: null,
  ultraCategory: "ALL",
  ultraSearch: "",
  pendingTermuxCmd: "vuz doctor --json",
};

try {
  const f = JSON.parse(localStorage.getItem(FAV_STORAGE_KEY) || "[]");
  if (Array.isArray(f)) state.favorites = f.filter((x) => SECTIONS.some((s) => s.id === x));
} catch {
  state.favorites = [];
}

try {
  const r = JSON.parse(localStorage.getItem(RECENT_STORAGE_KEY) || "[]");
  if (Array.isArray(r)) state.recents = r.filter((x) => SECTIONS.some((s) => s.id === x)).slice(0, 4);
} catch {
  state.recents = [];
}

function saveFavorites() {
  localStorage.setItem(FAV_STORAGE_KEY, JSON.stringify(state.favorites));
}

function pushRecent(sectionId) {
  state.recents = [sectionId, ...state.recents.filter((x) => x !== sectionId)].slice(0, 4);
  localStorage.setItem(RECENT_STORAGE_KEY, JSON.stringify(state.recents));
}

function toggleFavorite(sectionId) {
  if (state.favorites.includes(sectionId)) {
    state.favorites = state.favorites.filter((x) => x !== sectionId);
  } else {
    state.favorites = [sectionId, ...state.favorites].slice(0, 5);
  }
  saveFavorites();
  renderQuickChips();
  renderSidebarAndNav();
}

function showMode(mode) {
  $("localUnlockCard").classList.toggle("hidden", mode !== "unlock");
  $("authCard").classList.toggle("hidden", mode !== "auth");
  $("portalView").classList.toggle("hidden", mode !== "portal");
  $("btnLogout").classList.toggle("hidden", mode !== "portal");
  $("portalBottomNav").classList.toggle("hidden", mode !== "portal");
}

function renderQuickChips() {
  const secWrap = $("portalSectionChips");
  if (secWrap) {
    const query = ($("portalQuickSearch")?.value || "").trim().toLowerCase();
    const visible = query
      ? SECTIONS.filter((s) => s.label.toLowerCase().includes(query) || s.keywords.includes(query))
      : SECTIONS;
    clearAndAppend(
      secWrap,
      visible.map((sec) =>
        el("button", {
          type: "button",
          class: `chip${state.activeSection === sec.id ? " active" : ""}`,
          text: `${sec.icon} ${sec.shortLabel || sec.label}`,
          onClick: () => selectSection(sec.id),
        })
      )
    );
  }

  const favWrap = $("portalFavChips");
  const recWrap = $("portalRecentChips");
  if (!favWrap || !recWrap) return;

  const favNodes = [];
  if (state.favorites.length) {
    favNodes.push(el("span", { class: "muted small-text", text: "★ Ghim:" }));
    for (const fid of state.favorites) {
      const sec = SECTIONS.find((s) => s.id === fid);
      if (!sec) continue;
      favNodes.push(
        el("button", {
          type: "button",
          class: `chip${state.activeSection === fid ? " active" : ""}`,
          text: `${sec.icon} ${sec.shortLabel || sec.label}`,
          onClick: () => selectSection(fid),
        })
      );
    }
  }
  clearAndAppend(favWrap, favNodes);
  favWrap.classList.toggle("hidden", favNodes.length === 0);

  const recNodes = [];
  if (state.recents.length) {
    recNodes.push(el("span", { class: "muted small-text", text: "Gần đây:" }));
    for (const rid of state.recents) {
      const sec = SECTIONS.find((s) => s.id === rid);
      if (!sec) continue;
      recNodes.push(
        el("button", {
          type: "button",
          class: "chip",
          text: sec.shortLabel || sec.label,
          onClick: () => selectSection(rid),
        })
      );
    }
  }
  clearAndAppend(recWrap, recNodes);
  recWrap.classList.toggle("hidden", recNodes.length === 0);
}

function renderSidebarAndNav() {
  const sidebar = $("portalSidebar");
  if (sidebar) {
    sidebar.classList.toggle("collapsed", state.sidebarCollapsed);
  }
  const query = ($("portalQuickSearch")?.value || "").trim().toLowerCase();
  const visibleSections = query
    ? SECTIONS.filter((s) => s.label.toLowerCase().includes(query) || s.keywords.includes(query))
    : SECTIONS;

  const sideNav = $("portalSidebarNav");
  if (sideNav) {
    const btns = visibleSections.map((sec) => {
      const isFav = state.favorites.includes(sec.id);
      return el(
        "div",
        { class: "row-between" },
        el("button", {
          type: "button",
          class: `sidebar-btn flex-1${state.activeSection === sec.id ? " active" : ""}`,
          onClick: () => selectSection(sec.id),
        }, el("span", { text: sec.icon }), el("span", { class: "sidebar-label", text: sec.label })),
        !state.sidebarCollapsed
          ? el("button", {
              type: "button",
              class: "btn btn-sm",
              title: isFav ? "Bỏ yêu thích" : "Ghim yêu thích",
              text: isFav ? "★" : "☆",
              onClick: () => toggleFavorite(sec.id),
            })
          : null
      );
    });
    clearAndAppend(sideNav, btns);
  }

  const botNav = $("portalBottomNav");
  if (botNav) {
    const mBtns = SECTIONS.map((sec) =>
      el("button", {
        type: "button",
        class: `bottom-nav-btn${state.activeSection === sec.id ? " active" : ""}`,
        text: `${sec.icon} ${sec.shortLabel || sec.label.split(" ")[0]}`,
        onClick: () => selectSection(sec.id),
      })
    );
    clearAndAppend(botNav, mBtns);
  }
}

async function selectSection(sectionId) {
  if (!SECTIONS.some((s) => s.id === sectionId)) sectionId = "overview";
  state.activeSection = sectionId;
  pushRecent(sectionId);
  for (const sec of SECTIONS) {
    const node = $(sec.containerId);
    if (node) node.classList.toggle("hidden", sec.id !== sectionId);
  }
  renderQuickChips();
  renderSidebarAndNav();
  if (sectionId === "catalog200") await renderCatalog200Section();
  else if (sectionId === "webdev") renderWebDevSection();
  else if (sectionId === "linkskeys") await renderLinksKeysSection();
  else if (sectionId === "watchtower") await renderWatchtowerSection();
  else if (sectionId === "loadtest") renderLoadTesterSection();
  else if (sectionId === "diag") await renderDiagnosticsSection();
}

// ==================== OVERVIEW RENDERING ====================
function renderMe(me) {
  const p = me.license_envelope?.payload || {};
  clearAndAppend(
    $("meSummary"),
    el(
      "div",
      { class: "stack-sm" },
      el(
        "div",
        { class: "row-wrap" },
        el("strong", { text: me.user.username }),
        el("span", { class: "badge", text: me.user.role }),
        el("span", { class: "badge badge-ok", text: p.plan_code || "FREE" })
      ),
      el("div", {
        class: "muted small-text mono",
        text: `Device: ${p.device_id || "-"} • Transfers: ${p.transfer_count || 0}/${p.max_transfers || 2}`,
      })
    )
  );
  $("edEnv").textContent = JSON.stringify(me.license_envelope, null, 2).slice(0, 520) + "...";

  const payNodes = (me.payments || []).map((x) =>
    el(
      "div",
      { class: "item-card row-between" },
      el("span", { class: "mono small-text", text: `${x.transfer_ref} • ${x.plan_code}` }),
      el("span", {
        class: `badge ${x.status === "APPROVED" ? "badge-ok" : x.status === "REJECTED" ? "badge-alert" : "badge-warn"}`,
        text: x.status,
      })
    )
  );
  clearAndAppend($("historyBox"), payNodes.length ? payNodes : buildEmptyState("Chưa có giao dịch nào."));
}

function renderCampaigns(camps) {
  const nodes = (camps || []).map((c) =>
    el(
      "div",
      { class: "item-card row-between" },
      el(
        "div",
        {},
        el("strong", { text: c.name }),
        el("div", { class: "muted small-text", text: `+${c.reward_days}d ${c.reward_plan_code}` })
      ),
      el("button", {
        type: "button",
        class: "btn btn-sm btn-primary",
        text: "Gửi xác minh",
        onClick: async () => {
          try {
            const r = await apiFetch("/api/campaigns/claim", {
              method: "POST",
              body: JSON.stringify({ campaign_id: c.id, proof_code: "PORTAL" }),
            });
            showToast(`Đã gửi: ${r.transfer_ref}`, "ok");
            await loadPortal();
          } catch (e) {
            showToast(e.message, "error");
          }
        },
      })
    )
  );
  clearAndAppend($("campList"), nodes.length ? nodes : buildEmptyState("Không có chiến dịch đang mở."));
}

function renderPlugins(pls) {
  const nodes = (pls || []).map((pl) =>
    el(
      "div",
      { class: "item-card stack-sm" },
      el(
        "div",
        { class: "row-between" },
        el("strong", { text: `${pl.name} v${pl.version}` }),
        el("span", {
          class: `badge ${pl.is_trusted ? "badge-ok" : "badge-warn"}`,
          text: pl.trust_level || (pl.is_trusted ? "TRUSTED" : "PENDING"),
        })
      ),
      el("div", { class: "mono muted small-text", text: `${pl.id} • ${(pl.sha256 || "").slice(0, 24)}...` }),
      el(
        "div",
        { class: "row-wrap" },
        el("button", {
          type: "button",
          class: "btn btn-sm",
          text: "Đánh giá 5★",
          onClick: async () => {
            try {
              const r = await apiFetch(`/api/plugins/${encodeURIComponent(pl.id)}/rate`, {
                method: "POST",
                body: JSON.stringify({ rating: 5, comment: "Verified from Portal" }),
              });
              showToast(`Rating: ${r.rating_avg} (${r.rating_count})`, "ok");
            } catch (e) {
              showToast(e.message, "error");
            }
          },
        }),
        el("button", {
          type: "button",
          class: "btn btn-sm btn-danger",
          text: "Báo cáo",
          onClick: () =>
            showConfirmModal({
              title: `Báo cáo vi phạm: ${pl.name}`,
              body: "Gửi báo cáo tới Admin để kiểm duyệt lại gói.",
              danger: true,
              inputLabel: "Lý do",
              inputPlaceholder: "vd: chứa lệnh nguy hiểm hoặc spam",
              inputRequired: true,
              onConfirm: async (reason) => {
                await apiFetch(`/api/plugins/${encodeURIComponent(pl.id)}/report`, {
                  method: "POST",
                  body: JSON.stringify({ reason }),
                });
                showToast("Đã gửi báo cáo", "ok");
              },
            }),
        })
      )
    )
  );
  clearAndAppend($("pluginList"), nodes.length ? nodes : buildEmptyState("Kho plugin chưa có mục nào."));
}

// ==================== 200+ ULTRA FEATURES HUB ====================
async function launchUltraFeature(item) {
  const kind = item.exec_kind || "";
  if (kind === "web_inspect") {
    await selectSection("webdev");
    const inp = $("portalInspectUrlInput");
    if (inp) inp.focus();
    showToast(`#${item.number}: ${item.title_vi}`, "ok");
  } else if (kind === "dns_lookup") {
    await selectSection("webdev");
    const inp = $("portalDnsHostInput");
    if (inp) inp.focus();
    showToast(`#${item.number}: ${item.title_vi}`, "ok");
  } else if (kind === "web_dev_util") {
    await selectSection("webdev");
    const inp = $("portalDevUtilInput");
    if (inp) inp.focus();
    showToast(`#${item.number}: Mở Dev Utilities (${item.target})`, "ok");
  } else if (kind === "links") {
    await selectSection("linkskeys");
  } else if (kind === "watchtower") {
    await selectSection("watchtower");
  } else if (kind === "load_test") {
    await selectSection("loadtest");
  } else if (kind === "auth_diag" || kind === "host_metrics") {
    await selectSection("diag");
  } else if (kind === "account" || kind === "plugins") {
    await selectSection("overview");
  } else if (kind === "termux_cli") {
    state.pendingTermuxCmd = item.target || "vuz doctor --json";
    if (navigator.clipboard && navigator.clipboard.writeText) {
      navigator.clipboard.writeText(state.pendingTermuxCmd).catch(() => {});
    }
    await selectSection("diag");
    showToast(`Đã chuẩn bị lệnh Termux: ${state.pendingTermuxCmd}`, "ok");
  } else if (kind === "admin_diag" || kind === "admin_route") {
    showConfirmModal({
      title: `#${item.number} ${item.title_vi}`,
      body: "Chức năng này nằm trong Private Admin Center (/admin) và yêu cầu quyền Admin/Super Admin. Mở Admin Center ngay?",
      confirmText: "Mở /admin",
      onConfirm: () => {
        window.location.href = "/admin";
      },
    });
  } else {
    showConfirmModal({
      title: `#${item.number} ${item.title_vi}`,
      body:
        kind === "android_app"
          ? `Tính năng Android native (mã: ${item.target}). Mở ứng dụng Vz Tool trên Android hoặc dùng mục "200+ ULTRA" ngay trong APK để thực thi trực tiếp.`
          : `Hướng dẫn thực thi minh bạch (${item.target}): Vz Tool luôn chạy công cụ thật trên thiết bị/Host của bạn, không giả lập hệ điều hành ảo hay vượt rào bảo mật.`,
      confirmText: "Đã hiểu",
      onConfirm: () => {},
    });
  }
}

async function renderCatalog200Section() {
  const host = $("secCatalog200");
  if (!host) return;
  if (!state.ultraCatalog) {
    clearAndAppend(host, el("div", { class: "card muted", text: "Đang tải danh mục 200+ ULTRA..." }));
    try {
      state.ultraCatalog = await apiFetch("/api/catalog/ultra200", { skipLocalHandler: true });
    } catch (e) {
      clearAndAppend(host, el("div", { class: "card badge badge-alert", text: e.message }));
      return;
    }
  }
  const allItems = state.ultraCatalog.items || [];
  const cats = state.ultraCatalog.categories || [];
  const chipRail = el("div", { class: "chip-rail" });
  const countBadge = el("span", { class: "badge badge-ok" });
  const gridWrap = el("div", { class: "feature-grid" });

  const searchIn = el("input", {
    type: "search",
    value: state.ultraSearch,
    placeholder: "Tìm theo số (#1..#200) hoặc tên (DNS, Termux, Base64, JSON, Watchtower...)",
    onInput: (ev) => {
      state.ultraSearch = ev.target.value;
      refreshCatalogGrid();
    },
  });

  const renderCategoryChips = () => {
    const chips = [
      el("button", {
        type: "button",
        class: `chip${state.ultraCategory === "ALL" ? " active" : ""}`,
        text: `Tất cả (${allItems.length})`,
        onClick: () => {
          state.ultraCategory = "ALL";
          renderCategoryChips();
          refreshCatalogGrid();
        },
      }),
      ...cats.map((c) =>
        el("button", {
          type: "button",
          class: `chip${state.ultraCategory === c.code ? " active" : ""}`,
          text: c.title_vi,
          onClick: () => {
            state.ultraCategory = c.code;
            renderCategoryChips();
            refreshCatalogGrid();
          },
        })
      ),
    ];
    clearAndAppend(chipRail, chips);
  };

  const refreshCatalogGrid = () => {
    const q = state.ultraSearch.trim().toLowerCase();
    const filtered = allItems.filter((it) => {
      if (state.ultraCategory !== "ALL" && it.category !== state.ultraCategory) return false;
      if (!q) return true;
      const hay = `#${it.number} ${it.category} ${it.title_vi} ${it.title_en} ${it.exec_kind} ${it.target}`.toLowerCase();
      return hay.includes(q);
    });
    countBadge.textContent = `Hiển thị ${filtered.length} / ${allItems.length}`;
    const cards = filtered.slice(0, 200).map((it) =>
      el(
        "article",
        { class: "feature-card" },
        el(
          "div",
          { class: "stack-sm" },
          el(
            "div",
            { class: "row-between" },
            el("span", { class: "badge role-pill role-pill-user", text: `#${it.number} • Nhóm ${it.category}` }),
            el("span", { class: "badge", text: it.exec_kind })
          ),
          el("strong", { text: it.title_vi }),
          el("div", { class: "muted small-text", text: it.title_en })
        ),
        el("button", {
          type: "button",
          class: "btn btn-sm btn-primary w-full",
          text: "Mở / Chạy",
          onClick: () => launchUltraFeature(it),
        })
      )
    );
    clearAndAppend(gridWrap, cards.length ? cards : [buildEmptyState("Không tìm thấy tính năng khớp bộ lọc.")]);
  };

  renderCategoryChips();
  refreshCatalogGrid();

  clearAndAppend(
    host,
    el(
      "div",
      { class: "card stack-sm" },
      el("div", { class: "row-between" }, el("h3", { class: "section-title", text: "200+ ULTRA Feature Hub (A–J)" }), countBadge),
      el("p", { class: "muted small-text", text: "Đầy đủ 200 chức năng từ Master Prompt chia 10 nhóm (A–J), tối ưu lọc & chạy 1 chạm trên điện thoại." }),
      searchIn,
      chipRail
    ),
    gridWrap
  );
}

// ==================== WEB DEV, DNS LOOKUP & SECURITY INSPECTOR ====================
function formatXmlSafe(raw) {
  if (/<!\s*(DOCTYPE|ENTITY)\b/i.test(raw)) {
    throw new Error("Blocked unsafe DOCTYPE / ENTITY XML declaration.");
  }
  const parser = new DOMParser();
  const doc = parser.parseFromString(raw, "application/xml");
  const parseErr = doc.querySelector("parsererror");
  if (parseErr) {
    throw new Error(parseErr.textContent || "Invalid XML syntax");
  }
  const tokens = raw.replace(/>\s*</g, ">\n<").split("\n");
  let indent = 0;
  return tokens
    .map((line) => {
      const trimmed = line.trim();
      if (!trimmed) return "";
      if (/^<\/[^>]+>/.test(trimmed)) indent = Math.max(0, indent - 1);
      const padded = "  ".repeat(indent) + trimmed;
      if (/^<[^!?/][^>]*[^/]>$/.test(trimmed) && !trimmed.includes("</")) indent += 1;
      return padded;
    })
    .filter(Boolean)
    .join("\n");
}

function decodeJwtToken(jwtStr) {
  const parts = jwtStr.trim().split(".");
  if (parts.length < 2) throw new Error("JWT phải có ít nhất 2 phần (header.payload)");
  const b64Decode = (seg) => {
    const padded = seg.replace(/-/g, "+").replace(/_/g, "/") + "=".repeat((4 - (seg.length % 4)) % 4);
    const bytes = Uint8Array.from(atob(padded), (c) => c.charCodeAt(0));
    return JSON.parse(new TextDecoder().decode(bytes));
  };
  return { header: b64Decode(parts[0]), payload: b64Decode(parts[1]), hasSignature: parts.length === 3 && Boolean(parts[2]) };
}

async function sha256HexClient(text) {
  const data = new TextEncoder().encode(text);
  const digest = await crypto.subtle.digest("SHA-256", data);
  return Array.from(new Uint8Array(digest))
    .map((b) => b.toString(16).padStart(2, "0"))
    .join("");
}

function b64EncodeUtf8(str) {
  const bytes = new TextEncoder().encode(str);
  let bin = "";
  bytes.forEach((b) => {
    bin += String.fromCharCode(b);
  });
  return btoa(bin);
}

function b64DecodeUtf8(b64) {
  const clean = b64.trim().replace(/-/g, "+").replace(/_/g, "/");
  const padded = clean + "=".repeat((4 - (clean.length % 4)) % 4);
  const bin = atob(padded);
  const bytes = Uint8Array.from(bin, (c) => c.charCodeAt(0));
  return new TextDecoder().decode(bytes);
}

function safeHttpHref(raw) {
  try {
    const u = new URL(String(raw || "").trim());
    return u.protocol === "http:" || u.protocol === "https:" ? u.toString() : "";
  } catch {
    return "";
  }
}

function cleanTrackingParams(rawUrl) {
  const parsed = new URL(rawUrl.trim());
  const dropPrefixes = ["utm_", "fbclid", "gclid", "mc_cid", "mc_eid", "igshid", "si", "ref_src"];
  for (const key of Array.from(parsed.searchParams.keys())) {
    const lk = key.toLowerCase();
    if (dropPrefixes.some((p) => lk === p || lk.startsWith(p))) {
      parsed.searchParams.delete(key);
    }
  }
  return parsed.toString();
}

function convertTimestampOffline(raw) {
  const s = raw.trim();
  if (!s) {
    const now = Date.now();
    return `Now UTC: ${new Date(now).toISOString()}\nEpoch (sec): ${Math.floor(now / 1000)}\nEpoch (ms): ${now}`;
  }
  if (/^-?\d+$/.test(s)) {
    const n = Number(s);
    const ms = Math.abs(n) < 10_000_000_000 ? n * 1000 : n;
    return `ISO-8601: ${new Date(ms).toISOString()}\nLocal: ${new Date(ms).toLocaleString()}\nEpoch ms: ${ms}`;
  }
  const ms = Date.parse(s);
  if (Number.isNaN(ms)) throw new Error("Không parse được timestamp hoặc chuỗi ngày ISO");
  return `Epoch (sec): ${Math.floor(ms / 1000)}\nEpoch (ms): ${ms}\nISO-8601: ${new Date(ms).toISOString()}`;
}

function scorePasswordEntropyOffline(pwd) {
  if (!pwd) throw new Error("Nhập mật khẩu cần đo Entropy");
  let charset = 0;
  if (/[a-z]/.test(pwd)) charset += 26;
  if (/[A-Z]/.test(pwd)) charset += 26;
  if (/[0-9]/.test(pwd)) charset += 10;
  if (/[^a-zA-Z0-9]/.test(pwd)) charset += 32;
  const bits = charset > 0 ? Math.round(pwd.length * Math.log2(charset) * 10) / 10 : 0;
  const tier = bits >= 80 ? "RẤT MẠNH" : bits >= 60 ? "MẠNH" : bits >= 40 ? "TRUNG BÌNH" : "YẾU";
  return `Length: ${pwd.length}\nCharset Pool: ${charset}\nEntropy: ${bits} bits\nRating: ${tier}`;
}

function diffJsonKeysOffline(rawA, rawB) {
  const a = JSON.parse(rawA);
  const b = JSON.parse(rawB);
  const keysA = new Set(Object.keys(a));
  const keysB = new Set(Object.keys(b));
  const onlyA = [...keysA].filter((k) => !keysB.has(k));
  const onlyB = [...keysB].filter((k) => !keysA.has(k));
  const changed = [...keysA].filter((k) => keysB.has(k) && JSON.stringify(a[k]) !== JSON.stringify(b[k]));
  return JSON.stringify({ only_in_primary: onlyA, only_in_secondary: onlyB, changed_keys: changed }, null, 2);
}

function renderWebDevSection() {
  const host = $("secWebDev");
  if (!host || host.dataset.rendered === "1") return;
  host.dataset.rendered = "1";

  const inspectUrl = el("input", { id: "portalInspectUrlInput", type: "url", value: "https://example.com", placeholder: "https://example.com (SSRF-safe public HTTPS target)" });
  const inspectResult = el("div", { class: "stack-sm" });
  const presetBar = el(
    "div",
    { class: "chip-rail" },
    ...["https://example.com", "https://github.com", "https://cloudflare.com"].map((u) =>
      el("button", {
        type: "button",
        class: "chip",
        text: u.replace(/^https?:\/\//, ""),
        onClick: () => {
          inspectUrl.value = u;
        },
      })
    )
  );
  const btnInspect = el("button", {
    type: "button",
    class: "btn btn-primary",
    text: "Quét Bảo mật & Recon",
    onClick: async () => {
      try {
        clearAndAppend(inspectResult, el("div", { class: "muted", text: "Đang quét Header, CORS reflection, OPTIONS & Recon..." }));
        const res = await apiFetch("/api/tools/web-inspect", {
          method: "POST",
          body: JSON.stringify({ url: inspectUrl.value.trim() }),
        });
        const badgeCls = res.score >= 75 ? "badge-ok" : res.score >= 50 ? "badge-warn" : "badge-alert";
        const findingNodes = (res.findings || []).map((f) =>
          el(
            "div",
            { class: "item-card row-between" },
            el("div", {}, el("strong", { text: f.header }), el("div", { class: "muted small-text", text: f.detail })),
            el("span", { class: `badge ${f.status === "PASS" ? "badge-ok" : f.status === "WARN" ? "badge-warn" : "badge-alert"}`, text: f.status })
          )
        );
        const tlsSummary = res.tls && res.tls.tls_available
          ? `${res.tls.protocol} • ${res.tls.cipher} • Expires in ${res.tls.expires_in_days ?? "?"}d`
          : "TLS unavailable / non-HTTPS";
        const hints = Array.isArray(res.remediation_hints) ? res.remediation_hints : [];
        const fixNode = hints.length || res.hardening_snippet
          ? el(
              "details",
              { class: "card-details" },
              el("summary", { text: `Gợi ý vá lỗi (${hints.length}) & Cấu hình Nginx Hardening` }),
              el(
                "div",
                { class: "stack-sm" },
                hints.length
                  ? el("ul", { class: "step-list small-text" }, ...hints.map((h) => el("li", { text: h })))
                  : null,
                res.hardening_snippet
                  ? el("pre", { class: "pre-box mono small-text", text: res.hardening_snippet })
                  : null,
                res.hardening_snippet
                  ? el("button", {
                      type: "button",
                      class: "btn btn-sm btn-primary",
                      text: "Chép Nginx Hardening Headers",
                      onClick: async () => {
                        try {
                          await navigator.clipboard.writeText(res.hardening_snippet);
                          showToast("Đã chép cấu hình Nginx", "ok");
                        } catch {
                          showToast("Không truy cập được Clipboard", "info");
                        }
                      },
                    })
                  : null
              )
            )
          : null;
        clearAndAppend(
          inspectResult,
          el(
            "div",
            { class: "row-wrap" },
            el("span", { class: `badge ${badgeCls}`, text: `Grade ${res.grade} (${res.score}/100)` }),
            el("span", { class: "badge", text: `HTTP ${res.final_status} • ${res.duration_ms}ms` }),
            el("span", { class: "badge", text: tlsSummary })
          ),
          res.tech_hints && res.tech_hints.length
            ? el("div", { class: "muted small-text mono", text: `Hints: ${res.tech_hints.join(" | ")}` })
            : null,
          fixNode,
          ...findingNodes
        );
      } catch (e) {
        clearAndAppend(inspectResult, el("div", { class: "badge badge-alert", text: e.message }));
        showToast(e.message, "error");
      }
    },
  });

  // SSRF-Safe Public DNS + SPF/DMARC/CAA Recon Lookup
  const dnsHostIn = el("input", { id: "portalDnsHostInput", type: "text", placeholder: "domain công khai (vd: github.com)" });
  const dnsOut = el("pre", { class: "pre-box mono hidden" });
  const runDnsLookup = async (includeSec) => {
    try {
      dnsOut.textContent = includeSec ? "Đang quét DNS + SPF/DMARC/CAA (SSRF-Safe)..." : "Đang phân giải DNS (SSRF-Safe)...";
      dnsOut.classList.remove("hidden");
      const res = await apiFetch("/api/tools/dns-lookup", {
        method: "POST",
        body: JSON.stringify({ host: dnsHostIn.value.trim(), include_security: includeSec }),
      });
      dnsOut.textContent = JSON.stringify(res, null, 2);
    } catch (e) {
      dnsOut.textContent = `BLOCKED / ERROR: ${e.message}`;
      showToast(e.message, "error");
    }
  };
  const btnDns = el("button", {
    type: "button",
    class: "btn btn-violet",
    text: "Tra cứu DNS",
    onClick: () => runDnsLookup(false),
  });
  const btnDnsSec = el("button", {
    type: "button",
    class: "btn btn-primary",
    text: "DNS + SPF/DMARC/CAA",
    onClick: () => runDnsLookup(true),
  });

  // Offline Dev Utilities
  const devIn = el("textarea", { id: "portalDevUtilInput", rows: "4", class: "mono", placeholder: "Dán JSON, XML (không DOCTYPE), URL, JWT, Base64, Timestamp hoặc mật khẩu..." });
  const devSecIn = el("input", { id: "portalDevUtilSecInput", type: "text", class: "mono", placeholder: "Ô phụ: Regex pattern hoặc JSON B để Diff..." });
  const devOut = el("pre", { class: "pre-box mono" });
  const runUtil = (fn) => {
    try {
      devOut.textContent = fn(devIn.value, devSecIn.value);
    } catch (e) {
      devOut.textContent = `ERROR: ${e.message}`;
      showToast(e.message, "error");
    }
  };

  clearAndAppend(
    host,
    el(
      "div",
      { class: "card stack-sm" },
      el("h3", { class: "section-title", text: "Web Security & Recon Inspector (SSRF-Safe)" }),
      el("p", { class: "muted small-text", text: "Quét TLS/HSTS, CSP, CORS Origin reflection, OPTIONS, SRI, security.txt & robots.txt." }),
      presetBar,
      el("div", { class: "row-wrap" }, inspectUrl, btnInspect),
      inspectResult
    ),
    el(
      "div",
      { class: "card stack-sm" },
      el("h3", { class: "section-title", text: "DNS & Email Posture Recon (SPF / DMARC / CAA)" }),
      el("p", { class: "muted small-text", text: "Tra cứu A/AAAA/PTR và bản ghi bảo mật Email/TLS công khai (chặn IP nội bộ, loopback, .local)." }),
      el("div", { class: "row-wrap" }, dnsHostIn, btnDns, btnDnsSec),
      dnsOut
    ),
    el(
      "div",
      { class: "card stack-sm" },
      el("h3", { class: "section-title", text: "Dev Utilities Offline (100% Client-Side)" }),
      devIn,
      el(
        "div",
        { class: "row-wrap" },
        el("button", { type: "button", class: "btn btn-sm btn-primary", text: "JSON Format", onClick: () => runUtil((v) => JSON.stringify(JSON.parse(v), null, 2)) }),
        el("button", { type: "button", class: "btn btn-sm", text: "Base64 Enc", onClick: () => runUtil((v) => b64EncodeUtf8(v)) }),
        el("button", { type: "button", class: "btn btn-sm btn-primary", text: "Clean URL", onClick: () => runUtil((v) => cleanTrackingParams(v)) }),
        el("button", { type: "button", class: "btn btn-sm btn-violet", text: "Decode JWT", onClick: () => runUtil((v) => JSON.stringify(decodeJwtToken(v), null, 2)) }),
        el("button", {
          type: "button",
          class: "btn btn-sm btn-violet",
          text: "SHA-256",
          onClick: async () => {
            try {
              devOut.textContent = await sha256HexClient(devIn.value);
            } catch (e) {
              devOut.textContent = `ERROR: ${e.message}`;
            }
          },
        })
      ),
      el(
        "details",
        { class: "card-details" },
        el("summary", { text: "Thêm tiện ích nâng cao (JSON Diff, XML, Regex, Entropy, Timestamp, UUID...)" }),
        el(
          "div",
          { class: "stack-sm" },
          devSecIn,
          el(
            "div",
            { class: "row-wrap" },
            el("button", { type: "button", class: "btn btn-sm", text: "JSON Minify", onClick: () => runUtil((v) => JSON.stringify(JSON.parse(v))) }),
            el("button", { type: "button", class: "btn btn-sm", text: "JSON Diff", onClick: () => runUtil((v, s) => diffJsonKeysOffline(v, s)) }),
            el("button", { type: "button", class: "btn btn-sm", text: "XML Format", onClick: () => runUtil((v) => formatXmlSafe(v)) }),
            el("button", { type: "button", class: "btn btn-sm", text: "Base64 Dec", onClick: () => runUtil((v) => b64DecodeUtf8(v)) }),
            el("button", { type: "button", class: "btn btn-sm", text: "URL Encode", onClick: () => runUtil((v) => encodeURIComponent(v)) }),
            el("button", { type: "button", class: "btn btn-sm", text: "URL Decode", onClick: () => runUtil((v) => decodeURIComponent(v)) }),
            el("button", {
              type: "button",
              class: "btn btn-sm",
              text: "Regex Test",
              onClick: () =>
                runUtil((v, pat) => {
                  if (!pat.trim()) throw new Error("Nhập Regex vào ô phụ phía trên");
                  const re = new RegExp(pat, "g");
                  const matches = [...v.matchAll(re)].map((m) => m[0]);
                  return `Matches (${matches.length}):\n${JSON.stringify(matches, null, 2)}`;
                }),
            }),
            el("button", { type: "button", class: "btn btn-sm", text: "Timestamp ↔ ISO", onClick: () => runUtil((v) => convertTimestampOffline(v)) }),
            el("button", { type: "button", class: "btn btn-sm", text: "Entropy", onClick: () => runUtil((v) => scorePasswordEntropyOffline(v)) }),
            el("button", { type: "button", class: "btn btn-sm", text: "UUIDv4", onClick: () => runUtil(() => crypto.randomUUID()) })
          )
        )
      ),
      devOut
    )
  );
}

// ==================== MANAGED LINKS & API KEYS ====================
async function downloadWithCredentials(url, filename) {
  const res = await fetch(url, { credentials: "same-origin" });
  if (!res.ok) throw new Error(`Export failed (${res.status})`);
  const blob = await res.blob();
  const objUrl = URL.createObjectURL(blob);
  const a = el("a", { href: objUrl, download: filename });
  a.click();
  URL.revokeObjectURL(objUrl);
}

async function renderLinksKeysSection() {
  const host = $("secLinksKeys");
  if (!host) return;
  clearAndAppend(host, el("div", { class: "card muted", text: "Đang tải Managed Links & API Keys..." }));
  try {
    const [linksRes, keysRes] = await Promise.all([apiFetch("/api/links"), apiFetch("/api/keys")]);

    const inSlug = el("input", { type: "text", placeholder: "slug (vd: landing-v1)" });
    const inTarget = el("input", { type: "url", placeholder: "https://example.com/landing" });
    const inCamp = el("input", { type: "text", placeholder: "Campaign / UTM note" });
    const btnCreateLink = el("button", {
      type: "button",
      class: "btn btn-primary",
      text: "Tạo Managed Link",
      onClick: async () => {
        try {
          await apiFetch("/api/links", {
            method: "POST",
            body: JSON.stringify({ slug: inSlug.value.trim(), target_url: inTarget.value.trim(), campaign: inCamp.value.trim() }),
          });
          showToast("Đã tạo link", "ok");
          await renderLinksKeysSection();
        } catch (e) {
          showToast(e.message, "error");
        }
      },
    });

    const linkCards = (linksRes.links || []).map((lk) =>
      el(
        "div",
        { class: "item-card stack-sm" },
        el(
          "div",
          { class: "row-between" },
          el("strong", { text: `${lk.slug} (${lk.campaign || "direct"})` }),
          el("span", {
            class: `badge ${lk.last_status === "ACTIVE" ? "badge-ok" : lk.last_status === "REDIRECT" ? "badge-warn" : lk.last_status === "UNCHECKED" ? "" : "badge-alert"}`,
            text: `${lk.last_status}${lk.last_http_code ? ` (${lk.last_http_code})` : ""}`,
          })
        ),
        el("div", { class: "mono small-text muted", text: lk.target_url }),
        lk.redirect_target ? el("div", { class: "small-text muted", text: `→ ${lk.redirect_target}` }) : null,
        el(
          "div",
          { class: "row-wrap" },
          el("button", {
            type: "button",
            class: "btn btn-sm btn-primary",
            text: "Kiểm tra đích",
            onClick: async () => {
              try {
                const r = await apiFetch(`/api/links/${lk.id}/check`, { method: "POST", body: "{}" });
                showToast(`Link: ${r.check?.status || "OK"}`, "ok");
                await renderLinksKeysSection();
              } catch (e) {
                showToast(e.message, "error");
              }
            },
          }),
          el("button", {
            type: "button",
            class: "btn btn-sm btn-danger",
            text: "Xóa",
            onClick: async () => {
              await apiFetch(`/api/links/${lk.id}`, { method: "DELETE" });
              showToast("Đã xóa link", "info");
              await renderLinksKeysSection();
            },
          })
        )
      )
    );

    const keyLabel = el("input", { type: "text", placeholder: "Key label (vd: CI Read Key)" });
    const keyScope = el(
      "select",
      {},
      ["read", "read_write", "webhook", "analytics"].map((sc) => el("option", { value: sc, text: sc }))
    );
    const keyOnceBox = el("pre", { class: "pre-box mono hidden" });
    const btnIssueKey = el("button", {
      type: "button",
      class: "btn btn-violet",
      text: "Cấp API Key (Show Once)",
      onClick: async () => {
        try {
          const r = await apiFetch("/api/keys", {
            method: "POST",
            body: JSON.stringify({ label: keyLabel.value.trim(), scope: keyScope.value, expires_days: 30 }),
          });
          keyOnceBox.textContent = `KEY (chỉ hiện 1 lần): ${r.key_once}`;
          keyOnceBox.classList.remove("hidden");
          showToast("Đã cấp API key", "ok");
          await renderLinksKeysSection();
        } catch (e) {
          showToast(e.message, "error");
        }
      },
    });

    const keyCards = (keysRes.keys || []).map((k) =>
      el(
        "div",
        { class: "item-card row-between" },
        el("div", {}, el("strong", { text: `${k.label} [${k.scope}]` }), el("div", { class: "mono small-text muted", text: k.key_preview })),
        k.is_revoked
          ? el("span", { class: "badge badge-alert", text: "REVOKED" })
          : el("button", {
              type: "button",
              class: "btn btn-sm btn-danger",
              text: "Thu hồi",
              onClick: () =>
                showConfirmModal({
                  title: "Thu hồi API Key?",
                  body: `Key ${k.label} (${k.key_preview}) sẽ ngừng hoạt động ngay.`,
                  danger: true,
                  onConfirm: async () => {
                    await apiFetch(`/api/keys/${k.id}/revoke`, { method: "POST", body: "{}" });
                    showToast("Đã thu hồi API Key", "info");
                    await renderLinksKeysSection();
                  },
                }),
            })
      )
    );

    clearAndAppend(
      host,
      el(
        "div",
        { class: "grid" },
        el(
          "div",
          { class: "card stack-sm" },
          el(
            "div",
            { class: "row-between" },
            el("h3", { class: "section-title", text: "Managed Links & Destination Checker" }),
            el(
              "div",
              { class: "row-wrap" },
              el("button", { type: "button", class: "btn btn-sm", text: "Export CSV", onClick: () => downloadWithCredentials("/api/links/export?format=csv", "vuz_managed_links.csv") }),
              el("button", { type: "button", class: "btn btn-sm", text: "Export JSON", onClick: () => downloadWithCredentials("/api/links/export?format=json", "vuz_managed_links.json") })
            )
          ),
          inSlug,
          inTarget,
          inCamp,
          btnCreateLink,
          linkCards.length ? el("div", { class: "stack-sm" }, ...linkCards) : buildEmptyState("Chưa có link nào.")
        ),
        el(
          "div",
          { class: "card stack-sm" },
          el("h3", { class: "section-title", text: "Scoped API Keys" }),
          keyLabel,
          keyScope,
          btnIssueKey,
          keyOnceBox,
          keyCards.length ? el("div", { class: "stack-sm" }, ...keyCards) : buildEmptyState("Chưa cấp API key nào.")
        )
      )
    );
  } catch (e) {
    clearAndAppend(host, el("div", { class: "card badge badge-alert", text: e.message }));
  }
}

// ==================== SOCIAL WATCHTOWER ====================
async function renderWatchtowerSection() {
  const host = $("secWatchtower");
  if (!host) return;
  clearAndAppend(host, el("div", { class: "card muted", text: "Đang tải Social Watchtower..." }));
  try {
    const res = await apiFetch("/api/watchtower/sources");
    const platSel = el(
      "select",
      {},
      ["rss", "github", "youtube", "reddit", "telegram", "discord"].map((p) => el("option", { value: p, text: p.toUpperCase() }))
    );
    const inLabel = el("input", { type: "text", placeholder: "Tên nguồn (vd: GitHub Releases)" });
    const inFeed = el("input", { type: "url", placeholder: "https://github.com/owner/repo/releases.atom" });
    const inKws = el("input", { type: "text", placeholder: "Từ khóa lọc (cách nhau dấu phẩy)" });
    const btnAdd = el("button", {
      type: "button",
      class: "btn btn-primary",
      text: "Thêm nguồn RSS/Atom",
      onClick: async () => {
        try {
          await apiFetch("/api/watchtower/sources", {
            method: "POST",
            body: JSON.stringify({ platform: platSel.value, handle_or_label: inLabel.value.trim(), feed_url: inFeed.value.trim(), keywords: inKws.value }),
          });
          showToast("Đã thêm nguồn Watchtower", "ok");
          await renderWatchtowerSection();
        } catch (e) {
          showToast(e.message, "error");
        }
      },
    });

    const filterInput = el("input", {
      type: "search",
      value: state.watchtowerFilter,
      placeholder: "Lọc theo tên, tag, ghi chú hoặc bài viết...",
      onInput: (ev) => {
        state.watchtowerFilter = ev.target.value;
        renderWatchtowerList();
      },
    });
    const listWrap = el("div", { class: "stack-sm" });

    const renderWatchtowerList = () => {
      const f = state.watchtowerFilter.trim().toLowerCase();
      const filtered = (res.sources || []).filter((s) => {
        if (!f) return true;
        const hay = `${s.handle_or_label} ${s.platform} ${s.notes || ""} ${(s.tags || []).join(" ")} ${(s.items || []).map((i) => i.title).join(" ")}`.toLowerCase();
        return hay.includes(f);
      });
      const cards = filtered.map((s) => {
        const itemsNodes = (s.items || []).slice(0, 5).map((it) => {
          const safeUrl = safeHttpHref(it.url);
          return safeUrl
            ? el("a", { href: safeUrl, target: "_blank", rel: "noopener noreferrer", class: "small-text nav-link", text: `• ${it.title || safeUrl}` })
            : el("span", { class: "small-text muted", text: `• ${it.title || "(no valid URL)"}` });
        });
        return el(
          "div",
          { class: "item-card stack-sm" },
          el(
            "div",
            { class: "row-between" },
            el("strong", { text: `[${String(s.platform).toUpperCase()}] ${s.handle_or_label}` }),
            el("span", { class: `badge ${s.is_paused ? "badge-warn" : "badge-ok"}`, text: s.is_paused ? "PAUSED" : "ACTIVE" })
          ),
          el("div", { class: "mono small-text muted", text: s.feed_url }),
          s.tags && s.tags.length ? el("div", { class: "row-wrap" }, ...s.tags.map((tg) => el("span", { class: "badge badge-accent", text: `#${tg}` }))) : null,
          s.notes ? el("div", { class: "small-text muted", text: `Ghi chú: ${s.notes}` }) : null,
          s.last_error ? el("div", { class: "small-text badge badge-alert", text: s.last_error }) : null,
          ...itemsNodes,
          el(
            "div",
            { class: "row-wrap" },
            el("button", {
              type: "button",
              class: "btn btn-sm btn-primary",
              disabled: s.is_paused,
              text: "Đồng bộ Feed",
              onClick: async () => {
                try {
                  const r = await apiFetch(`/api/watchtower/sources/${s.id}/refresh`, { method: "POST", body: "{}" });
                  showToast(`Đã lấy ${r.items_count} bài`, "ok");
                  await renderWatchtowerSection();
                } catch (e) {
                  showToast(e.message, "error");
                }
              },
            }),
            el("button", {
              type: "button",
              class: "btn btn-sm",
              text: s.is_paused ? "Tiếp tục" : "Tạm dừng",
              onClick: async () => {
                await apiFetch(`/api/watchtower/sources/${s.id}/toggle`, { method: "POST", body: "{}" });
                await renderWatchtowerSection();
              },
            }),
            el("button", {
              type: "button",
              class: "btn btn-sm",
              text: "Tags & Ghi chú",
              onClick: () =>
                showConfirmModal({
                  title: `Cập nhật ghi chú: ${s.handle_or_label}`,
                  body: "Nhập tags (phân tách dấu phẩy) hoặc ghi chú vào ô dưới (dạng tags|notes):",
                  inputLabel: "tags|ghi chú",
                  inputPlaceholder: "security,release|Theo dõi bản vá mới",
                  onConfirm: async (val) => {
                    const [tPart, nPart] = String(val || "").split("|");
                    await apiFetch(`/api/watchtower/sources/${s.id}/meta`, {
                      method: "POST",
                      body: JSON.stringify({ tags: tPart || "", notes: nPart || "" }),
                    });
                    showToast("Đã lưu metadata", "ok");
                    await renderWatchtowerSection();
                  },
                }),
            }),
            el("button", {
              type: "button",
              class: "btn btn-sm btn-danger",
              text: "Xóa",
              onClick: async () => {
                await apiFetch(`/api/watchtower/sources/${s.id}`, { method: "DELETE" });
                await renderWatchtowerSection();
              },
            })
          )
        );
      });
      clearAndAppend(listWrap, cards.length ? cards : buildEmptyState("Không có nguồn Watchtower khớp bộ lọc."));
    };

    renderWatchtowerList();
    clearAndAppend(
      host,
      el(
        "div",
        { class: "card stack-sm" },
        el(
          "div",
          { class: "row-between" },
          el("h3", { class: "section-title", text: "Social Watchtower (Public RSS/Atom Only — Read-Only)" }),
          el(
            "div",
            { class: "row-wrap" },
            el("button", { type: "button", class: "btn btn-sm", text: "Export Markdown", onClick: () => downloadWithCredentials("/api/watchtower/export?format=md", "vuz_watchtower_digest.md") }),
            el("button", { type: "button", class: "btn btn-sm", text: "Export JSON", onClick: () => downloadWithCredentials("/api/watchtower/export?format=json", "vuz_watchtower.json") }),
            el("button", {
              type: "button",
              class: "btn btn-sm btn-danger",
              text: "Xóa toàn bộ",
              onClick: () =>
                showConfirmModal({
                  title: "Xóa toàn bộ Watchtower?",
                  body: "Xóa sạch tất cả nguồn theo dõi và cache bài viết.",
                  danger: true,
                  onConfirm: async () => {
                    await apiFetch("/api/watchtower/all", { method: "DELETE" });
                    showToast("Đã xóa toàn bộ Watchtower", "info");
                    await renderWatchtowerSection();
                  },
                }),
            })
          )
        ),
        el("div", { class: "grid" }, platSel, inLabel, inFeed, inKws),
        btnAdd,
        filterInput,
        listWrap
      )
    );
  } catch (e) {
    clearAndAppend(host, el("div", { class: "card badge badge-alert", text: e.message }));
  }
}

// ==================== BOUNDED AUTHORIZED LOAD TESTER ====================
function renderLoadTesterSection() {
  const host = $("secLoadTest");
  if (!host || host.dataset.rendered === "1") return;
  host.dataset.rendered = "1";

  const targetIn = el("input", { type: "url", value: `${window.location.origin}/api/staging/echo` });
  const allowHostIn = el("input", { type: "text", value: window.location.host, placeholder: "Allowlisted host[:port]" });
  const concIn = el("input", { type: "number", value: "2", min: "1", max: "10" });
  const rpsIn = el("input", { type: "number", value: "5", min: "1", max: "20" });
  const durIn = el("input", { type: "number", value: "5", min: "1", max: "30" });
  const authChk = el("input", { type: "checkbox", checked: false });

  const progFill = el("div", { class: "progress-fill" });
  const statusLine = el("div", { class: "mono small-text muted", text: "Sẵn sàng (chỉ thử trên staging/echo hoặc host bạn sở hữu)." });
  const metricsLine = el("div", { class: "row-wrap" });

  const stopTest = (reason) => {
    state.loadTestRunning = false;
    if (state.loadTestAbort) {
      state.loadTestAbort.abort();
      state.loadTestAbort = null;
    }
    if (reason) statusLine.textContent = reason;
  };

  const btnStart = el("button", {
    type: "button",
    class: "btn btn-primary",
    text: "Bắt đầu Load Test",
    onClick: async () => {
      if (state.loadTestRunning) return;
      if (!authChk.checked) {
        showToast("Cần xác nhận quyền sở hữu/staging trước khi chạy", "error");
        return;
      }
      let parsed;
      try {
        parsed = new URL(targetIn.value.trim());
      } catch {
        showToast("URL không hợp lệ", "error");
        return;
      }
      const allowedHosts = allowHostIn.value
        .split(",")
        .map((x) => x.trim().toLowerCase())
        .filter(Boolean);
      if (!allowedHosts.includes(parsed.host.toLowerCase())) {
        showToast(`Host ${parsed.host} không nằm trong Allowlist`, "error");
        return;
      }
      const conc = Math.min(10, Math.max(1, Number(concIn.value || 2)));
      const rps = Math.min(20, Math.max(1, Number(rpsIn.value || 5)));
      const durSec = Math.min(30, Math.max(1, Number(durIn.value || 5)));

      state.loadTestRunning = true;
      state.loadTestAbort = new AbortController();
      const latencies = [];
      let total = 0;
      let errors = 0;
      const startMs = performance.now();
      const endMs = startMs + durSec * 1000;
      const minSpacingMs = 1000 / rps;
      let nextSlotMs = startMs;

      const updateUi = (doneMsg = "") => {
        const elapsedSec = Math.max(0.1, (performance.now() - startMs) / 1000);
        const pct = Math.min(100, Math.round((elapsedSec / durSec) * 100));
        progFill.style.width = `${pct}%`;
        const avgMs = latencies.length ? Math.round(latencies.reduce((a, b) => a + b, 0) / latencies.length) : 0;
        const sorted = [...latencies].sort((a, b) => a - b);
        const p95 = sorted.length ? Math.round(sorted[Math.min(sorted.length - 1, Math.floor(sorted.length * 0.95))]) : 0;
        clearAndAppend(
          metricsLine,
          el("span", { class: "badge badge-ok", text: `Requests: ${total}` }),
          el("span", { class: `badge ${errors > 0 ? "badge-alert" : "badge-ok"}`, text: `Errors: ${errors}` }),
          el("span", { class: "badge", text: `Actual RPS: ${(total / elapsedSec).toFixed(1)}` }),
          el("span", { class: "badge", text: `Avg: ${avgMs}ms • P95: ${p95}ms` })
        );
        if (doneMsg) statusLine.textContent = doneMsg;
      };

      statusLine.textContent = `Đang chạy (${conc} workers, <= ${rps} RPS, ${durSec}s)...`;
      const worker = async () => {
        while (state.loadTestRunning && performance.now() < endMs) {
          const waitMs = Math.max(0, nextSlotMs - performance.now());
          nextSlotMs = Math.max(nextSlotMs, performance.now()) + minSpacingMs;
          if (waitMs > 0) await new Promise((r) => setTimeout(r, waitMs));
          if (!state.loadTestRunning || performance.now() >= endMs) break;

          const tReq = performance.now();
          try {
            const resp = await fetch(parsed.toString(), { method: "GET", signal: state.loadTestAbort.signal, cache: "no-store" });
            latencies.push(performance.now() - tReq);
            total += 1;
            if (!resp.ok) errors += 1;
          } catch (err) {
            if (err.name === "AbortError") break;
            latencies.push(performance.now() - tReq);
            total += 1;
            errors += 1;
          }
          // Circuit Breaker: stop if >50% errors after 5+ requests or avg latency > 3000ms
          const errRate = total >= 5 ? errors / total : 0;
          const avgNow = latencies.length ? latencies.reduce((a, b) => a + b, 0) / latencies.length : 0;
          if (errRate > 0.5 || (latencies.length >= 5 && avgNow > 3000)) {
            stopTest("Circuit Breaker kích hoạt (>50% lỗi hoặc latency >3000ms)!");
            updateUi("Circuit Breaker đã dừng bài test để bảo vệ target.");
            return;
          }
          updateUi();
        }
      };

      await Promise.all(Array.from({ length: conc }, () => worker()));
      if (state.loadTestRunning) {
        state.loadTestRunning = false;
        updateUi("Hoàn tất bài kiểm tra tải giới hạn.");
      }
    },
  });

  const btnStop = el("button", {
    type: "button",
    class: "btn btn-danger",
    text: "EMERGENCY STOP",
    onClick: () => stopTest("Đã dừng khẩn cấp bởi người dùng."),
  });

  clearAndAppend(
    host,
    el(
      "div",
      { class: "card stack-sm" },
      el("h3", { class: "section-title", text: "Authorized Bounded Load Tester (Safe Sandbox)" }),
      el("p", { class: "muted small-text", text: "Giới hạn cứng: Concurrency ≤ 10, RPS ≤ 20, Duration ≤ 30s, Allowlist Host + Circuit Breaker." }),
      el(
        "div",
        { class: "grid" },
        el("div", {}, el("label", { class: "field-label", text: "Target URL (Safe default /api/staging/echo)" }), targetIn),
        el("div", {}, el("label", { class: "field-label", text: "Owner Host Allowlist" }), allowHostIn)
      ),
      el(
        "details",
        { class: "card-details" },
        el("summary", { text: "Tùy chỉnh thông số tải (Mặc định: 2 workers • 5 RPS • 5s)" }),
        el(
          "div",
          { class: "grid" },
          el("div", {}, el("label", { class: "field-label", text: "Concurrency (1-10)" }), concIn),
          el("div", {}, el("label", { class: "field-label", text: "Rate Cap RPS (1-20)" }), rpsIn),
          el("div", {}, el("label", { class: "field-label", text: "Duration sec (1-30)" }), durIn)
        )
      ),
      el("label", { class: "check-label" }, authChk, el("span", { text: "Tôi xác nhận sở hữu / được phép kiểm thử tải lên host trong allowlist." })),
      el("div", { class: "row-wrap" }, btnStart, btnStop),
      el("div", { class: "progress-track" }, progFill),
      statusLine,
      metricsLine
    )
  );
}

// ==================== AUTH 401, TERMUX HANDOFF & HOST DIAGNOSTICS ====================
function encodeBridgePayload(action, target, summary) {
  const payload = JSON.stringify({
    action,
    ts: Date.now(),
    target: String(target || "").slice(0, 140),
    summary: String(summary || "").slice(0, 220),
  });
  return b64EncodeUtf8(payload).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/g, "");
}

async function renderDiagnosticsSection() {
  const host = $("secDiag");
  if (!host) return;
  clearAndAppend(host, el("div", { class: "card muted", text: "Đang chẩn đoán Auth 401, Termux Bridge & Host..." }));
  const diag = await apiFetch("/api/diagnostics/auth", { skipAuthHandler: true }).catch((e) => ({ error: e.message }));
  const metrics = await apiFetch("/api/system/host-metrics", { skipAuthHandler: true }).catch((e) => ({ error: e.message, status: e.status }));

  const runtimeNodes = [];
  if (metrics && metrics.runtimes) {
    for (const [name, info] of Object.entries(metrics.runtimes)) {
      runtimeNodes.push(
        el("span", {
          class: `badge ${info.available ? "badge-ok" : ""}`,
          text: `${name}: ${info.available ? "READY" : "NOT INSTALLED"}`,
        })
      );
    }
  }

  const termuxCmdIn = el("input", {
    type: "text",
    class: "mono",
    value: state.pendingTermuxCmd || "vuz doctor --json",
    placeholder: "Lệnh Termux / Vuz CLI...",
  });
  const presets = [
    ["Doctor JSON", "vuz doctor --json"],
    ["Diag", "vuz --diag"],
    ["AI Kit Status", "vuz --kit-status"],
    ["Termux-X11", "vuz --x11-status"],
    ["Start Local Server", "cd ~/VuzTool-v2.1/vuz-backend && python3 vuz_server.py --host 127.0.0.1 --port 8787"],
  ];
  const presetRail = el(
    "div",
    { class: "chip-rail" },
    ...presets.map(([lbl, cmd]) =>
      el("button", {
        type: "button",
        class: "chip",
        text: lbl,
        onClick: () => {
          termuxCmdIn.value = cmd;
          state.pendingTermuxCmd = cmd;
        },
      })
    )
  );
  const deepLinkUrl = () => `vuztool://bridge?payload=${encodeBridgePayload("open_ultra_hub", termuxCmdIn.value.trim(), "Handoff from Vuz Local Web Portal")}`;
  const btnCopyCmd = el("button", {
    type: "button",
    class: "btn btn-sm btn-primary",
    text: "Sao chép lệnh",
    onClick: async () => {
      try {
        await navigator.clipboard.writeText(termuxCmdIn.value);
        showToast("Đã sao chép lệnh Termux!", "ok");
      } catch {
        showToast("Hãy chọn và copy trực tiếp ô lệnh phía trên", "info");
      }
    },
  });
  const btnAndroidBridge = el("button", {
    type: "button",
    class: "btn btn-sm btn-violet",
    text: "Mở Android Bridge (Deep Link)",
    onClick: () => {
      window.location.href = deepLinkUrl();
    },
  });

  clearAndAppend(
    host,
    el(
      "div",
      { class: "card stack-sm" },
      el("h3", { class: "section-title", text: "Termux Bridge Mobile Handoff & Deep Link" }),
      el("p", { class: "muted small-text", text: "Chọn nhanh lệnh Termux/Server để chạy hoặc đẩy Deep Link về APK Vz Tool trên điện thoại." }),
      presetRail,
      termuxCmdIn,
      el("div", { class: "row-wrap" }, btnCopyCmd, btnAndroidBridge)
    ),
    el(
      "div",
      { class: "card stack-sm" },
      el(
        "div",
        { class: "row-between" },
        el("h3", { class: "section-title", text: "HTTP 401 & HTTPS Auth Diagnostic" }),
        el("button", { type: "button", class: "btn btn-sm btn-primary", text: "Chạy lại", onClick: () => renderDiagnosticsSection() })
      ),
      el("pre", { class: "pre-box mono", text: JSON.stringify(diag, null, 2) })
    ),
    el(
      "div",
      { class: "card stack-sm" },
      el("h3", { class: "section-title", text: "Host Runtime Capabilities (Read-Only Probe)" }),
      runtimeNodes.length ? el("div", { class: "row-wrap" }, ...runtimeNodes) : null,
      el("pre", { class: "pre-box mono", text: JSON.stringify(metrics, null, 2) })
    )
  );
}

// ==================== BOOTSTRAP ====================
async function loadPortal() {
  try {
    const h = await apiFetch("/api/health", { skipAuthHandler: true }).catch(() => null);
    if (h && $("emergencyBanner")) {
      $("emergencyBanner").classList.toggle("hidden", !h.emergency_locked);
      if (h.emergency_locked) {
        $("emergencyBannerDesc").textContent = "Hệ thống đang ở chế độ Khóa Khẩn Cấp (chỉ Super Admin được phép đăng nhập/ghi).";
      }
    }
    const me = await apiFetch("/api/me", { skipAuthHandler: true });
    showMode("portal");
    renderMe(me);
    renderQuickChips();
    renderSidebarAndNav();
    const [camps, pls] = await Promise.all([apiFetch("/api/campaigns"), apiFetch("/api/plugins")]);
    renderCampaigns(camps.campaigns);
    renderPlugins(pls.plugins);
  } catch (err) {
    if (err.code === "LOCAL_TOKEN_REQUIRED" || err.code === "LOCAL_TOKEN_EXPIRED") {
      showMode("unlock");
    } else {
      showMode("auth");
    }
  }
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

if ($("btnToggleSidebar")) {
  $("btnToggleSidebar").addEventListener("click", () => {
    state.sidebarCollapsed = !state.sidebarCollapsed;
    localStorage.setItem(SIDEBAR_STORAGE_KEY, state.sidebarCollapsed ? "1" : "0");
    renderSidebarAndNav();
  });
}

if ($("portalQuickSearch")) {
  $("portalQuickSearch").addEventListener("input", () => {
    renderQuickChips();
    renderSidebarAndNav();
  });
}

$("btnUnlockLocal").addEventListener("click", async () => {
  try {
    await unlockLocalToken($("inLocalToken").value);
    showToast("Đã mở khóa phiên cục bộ!", "ok");
    await loadPortal();
  } catch (e) {
    showToast(e.message, "error");
  }
});

$("btnLogin").addEventListener("click", async () => {
  try {
    await apiFetch("/api/auth/login", {
      method: "POST",
      skipAuthHandler: true,
      body: JSON.stringify({
        username: $("inUser").value.trim(),
        password: $("inPass").value,
        device_id: $("inDev").value.trim() || "WEB-PORTAL-01",
      }),
    });
    showToast("Đăng nhập thành công!", "ok");
    await loadPortal();
  } catch (e) {
    showToast(e.message, "error");
  }
});

$("btnReg").addEventListener("click", async () => {
  try {
    const r = await apiFetch("/api/auth/register", {
      method: "POST",
      skipAuthHandler: true,
      body: JSON.stringify({
        username: $("inUser").value.trim(),
        password: $("inPass").value,
        device_id: $("inDev").value.trim() || "WEB-PORTAL-01",
      }),
    });
    showToast("Đăng ký thành công!", "ok");
    if (Array.isArray(r.recovery_codes)) {
      $("payBox").textContent = `Recovery codes: ${r.recovery_codes.join(", ")}`;
    }
    await loadPortal();
  } catch (e) {
    showToast(e.message, "error");
  }
});

$("btnLogout").addEventListener("click", async () => {
  try {
    await apiFetch("/api/auth/logout", { method: "POST", body: "{}", skipAuthHandler: true });
  } catch {
    // ignore
  }
  showMode("auth");
});

$("btnRedeem").addEventListener("click", async () => {
  try {
    const r = await apiFetch("/api/license/redeem", {
      method: "POST",
      body: JSON.stringify({ code: $("inRedeem").value.trim(), device_id: $("inDev").value.trim() || "WEB-PORTAL-01" }),
    });
    showToast(`Activated: ${r.plan_code}`, "ok");
    await loadPortal();
  } catch (e) {
    showToast(e.message, "error");
  }
});

$("btnCreatePay").addEventListener("click", async () => {
  try {
    const r = await apiFetch("/api/payments/bank-transfer", {
      method: "POST",
      body: JSON.stringify({ plan_code: $("selPlan").value }),
    });
    clearAndAppend(
      $("payBox"),
      el("span", { class: "badge badge-warn", text: r.transfer_ref }),
      " ",
      el("span", { class: "mono", text: `${r.amount_vnd} VND` })
    );
    await loadPortal();
  } catch (e) {
    showToast(e.message, "error");
  }
});

$("btnVerifyLic").addEventListener("click", async () => {
  try {
    await apiFetch("/api/license/verify", {
      method: "POST",
      body: JSON.stringify({ device_id: $("inDev").value.trim() || "WEB-PORTAL-01", client_clock_ms: Date.now() }),
    });
    showToast("Ed25519 Offline Grace refreshed!", "ok");
    await loadPortal();
  } catch (e) {
    showToast(e.message, "error");
  }
});

$("btnTransferDev").addEventListener("click", async () => {
  try {
    await apiFetch("/api/license/transfer", {
      method: "POST",
      body: JSON.stringify({ device_id: $("inDev").value.trim() || "WEB-PORTAL-01" }),
    });
    showToast("Transferred device binding!", "ok");
    await loadPortal();
  } catch (e) {
    showToast(e.message, "error");
  }
});

configureApiClient({
  onUnauthorized: () => showMode("auth"),
  onLocalTokenRequired: () => showMode("unlock"),
});

loadPortal();
