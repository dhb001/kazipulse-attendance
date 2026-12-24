# KaziPulse

Face-only attendance for a Kenyan plumbing, electrical and construction
company. Workers clock IN/OUT with their face at a chosen site on a shared
Android phone; attendance lands in a public, view-only Google Sheet while
payroll stays owner-only in a private sheet. Built with Kotlin + Jetpack
Compose and a low-cost Google Apps Script + Google Sheets backend — no servers
to rent.

**Latest build:** `dist/kazipulse-1.0.0-release.apk` · 36,266,481 bytes ·
SHA-256 `a61b280585caed6b06853efed6220bd6a10ae32ee6f75285503100e1396d89d0`
· signed release (v2), minSdk 26 (Android 8.0+), arm64-v8a + armeabi-v7a.

## What it does

- **Gate (face clock):** CameraX → bundled ML Kit face detection → quality
  gate → 5-point ArcFace alignment → on-device LiteRT MobileFaceNet embedding
  (aligned crop + mirrored crop averaged, L2-normalised). Matches against
  enrolled templates for workers assigned to the active site. IN/OUT is
  automatic from the worker's last non-voided event: an open IN at another
  site blocks clocking until it is closed, and each worker has a 20 s
  cooldown. Strong matches log on the first good frame; borderline matches
  need a second matching frame inside 1.2 s. With auto-sync on and validated
  internet, scans are marked `timeSource=SERVER` and the backend stamps the
  attendance time at sync receipt (server/internet time); offline scans keep
  the phone's scan time (`timeSource=DEVICE`). Manual entries always keep
  their selected time; if an online-marked sync fails with a network error the
  app downgrades unsynced events to `DEVICE` so a later retry preserves the
  original scan time.
- **Enrollment:** 3 samples per worker, pairwise similarity check (≥ 0.45),
  consent checkbox on first enrollment, 1–5 samples stored per worker.
- **People & sites:** add/edit workers, assign workers to sites, enroll faces,
  archive/restore (owner/admin only), add/edit/close sites (owner/admin only).
  Registering a new employee requires **employee ID, full name and mobile
  number** (employee IDs must be unique); trade, notes, site assignment and
  owner pay rates are optional and labeled as such.
- **Activity:** unified log with filters (IN/OUT/manual/issues/voided), event
  detail, undo unsynced scans, void synced events with a reason (owner/admin),
  manual entries for paper sign-ins (owner/admin), retry/remove rejected
  synced changes.
- **Payroll (owner only):** weekly report (Monday–Sunday, Africa/Nairobi) with
  days worked, hours, overtime minutes, base pay, overtime pay, total pay and
  flags (`running`, `missing_out`, `long_shift`, `duplicate_in`,
  `unmatched_out`). The server writes rates and weekly pay into a private
  Payroll spreadsheet.
- **Offline-first:** scans and edits queue in SQLite and sync when online
  (debounced after edits, manual sync pill, and a 15-minute WorkManager job).
  Unlock works offline against the cached salted PIN hash; the app auto-locks
  after 2 minutes in the background.
- **Backend:** Google Apps Script web app (`doPost` JSON API) creates a
  private Master sheet, a view-only Public Attendance sheet and a private
  Payroll sheet. Roles, PINs, sessions, validation and payroll rules are
  enforced server-side.

## Roles

| Capability | Owner | Admin | Operator |
| --- | --- | --- | --- |
| Clock IN/OUT, view station log | yes | yes | yes |
| Add/edit/enroll people, undo own unsynced scan | yes | yes | yes |
| Archive/restore people, manage sites | yes | yes | no |
| Manual entries, void synced events | yes | yes | no |
| Workspace settings (sensitivity, camera, haptics, auto-sync) | yes | yes | no |
| Payroll report/settings, team accounts, pay rates | yes | no | no |

## Accuracy and privacy — what is actually measured

- **Measured:** on an LFW subset (80 identities, 860 images, detector YuNet,
  all faces detected), the bundled MobileFaceNet with 5-point alignment and
  flip-averaged embeddings reaches **99.884%** leave-one-out 1:N
  identification and **99.839%** with 3 enrollment samples. Verification at
  the app's default threshold 0.50: **TAR 98.52% / FAR 0.034%** (0.45:
  99.21% / 0.107%; 0.55: 97.22% / 0.008%). Plain centre crop drops 1:N to
  95.93% — alignment is essential. Evidence:
  `docs/benchmarks/lfw_mobilefacenet_aligned.json`, reproduce with
  `tools/face_benchmark.py`. See `docs/AI_ACCURACY.md`.
- **Caveats:** LFW is a lab dataset, not a field guarantee. The benchmark used
  YuNet; the app uses ML Kit detection. Lighting, pose, camera quality and
  aging affect real results. **On-device latency has not been measured on
  phones in this repo.**
- **No liveness/anti-spoofing in v1:** a photo or video shown to the camera is
  not rejected. Face enrollment requires the worker's consent checkbox;
  templates live only in the private Master sheet and on the phone.
- **Privacy:** raw camera frames never leave the phone or get stored — only a
  192-float embedding in memory and enrolled templates sync. The public
  Attendance sheet contains Date, Time, Worker, Trade, Site, Action, Method,
  Recorded by, Status, Event ID — no faces, pay or phone numbers. No
  trackers, ads, analytics or crash reporters; release builds disable
  cleartext traffic and backups (`docs/SECURITY_PRIVACY.md`).

## Repository layout

```
app/                  Android app (Kotlin + Jetpack Compose)
  src/main/java/com/kazipulse/attendance/
    core/             Models, PIN hashing, IDs, vector codec, time/number format
    data/             ApiClient, SecureStore (Keystore AES-GCM), Dto, LocalStore, AppRepository
    face/             FaceMath (alignment), FaceMatcher, FaceEngine (ML Kit + LiteRT)
    sync/             WorkManager periodic sync
    ui/               Theme, components, Auth, Gate, People, Enrollment, Activity, Payroll, Settings
  src/main/assets/mobilefacenet.tflite   bundled model (sha256 d8ba40c0…443b)
  src/test/           JVM unit tests (86)
backend/              Apps Script sources + Node test harness (38 tests)
docs/                 Architecture, API, payroll, setup, security/privacy, UX, testing, AI accuracy, notices
tools/                face_benchmark.py
dist/                 signed release APK
.opencode/            OpenCode config: rules, imported + project skills, reviewer/verifier agents
```

## Quick start

### Backend (Google Apps Script)

1. Create an Apps Script project and add every file from `backend/`
   (`Config.gs`, `Utils.gs`, `Auth.gs`, `Setup.gs`, `Sync.gs`,
   `PayrollCore.gs`, `Payroll.gs`, `Code.gs`, `appsscript.json`).
2. Run `setup()` once in the editor. It creates a `KaziPulse` Drive folder with
   the Master, Public Attendance (view-only link sharing) and Payroll
   spreadsheets, and logs a one-time setup code.
3. Deploy → New deployment → Web app: **Execute as: Me**, **Who has access:
   Anyone**. Copy the `/exec` URL.
4. In the app, choose **Set up workspace**, enter the URL, setup code, company
   and owner account (username + 6-digit PIN).

Details and recovery helpers (`setOwnerPin`, `rebuildPublicSheet`,
`regenerateSetupCode`) are in `docs/SETUP.md`.

### Android build and tests

```bash
export JAVA_HOME=$HOME/tools/jdk-17
export ANDROID_HOME=$HOME/Android/Sdk
export PATH=$JAVA_HOME/bin:$ANDROID_HOME/platform-tools:$PATH

./gradlew :app:testDebugUnitTest --console=plain   # 86 JVM tests
./gradlew :app:assembleDebug --console=plain
./gradlew :app:assembleRelease --console=plain \
  -PKAZIPULSE_KEYSTORE=/path/outside/repo/release.jks \
  -PKAZIPULSE_KEYSTORE_PASSWORD=... \
  -PKAZIPULSE_KEY_ALIAS=kazipulse -PKAZIPULSE_KEY_PASSWORD=...
```

Release signing props are optional (unsigned release without them). Never put
keystores or passwords in the repo. The included APK was signed with a local
key kept outside this repository; rebuild with your own key for store
distribution/updates.

### Backend tests

```bash
node --test backend/tests/*.test.js                # 38 tests, Node 18+
```

## Verification status (v1.0.0)

| Check | Result |
| --- | --- |
| Kotlin JVM unit tests (`:app:testDebugUnitTest`) | 86 tests, 0 failures |
| `:app:compileDebugKotlin`, `:app:assembleDebug` | successful |
| Backend Node tests (`node --test backend/tests/*.test.js`) | 38 tests, 38 pass |
| All `backend/*.gs` syntax check (`vm.Script`) | pass |
| Signed release build + `apksigner verify` | v2 signature verifies |
| Release manifest: cleartext off, backup off, extraction rules | verified via `aapt2` |
| Face benchmark (LFW subset, YuNet, aligned) | 99.884% LOO 1:N; see caveats |
| Physical device/emulator run (camera, ML Kit, LiteRT, permissions) | **not done here** |
| Real Apps Script deployment | **not done here** (tested against Node mock) |
| On-device latency / memory / thermal | **not measured** |

No emulator or phone was available in this environment, so the camera and
inference pipeline is verified by compilation, JVM unit tests of the math and
matcher, and code review only. `docs/TESTING.md` includes a manual phone
smoke-test checklist.

## Documentation

- [Architecture](docs/ARCHITECTURE.md)
- [API contract](docs/API.md)
- [Payroll rules](docs/PAYROLL.md)
- [Setup & deployment](docs/SETUP.md)
- [Security & privacy](docs/SECURITY_PRIVACY.md)
- [UX & visual system](docs/UX.md)
- [Testing & verification](docs/TESTING.md)
- [AI accuracy & limitations](docs/AI_ACCURACY.md)
- [Third-party notices](docs/THIRD_PARTY_NOTICES.md)

## License

MIT — see `LICENSE`. Third-party components are listed in
`docs/THIRD_PARTY_NOTICES.md`.
