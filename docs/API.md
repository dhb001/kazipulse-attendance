# HTTP API (Apps Script web app)

Deploy the Apps Script project as a web app:

- **Execute as:** Me
- **Who has access:** Anyone

All calls are HTTPS `POST` with `Content-Type: application/json` and body
`{ "action": "...", ... }`. The only `GET` call is a status check
(`GET ?action=status` or no parameter); any other action over GET returns
`METHOD_NOT_ALLOWED`.

Success responses are `{"ok": true, ...}`. Errors are
`{"ok": false, "error": {"code": "CODE", "message": "Human text"}}`.
Malformed JSON returns `BAD_REQUEST`.

Common error codes: `BAD_REQUEST`, `METHOD_NOT_ALLOWED`, `AUTH_REQUIRED`,
`SESSION_EXPIRED`, `SESSION_REVOKED`, `ACCOUNT_DISABLED`, `FORBIDDEN`,
`INVALID_INPUT`, `INVALID_USERNAME`, `INVALID_PIN`, `INVALID_ROLE`,
`INVALID_CREDENTIALS`, `TOO_MANY_ATTEMPTS`, `UNKNOWN_WORKER`,
`INACTIVE_WORKER`, `UNKNOWN_SITE`, `INACTIVE_SITE`, `INVALID_EVENT`,
`INVALID_TEMPLATE`, `CONSENT_REQUIRED`, `NOT_FOUND`, `USERNAME_TAKEN`, `LAST_OWNER`, `BUSY`,
`PAYROLL_DISABLED`, `INVALID_WEEK`, `EMPLOYEE_ID_TAKEN`, `SETUP_CODE_USED`,
`INVALID_SETUP_CODE`, `NOT_SETUP`, `ALREADY_SETUP`.

## Status

`POST { "action": "status" }` (or `GET`) →

```json
{
  "ok": true,
  "service": "KaziPulse",
  "apiVersion": 1,
  "time": "2026-12-24T00:00:00.000Z",
  "timezone": "Africa/Nairobi",
  "setupComplete": true,
  "companyName": "Mafundi Works"
}
```

`setupComplete` is `false` until `setup()` has created the spreadsheets.

## Bootstrap

`POST { "action": "bootstrap", "setupCode": "ABCD-EFGH", "companyName": "…",
"name": "Owner Name", "username": "owner", "pin": "123456",
"deviceId": "dev_…", "deviceName": "Pixel 6" }`

- Requires the one-time setup code printed by `setup()` (case/space/dash
  insensitive; compared by SHA-256 against the stored hash). A second call
  returns `SETUP_CODE_USED`.
- Validates username `^[a-z0-9][a-z0-9._-]{2,23}$` (lowercased) and 6-digit PIN.
- Creates the owner user (`usr_…`), signs in, and returns
  `{ ok, token, expiresAt, user, org }`. `org` is
  `{ name, currency, timezone }`.
- If setup was never run → `NOT_SETUP`.

## Login

`POST { "action": "login", "username": "…", "pin": "…", "deviceId": "…",
"deviceName": "…" }`

- Verifies PIN against the stored salted, 4,000-round SHA-256 hash in constant
  time. Unknown/disabled users are still hashed to reduce timing leaks.
- 8 failed attempts per username within 15 minutes → `TOO_MANY_ATTEMPTS`
  (cached).
- Returns `{ ok, token, expiresAt, user, org }` where `user` is
  `{ id, name, username, role, active, updatedAt }` and `org` is
  `{ name, timezone }` (currency comes with bootstrap / later syncs).
- Raw tokens are 64 lowercase hex chars; only `sha256(token)` is stored in the
  Master `Sessions` tab. Sessions expire after 45 days.

## Logout

`POST { "action": "logout", "token": "…" }` — revokes the token hash
(idempotent if already revoked/unknown). Returns `{ ok: true }`.

## Sync

`POST { "action": "sync", "token": "…", "eventsAfter": 0, "lastSyncAt": "",
"templatesKnown": { "wrk_…": "2026-…" }, "changes": { … } }`

Roles: any signed-in user. The server is authoritative for every change.

### `changes` inputs

| Key | Shape | Who may write |
| --- | --- | --- |
| `sites` | `[{ id, name, address, active }]` | owner/admin only (operators rejected `FORBIDDEN`) |
| `workers` | `[{ id, employeeId, name, phone, trade, dailyRate, overtimeRate, active, siteIds, consentAt, notes }]` | all roles may add/edit non-pay fields; only owner may set `dailyRate`/`overtimeRate`; only owner/admin may change `active` (archive/restore) |
| `templates` | `[{ workerId, vectors: [base64 ×1..5] }]` | all signed-in roles (enrollment) |
| `events` | `[{ id, workerId, siteId, type, at, timeSource?, method, note }]` | all roles for `FACE`; `MANUAL` owner/admin only |
| `voids` | `[{ id, reason }]` | owner/admin only |
| `workspaceSettings` | `{ companyName, currency, recognitionThreshold, defaultCamera, haptics, autoSync }` | owner/admin only |
| `payrollSettings` | `{ payrollEnabled, standardDailyMinutes, overtimeMultiplier }` | owner only |

Validation highlights:

- IDs match `[A-Za-z0-9_-]{6,64}`.
- Worker: `employeeId` required, 1–40 chars and unique case-insensitively
  across workers (`EMPLOYEE_ID_TAKEN` on duplicates); `name` required, 2–80
  chars; `phone` (mobile number) required, ≤ 40 chars with 7–15 digits;
  `trade` optional ≤ 60 chars; rates optional 0–100,000,000 (2 decimals);
  `siteIds` optional but every ID must exist; `notes` optional ≤ 500 chars.
- Template: worker must exist and have a nonblank `consentAt` (worker updates
  in the same sync are applied first; otherwise `CONSENT_REQUIRED`). Vector is
  base64 of 768 bytes = 192 little-endian float32 values, all finite, squared
  norm between 0.2 and 5.0. 1–5 vectors per template.
- Event: worker and site exist and are active; `type` is `IN` or `OUT`.
  Online `FACE` events sent with `timeSource: "SERVER"` ignore device `at` and
  are stamped with the server receipt time (internet time). Events with
  `timeSource` absent or `"DEVICE"` (offline scans) keep `at`, which must be
  epoch ms between 2020-01-01 and server now + 24 h. `MANUAL` entries always
  keep `at` and are stored as `"DEVICE"` even if the client sends `"SERVER"`.
  Duplicate event id is an idempotent success.
- Void: event must exist; already-voided is idempotent success.
- Workspace settings: `recognitionThreshold` clamped 0.40–0.85, `currency`
  3 letters, `defaultCamera` `back|front`.
- Payroll settings: `standardDailyMinutes` clamped 60–720,
  `overtimeMultiplier` clamped 1.0–3.0, `weekStart` fixed `monday`.
- Invalid items do **not** block valid items in the same request. Each failure
  is listed in `rejected`.

### Response

```json
{
  "ok": true,
  "action": "sync",
  "serverTime": "2026-12-24T00:00:00.000Z",
  "user": { "id": "usr_…", "name": "…", "username": "…", "role": "owner", "active": true, "updatedAt": "…" },
  "eventReset": false,
  "accepted": { "sites": 0, "workers": 1, "templates": 0, "events": 2, "voids": 0, "workspaceSettings": 0, "payrollSettings": 0 },
  "rejected": [ { "entity": "events", "id": "evt_…", "code": "INACTIVE_WORKER", "message": "…" } ],
  "workspace": {
    "org": { "name": "…", "currency": "KES", "timezone": "Africa/Nairobi", "publicSheetUrl": "https://docs.google.com/spreadsheets/d/…/edit?usp=sharing", "payrollSheetUrl": "https://… (owner only)" },
    "workspaceSettings": { "companyName": "…", "currency": "KES", "recognitionThreshold": 0.5, "defaultCamera": "back", "haptics": true, "autoSync": true },
    "sites": [ { "id": "site_…", "name": "…", "address": "…", "active": true, "updatedAt": "…" } ],
    "workers": [ { "id": "wrk_…", "employeeId": "EMP-001", "name": "…", "phone": "…", "trade": "…", "active": true, "siteIds": ["site_…"], "consentAt": "…", "notes": "", "updatedAt": "…", "dailyRate": 1500, "overtimeRate": 300 } ],
    "templatesMeta": { "wrk_…": "2026-…" },
    "events": [ { "seq": 1, "id": "evt_…", "workerId": "wrk_…", "workerName": "…", "trade": "…", "siteId": "site_…", "siteName": "…", "type": "IN", "at": 1798000000000, "timeSource": "SERVER", "method": "FACE", "note": "", "operatorId": "usr_…", "operatorName": "…", "deviceId": "dev_…", "voided": false, "voidedBy": "", "voidedAt": "", "voidReason": "", "createdAt": "…" } ],
    "cursor": 4,
    "payrollSettings": { "payrollEnabled": true, "standardDailyMinutes": 480, "overtimeMultiplier": 1.5, "weekStart": "monday" },
    "users": [ { "id": "usr_…", "name": "…", "username": "…", "role": "admin", "active": true, "updatedAt": "…" } ]
  },
  "templates": [ { "workerId": "wrk_…", "updatedAt": "…", "sampleCount": 3, "vectors": ["…"] } ]
}
```

- `dailyRate`/`overtimeRate` are omitted from `workers` for non-owners.
- `payrollSettings` and `users` are only included for owners.
- `org.payrollSheetUrl` is only included for owners.
- `eventReset` is `true` when `eventsAfter <= 0` or `eventsAfter > cursor`.
  On reset, events from the last 21 days (by `at` or `createdAt`) are returned.
  Otherwise events with `seq > eventsAfter` plus events voided since
  `lastSyncAt` are returned. Events are sorted by `seq`.
- `templates` are returned on reset or when the client's
  `templatesKnown[workerId]` differs from the server `updatedAt`.
- Public `Attendance` sheet rows are appended for each accepted new event; a
  void flips the public row status to `Voided`.
- `timeSource` is `"SERVER"` when the server stamped `at` at receipt (online
  scan) and `"DEVICE"` when the stored/validated device timestamp was kept
  (offline scan or manual entry). The response returns the canonical event
  `at` and `timeSource`, which clients apply to their local rows.

## Payroll

`POST { "action": "payroll", "token": "…", "weekStart": "2026-12-21" }`

- Owner only (`FORBIDDEN` otherwise). `weekStart` is optional (defaults to the
  current Monday in Africa/Nairobi) and must be a Monday in `YYYY-MM-DD`
  format, else `INVALID_WEEK`.
- If payroll is disabled in settings → `PAYROLL_DISABLED`.
- Computes the report with `PayrollCore.gs` and writes the private Payroll
  spreadsheet (`Rates` tab and an upserted weekly block in `Weekly Pay`).
- Response includes `{ ok, ...computed, standardDailyMinutes,
  overtimeMultiplier, payrollSheetUrl }` where `computed` is:
  `{ weekStart, weekEnd, currency, settings, generatedAt, rows, totals,
  excludedUnsalaried }`. See `PAYROLL.md` for rules and row fields.

## Upsert team user

`POST { "action": "upsertUser", "token": "…", "user": { "id": "usr_…",
"name": "…", "username": "…", "role": "owner|admin|operator",
"active": true, "pin": "123456" } }`

- Owner only (`FORBIDDEN` otherwise).
- `id` omitted → create (PIN required). With `id` → update; `pin` optional.
- Rejects duplicate usernames (`USERNAME_TAKEN`) and removing the last active
  owner (`LAST_OWNER`).
- Changing a PIN or deactivating an account revokes that user's sessions
  (the caller's own token is kept when changing their own PIN).
- Role changes take effect immediately for existing sessions; the next sync
  response's `user` field tells the app its new role.
- Returns `{ ok, users, user }` where `users` is the team list and `user` is
  the saved account.

## Apps Script editor helpers (not HTTP actions)

- `setup()` — run once from the editor to create the three spreadsheets and
  return the one-time setup code.
- `migrateWorkspace()` — idempotent schema upgrade for existing workspaces;
  adds the Master `Workers` `employeeId` header if missing and returns
  `{ ok, headerAdded, workersNeedingEmployeeId }` for workers still missing IDs.
- `rebuildPublicSheet()` — rebuild the public `Attendance` tab from Master.
- `regenerateSetupCode()` — issue a new one-time setup code.
- `setOwnerPin(username, newPin)` — recovery helper; rotates PIN and revokes
  that user's sessions.
- `dailyRollup_()` — trigger handler (19:00 Africa/Nairobi); logs a roll-up
  message and skips when payroll is disabled.
