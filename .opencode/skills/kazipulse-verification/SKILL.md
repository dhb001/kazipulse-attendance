---
name: kazipulse-verification
description: Verify KaziPulse changes honestly. Use when asked to run tests, build debug/release APKs, verify signing or manifest security flags, check backend .gs syntax, validate benchmark/APK claims, or produce a verification report.
---

# KaziPulse verification workflow

Never claim a check passed unless you ran it. Report exact commands and
failures. Follow `.opencode/rules/no-hallucination.md`.

## Environment

```bash
export JAVA_HOME=$HOME/tools/jdk-17
export ANDROID_HOME=$HOME/Android/Sdk
export PATH=$JAVA_HOME/bin:$ANDROID_HOME/platform-tools:$PATH
```

Node 18+ is needed for backend tests; Python deps only for the optional face
benchmark.

## 1. Backend

```bash
node --test backend/tests/*.test.js
# 33 tests expected (all passing)
for f in backend/*.gs; do
  node -e 'new (require("vm").Script)(require("fs").readFileSync(process.argv[1],"utf8"))' "$f"
done
```

The tests run the real `.gs` code in Node against `backend/tests/gas_mock.js`
(a mocked Apps Script runtime). Passing tests do NOT mean the code has been
run in real Apps Script.

## 2. Android JVM tests + compile

```bash
./gradlew :app:testDebugUnitTest :app:compileDebugKotlin --console=plain
./gradlew :app:assembleDebug --console=plain
```

JVM suite: 85 tests across `core/FormatAndSecurityTest`, `face/FaceMathTest`,
`face/FaceMatcherTest`, `data/DtoTest`, `ModelAssetTest`. Parse reports from
`app/build/test-results/testDebugUnitTest/*.xml` if you need exact counts
instead of trusting the console summary.

## 3. Signed release APK

Signing material lives outside the repo (`~/.config/kazipulse/release.jks` and
`~/.config/kazipulse/signing.properties`). Never print or commit passwords.

```bash
SP=$(grep '^storePassword=' ~/.config/kazipulse/signing.properties | cut -d= -f2-)
KP=$(grep '^keyPassword=' ~/.config/kazipulse/signing.properties | cut -d= -f2-)
./gradlew :app:assembleRelease --console=plain \
  -PKAZIPULSE_KEYSTORE=$HOME/.config/kazipulse/release.jks \
  -PKAZIPULSE_KEYSTORE_PASSWORD="$SP" \
  -PKAZIPULSE_KEY_ALIAS=kazipulse \
  -PKAZIPULSE_KEY_PASSWORD="$KP"
cp app/build/outputs/apk/release/app-release.apk dist/kazipulse-1.0.0-release.apk
```

Without the signing properties the build produces an unsigned release APK;
release is minified + resource-shrunk and limits ABIs to arm64-v8a and
armeabi-v7a. Keep `proguard-rules.pro` keeps for ML Kit/LiteRT if you change
R8 rules, and re-test on a device before trusting a minified scanner build.

Verify artifact:

```bash
BT=$ANDROID_HOME/build-tools/35.0.0
APK=dist/kazipulse-1.0.0-release.apk
"$BT/apksigner" verify --verbose --print-certs "$APK"
"$BT/aapt2" dump badging "$APK" | grep -E "package:|uses-permission|native-code"
"$BT/aapt2" dump xmltree --file AndroidManifest.xml "$APK" | grep -E "allowBackup|usesCleartextTraffic|dataExtractionRules|fullBackupContent"
sha256sum "$APK"; stat -c %s "$APK"
```

Required release facts: v2 signature verifies; `allowBackup=false`,
`fullBackupContent=false`, `usesCleartextTraffic=false`, `dataExtractionRules`
present; permissions limited to CAMERA/INTERNET/ACCESS_NETWORK_STATE plus
WorkManager merge additions; package `com.kazipulse.attendance`, versionName
1.0.0, versionCode 1, minSdk 26, target/compile 35.

As of v1.0.0: size 36,266,481 bytes, SHA-256
`520a6558072ed37e5e9b6c0078e8d4f9eefa5138f8e8cfc79895aafc520137fd`.

## 4. Face benchmark (optional, only with LFW + YuNet locally)

```bash
pip install ai-edge-litert numpy pillow opencv-python-headless
python tools/face_benchmark.py --lfw <lfw_dir> --yunet <yunet.onnx>
```

Compare output against `docs/benchmarks/lfw_mobilefacenet_aligned.json`. Cite
only the saved measured numbers (LOO 1:N 99.884% on 80 identities / 860
images) and always state the lab-dataset and detector caveats.

## 5. What cannot be verified here

No emulator, system image or physical device is available in this environment.
CameraX, ML Kit detection, LiteRT inference, permissions UI, edge-to-edge
layout and WorkManager scheduling must be verified on a real phone (see the
manual smoke checklist in `docs/TESTING.md`). Never report those as tested.
