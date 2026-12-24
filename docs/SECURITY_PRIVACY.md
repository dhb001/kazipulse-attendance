# Security and privacy

KaziPulse handles biometric templates, attendance records and (owner-only)
pay rates. This document states what is implemented, and what is not.

## Privacy commitments

- **Raw camera frames never leave the phone and are never stored.** Frames exist
  only in memory inside `FaceEngine`, are converted to a 192-float embedding,
  and are recycled. No image is written to disk, uploaded, logged or included
  in crash/telemetry data.
- **Only embeddings are uploaded.** 1–5 samples of 192 float32 values per
  worker are stored in the private Master `FaceTemplates` tab. The app sends
  templates during sync and keeps them locally in SQLite so scanning works
  offline.
- **Public Attendance sheet** contains only: Date, Time, Worker, Trade, Site,
  Action (`In`/`Out`), Method (`Face`/`Manual`), Recorded by, Status
  (`Recorded`/`Voided`), Event ID. It never contains faces, templates, pay
  rates, phone numbers, PINs or tokens. It is shared **anyone with link,
  view-only**.
- **Private sheets.** Master (sites, workers incl. employee ID, phone and
  rates, face templates, users incl. PIN hashes and salts, sessions, events,
  settings) and Payroll (rates, weekly pay) are never shared by `setup()`.
- **Required worker details.** Employee ID, full name and mobile number are
  required when adding/editing a worker and are validated on-device and by the
  Apps Script backend (employee IDs unique case-insensitively). They stay in
  the private Master sheet and device cache; the public Attendance sheet does
  not include employee IDs or phone numbers. Trade, notes, site assignment,
  rates and enrollment are optional.
- **Consent.** Face enrollment requires a recorded consent confirmation in the
  app before the first template is saved (`consentAt` on the worker), and the
  Apps Script backend rejects templates (`CONSENT_REQUIRED`) when the worker
  has no recorded `consentAt`. Enrollment also requires a valid employee ID,
  full name and mobile number.
- **No trackers.** No analytics, crash reporters, ad SDKs or remote fonts. Network
  calls go only to the configured Apps Script URL.
- **Backup exclusion.** Release build sets `allowBackup=false`,
  `fullBackupContent=false`, and `data_extraction_rules.xml` excludes the app's
  local data from cloud backup and device transfer.

## Roles and authorization

UI gating is convenience only. Apps Script is authoritative on every request.

| Capability | Owner | Admin | Operator |
| --- | --- | --- | --- |
| Clock IN/OUT (face) | yes | yes | yes |
| Add/edit people, enroll faces | yes | yes | yes |
| Archive/restore people | yes | yes | no |
| Sites (create/edit/close) | yes | yes | no (read-only) |
| Workspace settings (sensitivity, camera, haptics, auto-sync) | yes | yes | no (read-only) |
| Manual attendance entries | yes | yes | no |
| Void synced events | yes | yes | no |
| See pay rates / payroll report / private payroll sheet | yes | no | no |
| Payroll settings | yes | no | no |
| Team accounts (`upsertUser`) | yes | no | no |

Enforcement points:

- `backend/Sync.gs`: sites require owner/admin; worker `active` (archive or
  restore) requires owner/admin; `dailyRate`/`overtimeRate` only honoured for
  owner; `MANUAL` events owner/admin only; voids owner/admin only;
  `workspaceSettings` owner/admin only; `payrollSettings` owner only. Non-owner
  sync responses omit pay fields, payroll settings, team list and payroll URL.
- `backend/Auth.gs`: `upsertUser` requires owner; team list only returned to
  owner; sessions bound to the user and re-checked against the Users tab on
  every call (deactivated user → `ACCOUNT_DISABLED`, revoked → `SESSION_REVOKED`).
- `backend/Payroll.gs`: owner only.
- App-side: `AppRepository` re-checks roles before local mutations, and
  `ui/` hides owner/admin controls. Role changes propagate to signed-in devices
  through the `user` field on every sync response; if an account is deactivated,
  the device locks and clears cached sensitive data.

## Authentication and credentials

### PINs

- Exactly 6 digits, validated on both sides.
- Stored per user with a random 16-byte salt and 4,000 iterations of
  SHA-256 over UTF-8 `salt:pin` (backend and app compute the same value;
  cross-checked by unit tests).
- Verification uses constant-time comparison (`safeEquals_` server,
  `PinHasher.constantTimeEquals` app).
- Login attempts are limited to 8 failures per username per 15 minutes
  (Apps Script cache), returning `TOO_MANY_ATTEMPTS`.
- The app stores only the salted PIN hash for cached profiles, inside the
  Keystore-encrypted `SecureStore` blob, so offline unlock works without
  keeping the PIN.

### Session tokens

- 64 lowercase hex characters from `Utilities.getUuid()` ×2 / secure random.
- Server stores only `sha256(token)` in the Master `Sessions` tab with
  createdAt, expiresAt, revoked, deviceId, deviceName. Raw tokens never appear
  in the sheet.
- 45-day expiry. Logout revokes the token; a PIN change or account
  deactivation revokes that user's sessions. Owner can also run
  `setOwnerPin()` for recovery.

### Bootstrap code

- `setup()` generates a random one-time code (unambiguous alphabet, printed in
  the Apps Script log), stores only its SHA-256 hash, and marks it used on the
  first successful `bootstrap`. Subsequent bootstrap attempts return
  `SETUP_CODE_USED`.

### Device storage

- App auth state (accounts with PIN salts/hashes, per-user tokens, workspace
  URL, device id) is encrypted with AES-256-GCM using a non-exportable
  AndroidKeyStore key (`SecureStore`).
- Attendance cache (`kazipulse.db`), staged model file (`noBackupFilesDir`) and
  face templates are in the app's private data directory, protected by Android
  app sandboxing and (if enabled by the user/device) full-disk encryption.
  SQLite itself is not separately encrypted; do not rely on it against a
  rooted/compromised device.
- App auto-locks after 2 minutes in the background, clearing sensitive state
  from memory while keeping cached data for offline use after PIN unlock.

### Transport

- Release builds set `usesCleartextTraffic=false`; the app requires HTTPS web
  app URLs (only debug builds allow cleartext for local testing).
- `ApiClient` follows at most 5 redirects, uses 15 s connect / 30 s read
  timeouts and a KaziPulse user agent.
- Apps Script access should be deployed **Execute as: Me**, **Who has access:
  Anyone**; the URL is effectively public, so every action authenticates with
  the bearer token except `status`/`bootstrap`/`login` (which validates PIN +
  lockout).

## Session-integrity safeguards in the app

- `sessionEpoch` invalidates in-flight sync/payroll responses after lock,
  profile switch, sign-out, workspace reset or auth failure. A stale response
  can never repopulate SQLite or update another profile's UI.
- Unsynced events/voids are marked in flight atomically with the snapshot under
  the same lock used by undo/void, preventing a deleted-unsynced event from
  being resurrected by an in-flight request.
- Local rows edited (or faces re-enrolled) while a sync is in flight keep
  their dirty state via content fingerprints instead of being overwritten.
- The server validates every pushed change; rejected items are reported per
  entity and never silently dropped.

## Known limitations

- **No liveness / anti-spoofing in v1.** The scanner does not attempt to
  reject photos, videos, masks or screens. Do not claim that it does. Use
  supervised scanning if this matters for your threat model.
- A 6-digit PIN is the account secret; protect phones with a device lock and
  rotate PINs if a phone is lost. The owner can deactivate an account or
  change its PIN from Team accounts, which revokes sessions.
- Apps Script cache lockout is per-username and best-effort within Google's
  cache semantics.
- No field security audit or penetration test has been performed on this
  repository.
- The builder's own release keystore is kept outside the repo; anyone
  rebuilding for production should generate their own keystore and keep it
  backed up securely.
