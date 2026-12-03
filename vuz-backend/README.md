# Vuz Tool Unified Backend

## Quick Start (Zero External Dependencies)
```bash
cd vuz-backend
# 1. Initialize the single Super Admin account securely on server CLI:
python3 -m vuz_backend.cli init-super-admin --username supervuz --password "VuzSuper@2026!"

# 2. Start Unified Backend + Web Portals (http://127.0.0.1:8787):
python3 vuz_server.py --host 127.0.0.1 --port 8787
```

## Endpoints
- Web Portals: `/` (Overview), `/portal` (User Portal), `/admin` (Super Admin Control Center)
- Auth & Rotation: `POST /api/auth/register`, `POST /api/auth/login`, `POST /api/auth/refresh`, `POST /api/auth/logout`
- Licensing (Ed25519 Signed + Offline Grace + Anti-Rollback): `POST /api/license/verify`, `POST /api/license/redeem`, `POST /api/license/transfer`
- Payments & Campaigns: `POST /api/payments/bank-transfer`, `POST /api/payments/webhook` (`X-Bank-Signature`), `POST /api/campaigns/claim`
- Plugins & OTA: `GET/POST /api/plugins`, `GET /api/ota/latest?channel=Stable|Beta|Dev`
- Admin RBAC: `/api/admin/*` (Single Super Admin constraint enforced at SQLite index & API middleware)
