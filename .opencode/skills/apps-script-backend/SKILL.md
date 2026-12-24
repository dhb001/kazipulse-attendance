---
name: apps-script-backend
description: KaziPulse Google Apps Script + Google Sheets backend. Use when changing .gs files, sync/API payloads, spreadsheet tabs/headers, role enforcement, setup/deployment, clasp workflow, or backend tests under backend/.
---

# Apps Script backend

Sources live in `backend/` and are deployed as one bound-less Apps Script
project pointed at three spreadsheets created by `setup()`:

- `KaziPulse — Master (Private)`: Sites, Workers, FaceTemplates, Users,
  Sessions, Events, Settings
- `KaziPulse — Public Attendance`: shared view-only with link; tab `Attendance`
- `KaziPulse — Payroll (Private)`: Rates, Weekly Pay; never shared

## Files

| File | Responsibility |
| --- | --- |
| `Config.gs` | `KP` constants, sheet names/headers, defaults, validation clamps |
| `Utils.gs` | JSON responses, `apiError_`, SHA-256/PIN hashing, sanitizers, clocks |
| `Auth.gs` | bootstrap/login/logout/upsertUser, sessions, lockout, PIN/session recovery |
| `Setup.gs` | `setup()`, `rebuildPublicSheet()`, `regenerateSetupCode()`, triggers |
| `Sync.gs` | `handleSync_`: validation/application of changes + response snapshot |
| `PayrollCore.gs` | Pure weekly payroll computation (the only place pay rules live) |
| `Payroll.gs` | Owner-only `handlePayroll_`, spreadsheet rollup, `dailyRollup_` |
| `Code.gs` | `doGet` status / `doPost` JSON action router |
| `appsscript.json` | Web app manifest (timezone Africa/Nairobi, V8) |

## API contract

All actions are `POST` JSON `{action, ...}` → `{ok:true, ...}` or
`{ok:false, error:{code, message}}`. Actions: `status`, `bootstrap`, `login`,
`logout`, `sync`, `payroll`, `upsertUser`. Full shapes and role rules are in
`docs/API.md` — update it together with `backend/tests/integration.test.js`
and `app/src/test/.../DtoTest.kt` whenever a field changes.

Session tokens are 64 hex chars; only SHA-256(token) is stored in Sessions.
PINs are stored as `sha256` iterated 4000× over UTF-8 `salt:pin` with a random
16-byte hex salt. Usernames match `^[a-z0-9][a-z0-9._-]{2,23}$` (lowercased);
PINs are exactly six digits.

## Server-side authorization (must never regress)

- Sites writes: owner/admin only; operator attempts become `rejected` entries
  with code `FORBIDDEN`.
- Worker archive/restore (`active` changes): owner/admin only. Operators may
  add workers and edit non-pay fields; pay fields are ignored/preserved for
  non-owners.
- Workspace settings: owner/admin. Payroll settings, payroll action, team
  management: owner only.
- Events: operators can send FACE events only; MANUAL events rejected
  `FORBIDDEN`. Voids: owner/admin only.
- Sync responses expose pay rates and `payrollSheetUrl`/`users` only to owners;
  `workspaceSettings` and worker pay fields are omitted for non-owners.
- Every sync response includes top-level `user: publicUser_(auth.user)` so
  clients refresh cached role/name and learn when deactivated.
- `setup()` shares only the public spreadsheet file, as `ANYONE_WITH_LINK`
  with `VIEW`. Master and Payroll stay private. The one-time setup code is
  stored only as a SHA-256 hash.

## Testing and deployment

- Node 18+, no install step: `node --test backend/tests/*.test.js` (35 tests).
  `backend/tests/gas_mock.js` emulates SpreadsheetApp, CacheService,
  LockService, PropertiesService, DriveApp, Utilities, ContentService, triggers
  and a controllable `Date` (`env.clock.set/advance`). New `.gs` files are
  loaded via `backend/Config.gs` ordering — check `loadBackend()` file list if
  you add a file.
- Syntax-check every edited file:
  `node -e 'new (require("vm").Script)(require("fs").readFileSync(process.argv[1],"utf8"))' backend/File.gs`
- Deployment: copy `backend/.clasp.json.example` to `backend/.clasp.json`
  (gitignored, never commit script IDs), `clasp push`, run `setup()` once in
  the editor, deploy Web app (Execute as: Me; Access: Anyone) and use the
  `/exec` URL in the app.
