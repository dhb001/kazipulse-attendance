# AGENTS.md — KaziPulse working agreement

KaziPulse is an Android attendance app (face-only clock-in/out) with a Google
Apps Script + Google Sheets backend for a Kenyan plumbing, electrical and
construction company. This file is written for AI coding agents and humans
working in this repository. Read it before changing anything.

## What the product must do

- Workers clock IN/OUT with their face only, at a chosen site. Raw camera
  frames never leave the phone and are never stored — only a 192-float
  embedding in memory, and enrolled templates (1–3 samples per worker).
- Public **Attendance** Google Sheet: view-only link, no faces, no pay, no
  phone numbers. Private **Master** sheet stores sites, workers, templates,
  users, sessions, events and settings. Private **Payroll** sheet stores rates
  and weekly pay, owner-only.
- Roles: **Owner** (everything), **Admin** (clock, people, sites, workspace
  settings, manual entries, voids; no pay/team/payroll settings), **Operator**
  (clock, add/edit/enroll people; cannot archive, change settings, void synced
  entries, add manual entries, or see pay).
- New employee registration requires a unique **employee ID**, full name and
  mobile number; trade, notes, site assignment, rates and face enrollment are
  optional. The backend validates the required fields and uniqueness.
- Weekly pay = daily rate × paid days + overtime, computed server-side in
  `backend/PayrollCore.gs`, Monday–Sunday, Africa/Nairobi.

## Non-negotiables

1. **Never fabricate numbers.** No invented accuracy, latency, benchmark or
   test results. Only quote figures measured in this repo:
   - LFW-subset benchmark (`docs/benchmarks/lfw_mobilefacenet_aligned.json`,
     `tools/face_benchmark.py`): 80 identities / 860 images, aligned
     MobileFaceNet, leave-one-out 1:N **99.884%**; TAR/FAR **99.21%/0.107%**
     at 0.45, **98.52%/0.034%** at 0.50, **97.22%/0.008%** at 0.55.
     LFW is a lab dataset, not a field guarantee.
   - On-device latency has **not** been measured on real phones in this repo.
   - Backend logic is tested in Node against a mocked Apps Script runtime
     (`backend/tests/`); it has not been deployed and exercised in real Apps
     Script from this repo.
   - The app compiles and its JVM tests pass, but camera + LiteRT + ML Kit
     flows have not been run on a physical device or emulator here.
2. **No liveness/anti-spoofing in v1.** Never claim the scanner rejects
   photos or videos.
3. **Privacy:** never log, upload, or persist raw frames. Templates and pay
   data never go to the public sheet. Keep release builds
   `usesCleartextTraffic=false`, `allowBackup=false`, `fullBackupContent=false`,
   and backup/transfer exclusion rules in `data_extraction_rules.xml`.
4. **Role checks on both sides.** UI gating is convenience; the Apps Script
   backend is authoritative (`Auth.gs`, `Sync.gs`, `Payroll.gs`). Never move
   authority into the client only.
5. **Payroll rules live in `backend/PayrollCore.gs`** and are ported nowhere
   else. The app only displays reports returned by the server.
6. **Face pipeline:** 5-point ArcFace similarity alignment is what makes the
   bundled model accurate (centre crop drops 1:N to 95.93%). Keep the flip
   averaged embedding, L2 normalisation, sample-wise max scoring, margin check
   (0.04) and borderline second-frame confirmation (1.2 s window).
7. **LiteRT discipline** (`face/FaceEngine.kt`): one dedicated thread owns
   create → warm-up → infer → close; reuse TensorBuffers; close buffers before
   the model; never touch CompiledModel from Compose/main threads.
8. **Secrets:** keystores, passwords, `.clasp.json` script IDs and `.env` are
   never committed (see `.gitignore`).

## Repository map

```
app/src/main/java/com/kazipulse/attendance/
  core/        Models.kt (roles, AppUi, settings, payroll models), Format.kt (PIN hashing, IDs, vectors, time, money)
  data/        ApiClient.kt (HttpURLConnection JSON POST), SecureStore.kt (Keystore AES-GCM),
               Dto.kt (JSON mapping), LocalStore.kt (SQLite cache + outbox), AppRepository.kt (state + sync + actions)
  face/        FaceMath.kt (alignment, similarity, cosine), FaceMatcher.kt (matching, sessions, enrollment),
               FaceEngine.kt (CameraX frame → ML Kit → LiteRT MobileFaceNet)
  sync/        SyncWorker.kt (15-min periodic sync)
  ui/          theme/Theme.kt, Components.kt, AuthScreens.kt, GateScreen.kt, PeopleScreen.kt,
               FaceEnrollmentScreen.kt, ActivityScreen.kt, PayrollScreen.kt, SettingsScreen.kt,
               SettingsAdmin.kt, MainShell.kt
  KaziPulseApplication.kt (DI-lite wiring, auto-lock after 2 min background)
  MainActivity.kt
app/src/main/assets/mobilefacenet.tflite   (5,233,396 bytes, sha256 d8ba40c0…443b)
app/src/test/java/…                        JVM unit tests (86 tests)
backend/      Apps Script sources (Config, Utils, Auth, Setup, Sync, PayrollCore, Payroll, Code)
backend/tests gas_mock.js + node:test suites (38 tests)
tools/        face_benchmark.py
docs/         architecture, API, payroll, setup, security, UX, testing, AI accuracy, third-party notices, benchmark JSON
.opencode/    OpenCode config assets: skills (8 imported + 4 project), agents, rules
dist/         built signed release APK
```

## Commands

```bash
export JAVA_HOME=$HOME/tools/jdk-17
export ANDROID_HOME=$HOME/Android/Sdk
export PATH=$JAVA_HOME/bin:$ANDROID_HOME/platform-tools:$PATH

# Kotlin unit tests (86) + compile
./gradlew :app:testDebugUnitTest --console=plain
./gradlew :app:assembleDebug --console=plain

# Release build (signing props; keystore lives outside the repo)
./gradlew :app:assembleRelease --console=plain \
  -PKAZIPULSE_KEYSTORE=$HOME/.config/kazipulse/release.jks \
  -PKAZIPULSE_KEYSTORE_PASSWORD=... -PKAZIPULSE_KEY_ALIAS=kazipulse -PKAZIPULSE_KEY_PASSWORD=...

# Backend tests (Node 18+; no npm install needed)
node --test backend/tests/*.test.js

# .gs syntax check
node -e 'new (require("vm").Script)(require("fs").readFileSync(process.argv[1],"utf8"))' backend/Sync.gs
```

Toolchain: JDK 17, Gradle 8.14.3 wrapper, AGP 8.13.2, Kotlin 2.4.21, Compose
BOM 2024.12.01, minSdk 26, compile/target 35. LiteRT 2.3.0 `CompiledModel` API
requires Kotlin 2.4+; do not downgrade.

## Working rules

- Prefer minimal, verified changes. Run the relevant tests before claiming
  anything works; report what you actually ran and what failed.
- Use the `kazipulse-reviewer` subagent (read-only) for changes touching auth,
  sync, payroll, face pipeline, or manifests. Use `kazipulse-verifier` for
  end-to-end verification runs.
- Keep the user-facing copy plain, sentence case, no hype. Brand palette and
  type live in `ui/theme/Theme.kt` (`Kp`); use existing `ui/Components.kt`
  primitives.
- Do not add `INTERNET`-dependent web fonts, analytics, crash reporters or
  trackers. The app must work offline for scanning/queuing.
- When changing the API or sync payload, update `docs/API.md`,
  `backend/tests/integration.test.js` and `app/src/test/.../DtoTest.kt`
  together.
- When changing recognition thresholds or matcher logic, update
  `docs/AI_ACCURACY.md`, `FaceMatcherTest.kt`, and only cite the measured LFW
  numbers that already exist (or run `tools/face_benchmark.py` and save a new
  JSON result).

## Definition of done

- [ ] `node --test backend/tests/*.test.js` passes (38 tests) if backend touched
- [ ] `./gradlew :app:testDebugUnitTest` passes if Kotlin touched
- [ ] `./gradlew :app:compileDebugKotlin` (or `assembleDebug`) succeeds
- [ ] Docs updated for any contract/behaviour change
- [ ] No secrets, keystores, local.properties or generated build dirs staged

See `docs/` for detailed design and `opencode.jsonc` for commands/skills.
