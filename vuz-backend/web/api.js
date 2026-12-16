/**
 * Shared HTTP API client using HttpOnly cookies, single-flight transparent 401 refresh,
 * AbortController timeouts, GET retry, idempotency keys on mutations, and local-token unlock.
 */

const ERROR_HINTS = {
  LOCAL_TOKEN_REQUIRED: "Máy chủ cục bộ yêu cầu mở khóa bằng X-Vuz-Session-Token.",
  LOCAL_TOKEN_EXPIRED: "Session token cục bộ đã hết hạn — hãy nhập token mới từ terminal.",
  UNAUTHORIZED: "Phiên đăng nhập đã hết hạn hoặc chưa đăng nhập.",
  TOKEN_EXPIRED: "Phiên đăng nhập đã hết hạn — vui lòng đăng nhập lại.",
  FORBIDDEN: "Tài khoản không có quyền thực hiện thao tác này.",
  SUPER_ADMIN_ONLY: "Chỉ Super Admin duy nhất mới được thực hiện thao tác này.",
  RATE_LIMITED: "Bạn gửi yêu cầu quá nhanh. Vui lòng đợi một lát rồi thử lại.",
  REPLAY_DETECTED: "Yêu cầu bị từ chối do trùng Nonce chống phát lại.",
  PAYLOAD_TOO_LARGE: "Dữ liệu gửi lên vượt quá giới hạn 1 MiB.",
  TOTP_REQUIRED: "Tài khoản Admin bật 2FA — vui lòng nhập mã TOTP 6 số.",
  INVALID_TOTP: "Mã TOTP 2FA không đúng hoặc đã hết hạn.",
  AUTHOR_BANNED: "Tác giả đã bị cấm gửi plugin do vi phạm chính sách.",
  PLUGIN_ID_CONFLICT: "ID plugin này thuộc về tác giả khác.",
  HASH_MISMATCH: "Kiểm tra toàn vẹn SHA-256 thất bại — file/manifest không khớp.",
  MAINTENANCE_LOCKED: "Hệ thống đang bật Khóa Khẩn Cấp (Chỉ Super Admin được thao tác).",
  ORIGIN_BLOCKED: "Yêu cầu bị chặn bởi kiểm tra Origin/CSRF.",
  INVALID_URL: "URL không hợp lệ hoặc bị chặn bởi bảo vệ SSRF.",
  RESTORE_FAILED: "Khôi phục bản sao lưu thất bại — giao dịch đã rollback an toàn.",
};

let authFailureHandler = null;
let localTokenHandler = null;
let refreshInFlight = null;

export function configureApiClient({ onUnauthorized, onLocalTokenRequired } = {}) {
  authFailureHandler = onUnauthorized || null;
  localTokenHandler = onLocalTokenRequired || null;
}

export function newIdempotencyKey() {
  if (typeof crypto !== "undefined" && typeof crypto.randomUUID === "function") {
    return crypto.randomUUID();
  }
  return `idem-${Date.now()}-${Math.random().toString(36).slice(2, 10)}`;
}

export function humanizeError(code, fallbackMessage) {
  return ERROR_HINTS[code] || fallbackMessage || "Yêu cầu thất bại.";
}

async function trySilentRefresh() {
  if (refreshInFlight) return refreshInFlight;
  refreshInFlight = (async () => {
    try {
      const res = await fetch("/api/auth/refresh", {
        method: "POST",
        headers: {
          "Content-Type": "application/json",
          "X-Requested-With": "VuzWebClient",
        },
        body: "{}",
        credentials: "same-origin",
      });
      return res.ok;
    } catch {
      return false;
    } finally {
      refreshInFlight = null;
    }
  })();
  return refreshInFlight;
}

export async function apiFetch(path, options = {}) {
  const method = (options.method || "GET").toUpperCase();
  const timeoutMs = Number(options.timeoutMs || 12000);
  const maxAttempts = method === "GET" ? 2 : 1;
  let lastErr = null;

  for (let attempt = 1; attempt <= maxAttempts; attempt += 1) {
    const controller = new AbortController();
    const timer = setTimeout(() => controller.abort(), timeoutMs);
    try {
      const headers = new Headers(options.headers || {});
      headers.set("X-Requested-With", "VuzWebClient");
      if (options.body !== undefined && !headers.has("Content-Type")) {
        headers.set("Content-Type", "application/json");
      }
      if (method !== "GET" && method !== "HEAD" && !headers.has("X-Idempotency-Key") && !options.skipIdempotency) {
        headers.set("X-Idempotency-Key", newIdempotencyKey());
      }

      const res = await fetch(path, {
        ...options,
        method,
        headers,
        credentials: "same-origin",
        signal: controller.signal,
      });

      const contentType = res.headers.get("content-type") || "";
      let payload = null;
      if (contentType.includes("application/json")) {
        payload = await res.json();
      } else {
        payload = await res.blob();
      }

      if (!res.ok) {
        const code = payload && typeof payload === "object" ? payload.code || "" : "";
        const rawErr = payload && typeof payload === "object" ? payload.error || "" : `HTTP ${res.status}`;
        const err = new Error(humanizeError(code, rawErr));
        err.status = res.status;
        err.code = code;

        if (res.status === 401 && (code === "LOCAL_TOKEN_REQUIRED" || code === "LOCAL_TOKEN_EXPIRED")) {
          if (typeof localTokenHandler === "function" && !options.skipLocalHandler) {
            localTokenHandler(err);
          }
          throw err;
        }

        const canAttemptRefresh =
          res.status === 401 &&
          !options._isRetryAfterRefresh &&
          !options.skipAutoRefresh &&
          !path.startsWith("/api/auth/") &&
          (code === "TOKEN_EXPIRED" || code === "UNAUTHORIZED");

        if (canAttemptRefresh) {
          const refreshed = await trySilentRefresh();
          if (refreshed) {
            return await apiFetch(path, { ...options, _isRetryAfterRefresh: true });
          }
        }

        if (res.status === 401 && typeof authFailureHandler === "function" && !options.skipAuthHandler) {
          authFailureHandler(err);
        }
        if (method === "GET" && res.status >= 500 && attempt < maxAttempts) {
          lastErr = err;
          continue;
        }
        throw err;
      }

      return payload;
    } catch (err) {
      if (err && err.name === "AbortError") {
        lastErr = new Error("Quá thời gian phản hồi từ máy chủ (timeout).");
      } else {
        lastErr = err;
      }
      const retryable = method === "GET" && (!err.status || err.status >= 500);
      if (!retryable || attempt >= maxAttempts) {
        throw lastErr;
      }
    } finally {
      clearTimeout(timer);
    }
  }
  throw lastErr || new Error("Network error");
}

export async function unlockLocalToken(token) {
  return apiFetch("/api/local/unlock", {
    method: "POST",
    body: JSON.stringify({ token: String(token || "").trim() }),
    skipLocalHandler: true,
    skipAuthHandler: true,
    skipIdempotency: true,
    skipAutoRefresh: true,
  });
}

export function getSavedTheme() {
  const t = localStorage.getItem("vuz_theme");
  return t === "light" || t === "dark" ? t : "dark";
}

export function applyTheme(theme) {
  const target = theme === "light" ? "light" : "dark";
  document.documentElement.setAttribute("data-theme", target);
  localStorage.setItem("vuz_theme", target);
  return target;
}

export function getSavedReduceMotion() {
  const saved = localStorage.getItem("vuz_reduce_motion");
  if (saved === "1") return true;
  if (saved === "0") return false;
  return typeof window !== "undefined" &&
    typeof window.matchMedia === "function" &&
    window.matchMedia("(prefers-reduced-motion: reduce)").matches;
}

export function applyReduceMotion(enabled) {
  const on = Boolean(enabled);
  if (on) {
    document.documentElement.setAttribute("data-reduce-motion", "true");
  } else {
    document.documentElement.removeAttribute("data-reduce-motion");
  }
  localStorage.setItem("vuz_reduce_motion", on ? "1" : "0");
  return on;
}
