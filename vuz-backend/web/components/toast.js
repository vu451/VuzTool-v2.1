import { el } from "./dom.js";

let toastRoot = null;

function ensureToastRoot() {
  if (toastRoot && document.body.contains(toastRoot)) return toastRoot;
  toastRoot = el("div", {
    id: "toastContainer",
    class: "toast-container",
    role: "status",
    "aria-live": "polite",
  });
  document.body.appendChild(toastRoot);
  return toastRoot;
}

export function showToast(message, variant = "info", durationMs = 4200) {
  const root = ensureToastRoot();
  const cls =
    variant === "error"
      ? "toast-item toast-item-error"
      : variant === "ok"
      ? "toast-item toast-item-ok"
      : "toast-item";
  const item = el(
    "div",
    { class: cls },
    el("span", { text: String(message || "") }),
    el("button", {
      type: "button",
      class: "btn btn-sm",
      "aria-label": "Close notification",
      text: "×",
      onClick: () => item.remove(),
    })
  );
  root.appendChild(item);
  while (root.children.length > 4) {
    root.firstElementChild.remove();
  }
  if (durationMs > 0) {
    setTimeout(() => {
      if (item.parentNode) item.remove();
    }, durationMs);
  }
}
