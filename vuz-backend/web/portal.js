import {
  apiFetch,
  applyTheme,
  configureApiClient,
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

function showMode(mode) {
  $("localUnlockCard").classList.toggle("hidden", mode !== "unlock");
  $("authCard").classList.toggle("hidden", mode !== "auth");
  $("portalView").classList.toggle("hidden", mode !== "portal");
  $("btnLogout").classList.toggle("hidden", mode !== "portal");
}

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

async function loadPortal() {
  try {
    const me = await apiFetch("/api/me", { skipAuthHandler: true });
    showMode("portal");
    renderMe(me);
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
