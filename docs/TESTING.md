# Testing and verification

This file records what was actually run in this repository and what was not.
Do not quote a result unless it was produced by the command described.

## Automated checks (all run locally)

| Check | Command | Last measured result |
| --- | --- | --- |
| Kotlin JVM unit tests | `./gradlew :app:testDebugUnitTest --console=plain` | **86 tests, 0 failures, 0 errors, 0 skipped** |
| Kotlin compile | `./gradlew :app:compileDebugKotlin --console=plain` | BUILD SUCCESSFUL |
| Debug APK | `./gradlew :app:assembleDebug --console=plain` | BUILD SUCCESSFUL |
| Release APK | `./gradlew :app:assembleRelease …` (signing props) | BUILD SUCCESSFUL, signed v2 |
| Backend tests (Node 18+) | `node --test backend/tests/*.test.js` | **38 tests, 38 pass, 0 fail** |
| `.gs` syntax check | `node -e 'new (require("vm").Script)(require("fs").readFileSync(process.argv[1],"utf8"))' backend/<file>.gs` | all 8 files parse |
| APK signature | `apksigner verify --verbose dist/kazipulse-1.0.0-release.apk` | Verifies (v2 scheme) |
| Release manifest flags | `aapt2 dump xmltree --file AndroidManifest.xml …` | `allowBackup=false`, `fullBackupContent=false`, `usesCleartextTraffic=false`, `dataExtractionRules` present |

Environment used: JDK 17, Android SDK build-tools 35.0.0, Gradle wrapper
8.14.3, AGP 8.13.2, Kotlin 2.4.21.

### What the Kotlin tests cover

- `core/FormatAndSecurityTest.kt` — PIN hash vectors cross-checked against the
  Node backend implementation, token SHA-256 vector, ID formats, base64
  float32 vector codec round trips and malformed inputs, `PersonRules`
  employee-ID and mobile validation (ASCII digits 7–15 only, matching server),
  Africa/Nairobi time formatting and Monday week boundaries, money formatting
  (including `-0.0`), durations.
- `face/FaceMathTest.kt` — similarity transform recovery, identity alignment,
  exact alignment sampling on a synthetic image, bilinear blending, bounds
  clamping, degenerate/malformed cases, L2 normalisation hardening (NaN/∞,
  zero vectors), cosine, flip average, fallback landmarks, `FaceGate` pass and
  every rejection reason at boundaries.
- `face/FaceMatcherTest.kt` — decision paths (strong, borderline, small margin,
  ambiguous, below threshold, max-over-samples, single candidate, empty),
  `MatchSession` confirmation window (including exact 1200 ms edge, expiry,
  new candidate, unusable frames, reset), matcher eligibility by site/active/
  template validity, `EnrollmentSession` (3 samples, consistency against every
  existing sample, custom thresholds, reset/snapshot).
- `data/DtoTest.kt` — every DTO mapping and clamping rule, owner vs non-owner
  worker JSON including `employeeId` (pay omitted for non-owner), event upload
  key set including `timeSource` (`SERVER` vs forced `DEVICE` for manual),
  payroll parsing top-level and nested settings fallbacks.
- `ModelAssetTest.kt` — bundled model size (5,233,396 bytes), SHA-256 and TFL3
  magic/root offset.

### What the backend tests cover

`backend/tests/gas_mock.js` emulates the Apps Script services used, with a
controllable `Date` clock so time-dependent payroll assertions are
deterministic. `backend/tests/integration.test.js` and `payroll.test.js` run
the real `.gs` files inside Node `vm`:

- Setup creates exactly three spreadsheets, shares only the public one
  view-only, installs the daily trigger, one-time setup code flow.
- PIN hashing/lockout, session expiry/revocation, deactivation, owner recovery
  (`setOwnerPin`), team upsert validation, `LAST_OWNER`, username conflicts.
- Role enforcement: owner vs admin vs operator for sites, workers (pay and
  archiving), templates, events, manual events, voids, workspace settings,
  payroll settings, payroll report, team accounts, private sheet URL/fields.
- Sync contract: validation and per-item rejections, idempotent event retry,
  incremental cursor + void propagation, 21-day reset, templates known diff,
  public Attendance mirroring and void status flipping, response `user` field.
- Event time source: online `SERVER` events are stamped with server receipt
  time; offline `DEVICE` events and manual entries keep their timestamps; the
  public Attendance sheet Date/Time columns match the final event time and
  Master `Events` stores the `timeSource` column.
- New workers require an employee ID (stored in Master and returned,
  unique case-insensitively, including within one batch) and valid ASCII-digit
  mobile number, enforced server-side.
- Face templates require the worker to exist with recorded `consentAt`
  (otherwise rejected `CONSENT_REQUIRED`), and the public Attendance rows never
  contain employee IDs or phone numbers.
- Existing 11-column Master `Workers` sheets get the `employeeId` header via
  `migrateWorkspace()` or lazily on the next sync, preserving existing rows and
  reporting workers that still need employee IDs.
- Role changes propagate to existing sessions (demoted admin gets
  `user.role = operator` on next sync and loses write power).
- Payroll rules and edge cases, writing the private Rates and Weekly Pay tabs
  and upserting weeks, disabling payroll, clamping settings, daily roll-up
  trigger handler, `rebuildPublicSheet`.

### Release artifact checks

`dist/kazipulse-1.0.0-release.apk`

- Size: **36,266,481 bytes**
- SHA-256: `a61b280585caed6b06853efed6220bd6a10ae32ee6f75285503100e1396d89d0`
- Package: `com.kazipulse.attendance`, versionName `1.0.0`, versionCode `1`
- minSdk 26, target/compile SDK 35
- Native ABIs: `arm64-v8a`, `armeabi-v7a`
- Permissions in merged manifest: `CAMERA`, `INTERNET`, `ACCESS_NETWORK_STATE`
  plus WorkManager's merged `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_DATA_SYNC`,
  `WAKE_LOCK`, `RECEIVE_BOOT_COMPLETED` and the library's
  `…DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION`.
- Signed with a 4096-bit RSA key (keystore kept outside the repo) using APK
  Signature Scheme v2.
- R8 minify + resource shrink enabled; LiteRT/ML Kit classes kept by
  `app/proguard-rules.pro`.

## Face accuracy benchmark

`docs/benchmarks/lfw_mobilefacenet_aligned.json` is the saved output of
`tools/face_benchmark.py` on an LFW subset (80 identities, 860 images,
100% detected). Summary:

| Method | 1:N leave-one-out | 3-enroll 1:N |
| --- | --- | --- |
| 5-point aligned MobileFaceNet, flip-averaged | **99.884%** | 99.839% |
| Centre crop only | 95.93% | 95.0% |

Aligned verification at thresholds (TAR / FAR):

- 0.40: 99.56% / 0.356%
- 0.45: 99.21% / 0.107%
- 0.50: 98.52% / 0.034%
- 0.55: 97.22% / 0.008%

See `AI_ACCURACY.md` for methodology and caveats.

## Not tested in this repo

Be explicit about these gaps when reporting status:

- **No physical device or emulator run was available.** The camera, ML Kit
  face detection, LiteRT inference, Compose UI and WorkManager flows have been
  compiled and unit-tested, not exercised end-to-end on a phone. In particular,
  on-device latency, thermal behaviour, memory use and real-world recognition
  rates are **unmeasured**.
- **The backend has not been deployed and exercised in real Apps Script from
  this repo.** All 38 tests run against the mock runtime in
  `backend/tests/gas_mock.js`, which covers the services the backend uses but
  is not Google's runtime.
- No instrumented Android UI/screenshot tests are included.
- No liveness/anti-spoofing test exists because no liveness feature exists.

## Manual smoke-test checklist for a phone

1. Install `dist/kazipulse-1.0.0-release.apk`; confirm it launches and asks
   for camera permission on Gate.
2. Run backend `setup()` in Apps Script, deploy the web app, bootstrap from the
   phone; create a site; add a worker with employee ID, name and mobile number
   (optionally add trade/notes/sites/rates); enroll 3 samples.
3. Scan the enrolled worker: confirm IN overlay with Undo, cooldown, OUT on a
   second scan, blocked message when open at another site.
4. Turn off network, scan again, confirm queued event appears in Activity and
   syncs when back online.
5. Check the public Attendance sheet gets rows with no pay/phone/face data;
   check owner Payroll report for a week and the private Payroll sheet tabs.
6. Sign in as admin and operator on other phones; verify hidden/disabled
   payroll, team, sites (operator), void/manual (operator), archive (operator).
7. Lock the app, background it for >2 minutes, confirm it re-locks.
