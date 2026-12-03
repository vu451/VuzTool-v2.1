window.VuzWeb = (() => {
  const esc = (s) => String(s ?? "").replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", "\"": "&quot;", "'": "&#39;" }[c]));
  const toast = (msg) => {
    const el = document.getElementById("toast");
    if (!el) return;
    el.textContent = msg;
    el.classList.remove("hidden");
    clearTimeout(window.__toastTimer);
    window.__toastTimer = setTimeout(() => el.classList.add("hidden"), 4000);
  };
  const tokenKey = "vuz_access_token";
  const rtKey = "vuz_refresh_token";
  const getToken = () => localStorage.getItem(tokenKey) || "";
  const setSession = (bundle) => {
    if (bundle.access_token) localStorage.setItem(tokenKey, bundle.access_token);
    if (bundle.refresh_token) localStorage.setItem(rtKey, bundle.refresh_token);
  };
  const clearSession = () => {
    localStorage.removeItem(tokenKey);
    localStorage.removeItem(rtKey);
  };
  async function api(path, opts = {}) {
    const headers = Object.assign({ "Content-Type": "application/json" }, opts.headers || {});
    const tok = getToken();
    if (tok) headers["Authorization"] = `Bearer ${tok}`;
    const res = await fetch(path, Object.assign({}, opts, { headers }));
    const json = await res.json().catch(() => ({ ok: false, error: `HTTP ${res.status}` }));
    if (!res.ok) throw new Error(json.error || `HTTP ${res.status}`);
    return json;
  }
  const logoSvg = `<svg width="32" height="32" viewBox="0 0 108 108" xmlns="http://www.w3.org/2000/svg"><rect width="108" height="108" rx="22" fill="#060910"/><path fill="#00E5FF" d="M49,14 L59,14 L61,21 A33,33 0 0,1 69,24 L75,19 L82,26 L77,32 A33,33 0 0,1 81,40 L88,42 L88,52 L81,54 A33,33 0 0,1 77,62 L82,68 L75,75 L69,70 A33,33 0 0,1 61,73 L59,80 L49,80 L47,73 A33,33 0 0,1 39,70 L33,75 L26,68 L31,62 A33,33 0 0,1 27,54 L20,52 L20,42 L27,40 A33,33 0 0,1 31,32 L26,26 L33,19 L39,24 A33,33 0 0,1 47,21 Z M54,28 A19,19 0 1,0 54,66 A19,19 0 1,0 54,28 Z"/><path fill="#7C3AED" d="M34,34 L45,34 L54,59 L63,34 L74,34 L59,74 L49,74 Z"/></svg>`;
  return { esc, toast, api, getToken, setSession, clearSession, logoSvg };
})();
