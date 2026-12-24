# Architecture

KaziPulse has two halves that talk over a single JSON endpoint:

1. **Android app** (`app/`) — offline-first face scanner, local SQLite cache,
   encrypted credential store, periodic sync.
2. **Google Apps Script web app + Google Sheets** (`backend/`) — authoritative
   roles, face templates, attendance log, public view-only register and
   owner-only payroll.

```
┌──────────────────────────── Android phone ────────────────────────────┐
│ Compose UI (Gate / People / Payroll / Activity / Settings)             │
│        │                                                               │
│ AppRepository ── LocalStore (SQLite: sites, workers, templates,        │
│        │          events, users, sync cursor, dirty flags)             │
│        │      └ SecureStore (AndroidKeyStore AES-256-GCM prefs:        │
│        │          cached account PIN hashes, session tokens, URL)      │
│        │                                                               │
│ FaceEngine: CameraX → ML Kit bundled face detector (landmarks) →       │
│   FaceGate quality gate → 5-point aligned 112×112 crop + mirror →      │
│   LiteRT MobileFaceNet (CPU, 2 threads) → flip-averaged 192-d emb      │
│        │                                                               │
│ AppRepository.logAttendance() → insert FACE event locally, queue sync  │
└──────────────────────────────┬─────────────────────────────────────────┘
                               │ HTTPS POST JSON {action,...}
                               ▼
┌────────────────────── Apps Script web app ─────────────────────────────┐
│ doPost → Auth (PIN hash, 64-hex bearer token hashed at rest)           │
│   sync: push sites/workers/templates/events/voids/settings, pull       │
│         canonical workspace snapshot + changed templates/events        │
│   payroll: owner-only weekly report + private sheet roll-up            │
│   upsertUser: owner-only team management                               │
└───────────────┬───────────────────────────────┬────────────────────────┘
                ▼                               ▼
   Master spreadsheet (private)        Payroll spreadsheet (private, owner)
   Sites, Workers, FaceTemplates,      Rates, Weekly Pay
   Users, Sessions, Events, Settings
                │
                ▼
   Public Attendance spreadsheet — view-only link, no faces/pay/phones
```

## Android modules

| Path | Responsibility |
| --- | --- |
| `core/Models.kt` | Immutable models: roles and capability flags, `AppUi`, workspace/payroll settings, `Site`, `Worker`, `FaceTemplate`, `AttendanceEvent`, payroll report, `LogOutcome`. |
| `core/Format.kt` | PIN hashing (`PinHasher`, 4,000 SHA-256 rounds over `salt:pin`, matches backend), IDs, base64 float32 vector codec, `PersonRules` (required employee ID/mobile validation), `TimeFmt` (Africa/Nairobi ISO week Monday–Sunday), `Money`, durations. |
| `data/ApiClient.kt` | `HttpURLConnection` JSON POST, URL normalisation, timeouts (15 s connect / 30 s read), redirect handling, friendly error codes. |
| `data/SecureStore.kt` | AES-256-GCM via AndroidKeyStore around the persisted auth blob (`kazipulse_secure`). |
| `data/Dto.kt` | JSON ↔ models for every API payload. Owner-only fields are omitted from uploads for non-owners and parsed only when present. |
| `data/LocalStore.kt` | SQLite (`kazipulse.db`, v3; v2 adds `workers.employee_id`, v3 adds `events.time_source`). Dirty flags / `synced` flags make the outbox durable. Snapshot application uses content fingerprints so a local edit made during an in-flight sync is preserved. |
| `data/AppRepository.kt` | Single state holder (`StateFlow<AppUi>`): bootstrap/sign-in/unlock, session epochs, sync, payroll, local mutations, in-flight event tracking. |
| `face/FaceMath.kt` | 5-point similarity alignment to the ArcFace 112×112 template, bilinear sampling, mirror batch, L2 normalisation, flip averaging, cosine, quality gate. |
| `face/FaceMatcher.kt` | Per-site eligible template index, sample-wise max cosine, margin and borderline confirm session, enrollment consistency checks. |
| `face/FaceEngine.kt` | CameraX frame bitmap → ML Kit detection → alignment → batched LiteRT inference. Single dedicated engine thread owns create → warm-up → infer → close. |
| `sync/SyncWorker.kt` | 15-minute periodic sync via WorkManager (network constrained, `KEEP`), skipped when locked, signed out or auto-sync off. |
| `ui/` | Compose Material 3 screens and shared `Components.kt`; brand tokens/typography in `ui/theme/Theme.kt`. |
| `KaziPulseApplication.kt` | DI-lite wiring, auto-lock 2 minutes after backgrounding. |

### Auth & session model (app)

- First run: **Setup workspace** (web app URL + one-time setup code + owner
  name/username/PIN) or **Sign in** (URL + username + PIN).
- Every profile keeps a local salted hash of its PIN (4,000 iterations) so
  unlocking works offline. If the profile has no token on this device, the PIN
  is verified online first.
- Tokens are scoped per user profile and stored inside the encrypted
  `SecureStore` blob; the backend stores only `sha256(token)`.
- `sessionEpoch` is bumped on lock, profile switch, sign-out, workspace reset
  and auth failure. Every in-flight sync/payroll request checks that epoch,
  the user and the workspace URL before committing anything, so a late response
  can never write into a different session.
- Auto-lock fires 2 minutes after the app leaves the foreground; UI state is
  cleared while the SQLite cache stays encrypted-at-rest only insofar as it is
  app-private storage (see `SECURITY_PRIVACY.md`).

### Face pipeline (app)

1. CameraX `ImageAnalysis` (640×480 target, `RGBA_8888`, `KEEP_ONLY_LATEST`)
   delivers frames on the engine's single thread.
2. `CameraFrames.toUprightBitmap` rotates the frame using its rotation degrees.
3. ML Kit bundled face detector (accurate mode, all landmarks, eye-open
   classification) finds the largest face.
4. `FaceGate` rejects frames before inference when face width < 22% of frame,
   |yaw| > 22°, |roll| > 22°, |pitch| > 20°, or both eyes closed (< 0.35).
5. Landmarks (eyes, nose base, mouth corners) drive a similarity transform to
   the ArcFace 5-point template. Both the aligned crop and its horizontal mirror
   are stacked into the batch-2 input, run once through MobileFaceNet, L2
   normalised separately, averaged and renormalised.
6. `MatchSession` scores eligible workers (active, assigned to the current site
   or to all sites, template present) by max cosine over their samples.
   Strong match (score ≥ threshold + 0.04 and margin ≥ 0.06) logs on the first
   frame; borderline matches need a second matching frame within 1.2 s.
   Ties closer than a 0.04 margin are rejected as ambiguous.
7. `logAttendance` decides IN/OUT from the worker's latest non-voided event,
   blocks an IN scan if the worker is open at another site, and enforces a
   20-second per-worker cooldown.

### Sync model

- Local changes carry `dirty = 1` (sites/workers/templates) or `synced = 0`
  (events) or `void_pending = 1` (voids) plus revision counters for settings.
- A sync snapshots dirty rows plus content fingerprints, marks events/voids
  in flight under `inFlightLock`, POSTs `{action:"sync", ...}`, applies the
  response in one SQLite transaction, then clears dirty flags only for rows
  that were not edited during the round trip.
- Events are append-only and idempotent by id. Voids are queued optimistically
  and rolled back if the server rejects them. Cursor + `lastSyncAt` drive
  incremental pulls; an invalid cursor triggers a 21-day reset.
- Online FACE events are marked `timeSource = "SERVER"` when auto-sync is on
  and Android reports validated internet; the server ignores device `at` and
  stamps its receipt time. Offline scans (or auto-sync off) use `"DEVICE"` and
  keep the phone timestamp, validated against 2020-01-01..server now + 24 h.
  Manual entries always use `"DEVICE"`. A sync that fails with `NETWORK`
  downgrades unsynced `SERVER` events to `DEVICE` so a retry keeps the original
  scan time. The response's canonical `at`/`timeSource` replace local rows.
- Templates require a worker with a nonblank `consentAt`; the server rejects
  without consent (`CONSENT_REQUIRED`), including when a worker update in the
  same sync was rejected. Existing Workers sheets get the `employeeId` header
  lazily on sync or via `migrateWorkspace()`.
- The server returns `user` on every sync so role changes and deactivation made
  on another device take effect on this device at the next sync.
- Rejected items are reported per entity and shown in the UI message bar; event
  rejections are marked `syncError` on the local row.

## Backend modules

| File | Responsibility |
| --- | --- |
| `Config.gs` | Constants, sheet/column names, defaults, API version. |
| `Utils.gs` | Hashing, random IDs, time helpers, text/rate sanitising, settings sanitising, public user mapping, JSON responses/errors. |
| `Auth.gs` | Username/PIN validation, users, sessions, bootstrap, login, logout, owner-only `upsertUser`, recovery helpers (`setOwnerPin`). |
| `Setup.gs` | `setup()` creates folder + three spreadsheets, headers, sharing, one-time code, trigger; `migrateWorkspace()` upgrades existing Workers header; `rebuildPublicSheet()`, `regenerateSetupCode()`. |
| `Sync.gs` | `handleSync_`: validated changes, role checks, public-log mirror, voids, settings, response snapshot. |
| `PayrollCore.gs` | Pure payroll calculation (unit-tested in Node). Rules live only here. |
| `Payroll.gs` | `handlePayroll_` owner-only report + private payroll sheet writer; `dailyRollup_` trigger. |
| `Code.gs` | `doGet` status / `doPost` routing. |

All handlers run under `LockService.getScriptLock()` (30 s tryLock) to avoid
interleaved read-modify-write on Sheets.
