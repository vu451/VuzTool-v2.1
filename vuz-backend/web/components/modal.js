import { el } from "./dom.js";

export function showConfirmModal({
  title,
  body,
  consequences = "",
  confirmText = "Xác nhận",
  cancelText = "Hủy",
  danger = false,
  inputLabel = "",
  inputPlaceholder = "",
  inputDefault = "",
  inputRequired = false,
  onConfirm,
}) {
  return new Promise((resolve) => {
    let settled = false;
    let inputEl = null;
    const prevFocus = document.activeElement;

    const cleanup = (result) => {
      if (settled) return;
      settled = true;
      document.removeEventListener("keydown", onKeyDown);
      backdrop.remove();
      if (prevFocus && typeof prevFocus.focus === "function") {
        prevFocus.focus();
      }
      resolve(result);
    };

    const onKeyDown = (ev) => {
      if (ev.key === "Escape") {
        cleanup({ confirmed: false, value: "" });
      }
    };

    if (inputLabel) {
      inputEl = el("input", {
        type: "text",
        placeholder: inputPlaceholder,
        value: inputDefault,
        required: inputRequired,
      });
    }

    const btnConfirm = el("button", {
      type: "button",
      class: danger ? "btn btn-danger" : "btn btn-primary",
      text: confirmText,
    });
    const btnCancel = el("button", {
      type: "button",
      class: "btn",
      text: cancelText,
      onClick: () => cleanup({ confirmed: false, value: "" }),
    });

    btnConfirm.addEventListener("click", async () => {
      const val = inputEl ? inputEl.value.trim() : "";
      if (inputEl && inputRequired && !val) {
        inputEl.focus();
        return;
      }
      btnConfirm.disabled = true;
      btnCancel.disabled = true;
      try {
        if (typeof onConfirm === "function") {
          await onConfirm(val);
        }
        cleanup({ confirmed: true, value: val });
      } catch (err) {
        btnConfirm.disabled = false;
        btnCancel.disabled = false;
        errBox.textContent = err?.message || "Action failed";
        errBox.classList.remove("hidden");
      }
    });

    const errBox = el("div", { class: "banner banner-danger hidden" });

    const card = el(
      "div",
      {
        class: "modal-card",
        role: "dialog",
        "aria-modal": "true",
        "aria-labelledby": "vuzModalTitle",
      },
      el("h3", { id: "vuzModalTitle", class: "modal-title", text: title }),
      el("p", { class: "muted", text: body }),
      consequences ? el("div", { class: "banner banner-warn small-text", text: consequences }) : null,
      inputEl
        ? el("div", { class: "stack-sm" }, el("label", { class: "field-label", text: inputLabel }), inputEl)
        : null,
      errBox,
      el("div", { class: "modal-actions" }, btnCancel, btnConfirm)
    );

    const backdrop = el("div", { class: "modal-backdrop" }, card);
    backdrop.addEventListener("click", (ev) => {
      if (ev.target === backdrop) cleanup({ confirmed: false, value: "" });
    });

    document.addEventListener("keydown", onKeyDown);
    document.body.appendChild(backdrop);
    if (inputEl) {
      inputEl.focus();
    } else {
      btnCancel.focus();
    }
  });
}
