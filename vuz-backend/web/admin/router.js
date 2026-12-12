export const TAB_DEFS = [
  { id: "overview", hash: "#overview", labelKey: "tabOverview", perms: ["monitoring.view"] },
  { id: "config", hash: "#config", labelKey: "tabConfig", perms: ["config.manage", "flags.manage"] },
  { id: "users", hash: "#users", labelKey: "tabUsers", perms: ["users.manage", "licenses.manage"] },
  { id: "payments", hash: "#payments", labelKey: "tabPayments", perms: ["payments.confirm", "codes.manage"] },
  { id: "plugins", hash: "#plugins", labelKey: "tabPlugins", perms: ["plugins.manage", "ota.manage"] },
  { id: "audit", hash: "#audit", labelKey: "tabAudit", perms: ["audit.view"] },
];

export function hasAnyPerm(user, perms) {
  if (!user) return false;
  if (user.role === "super_admin") return true;
  if (user.role !== "admin") return false;
  const userPerms = new Set(user.permissions || []);
  return perms.some((p) => userPerms.has(p));
}

export function getAllowedTabs(user) {
  return TAB_DEFS.filter((tab) => hasAnyPerm(user, tab.perms));
}

export function resolveRouteTab(allowedTabs) {
  const raw = (window.location.hash || "").replace(/^#/, "").trim().toLowerCase();
  const match = allowedTabs.find((tab) => tab.id === raw);
  if (match) return match.id;
  return allowedTabs.length ? allowedTabs[0].id : null;
}

export function navigateToTab(tabId) {
  const target = `#${tabId}`;
  if (window.location.hash !== target) {
    window.location.hash = target;
  }
}
