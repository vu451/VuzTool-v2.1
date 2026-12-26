// Vz Tool Cloud Bot - Cloudflare Worker (ES module)
// Telegram webhook + AI qua OpenRouter + ghép đôi với app bằng mã.
// Bindings: KV "VZ_KV". Secrets: BOT_TOKEN, WEBHOOK_SECRET, OPENROUTER_API_KEY, ADMIN_KEY.
// Vars: ALLOWED_CHAT_IDS, OPENROUTER_MODEL (mặc định openrouter/free), DAILY_LIMIT (40), TZ_OFFSET_H (7), SYSTEM_PROMPT.

const VERSION = "1.0.0";
const TG_LIMIT = 4096;
const HIST_MAX = 12;
const CLIP = 1500;
const STATE_TTL = 7 * 24 * 3600;
const MAX_DEVICES = 5;
const MAX_BODY = 16 * 1024;
const enc = new TextEncoder();

// ---------- tiện ích
const json = (obj, status = 200) =>
  new Response(JSON.stringify(obj), {
    status,
    headers: { "content-type": "application/json; charset=utf-8", "cache-control": "no-store" },
  });
const hex = (buf) => [...new Uint8Array(buf)].map((b) => b.toString(16).padStart(2, "0")).join("");
const sha256 = async (s) => new Uint8Array(await crypto.subtle.digest("SHA-256", enc.encode(String(s))));
const sha256hex = async (s) => hex(await sha256(s));
async function safeEq(a, b) {
  if (typeof a !== "string" || typeof b !== "string" || !a || !b) return false;
  const [x, y] = await Promise.all([sha256(a), sha256(b)]);
  let d = 0;
  for (let i = 0; i < 32; i++) d |= x[i] ^ y[i];
  return d === 0;
}
const b64url = (bytes) => {
  let s = "";
  for (const b of bytes) s += String.fromCharCode(b);
  return btoa(s).replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
};
const newToken = () => "vz_" + b64url(crypto.getRandomValues(new Uint8Array(32)));
const newCode = () => String(crypto.getRandomValues(new Uint32Array(1))[0] % 100000000).padStart(8, "0");
const fmtCode = (c) => c.slice(0, 4) + "-" + c.slice(4);
const clip = (s, n = CLIP) => String(s).slice(0, n);

function scrub(env, s) {
  for (const k of ["BOT_TOKEN", "OPENROUTER_API_KEY", "WEBHOOK_SECRET", "ADMIN_KEY", "KEY_SIGNING_SECRET", "KEY_PAGE_TOKEN"]) {
    if (env[k]) s = s.split(env[k]).join("***");
  }
  return s.replace(/\d{6,12}:[A-Za-z0-9_-]{30,}/g, "***");
}
function log(env, ...a) {
  console.log(scrub(env, a.map((x) => (x instanceof Error ? x.message : String(x))).join(" ")));
}

const allowedIds = (env) =>
  new Set(String(env.ALLOWED_CHAT_IDS || "").split(/[,\s;]+/).filter((x) => /^-?\d{3,20}$/.test(x)));
const dailyLimit = (env) => Math.max(1, parseInt(env.DAILY_LIMIT || "40", 10) || 40);
const modelId = (env) => env.OPENROUTER_MODEL || "openrouter/free";
const today = (env) => {
  const off = Number(env.TZ_OFFSET_H ?? 7);
  return new Date(Date.now() + off * 3600e3).toISOString().slice(0, 10);
};
const SYSTEM_DEFAULT =
  "Bạn là Vz Tool Bot, trợ lý thân thiện của người dùng. Mặc định trả lời bằng tiếng Việt, ngắn gọn, rõ ràng " +
  "(dùng ngôn ngữ người dùng đang viết nếu họ đổi). Không bịa thông tin; nếu không chắc hãy nói rõ. " +
  "Không yêu cầu hay lưu mật khẩu, token, khóa API.";

// ---------- Telegram
async function tg(env, method, payload) {
  const r = await fetch(`https://api.telegram.org/bot${env.BOT_TOKEN}/${method}`, {
    method: "POST",
    headers: { "content-type": "application/json" },
    body: JSON.stringify(payload),
  });
  let data = null;
  try { data = await r.json(); } catch { /* bỏ qua */ }
  if (!r.ok || !data || !data.ok) throw new Error(`telegram ${method}: ${(data && data.description) || r.status}`);
  return data.result;
}
async function sendText(env, chatId, text, extra = {}) {
  const t = String(text);
  for (let i = 0; i < Math.max(t.length, 1); i += TG_LIMIT) {
    await tg(env, "sendMessage", { chat_id: chatId, text: t.slice(i, i + TG_LIMIT), ...(i === 0 ? extra : {}) });
  }
}
const MENU = {
  reply_markup: {
    inline_keyboard: [
      [{ text: "🧹 Xóa ngữ cảnh", callback_data: "reset" }, { text: "🔗 Mã ghép đôi", callback_data: "pair" }],
      [{ text: "📱 Thiết bị", callback_data: "devices" }, { text: "📊 Hạn mức AI", callback_data: "quota" }],
    ],
  },
};
const HELP =
  "🤖 Vz Tool Bot\nNhắn tin bình thường để trò chuyện với AI.\n\n" +
  "/menu - nút bấm nhanh\n/ping - kiểm tra sống\n/pair - tạo mã ghép đôi với app\n/devices - xem thiết bị đã ghép\n" +
  "/unpair <mã ngắn|all> - thu hồi thiết bị\n/reset - xóa ngữ cảnh hội thoại\n/model - model và hạn mức hôm nay";

// ---------- trạng thái hội thoại (1 key / chat => 1 lần ghi KV / lượt)
async function getState(env, chatId) {
  const st = (await env.VZ_KV.get(`chat:${chatId}`, "json")) || {};
  const day = today(env);
  if (st.day !== day) return { day, n: 0, h: Array.isArray(st.h) ? st.h : [] };
  return { day, n: st.n || 0, h: Array.isArray(st.h) ? st.h : [] };
}
const putState = (env, chatId, st) =>
  env.VZ_KV.put(`chat:${chatId}`, JSON.stringify(st), { expirationTtl: STATE_TTL });

// ---------- AI (OpenRouter)
class AIError extends Error {
  constructor(kind, msg) { super(msg); this.kind = kind; }
}
async function callOpenRouter(env, history, text) {
  const messages = [
    { role: "system", content: env.SYSTEM_PROMPT || SYSTEM_DEFAULT },
    ...history,
    { role: "user", content: clip(text, 2000) },
  ];
  const ctrl = new AbortController();
  const timer = setTimeout(() => ctrl.abort(), 25000);
  let r;
  try {
    r = await fetch("https://openrouter.ai/api/v1/chat/completions", {
      method: "POST",
      headers: {
        Authorization: `Bearer ${env.OPENROUTER_API_KEY}`,
        "content-type": "application/json",
        "X-Title": "Vz Tool Bot",
      },
      body: JSON.stringify({ model: modelId(env), messages, max_tokens: 700, temperature: 0.7 }),
      signal: ctrl.signal,
    });
  } catch (e) {
    throw new AIError(e && e.name === "AbortError" ? "timeout" : "network", "không gọi được OpenRouter");
  } finally {
    clearTimeout(timer);
  }
  if (r.status === 429) throw new AIError("rate", "429");
  if (!r.ok) throw new AIError(r.status === 401 || r.status === 402 || r.status === 403 ? "auth" : "http", String(r.status));
  let j;
  try { j = await r.json(); } catch { throw new AIError("empty", "JSON lỗi"); }
  const content = j && j.choices && j.choices[0] && j.choices[0].message && j.choices[0].message.content;
  if (!content || !String(content).trim()) throw new AIError("empty", "rỗng");
  return String(content).trim();
}
const AI_ERR = {
  rate: "⏳ AI free đang quá tải hoặc hết hạn mức (OpenRouter free: khoảng 20 lượt/phút, 50 lượt/ngày). Thử lại sau ít phút.",
  timeout: "⌛ AI trả lời quá lâu. Thử lại nhé.",
  auth: "🔑 Khóa OpenRouter có vấn đề (sai/hết hạn). Kiểm tra OPENROUTER_API_KEY.",
  network: "📡 Không kết nối được AI lúc này.",
  empty: "🤔 AI trả về nội dung rỗng. Thử hỏi lại.",
  http: "⚠️ AI đang lỗi tạm thời. Thử lại sau.",
};
// Mỗi lần gọi (kể cả lỗi) tính vào hạn mức vì OpenRouter cũng tính lần lỗi; không tự retry.
async function runAI(env, chatId, text) {
  const limit = dailyLimit(env);
  if (!env.OPENROUTER_API_KEY) return { ok: false, reply: "⚠️ Chưa cấu hình OPENROUTER_API_KEY." };
  const st = await getState(env, chatId);
  if (st.n >= limit) return { ok: false, reply: `⏳ Hôm nay đã dùng hết ${limit} lượt AI (để dưới hạn mức miễn phí). Mai thử lại nhé.` };
  st.n++;
  let out;
  try {
    const reply = await callOpenRouter(env, st.h, text);
    st.h.push({ role: "user", content: clip(text) }, { role: "assistant", content: clip(reply) });
    st.h = st.h.slice(-HIST_MAX);
    out = { ok: true, reply };
  } catch (e) {
    log(env, "AI lỗi:", e.kind || "", e.message);
    out = { ok: false, reply: AI_ERR[e.kind] || AI_ERR.http };
  }
  await putState(env, chatId, st);
  return out;
}

// ---------- hành động dùng chung (lệnh, nút bấm)
const getDevs = async (env, chatId) => (await env.VZ_KV.get(`devs:${chatId}`, "json")) || [];
async function actPair(env, chatId) {
  const code = newCode();
  await env.VZ_KV.put(`pair:${code}`, JSON.stringify({ chat: String(chatId), ts: Date.now() }), { expirationTtl: 300 });
  return `🔗 Mã ghép đôi: ${fmtCode(code)}\nHiệu lực 5 phút, dùng 1 lần.\nNhập mã vào tab Bot > Cloud trong app Vuz Tool.\nĐừng chia sẻ mã này cho ai.`;
}
async function actDevices(env, chatId) {
  const list = await getDevs(env, chatId);
  if (!list.length) return "📱 Chưa có thiết bị nào. Gõ /pair để ghép.";
  return "📱 Thiết bị đã ghép:\n" + list.map((d) => `• ${d.name} [${d.h.slice(0, 6)}] ${new Date(d.ts).toISOString().slice(0, 10)}`).join("\n") +
    "\nThu hồi: /unpair <mã ngắn> hoặc /unpair all";
}
async function actUnpair(env, chatId, arg) {
  const list = await getDevs(env, chatId);
  const a = (arg || "").toLowerCase();
  if (!a) return "Dùng: /unpair <mã ngắn trong ngoặc []> hoặc /unpair all";
  let keep = list, gone = [];
  if (a === "all") { gone = list; keep = []; }
  else if (a.length >= 4) { gone = list.filter((d) => d.h.startsWith(a)); keep = list.filter((d) => !d.h.startsWith(a)); }
  if (!gone.length) return "Không tìm thấy thiết bị khớp.";
  for (const d of gone) await env.VZ_KV.delete(`dev:${d.h}`);
  await env.VZ_KV.put(`devs:${chatId}`, JSON.stringify(keep));
  return `✅ Đã thu hồi ${gone.length} thiết bị.`;
}
async function actReset(env, chatId) {
  const st = await getState(env, chatId);
  st.h = [];
  await putState(env, chatId, st);
  return "🧹 Đã xóa ngữ cảnh hội thoại.";
}
async function actQuota(env, chatId) {
  const st = await getState(env, chatId);
  return `📊 AI hôm nay: ${st.n}/${dailyLimit(env)} lượt\nModel: ${modelId(env)}`;
}

async function handleUpdate(env, upd) {
  const allowed = allowedIds(env);
  if (upd.callback_query) {
    const cq = upd.callback_query;
    const chatId = cq.message && cq.message.chat ? String(cq.message.chat.id) : null;
    tg(env, "answerCallbackQuery", { callback_query_id: cq.id }).catch(() => {});
    if (!chatId || !allowed.has(chatId)) return;
    const acts = { reset: actReset, pair: actPair, devices: actDevices, quota: actQuota };
    if (acts[cq.data]) await sendText(env, chatId, await acts[cq.data](env, chatId));
    return;
  }
  const msg = upd.message;
  if (!msg || typeof msg.text !== "string" || !msg.chat) return;
  const chatId = String(msg.chat.id);
  const text = msg.text.trim();
  const isCmd = text.startsWith("/");
  const parts = text.split(/\s+/);
  const cmd = isCmd ? parts[0].split("@")[0].toLowerCase() : "";

  if (cmd === "/start") {
    if (!allowed.size) {
      return sendText(env, chatId, `👋 Vz Tool Bot\nChat ID của bạn: ${chatId}\nĐặt số này vào biến ALLOWED_CHAT_IDS của Worker rồi Deploy lại.`);
    }
    if (!allowed.has(chatId)) return sendText(env, chatId, "⛔ Bạn không nằm trong danh sách được phép.");
    return sendText(env, chatId, "👋 Vz Tool Bot sẵn sàng. Nhắn gì đó để hỏi AI, hoặc /help.", MENU);
  }
  if (!allowed.has(chatId)) {
    if (isCmd) { log(env, "từ chối lệnh từ chat lạ"); return sendText(env, chatId, "⛔ Không có quyền."); }
    return; // tin thường từ người lạ: bỏ qua im lặng
  }
  switch (cmd) {
    case "/help": return sendText(env, chatId, HELP);
    case "/menu": return sendText(env, chatId, "Chọn nhanh:", MENU);
    case "/ping": {
      const lag = Math.max(0, Date.now() / 1000 - (msg.date || Date.now() / 1000));
      return sendText(env, chatId, `🏓 pong - trễ ~${lag.toFixed(1)}s - v${VERSION}`);
    }
    case "/pair": return sendText(env, chatId, await actPair(env, chatId));
    case "/devices": return sendText(env, chatId, await actDevices(env, chatId));
    case "/unpair": return sendText(env, chatId, await actUnpair(env, chatId, parts[1]));
    case "/reset": return sendText(env, chatId, await actReset(env, chatId));
    case "/model": return sendText(env, chatId, await actQuota(env, chatId));
    case "": break;
    default: return sendText(env, chatId, "Lệnh không rõ. Gõ /help.");
  }
  tg(env, "sendChatAction", { chat_id: chatId, action: "typing" }).catch(() => {});
  const res = await runAI(env, chatId, text);
  return sendText(env, chatId, res.reply);
}

// ---------- API cho app
async function authDevice(req, env) {
  const m = /^Bearer\s+(\S{20,200})$/.exec(req.headers.get("authorization") || "");
  if (!m) return null;
  const h = await sha256hex(m[1]);
  const rec = await env.VZ_KV.get(`dev:${h}`, "json");
  return rec ? { ...rec, h } : null;
}
async function readBody(req) {
  if (Number(req.headers.get("content-length") || 0) > MAX_BODY) return null;
  try {
    const t = await req.text();
    if (t.length > MAX_BODY) return null;
    const j = JSON.parse(t || "{}");
    return j && typeof j === "object" && !Array.isArray(j) ? j : null;
  } catch { return null; }
}
async function claimPair(req, env) {
  const ip = req.headers.get("cf-connecting-ip") || "unknown";
  const rlKey = `rl:${await sha256hex(ip)}`;
  const tries = parseInt((await env.VZ_KV.get(rlKey)) || "0", 10);
  if (tries >= 5) return json({ ok: false, error: "Thử quá nhiều lần, đợi 1 phút." }, 429);
  await env.VZ_KV.put(rlKey, String(tries + 1), { expirationTtl: 60 });
  const body = await readBody(req);
  if (!body) return json({ ok: false, error: "JSON không hợp lệ" }, 400);
  const code = String(body.code || "").replace(/\D/g, "");
  const name = clip(String(body.device_name || "Điện thoại").replace(/[\r\n\[\]]/g, " ").trim() || "Điện thoại", 40);
  if (code.length !== 8) return json({ ok: false, error: "Mã phải gồm 8 chữ số" }, 400);
  const rec = await env.VZ_KV.get(`pair:${code}`, "json");
  if (!rec) return json({ ok: false, error: "Mã sai hoặc đã hết hạn" }, 400);
  await env.VZ_KV.delete(`pair:${code}`);
  const list = await getDevs(env, rec.chat);
  if (list.length >= MAX_DEVICES) return json({ ok: false, error: `Tối đa ${MAX_DEVICES} thiết bị, hãy /unpair bớt.` }, 409);
  const token = newToken();
  const h = await sha256hex(token);
  const ts = Date.now();
  await env.VZ_KV.put(`dev:${h}`, JSON.stringify({ chat: rec.chat, name, ts }));
  list.push({ h, name, ts });
  await env.VZ_KV.put(`devs:${rec.chat}`, JSON.stringify(list));
  sendText(env, rec.chat, `✅ Đã ghép thiết bị "${name}" [${h.slice(0, 6)}].`).catch(() => {});
  return json({ ok: true, token, device_id: h.slice(0, 6), device_name: name });
}
// ---------- 24h rotating Link4m access keys (HMAC-SHA256, zero secret in APK)
const KEY_DAY_MS = 24 * 60 * 60 * 1000;
function currentCycle(nowMs = Date.now()) {
  const dayStart = Math.floor(nowMs / KEY_DAY_MS) * KEY_DAY_MS;
  const cycleId = new Date(dayStart).toISOString().slice(0, 10);
  return { cycleId, expiresAtMs: dayStart + KEY_DAY_MS };
}
function escHtml(s) {
  return String(s).replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", "\"": "&quot;", "'": "&#39;" }[c]));
}
async function deriveDailyKey(secret, tier, cycleId) {
  const k = await crypto.subtle.importKey("raw", enc.encode(secret), { name: "HMAC", hash: "SHA-256" }, false, ["sign"]);
  const sig = new Uint8Array(await crypto.subtle.sign("HMAC", k, enc.encode(`vuz-access-v1:${tier}:${cycleId}`)));
  const raw = hex(sig).toUpperCase().slice(0, 12);
  const prefix = tier === "pro" ? "VZP" : "VZ";
  return `${prefix}-${raw.slice(0, 4)}-${raw.slice(4, 8)}-${raw.slice(8, 12)}`;
}
function safeHttpsUrl(raw) {
  try {
    const u = new URL(String(raw || "").trim());
    return u.protocol === "https:" ? u.toString() : "";
  } catch {
    return "";
  }
}
async function bumpKeyStat(env, cycleId, field) {
  if (!env.VZ_KV) return;
  try {
    const k = `keystats:${cycleId}`;
    const cur = (await env.VZ_KV.get(k, "json")) || { ok: 0, fail: 0, standard: 0, pro: 0 };
    cur[field] = (cur[field] || 0) + 1;
    await env.VZ_KV.put(k, JSON.stringify(cur), { expirationTtl: 7 * 86400 });
  } catch { /* non-blocking telemetry */ }
}
async function handleVerifyAccessKey(req, env) {
  if (!env.KEY_SIGNING_SECRET) return json({ ok: false, error: "KEY_SIGNING_SECRET chưa cấu hình trên Worker" }, 503);
  const body = await readBody(req);
  const inputKey = body && typeof body.key === "string" ? body.key.trim().toUpperCase() : "";
  const tier = body && body.tier === "pro" ? "pro" : "standard";
  if (!inputKey || inputKey.length > 40) return json({ ok: false, error: "Thiếu key hoặc sai định dạng" }, 400);
  const { cycleId, expiresAtMs } = currentCycle();
  const expected = await deriveDailyKey(env.KEY_SIGNING_SECRET, tier, cycleId);
  if (await safeEq(inputKey, expected)) {
    await bumpKeyStat(env, cycleId, "ok");
    await bumpKeyStat(env, cycleId, tier);
    return json({ ok: true, tier, cycleId, expiresAtMs });
  }
  await bumpKeyStat(env, cycleId, "fail");
  return json({ ok: false, error: "Key sai hoặc đã hết hạn chu kỳ 24h" }, 403);
}
async function handleAccessKeyStats(env, url) {
  if (!env.ADMIN_KEY) return json({ ok: false, error: "ADMIN_KEY chưa cấu hình" }, 503);
  if (!(await safeEq(url.searchParams.get("k") || "", env.ADMIN_KEY))) return json({ ok: false, error: "sai khóa" }, 401);
  const { cycleId, expiresAtMs } = currentCycle();
  const stats = env.VZ_KV
    ? ((await env.VZ_KV.get(`keystats:${cycleId}`, "json")) || { ok: 0, fail: 0, standard: 0, pro: 0 })
    : { ok: 0, fail: 0, standard: 0, pro: 0 };
  return json({ ok: true, cycleId, expiresAtMs, stats });
}
async function handleGetKeyPortal(env) {
  const stdUrl = safeHttpsUrl(env.LINK4M_STANDARD_URL);
  const proUrl = safeHttpsUrl(env.LINK4M_PRO_URL);
  const { cycleId, expiresAtMs } = currentCycle();
  const expiryIso = new Date(expiresAtMs).toISOString().replace("T", " ").slice(0, 16) + " UTC";
  const stdBtn = stdUrl
    ? `<a class="btn primary" href="${escHtml(stdUrl)}" rel="noopener noreferrer">Vượt Link4m — Key Thường</a>`
    : `<div class="warn">Chưa cấu hình LINK4M_STANDARD_URL trên Worker.</div>`;
  const proBtn = proUrl
    ? `<a class="btn" href="${escHtml(proUrl)}" rel="noopener noreferrer">Vượt Link4m — Key Pro</a>`
    : `<div class="warn">Chưa cấu hình LINK4M_PRO_URL trên Worker.</div>`;
  const html = `<!doctype html><html lang="vi"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1">` +
    `<title>VZ Tool — Get Key 24h</title><style>` +
    `:root{color-scheme:dark}*{box-sizing:border-box}body{margin:0;min-height:100vh;display:flex;align-items:center;justify-content:center;background:#0B0E14;color:#F4F8FF;font-family:system-ui,-apple-system,sans-serif;padding:20px}` +
    `.wrap{max-width:440px;width:100%}.card{background:#12161F;border:1px solid #283142;border-radius:16px;padding:20px;margin-bottom:12px}` +
    `h1{font-size:20px;margin:0 0 6px}.sub{color:#9AA8BC;font-size:13px;margin:0;line-height:1.5}` +
    `h2{font-size:15px;margin:0 0 4px}.btn{display:block;text-align:center;text-decoration:none;margin-top:12px;padding:12px 16px;border-radius:12px;border:1px solid #283142;background:#191F2B;color:#F4F8FF;font-weight:600;font-size:14px}` +
    `.btn.primary{background:#E2E8F0;color:#0B0F17;border-color:#E2E8F0}.warn{margin-top:10px;padding:10px;border-radius:10px;background:#24190A;color:#FFBE55;font-size:12px}` +
    `.meta{text-align:center;color:#9AA8BC;font-size:12px;margin-top:8px}</style></head><body><div class="wrap">` +
    `<div class="card"><h1>VZ Tool · Get Key 24h</h1><p class="sub">Miễn phí qua Link4m. Nhập 1 lần, key tự đổi sau mỗi 24 giờ.</p></div>` +
    `<div class="card"><h2>1. Key Thường (Mở ứng dụng)</h2><p class="sub">Dùng để mở khóa truy cập ứng dụng VZ Tool trong 24 giờ.</p>${stdBtn}</div>` +
    `<div class="card"><h2>2. Key Pro (Tính năng nâng cao)</h2><p class="sub">Mở thêm DNS VPN, HUD, Vault không giới hạn và Termux Bridge.</p>${proBtn}</div>` +
    `<p class="meta">Chu kỳ ${escHtml(cycleId)} · Đổi mã lúc ${escHtml(expiryIso)}</p></div></body></html>`;
  return new Response(html, {
    status: 200,
    headers: { "content-type": "text/html; charset=utf-8", "cache-control": "no-store" },
  });
}
async function handleCurrentAccessKeys(env, url) {
  if (!env.ADMIN_KEY) return json({ ok: false, error: "ADMIN_KEY chưa cấu hình" }, 503);
  if (!(await safeEq(url.searchParams.get("k") || "", env.ADMIN_KEY))) return json({ ok: false, error: "sai khóa" }, 401);
  if (!env.KEY_SIGNING_SECRET) return json({ ok: false, error: "KEY_SIGNING_SECRET chưa cấu hình" }, 503);
  const { cycleId, expiresAtMs } = currentCycle();
  const [standardKey, proKey] = await Promise.all([
    deriveDailyKey(env.KEY_SIGNING_SECRET, "standard", cycleId),
    deriveDailyKey(env.KEY_SIGNING_SECRET, "pro", cycleId),
  ]);
  return json({ ok: true, cycleId, expiresAtMs, standardKey, proKey });
}
async function handleKeyPage(env, url) {
  if (!env.KEY_SIGNING_SECRET) return new Response("KEY_SIGNING_SECRET missing", { status: 503 });
  if (env.KEY_PAGE_TOKEN) {
    const provided = url.searchParams.get("t") || "";
    if (!(await safeEq(provided, env.KEY_PAGE_TOKEN))) {
      return new Response("Forbidden", { status: 403 });
    }
  }
  const tier = url.searchParams.get("tier") === "pro" ? "pro" : "standard";
  const { cycleId, expiresAtMs } = currentCycle();
  const key = await deriveDailyKey(env.KEY_SIGNING_SECRET, tier, cycleId);
  const title = tier === "pro" ? "VZ TOOL — Key Pro (24h)" : "VZ TOOL — Key Thường (24h)";
  const expiry = new Date(expiresAtMs).toISOString().replace("T", " ").slice(0, 16) + " UTC";
  const safeTitle = escHtml(title);
  const safeKey = escHtml(key);
  const safeExpiry = escHtml(expiry);
  const html = `<!doctype html><html lang="vi"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width,initial-scale=1"><title>${safeTitle}</title>` +
    `<style>body{margin:0;min-height:100vh;display:flex;align-items:center;justify-content:center;background:#070B14;color:#F4F8FF;font-family:system-ui,sans-serif;padding:20px}` +
    `.card{max-width:420px;width:100%;background:#111B2D;border:1px solid #24344D;border-radius:18px;padding:24px;text-align:center}` +
    `.key{font-family:ui-monospace,monospace;font-size:22px;font-weight:700;letter-spacing:1px;background:#0B1220;border:1px solid #168BFF;border-radius:12px;padding:14px;margin:16px 0;word-break:break-all;color:#36C5FF}` +
    `button{background:#168BFF;color:#04101F;border:0;border-radius:12px;padding:12px 20px;font-weight:700;font-size:15px;cursor:pointer;width:100%}` +
    `.meta{color:#91A4BE;font-size:13px;margin-top:12px}</style></head><body><div class="card">` +
    `<h2>${safeTitle}</h2><p class="meta">Dán mã này vào VZ Tool để mở khóa 24 giờ.</p>` +
    `<div class="key" id="k">${safeKey}</div>` +
    `<button onclick="navigator.clipboard.writeText(document.getElementById('k').innerText).then(()=>this.innerText='Đã sao chép!')">Sao chép Key</button>` +
    `<p class="meta">Chu kỳ đổi mới lúc: ${safeExpiry}</p></div></body></html>`;
  return new Response(html, {
    status: 200,
    headers: { "content-type": "text/html; charset=utf-8", "cache-control": "no-store" },
  });
}

async function apiRoute(req, env, path) {
  if (path === "/api/health") return json({ ok: true, name: "vz-cloud-bot", version: VERSION });
  if (path === "/api/access-key/verify") return req.method === "POST" ? handleVerifyAccessKey(req, env) : json({ ok: false, error: "method" }, 405);
  if (path === "/api/access-key/current") return req.method === "GET" ? handleCurrentAccessKeys(env, new URL(req.url)) : json({ ok: false, error: "method" }, 405);
  if (path === "/api/access-key/stats") return req.method === "GET" ? handleAccessKeyStats(env, new URL(req.url)) : json({ ok: false, error: "method" }, 405);
  if (req.method !== "POST" && req.method !== "GET") return json({ ok: false, error: "method" }, 405);
  if (path === "/api/pair/claim") return req.method === "POST" ? claimPair(req, env) : json({ ok: false, error: "method" }, 405);
  const dev = await authDevice(req, env);
  if (!dev) return json({ ok: false, error: "token sai hoặc đã bị thu hồi" }, 401);
  if (path === "/api/me" && req.method === "GET") {
    const st = await getState(env, dev.chat);
    return json({ ok: true, device: { name: dev.name, id: dev.h.slice(0, 6) }, model: modelId(env), quota: { used: st.n, limit: dailyLimit(env) } });
  }
  if (req.method !== "POST") return json({ ok: false, error: "method" }, 405);
  if (path === "/api/unpair") {
    await env.VZ_KV.delete(`dev:${dev.h}`);
    const list = (await getDevs(env, dev.chat)).filter((d) => d.h !== dev.h);
    await env.VZ_KV.put(`devs:${dev.chat}`, JSON.stringify(list));
    return json({ ok: true });
  }
  const body = await readBody(req);
  const text = body && typeof body.text === "string" ? body.text.trim() : "";
  if (!text) return json({ ok: false, error: "thiếu 'text'" }, 400);
  if (path === "/api/notify") {
    try { await sendText(env, dev.chat, clip(text, TG_LIMIT)); return json({ ok: true }); }
    catch (e) { log(env, e); return json({ ok: false, error: "Telegram từ chối tin nhắn" }, 502); }
  }
  if (path === "/api/ask") {
    const res = await runAI(env, dev.chat, text);
    return json({ ok: res.ok, reply: res.reply }, res.ok ? 200 : 502);
  }
  return json({ ok: false, error: "không có endpoint này" }, 404);
}

// ---------- router
async function setup(req, env, url) {
  if (!env.ADMIN_KEY) return json({ ok: false, error: "ADMIN_KEY chưa cấu hình" }, 503);
  if (!(await safeEq(url.searchParams.get("k") || "", env.ADMIN_KEY))) return json({ ok: false, error: "sai khóa" }, 401);
  const missing = ["BOT_TOKEN", "WEBHOOK_SECRET", "OPENROUTER_API_KEY"].filter((k) => !env[k]);
  if (missing.length) return json({ ok: false, error: "thiếu secret", missing }, 400);
  if (!env.VZ_KV) return json({ ok: false, error: "thiếu KV binding VZ_KV" }, 400);
  try {
    await tg(env, "setWebhook", {
      url: `${url.origin}/telegram`,
      secret_token: env.WEBHOOK_SECRET,
      allowed_updates: ["message", "callback_query"],
      max_connections: 10,
    });
    await tg(env, "setMyCommands", {
      commands: [
        { command: "menu", description: "Nút bấm nhanh" }, { command: "pair", description: "Mã ghép đôi với app" },
        { command: "devices", description: "Thiết bị đã ghép" }, { command: "reset", description: "Xóa ngữ cảnh" },
        { command: "model", description: "Model và hạn mức" }, { command: "help", description: "Trợ giúp" },
      ],
    });
    return json({ ok: true, webhook: `${url.origin}/telegram`, allowed_chat_ids: allowedIds(env).size });
  } catch (e) { log(env, e); return json({ ok: false, error: "setWebhook thất bại - kiểm tra BOT_TOKEN" }, 502); }
}

async function route(req, env, ctx) {
  const url = new URL(req.url);
  const path = url.pathname.replace(/\/+$/, "") || "/";
  if (path === "/") return json({ ok: true, name: "vz-cloud-bot", version: VERSION });
  if (path === "/getkey" && req.method === "GET") return handleGetKeyPortal(env);
  if (path === "/key-page" && req.method === "GET") return handleKeyPage(env, url);
  if (path === "/setup" && req.method === "GET") return setup(req, env, url);
  if (path === "/telegram" && req.method === "POST") {
    if (!env.WEBHOOK_SECRET) return json({ ok: false }, 503);
    if (!(await safeEq(req.headers.get("x-telegram-bot-api-secret-token") || "", env.WEBHOOK_SECRET))) return json({ ok: false }, 401);
    const upd = await readBody(req);
    if (upd) ctx.waitUntil(handleUpdate(env, upd).catch((e) => log(env, "handleUpdate:", e)));
    return new Response("ok");
  }
  if (path.startsWith("/api/")) return apiRoute(req, env, path);
  return json({ ok: false, error: "không có endpoint này" }, 404);
}

export default {
  async fetch(req, env, ctx) {
    try { return await route(req, env, ctx); }
    catch (e) { log(env, "lỗi:", e); return json({ ok: false, error: "lỗi máy chủ" }, 500); }
  },
};
