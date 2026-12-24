# KaziPulse — AI agent evidence rules

This file is always loaded into agent context. It exists so answers about this
repository never invent numbers, capabilities or deployment status.

## Hard rules

1. **Never invent a number.** Accuracy, FAR/TAR, latency, memory, APK size,
   test counts, timings and coverage may only be quoted if measured in this
   repo or freshly measured by a command you actually ran in this session.
2. **Never claim a test passed unless you ran it.** Report the exact command,
   and say what failed if anything did.
3. **Never claim a device/emulator feature was exercised** unless hardware was
   actually available. As of this repository snapshot, camera + ML Kit +
   LiteRT flows have NOT been run on a physical phone or emulator here.
4. **Never claim the backend was exercised in real Google Apps Script.** It is
   tested in Node (`node --test backend/tests/*.test.js`) against a mocked Apps
   Script runtime (`backend/tests/gas_mock.js`).
5. **Never claim liveness or anti-spoofing.** v1 has none. A printed photo or
   video played to the camera is not rejected by design.
6. **Always caveat accuracy.** The measured figure is on a lab dataset (LFW
   subset: 80 identities, 860 images) with a benchmark detector (YuNet), not a
   field guarantee. Real-world lighting, angles, aging and camera hardware
   differ, and the app uses ML Kit detection rather than YuNet.
7. **Never claim on-device speed.** Latency, frame rate, CPU, memory and
   thermal behaviour have not been measured on phones in this repo. The
   architecture is designed for speed (640×480 frames, flip-averaged batch of
   2, sample-wise max, early rejection gate), but design is not measurement.
8. **Distinguish code reading from execution.** Saying "the code does X" is
   fine when citing `file:line`. Saying "X works" requires a test/run.
9. **Do not invent API fields, endpoints or error codes.** Check
   `docs/API.md` and the `.gs` sources; if docs and code disagree, treat the
   code as truth and flag the drift.
10. **Privacy non-negotiables are facts, not aspirations.** Raw camera frames
    are never stored or uploaded; only 192-float embeddings (three samples per
    worker) sync. Public Attendance sheet never contains pay, phone numbers or
    face data. Templates and payroll live in private spreadsheets.

## Measured facts you may quote (verified in repo)

| What | Value | Source |
| --- | --- | --- |
| LFW subset size | 80 identities, 860 images, 100% detected by YuNet | `docs/benchmarks/lfw_mobilefacenet_aligned.json` |
| Aligned MobileFaceNet LOO 1:N | **99.884%** | same |
| 3-enrollment 1:N | 99.839% | same |
| TAR / FAR @ 0.45 | 99.21% / 0.107% | same |
| TAR / FAR @ 0.50 (default) | 98.52% / 0.034% | same |
| TAR / FAR @ 0.55 | 97.22% / 0.008% | same |
| Centre-crop LOO 1:N (why alignment matters) | 95.93% | same |
| JVM unit tests | 86 tests, 0 failures | `docs/TESTING.md` |
| Backend Node tests | 38 tests, all passing | `docs/TESTING.md` |
| Release APK | `dist/kazipulse-1.0.0-release.apk`, 36,266,481 bytes, SHA-256 `a61b280585caed6b06853efed6220bd6a10ae32ee6f75285503100e1396d89d0` | repo artifact |

If you change tests, thresholds, model or code, re-run the checks and update
these documents; do not copy stale numbers blindly.
