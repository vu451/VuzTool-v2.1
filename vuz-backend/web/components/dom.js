/**
 * Safe DOM helpers using textContent and explicit attributes only.
 */

export function el(tag, opts = {}, ...children) {
  const node = document.createElement(tag);
  if (opts && typeof opts === "object") {
    for (const [k, v] of Object.entries(opts)) {
      if (v === undefined || v === null) continue;
      if (k === "class" || k === "className") {
        node.className = String(v);
      } else if (k === "text") {
        node.textContent = String(v);
      } else if (k === "dataset" && typeof v === "object") {
        for (const [dk, dv] of Object.entries(v)) {
          if (dv !== undefined && dv !== null) node.dataset[dk] = String(dv);
        }
      } else if (k.startsWith("on") && typeof v === "function") {
        node.addEventListener(k.slice(2).toLowerCase(), v);
      } else if (k === "checked" || k === "disabled" || k === "selected" || k === "required") {
        node[k] = Boolean(v);
      } else if (k === "value") {
        node.value = String(v);
      } else {
        node.setAttribute(k, String(v));
      }
    }
  }
  appendChildren(node, children);
  return node;
}

export function appendChildren(parent, children) {
  for (const ch of children) {
    if (ch === null || ch === undefined || ch === false) continue;
    if (Array.isArray(ch)) {
      appendChildren(parent, ch);
    } else if (ch instanceof Node) {
      parent.appendChild(ch);
    } else {
      parent.appendChild(document.createTextNode(String(ch)));
    }
  }
}

export function clearAndAppend(container, ...children) {
  container.replaceChildren();
  appendChildren(container, children);
}

export function svgEl(tag, attrs = {}, ...children) {
  const ns = "http://www.w3.org/2000/svg";
  const node = document.createElementNS(ns, tag);
  for (const [k, v] of Object.entries(attrs)) {
    if (v !== undefined && v !== null) {
      node.setAttribute(k, String(v));
    }
  }
  for (const ch of children) {
    if (ch instanceof Node) {
      node.appendChild(ch);
    } else if (ch !== null && ch !== undefined) {
      node.appendChild(document.createTextNode(String(ch)));
    }
  }
  return node;
}

export function createBrandLogoSvg() {
  return svgEl(
    "svg",
    { viewBox: "0 0 32 32", width: "28", height: "28", "aria-hidden": "true" },
    svgEl("circle", { cx: "16", cy: "16", r: "13", fill: "none", stroke: "#00d8f5", "stroke-width": "2.2" }),
    svgEl("path", { d: "M16 2v4M16 26v4M2 16h4M26 16h4M6.1 6.1l2.8 2.8M23.1 23.1l2.8 2.8M25.9 6.1l-2.8 2.8M8.9 23.1l-2.8 2.8", stroke: "#8b5cf6", "stroke-width": "2", "stroke-linecap": "round" }),
    svgEl("path", { d: "M10.5 11.5L16 22.5L21.5 11.5", fill: "none", stroke: "#00d8f5", "stroke-width": "2.6", "stroke-linecap": "round", "stroke-linejoin": "round" })
  );
}

export function buildEmptyState(title, subtitle = "") {
  return el(
    "div",
    { class: "empty-state" },
    el("div", { class: "section-title", text: title }),
    subtitle ? el("div", { class: "muted small-text", text: subtitle }) : null
  );
}

export function buildErrorState(message, onRetry, retryLabel = "Thử lại") {
  return el(
    "div",
    { class: "error-state", role: "alert" },
    el("div", { class: "section-title", text: message }),
    typeof onRetry === "function"
      ? el("button", { type: "button", class: "btn btn-primary", text: retryLabel, onClick: onRetry })
      : null
  );
}

export function buildSkeleton(rows = 4) {
  const items = [];
  for (let i = 0; i < rows; i += 1) {
    items.push(el("div", { class: "skeleton-line" }));
  }
  return el("div", { class: "skeleton-stack", "aria-busy": "true" }, ...items);
}

export function buildPagination(pagination, onPage, labels = {}) {
  if (!pagination || pagination.total_pages <= 1) return null;
  const prevLbl = labels.prev || "← Trước";
  const nextLbl = labels.next || "Sau →";
  const infoText = `${pagination.page} / ${pagination.total_pages} (${pagination.total})`;
  return el(
    "div",
    { class: "pagination" },
    el("span", { class: "muted small-text", text: infoText }),
    el(
      "div",
      { class: "row-wrap" },
      el("button", {
        type: "button",
        class: "btn btn-sm",
        text: prevLbl,
        disabled: pagination.page <= 1,
        onClick: () => onPage(Math.max(1, pagination.page - 1)),
      }),
      el("button", {
        type: "button",
        class: "btn btn-sm",
        text: nextLbl,
        disabled: pagination.page >= pagination.total_pages,
        onClick: () => onPage(Math.min(pagination.total_pages, pagination.page + 1)),
      })
    )
  );
}
