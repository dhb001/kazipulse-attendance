# Setup and deployment

## 1. Backend (Google Apps Script + Sheets)

1. Create a new Google Apps Script project at <https://script.google.com>.
2. Copy every file from `backend/` into the project (or use
   [clasp](https://github.com/google/clasp): copy `backend/.clasp.json.example`
   to `backend/.clasp.json`, add your script id, then `clasp push`).
   - `appsscript.json` sets the timezone (`Africa/Nairobi`), runtime V8 and
     `webapp.access = ANYONE_ANONYMOUS`.
   - `.clasp.json` is git-ignored and must never be committed.
3. Run `setup()` once from the Apps Script editor and authorise the requested
   scopes. It:
   - creates a Drive folder **KaziPulse** with three spreadsheets:
     - `KaziPulse — Master (Private)` (sites, workers, face templates, users,
       sessions, events, settings),
     - `KaziPulse — Public Attendance` (shared **view-only** via anyone with
       the link),
     - `KaziPulse — Payroll (Private)` (rates + weekly pay; never shared);
   - installs the daily roll-up trigger.
4. Copy the **setup code** printed by `setup()` (shown once).
5. Deploy → **New deployment** → type **Web app**:
   - **Execute as:** Me
   - **Who has access:** Anyone
   - Copy the deployment URL ending in `/exec`.
6. Keep the Apps Script deployment and the spreadsheets in the same Google
   account. Rotate the deployment when you change backend code: Deploy →
   Manage deployments → Edit → Version: New version.

### Upgrading an existing workspace

- Existing Master `Workers` tabs get the `employeeId` column automatically at
  the next sync (or immediately by running `migrateWorkspace()` from the Apps
  Script editor). `migrateWorkspace()` also reports workers that still need an
  employee ID.
- Workers created before this upgrade have a blank employee ID. Edit each one
  in the app to add a unique employee ID and valid mobile number before
  syncing changes or enrolling/updating their face template.
- Never rerun `setup()` on an existing workspace; it refuses once `MASTER_ID`
  exists.

Security notes:

- The web app is callable by anyone with the URL, but every action except
  `status`, `bootstrap`, `login` requires a 64-hex bearer token. PINs are
  hashed with a per-user salt over 4,000 SHA-256 rounds; tokens are stored only
  as SHA-256 hashes.
- The setup code is single-use. If it leaks before first use, run
  `regenerateSetupCode()`.
- If the owner forgets their PIN, run `setOwnerPin('username', 'newpin')` from
  the editor; it rotates the PIN and revokes that user's sessions.
- Never share the Master or Payroll spreadsheet. Only the Public Attendance
  sheet is shared (view-only).

## 2. Android app

### Build requirements

- JDK 17
- Android SDK (compile/target 35, build-tools 35.0.0)
- The repo has a Gradle wrapper (`./gradlew`).

```bash
export JAVA_HOME=$HOME/tools/jdk-17
export ANDROID_HOME=$HOME/Android/Sdk
export PATH=$JAVA_HOME/bin:$ANDROID_HOME/platform-tools:$PATH

./gradlew :app:testDebugUnitTest --console=plain
./gradlew :app:assembleDebug --console=plain
```

Debug APK: `app/build/outputs/apk/debug/app-debug.apk` (uses a debug-only
cleartext manifest overlay so emulator/local endpoints can be tested).

### Signed release build

Release keystores live outside the repository. Pass Gradle properties:

```bash
./gradlew :app:assembleRelease --console=plain \
  -PKAZIPULSE_KEYSTORE=$HOME/.config/kazipulse/release.jks \
  -PKAZIPULSE_KEYSTORE_PASSWORD='…' \
  -PKAZIPULSE_KEY_ALIAS=kazipulse \
  -PKAZIPULSE_KEY_PASSWORD='…'
```

Without those properties the release APK is built unsigned. The prebuilt
signed artifact in this repository is `dist/kazipulse-1.0.0-release.apk`
(ABIs: `arm64-v8a`, `armeabi-v7a`; R8 minified + resource shrunk).

Release manifest guarantees:

- `android:usesCleartextTraffic="false"`
- `android:allowBackup="false"`
- `android:fullBackupContent="false"`
- `android:dataExtractionRules="@xml/data_extraction_rules"`
- Only `MainActivity` is exported (launcher).

### First run in the app

1. Install the APK and open KaziPulse.
2. **Set up workspace**: paste the `/exec` web app URL, the one-time setup
   code, company name, owner name, username and a 6-digit PIN.
3. Create sites (Settings → Sites), add people and assign sites (People), then
   enroll 3 face samples per person with consent (People → person → Enroll
   face).
4. On the Gate tab choose the site, grant camera permission, and scan faces to
   clock IN/OUT. Events queue offline and sync automatically (15-minute
   periodic worker + debounce after changes; manual **Sync now** in Settings).
5. Share the public sheet link from Settings → Workspace (view-only link).
6. Owner can open Payroll → week navigator, and Settings → Payroll settings /
   Team accounts / Payroll sheet link.

### Multiple devices

Each phone signs in with its own profile. The same account can be signed in on
several phones; changing a PIN or deactivating the account revokes sessions on
all of them. Payroll is fetched live from the server, so only one device needs
to be online for payroll reports; scanning and queuing work offline on all.
